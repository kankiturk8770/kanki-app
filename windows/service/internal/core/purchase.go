package core

import (
	"context"
	"errors"
	"sync"
	"time"

	"kankivpn/internal/store"
	"kankivpn/internal/sub"
)

// The store (Android 1.50): every decision about a purchase is made here, in the SYSTEM service; the app only asks.
// The panel prices every plan and confirms every payment; the code it gives for a paid purchase is used only by
// store.Decide (never over the signed-in account). Windows has no free trial.

const storeTimeout = 25 * time.Second

// storeMu: one purchase step at a time (a double tap, or the app's timer and a return to the window at once, never
// start two orders or handle one approval twice)
var storeMu sync.Mutex

// retryAfter: a paid purchase whose numbers have not moved yet is read once more after this
var retryAfter = 3 * time.Second

func (m *Manager) storeAPI() (store.API, *sub.Account, string) {
	m.mu.Lock()
	a := m.saved.Account
	dev := m.saved.DeviceID
	m.mu.Unlock()
	base := ""
	if a != nil {
		base = a.Base
	}
	return store.API{C: m.sub, Hosts: m.sub.AppHosts(base)}, a, dev
}

func (m *Manager) StoreCatalog() (store.Catalog, error) {
	api, _, _ := m.storeAPI()
	ctx, cancel := context.WithTimeout(context.Background(), storeTimeout)
	defer cancel()
	return api.Catalog(ctx)
}

func (m *Manager) StoreQuote(planID int64, discount string) (*store.Quote, error) {
	if planID <= 0 {
		return nil, errors.New("no plan")
	}
	api, _, dev := m.storeAPI()
	ctx, cancel := context.WithTimeout(context.Background(), storeTimeout)
	defer cancel()
	return api.Quote(ctx, planID, discount, dev)
}

// renewing: the signed-in account's code when the purchase renews it ("" = a new account)
func renewing(a *sub.Account, renew bool) (string, error) {
	if !renew {
		return "", nil
	}
	if a == nil || !store.ValidCode(a.Code) {
		return "", errors.New("sign in first to renew")
	}
	return a.Code, nil
}

func (m *Manager) setPending(p *store.Pending) {
	m.mu.Lock()
	m.saved.Pending = p
	m.save()
	m.mu.Unlock()
}

// StoreTon makes a TON order (renew = the signed-in account) and remembers it to watch.
func (m *Manager) StoreTon(planID int64, discount string, renew bool) (*store.TonOrder, error) {
	if !storeMu.TryLock() {
		return nil, errors.New("busy")
	}
	defer storeMu.Unlock()
	if planID <= 0 {
		return nil, errors.New("no plan")
	}
	api, a, dev := m.storeAPI()
	code, err := renewing(a, renew)
	if err != nil {
		return nil, err
	}
	ctx, cancel := context.WithTimeout(context.Background(), storeTimeout)
	defer cancel()
	o, err := api.TonOrder(ctx, planID, code, discount, dev)
	if err != nil {
		return nil, err
	}
	m.setPending(&store.Pending{Kind: "ton", Ref: o.ID, At: time.Now().Unix(), Renewing: code, Before: store.SnapshotOf(a)})
	m.log.Printf("store: TON order made")
	return o, nil
}

// StoreToman makes the toman handover to the bot and remembers its token to watch; it gives the bot link.
func (m *Manager) StoreToman(planID int64, renew bool) (string, error) {
	if !storeMu.TryLock() {
		return "", errors.New("busy")
	}
	defer storeMu.Unlock()
	if planID <= 0 {
		return "", errors.New("no plan")
	}
	api, a, dev := m.storeAPI()
	code, err := renewing(a, renew)
	if err != nil {
		return "", err
	}
	ctx, cancel := context.WithTimeout(context.Background(), storeTimeout)
	defer cancel()
	link, token, err := api.TomanIntent(ctx, planID, code, dev)
	if err != nil {
		return "", err
	}
	m.setPending(&store.Pending{Kind: "toman", Ref: token, At: time.Now().Unix(), Renewing: code, Before: store.SnapshotOf(a)})
	m.log.Printf("store: toman handover made")
	return link, nil
}

