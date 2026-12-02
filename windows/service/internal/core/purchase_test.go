package core

import (
	"encoding/json"
	"fmt"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
	"time"

	"kankivpn/internal/logx"
	"kankivpn/internal/state"
	"kankivpn/internal/store"
	"kankivpn/internal/sub"
)

// a fake panel: the subscription page (its numbers can change), and the app API with the toman handover bound to
// the device that made it (panel 3.84.1)
type fakePanel struct {
	mu      sync.Mutex
	limit   float64
	status  string // the handover's state
	paid    string // the code the panel gives when paid
	dev     string // the device the handover was made on
	renew   string // the code the app sent to renew
	intents atomic.Int32
	reads   atomic.Int32
}

func (p *fakePanel) handler(t *testing.T) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		p.mu.Lock()
		defer p.mu.Unlock()
		switch {
		case strings.HasPrefix(r.URL.Path, "/sub/"):
			fmt.Fprintf(w, `<main data-status="Active"><h1>ali</h1><section><h3>GERMANY</h3>
<a href="/api/config/1/amneziawg?sub=kanki-1-abcd1234&amp;node=local">x</a></section></main>
<script id="data" type="application/json">{"limit_gb":%v,"used_gb":5,"expires_ts":%d,"max_conn":3}</script>`, p.limit, time.Now().Unix()+2*86400)
		case r.URL.Path == "/api/app/catalog":
			fmt.Fprint(w, `{"bot_username":"kanki_test_bot","ton_enabled":true,"toman_enabled":true,"plans":[{"id":12,"name":"VIP","gb":100,"days":30,"users":2,"toman":270000}]}`)
		case r.URL.Path == "/api/app/toman-intent" && r.Method == "POST":
			var b map[string]any
			if json.NewDecoder(r.Body).Decode(&b) != nil {
				w.WriteHeader(400)
				return
			}
			p.intents.Add(1)
			time.Sleep(30 * time.Millisecond)
			p.dev, _ = b["device_id"].(string)
			p.renew, _ = b["activation_code"].(string)
			p.status = "pending"
			fmt.Fprint(w, `{"intent_token":"AbCdEfGhIjKlMnOpQrStUv","bot_deep_link":"https://t.me/kanki_test_bot?start=pay_AbCdEfGhIjKlMnOpQrStUv"}`)
		case r.URL.Path == "/api/app/toman-intent/status" && r.Method == "POST":
			p.reads.Add(1)
			var b map[string]string
			if json.NewDecoder(r.Body).Decode(&b) != nil || b["token"] != "AbCdEfGhIjKlMnOpQrStUv" || b["device_id"] == "" || b["device_id"] != p.dev {
				w.WriteHeader(404)
				fmt.Fprint(w, `{"error":"unknown_intent"}`)
				return
			}
			if p.status == "paid" {
				fmt.Fprintf(w, `{"status":"paid","activation_code":%q}`, p.paid)
				return
			}
			fmt.Fprintf(w, `{"status":%q}`, p.status)
		default:
			fmt.Fprint(w, cfgText)
		}
	}
}

