// Package store is the Windows app's purchase (Android 1.50 AppApi.kt, StoreUi.kt, Purchase.kt): the panel's
// plans, the live price, a TON order (Tonkeeper) and the toman payment through the Telegram bot. Windows has no free
// trial. Nothing here is trusted from the app side: prices come only from the panel, payment is confirmed only by
// the panel (from the TON chain, or the admin's approval in the bot), and a code the panel gives is used only by
// the rules of [Decide] (never over the signed-in account).
package store

import (
	"context"
	"errors"
	"fmt"
	"math"
	"net/url"
	"regexp"
	"strings"
	"time"

	"kankivpn/internal/sub"
)

// Plan is one plan on sale, priced by the panel.
type Plan struct {
	ID    int64   `json:"id"`
	Name  string  `json:"name"`
	GB    float64 `json:"gb"`
	Days  int     `json:"days"`
	Users int     `json:"users"`
	Toman int64   `json:"toman"`
	Badge string  `json:"badge,omitempty"`
}

// Catalog is what the store shows.
type Catalog struct {
	Bot          string `json:"bot"`
	TonEnabled   bool   `json:"ton_enabled"`
	TomanEnabled bool   `json:"toman_enabled"`
	Plans        []Plan `json:"plans"`
}

// Quote is the read-only price of step 2 (nothing is ordered, no discount code is spent).
type Quote struct {
	AmountToman  int64    `json:"amount_toman"`
	UsdAmount    *float64 `json:"usd_amount,omitempty"`
	UsdTomanRate *int64   `json:"usd_toman_rate,omitempty"`
	TonUsdRate   *float64 `json:"ton_usd_rate,omitempty"`
	TonAmount    string   `json:"ton_amount,omitempty"`
	TonEnabled   bool     `json:"ton_enabled"`
	DiscountPct  int      `json:"discount_pct"`
}

// TonOrder is a TON payment to make: exactly this many nanoTON to this wallet with this memo.
type TonOrder struct {
	ID        string `json:"order_id"`
	TonAmount string `json:"ton_amount"`
	TonNano   string `json:"ton_nano"`
	Wallet    string `json:"wallet"`
	Memo      string `json:"memo"`
	// URI is the ton:// payment link (Tonkeeper)
	URI string `json:"uri"`
}

// OrderError is the panel's refusal of a purchase (its error code: invalid_discount_code, sales_closed, …).
type OrderError struct{ Code string }

func (e *OrderError) Error() string { return e.Code }

var (
	codeRe   = regexp.MustCompile(`^[A-Za-z]{2,12}-[0-9]{1,12}-[A-Za-z0-9]{4,64}$`)
	tokenRe  = regexp.MustCompile(`^[A-Za-z0-9]{22}$`)
	orderRe  = regexp.MustCompile(`^[A-Za-z0-9]{24}$`)
	walletRe = regexp.MustCompile(`^[A-Za-z0-9_:-]{48,80}$`)
	nanoRe   = regexp.MustCompile(`^[0-9]{1,24}$`)
	memoRe   = regexp.MustCompile(`^[A-Za-z0-9-]{6,40}$`)
	botRe    = regexp.MustCompile(`^[A-Za-z0-9_]{5,32}$`)
	tonAmtRe = regexp.MustCompile(`^[0-9]{1,15}(\.[0-9]{1,9})?$`)
	botLink  = regexp.MustCompile(`^https://t\.me/[A-Za-z0-9_]{5,32}\?start=pay_[A-Za-z0-9]{22}$`)
)

// ValidCode: a Kanki activation code exactly (kanki-<id>-<key>)
func ValidCode(s string) bool { return len(s) <= 120 && codeRe.MatchString(s) }

// ValidToken: a toman handover token exactly
func ValidToken(s string) bool { return tokenRe.MatchString(s) }

func str(m map[string]any, k string) string {
	s, _ := m[k].(string)
	return s
}

func num(m map[string]any, k string, max float64) (float64, bool) {
	v, ok := m[k].(float64)
	if !ok || math.IsNaN(v) || math.IsInf(v, 0) || v <= 0 || v > max {
		return 0, false
	}
	return v, true
}