// StoreCancel forgets the purchase waiting (the user closed a TON order they will not pay).
func (m *Manager) StoreCancel() {
	m.setPending(nil)
}

// CheckResult is what the app shows after reading the purchase.
type CheckResult struct {
	// State: none, pending, paid, rejected, expired, other_account (paid, but the code is for another account: it is
	// in the bot, the signed-in account is kept)
	State string `json:"state"`
	Kind  string `json:"kind,omitempty"`
	// Change: activated or renewed (only with paid)
	Change  store.Change `json:"change,omitempty"`
	Account *sub.Account `json:"account,omitempty"`
}

// StoreCheck reads the purchase waiting, once. Paid: the account and its configs are read again from the panel
// (never the saved copy), compared with the snapshot before the purchase (once more after a few seconds if nothing
// moved yet), and the result says activated or renewed.
func (m *Manager) StoreCheck() (CheckResult, error) {
	if !storeMu.TryLock() {
		return CheckResult{State: "pending"}, nil
	}
	defer storeMu.Unlock()
	m.mu.Lock()
	p := m.saved.Pending
	m.mu.Unlock()
	if p == nil {
		return CheckResult{State: "none"}, nil
	}
	if !p.Valid(time.Now()) {
		m.setPending(nil)
		return CheckResult{State: "none"}, nil
	}
	api, a, dev := m.storeAPI()
	ctx, cancel := context.WithTimeout(context.Background(), storeTimeout)
	defer cancel()
	var st store.Status
	var err error
	if p.Kind == "toman" {
		st, err = api.TomanStatus(ctx, p.Ref, dev)
	} else {
		st, err = api.TonStatus(ctx, p.Ref)
	}
	if err != nil {
		return CheckResult{State: "pending", Kind: p.Kind}, err
	}
	switch st.Status {
	case "pending":
		return CheckResult{State: "pending", Kind: p.Kind}, nil
	case "rejected", "expired":
		m.setPending(nil)
		m.log.Printf("store: purchase %s", st.Status)
		return CheckResult{State: st.Status, Kind: p.Kind}, nil
	}
	m.setPending(nil)
	m.log.Printf("store: purchase paid")
	current := ""
	if a != nil {
		current = a.Code
	}
	switch store.Decide(a != nil, current, p.Renewing, st.Code) {
	case store.DoLogin:
		n, err := m.SetSubscription(st.Code)
		if err != nil {
			return CheckResult{State: "paid", Kind: p.Kind, Change: store.Activated}, err
		}
		return CheckResult{State: "paid", Kind: p.Kind, Change: store.Activated, Account: n}, nil
	case store.DoOther:
		return CheckResult{State: "other_account", Kind: p.Kind}, nil
	case store.DoNothing:
		return CheckResult{State: "none"}, nil
	}
	ch, n := m.refreshDiff(p.Before)
	if ch == "" {
		time.Sleep(retryAfter)
		ch, n = m.refreshDiff(p.Before)
	}
	if ch == "" {
		// the panel said paid: the purchase is done even if the numbers have not moved yet
		ch = store.Activated
		if p.Before != nil && p.Before.Active {
			ch = store.Renewed
		}
	}
	return CheckResult{State: "paid", Kind: p.Kind, Change: ch, Account: n}, nil
}

// refreshDiff reads the account from the panel and compares it with the snapshot ("" = not changed yet, or the panel
// did not answer and only the saved copy is there)
func (m *Manager) refreshDiff(before *store.Snapshot) (store.Change, *sub.Account) {
	n, err := m.Refresh()
	if err != nil {
		return "", n
	}
	m.mu.Lock()
	a := m.saved.Account
	m.mu.Unlock()
	return store.Diff(before, store.SnapshotOf(a)), n
}