func storeSetup(t *testing.T, signedIn bool) (*Manager, *fakePanel) {
	p := &fakePanel{limit: 50}
	srv := httptest.NewTLSServer(p.handler(t))
	t.Cleanup(srv.Close)
	old := sub.PanelHosts
	sub.PanelHosts = srv.URL
	t.Cleanup(func() { sub.PanelHosts = old })
	retryAfter = 20 * time.Millisecond
	st, err := state.Open(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	sc := sub.NewClient()
	sc.HTTP = srv.Client()
	m := New(&fakeEngine{}, st, logx.New(""), sc)
	t.Cleanup(m.Stop)
	if signedIn {
		if _, err := m.SetSubscription(srv.URL + "/sub/kanki-1-abcd1234"); err != nil {
			t.Fatal(err)
		}
	}
	return m, p
}

// A renewal through the bot: pending while the admin has not approved; approved → the account is read again from the
// panel, the new volume is there, and the result says renewed. Only this computer's device id reads the status.
func TestTomanRenewalIsSeenAndConfirmed(t *testing.T) {
	m, p := storeSetup(t, true)
	c, err := m.StoreCatalog()
	if err != nil || len(c.Plans) != 1 || c.Bot != "kanki_test_bot" {
		t.Fatalf("%v %+v", err, c)
	}
	link, err := m.StoreToman(12, true)
	if err != nil || link != "https://t.me/kanki_test_bot?start=pay_AbCdEfGhIjKlMnOpQrStUv" {
		t.Fatalf("%v %q", err, link)
	}
	if p.renew != "kanki-1-abcd1234" || p.dev != m.saved.DeviceID {
		t.Fatalf("renewed %q from device %q", p.renew, p.dev)
	}
	if r, err := m.StoreCheck(); err != nil || r.State != "pending" {
		t.Fatalf("%v %+v", err, r)
	}
	// the pending purchase survives a service restart (sealed in the state file)
	m2 := New(&fakeEngine{}, m.store, logx.New(""), m.sub)
	if m2.saved.Pending == nil || m2.saved.Pending.Ref != "AbCdEfGhIjKlMnOpQrStUv" || m2.saved.Pending.Before == nil {
		t.Fatalf("%+v", m2.saved.Pending)
	}
	p.mu.Lock()
	p.status, p.paid, p.limit = "paid", "kanki-1-abcd1234", 150
	p.mu.Unlock()
	r, err := m.StoreCheck()
	if err != nil || r.State != "paid" || r.Change != store.Renewed || r.Account == nil || r.Account.LimitGB != 150 || r.Account.Code != "" {
		t.Fatalf("%v %+v", err, r)
	}
	if m.saved.Pending != nil {
		t.Fatal("the purchase is done")
	}
	if r, _ := m.StoreCheck(); r.State != "none" {
		t.Fatalf("handled twice: %+v", r)
	}
}

// Paid with another account's code while signed in: the signed-in account is NEVER replaced.
func TestAnotherAccountsCodeNeverReplacesTheSignedInOne(t *testing.T) {
	m, p := storeSetup(t, true)
	if _, err := m.StoreToman(12, false); err != nil {
		t.Fatal(err)
	}
	p.mu.Lock()
	p.status, p.paid = "paid", "kanki-99-zyxwvutsrq"
	p.mu.Unlock()
	r, err := m.StoreCheck()
	if err != nil || r.State != "other_account" {
		t.Fatalf("%v %+v", err, r)
	}
	if m.saved.Account == nil || m.saved.Account.Code != "kanki-1-abcd1234" {
		t.Fatalf("the account was replaced: %+v", m.saved.Account)
	}
}

// Signed out: this computer's own purchase signs in with the new code (activated); a rejected receipt is said and
// forgotten; a token read from another device gets nothing.
func TestSignedOutPurchaseSignsInAndRejectionIsSaid(t *testing.T) {
	m, p := storeSetup(t, false)
	if _, err := m.StoreToman(12, true); err == nil {
		t.Fatal("no renewal without an account")
	}
	if _, err := m.StoreToman(12, false); err != nil {
		t.Fatal(err)
	}
	if p.renew != "" {
		t.Fatal("a new purchase sends no code")
	}
	p.mu.Lock()
	p.status, p.paid = "paid", "kanki-1-abcd1234"
	p.mu.Unlock()
	r, err := m.StoreCheck()
	if err != nil || r.State != "paid" || r.Change != store.Activated || m.saved.Account == nil || m.saved.Account.Code != "kanki-1-abcd1234" {
		t.Fatalf("%v %+v", err, r)
	}
	if _, err := m.StoreToman(12, true); err != nil {
		t.Fatal(err)
	}
	p.mu.Lock()
	p.status = "rejected"
	p.mu.Unlock()
	if r, _ := m.StoreCheck(); r.State != "rejected" || m.saved.Pending != nil {
		t.Fatalf("%+v", r)
	}
	// another installation (another device id) with the same token: the panel answers nothing, the purchase ends
	if _, err := m.StoreToman(12, true); err != nil {
		t.Fatal(err)
	}
	p.mu.Lock()
	p.dev = "ffffffffffffffffffffffffffffffff"
	p.mu.Unlock()
	if r, _ := m.StoreCheck(); r.State != "expired" {
		t.Fatalf("%+v", r)
	}
}

// Rapid taps: only one handover is made while one is on its way; a check while one runs is just «pending».
func TestRapidTapsMakeOneHandover(t *testing.T) {
	m, p := storeSetup(t, true)
	var wg sync.WaitGroup
	var errs atomic.Int32
	for k := 0; k < 8; k++ {
		wg.Add(1)
		go func() {
			defer wg.Done()
			if _, err := m.StoreToman(12, true); err != nil {
				errs.Add(1)
			}
		}()
	}
	wg.Wait()
	if n := p.intents.Load(); n != 1 || errs.Load() != 7 {
		t.Fatalf("%d handovers, %d refused", n, errs.Load())
	}
	before := p.reads.Load()
	var r1, r2 CheckResult
	wg.Add(2)
	go func() { defer wg.Done(); r1, _ = m.StoreCheck() }()
	go func() { defer wg.Done(); r2, _ = m.StoreCheck() }()
	wg.Wait()
	if r1.State != "pending" || r2.State != "pending" || p.reads.Load()-before > 2 {
		t.Fatalf("%+v %+v", r1, r2)
	}
}