func clip(s string, n int) string {
	r := []rune(strings.TrimSpace(s))
	if len(r) > n {
		r = r[:n]
	}
	return string(r)
}

// ParseCatalog keeps only well-formed plans (at most four), a valid bot name, and the switches.
func ParseCatalog(m map[string]any) Catalog {
	c := Catalog{Plans: []Plan{}}
	if b := str(m, "bot_username"); botRe.MatchString(b) {
		c.Bot = b
	}
	c.TonEnabled, _ = m["ton_enabled"].(bool)
	c.TomanEnabled, _ = m["toman_enabled"].(bool)
	list, _ := m["plans"].([]any)
	for _, x := range list {
		p, ok := x.(map[string]any)
		if !ok {
			continue
		}
		id, ok1 := num(p, "id", 1e12)
		toman, ok2 := num(p, "toman", 1e12)
		if !ok1 || !ok2 || id != math.Trunc(id) || toman != math.Trunc(toman) {
			continue
		}
		gb, _ := num(p, "gb", 1e6)
		days, _ := num(p, "days", 3650)
		users, ok := num(p, "users", 1000)
		if !ok {
			users = 1
		}
		c.Plans = append(c.Plans, Plan{ID: int64(id), Name: clip(str(p, "name"), 80), GB: gb, Days: int(days), Users: int(users),
			Toman: int64(toman), Badge: clip(str(p, "badge"), 24)})
		if len(c.Plans) == 4 {
			break
		}
	}
	return c
}

// ParseQuote reads the price as sent; nonsense numbers are dropped (that line is hidden), no amount = nil.
func ParseQuote(m map[string]any) *Quote {
	a, ok := num(m, "amount_toman", 1e12)
	if !ok || a != math.Trunc(a) {
		return nil
	}
	q := &Quote{AmountToman: int64(a), TonEnabled: true}
	if v, ok := num(m, "usd_amount", 1e7); ok {
		q.UsdAmount = &v
	}
	if v, ok := num(m, "usd_toman_rate", 1e8); ok && v == math.Trunc(v) {
		n := int64(v)
		q.UsdTomanRate = &n
	}
	if v, ok := num(m, "ton_usd_rate", 1e5); ok {
		q.TonUsdRate = &v
	}
	if t := str(m, "ton_amount"); tonAmtRe.MatchString(t) {
		q.TonAmount = t
	}
	if b, ok := m["ton_enabled"].(bool); ok {
		q.TonEnabled = b
	}
	if p, ok := m["discount_pct"].(float64); ok && p >= 0 && p <= 90 {
		q.DiscountPct = int(p)
	}
	return q
}

// ParseOrder checks every field of a TON order; any bad one = no order (never a payment to a wrong address).
func ParseOrder(m map[string]any) (*TonOrder, error) {
	o := &TonOrder{ID: str(m, "order_id"), Wallet: str(m, "wallet_address"), TonNano: str(m, "ton_nano"), Memo: str(m, "memo")}
	if !orderRe.MatchString(o.ID) || !walletRe.MatchString(o.Wallet) || !nanoRe.MatchString(o.TonNano) || !memoRe.MatchString(o.Memo) {
		return nil, &OrderError{"bad answer"}
	}
	o.TonAmount = o.TonNano
	if t := str(m, "ton_amount"); tonAmtRe.MatchString(t) {
		o.TonAmount = t
	}
	o.URI = "ton://transfer/" + o.Wallet + "?amount=" + o.TonNano + "&text=" + url.QueryEscape(o.Memo)
	return o, nil
}

// Status is where a purchase is: pending, paid (with the account's code), rejected or expired.
type Status struct {
	Status string `json:"status"`
	Code   string `json:"-"`
}

// ParseStatus: only the four known states; paid without a valid code is still pending (a forged code is never paid).
func ParseStatus(code int, m map[string]any) Status {
	if code == 404 {
		return Status{Status: "expired"}
	}
	s := str(m, "status")
	switch s {
	case "pending", "paid", "rejected", "expired":
	default:
		s = "pending"
	}
	c := str(m, "activation_code")
	if !ValidCode(c) {
		c = ""
	}
	if s == "paid" && c == "" {
		s = "pending"
	}
	if s != "paid" {
		c = ""
	}
	return Status{Status: s, Code: c}
}

// API calls the panel through the subscription client (one host at a time).
type API struct {
	C     *sub.Client
	Hosts []string
}

func (a API) call(ctx context.Context, method, path string, body any) (*sub.AppReply, error) {
	return a.C.AppCall(ctx, a.Hosts, method, path, body)
}

func refusal(r *sub.AppReply) error {
	if e := str(r.JSON, "error"); e != "" && len(e) <= 64 {
		return &OrderError{e}
	}
	return &OrderError{fmt.Sprintf("HTTP %d", r.Status)}
}

func (a API) Catalog(ctx context.Context) (Catalog, error) {
	r, err := a.call(ctx, "GET", "/api/app/catalog", nil)
	if err != nil {
		return Catalog{}, err
	}
	if r.Status != 200 {
		return Catalog{}, refusal(r)
	}
	return ParseCatalog(r.JSON), nil
}

func withDiscount(b map[string]any, discount string) error {
	d := strings.TrimSpace(discount)
	if d == "" {
		return nil
	}
	if len(d) > 32 || strings.ContainsAny(d, " \t\r\n<>\"'") {
		return &OrderError{"invalid_discount_code"}
	}
	b["discount_code"] = d
	return nil
}

func (a API) Quote(ctx context.Context, planID int64, discount, device string) (*Quote, error) {
	b := map[string]any{"plan_id": planID, "device_id": device}
	if err := withDiscount(b, discount); err != nil {
		return nil, err
	}
	r, err := a.call(ctx, "POST", "/api/app/quote", b)
	if err != nil {
		return nil, err
	}
	if r.Status != 200 {
		return nil, refusal(r)
	}
	q := ParseQuote(r.JSON)
	if q == nil {
		return nil, &OrderError{"bad answer"}
	}
	return q, nil
}

// TonOrder: code = renew that account, "" = a new account
func (a API) TonOrder(ctx context.Context, planID int64, code, discount, device string) (*TonOrder, error) {
	b := map[string]any{"plan_id": planID, "device_id": device}
	if code != "" {
		b["activation_code"] = code
	} else {
		b["new_account"] = true
	}
	if err := withDiscount(b, discount); err != nil {
		return nil, err
	}
	r, err := a.call(ctx, "POST", "/api/app/orders", b)
	if err != nil {
		return nil, err
	}
	if r.Status != 200 {
		return nil, refusal(r)
	}
	return ParseOrder(r.JSON)
}

func (a API) TonStatus(ctx context.Context, id string) (Status, error) {
	if !orderRe.MatchString(id) {
		return Status{Status: "expired"}, nil
	}
	r, err := a.call(ctx, "GET", "/api/app/orders/"+id+"/status", nil)
	if err != nil {
		return Status{}, err
	}
	if r.Status != 200 && r.Status != 404 {
		return Status{}, refusal(r)
	}
	return ParseStatus(r.Status, r.JSON), nil
}

// TomanIntent: the bot link (t.me/<bot>?start=pay_<token>) and the token; bound to this device by the panel
func (a API) TomanIntent(ctx context.Context, planID int64, code, device string) (link, token string, err error) {
	b := map[string]any{"plan_id": planID, "device_id": device}
	if code != "" {
		b["activation_code"] = code
	}
	r, err := a.call(ctx, "POST", "/api/app/toman-intent", b)
	if err != nil {
		return "", "", err
	}
	if r.Status != 200 {
		return "", "", refusal(r)
	}
	link = str(r.JSON, "bot_deep_link")
	if !botLink.MatchString(link) {
		return "", "", &OrderError{"bad answer"}
	}
	return link, link[strings.Index(link, "start=pay_")+len("start=pay_"):], nil
}

// TomanStatus: only the device that made the token gets an answer (panel 3.84.1); the device id goes in the body
func (a API) TomanStatus(ctx context.Context, token, device string) (Status, error) {
	if !ValidToken(token) {
		return Status{Status: "expired"}, nil
	}
	r, err := a.call(ctx, "POST", "/api/app/toman-intent/status", map[string]any{"token": token, "device_id": device})
	if err != nil {
		return Status{}, err
	}
	if r.Status != 200 && r.Status != 404 {
		return Status{}, refusal(r)
	}
	return ParseStatus(r.Status, r.JSON), nil
}

// ---------------------------------------------------------------- the purchase on this computer

// Snapshot is the subscription before the purchase. GB / Expires nil = unlimited.
type Snapshot struct {
	GB      *float64 `json:"gb,omitempty"`
	Expires *int64   `json:"exp,omitempty"`
	Active  bool     `json:"active"`
}

func active(status string) bool { return status == "" || strings.EqualFold(status, "active") }

// SnapshotOf an account (nil = no account)
func SnapshotOf(a *sub.Account) *Snapshot {
	if a == nil {
		return nil
	}
	s := &Snapshot{Active: active(a.Status)}
	if a.LimitGB > 0 {
		left := math.Max(0, a.LimitGB-a.UsedGB)
		s.GB = &left
	}
	if a.Expires > 0 {
		e := a.Expires
		s.Expires = &e
	}
	return s
}

// Change says what the purchase did.
type Change string

const (
	Activated Change = "activated"
	Renewed   Change = "renewed"
)

// Diff (Purchase.kt PurchaseDiff): active now and not before → activated; more data, or unlimited now, or a later
// end (by more than a minute) → renewed; "" = nothing changed yet.
func Diff(before, after *Snapshot) Change {
	if after == nil {
		return ""
	}
	if after.Active && (before == nil || !before.Active) {
		return Activated
	}
	if before == nil || !after.Active {
		return ""
	}
	more := before.GB != nil && (after.GB == nil || *after.GB > *before.GB+0.01)
	later := before.Expires != nil && (after.Expires == nil || *after.Expires > *before.Expires+60)
	if more || later {
		return Renewed
	}
	return ""
}

// Action is what the service does with a paid purchase.
type Action string

const (
	DoRefresh Action = "refresh"
	DoLogin   Action = "login"
	DoOther   Action = "other_account"
	DoNothing Action = "nothing"
)

// Decide (Purchase.kt PurchaseAction): a code from outside NEVER replaces the signed-in account. Signed in: refresh
// it (the purchase was its renewal, or the panel gave this same account), else only say a new code is in the bot.
// Signed out: sign in with this computer's own purchase's code. A malformed code: nothing.
func Decide(signedIn bool, current, renewing, paid string) Action {
	valid := ValidCode(paid)
	if !signedIn {
		if valid {
			return DoLogin
		}
		return DoNothing
	}
	switch {
	case paid != "" && !valid:
		return DoNothing
	case paid == "" || paid == current:
		return DoRefresh
	case renewing != "" && renewing == current:
		return DoRefresh
	}
	return DoOther
}

// Pending is the one purchase waiting for the panel: a TON order (Ref = order id) or a toman handover (Ref = token).
type Pending struct {
	Kind     string    `json:"kind"`
	Ref      string    `json:"ref"`
	At       int64     `json:"at"`
	Renewing string    `json:"renewing,omitempty"`
	Before   *Snapshot `json:"before,omitempty"`
}

// TTL: a toman receipt is approved by hand (hours); a TON order's price lives 2 hours and the panel watches 3
func (p *Pending) TTL() time.Duration {
	if p.Kind == "toman" {
		return 24 * time.Hour
	}
	return 3 * time.Hour
}

// Valid: well formed and not past its time (or from the future)
func (p *Pending) Valid(now time.Time) bool {
	if p == nil || p.At <= 0 || p.At > now.Unix()+60 || now.Sub(time.Unix(p.At, 0)) >= p.TTL() {
		return false
	}
	if p.Renewing != "" && !ValidCode(p.Renewing) {
		return false
	}
	switch p.Kind {
	case "toman":
		return ValidToken(p.Ref)
	case "ton":
		return orderRe.MatchString(p.Ref)
	}
	return false
}

// ErrNoPending: nothing is waiting
var ErrNoPending = errors.New("no purchase is waiting")
