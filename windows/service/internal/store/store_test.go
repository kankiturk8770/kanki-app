package store

import (
	"context"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync/atomic"
	"testing"
	"time"

	"kankivpn/internal/sub"
)

func f(v float64) *float64 { return &v }
func i(v int64) *int64     { return &v }

func TestDiffSeesActivationAndRenewalOnly(t *testing.T) {
	t0 := int64(1_800_000_000)
	before := &Snapshot{GB: f(5), Expires: i(t0 + 2*86400), Active: true}
	for _, c := range []struct {
		after *Snapshot
		want  Change
	}{
		{&Snapshot{GB: f(5), Expires: i(t0 + 2*86400), Active: true}, ""},
		{&Snapshot{GB: f(4.999), Expires: i(t0 + 2*86400 + 30), Active: true}, ""}, // a little use, clock jitter
		{&Snapshot{GB: f(105), Expires: i(t0 + 2*86400), Active: true}, Renewed},
		{&Snapshot{GB: f(5), Expires: i(t0 + 32*86400), Active: true}, Renewed},
		{&Snapshot{GB: nil, Expires: i(t0 + 2*86400), Active: true}, Renewed},
		{&Snapshot{GB: f(5), Expires: nil, Active: true}, Renewed},
		{&Snapshot{GB: f(500), Expires: i(t0 + 90*86400), Active: false}, ""},
	} {
		if got := Diff(before, c.after); got != c.want {
			t.Errorf("%+v: %q, want %q", c.after, got, c.want)
		}
	}
	dead := &Snapshot{GB: f(0), Expires: i(t0 - 86400), Active: false}
	if Diff(dead, &Snapshot{GB: f(100), Active: true}) != Activated || Diff(nil, &Snapshot{Active: true}) != Activated {
		t.Fatal("an expired account active again, or a new one, is activated")
	}
	if Diff(nil, &Snapshot{Active: false}) != "" || Diff(before, nil) != "" {
		t.Fatal("still inactive is nothing")
	}
	if Diff(&Snapshot{Active: true}, &Snapshot{Active: true}) != "" {
		t.Fatal("unlimited before: only activation counts")
	}
}

func TestAPaidCodeNeverReplacesTheSignedInAccount(t *testing.T) {
	me, other := "kanki-7-abcdefghij", "kanki-9-zyxwvutsrq"
	for _, c := range []struct {
		in       bool
		cur, ren string
		paid     string
		want     Action
	}{
		{true, me, "", other, DoOther},
		{true, me, other, other, DoOther},
		{true, me, me, me, DoRefresh},
		{true, me, me, other, DoRefresh},
		{true, me, "", me, DoRefresh},
		{true, me, "", "", DoRefresh},
		{false, "", "", other, DoLogin},
		{false, "", "", "", DoNothing},
	} {
		if got := Decide(c.in, c.cur, c.ren, c.paid); got != c.want {
			t.Errorf("%+v: %s, want %s", c, got, c.want)
		}
	}
	for _, bad := range []string{"javascript:alert(1)", "kanki-1-<script>", "https://evil.example/sub/x", strings.Repeat("x", 200), "kanki-1-ab cd"} {
		if Decide(true, me, "", bad) != DoNothing || Decide(false, "", "", bad) != DoNothing {
			t.Errorf("forged code %q was used", bad)
		}
	}
}

func TestPendingValidity(t *testing.T) {
	now := time.Unix(1_800_000_000, 0)
	ok := &Pending{Kind: "toman", Ref: "AbCdEfGhIjKlMnOpQrStUv", At: now.Unix(), Renewing: "kanki-7-abcdefghij"}
	if !ok.Valid(now.Add(23 * time.Hour)) {
		t.Fatal("a toman purchase waits a day")
	}
	for name, p := range map[string]*Pending{
		"a day later":     {Kind: "toman", Ref: ok.Ref, At: now.Add(-24 * time.Hour).Unix()},
		"ton 3 h later":   {Kind: "ton", Ref: strings.Repeat("a", 24), At: now.Add(-3 * time.Hour).Unix()},
		"future":          {Kind: "toman", Ref: ok.Ref, At: now.Add(time.Hour).Unix()},
		"bad token":       {Kind: "toman", Ref: "../../etc/passwd", At: now.Unix()},
		"bad order":       {Kind: "ton", Ref: "short", At: now.Unix()},
		"bad kind":        {Kind: "trial", Ref: ok.Ref, At: now.Unix()},
		"tampered renew":  {Kind: "toman", Ref: ok.Ref, At: now.Unix(), Renewing: "javascript:alert(1)"},
		"nothing waiting": nil,
	} {
		if p.Valid(now) {
			t.Errorf("%s: valid", name)
		}
	}
}

func TestParsersKeepOnlyWellFormedValues(t *testing.T) {
	c := ParseCatalog(map[string]any{"bot_username": "kanki_bot", "ton_enabled": true, "toman_enabled": false,
		"plans": []any{
			map[string]any{"id": 11.0, "name": "VIP", "gb": 50.0, "days": 30.0, "users": 2.0, "toman": 185000.0, "badge": "🔥"},
			map[string]any{"id": -1.0, "toman": 5.0},
			map[string]any{"id": 12.0, "toman": "free"},
			map[string]any{"id": 13.5, "toman": 100.0},
			"junk",
		}})
	if c.Bot != "kanki_bot" || !c.TonEnabled || c.TomanEnabled || len(c.Plans) != 1 || c.Plans[0].ID != 11 || c.Plans[0].Toman != 185000 {
		t.Fatalf("%+v", c)
	}
	if ParseCatalog(map[string]any{"bot_username": "bad bot<script>"}).Bot != "" {
		t.Fatal("a bad bot name")
	}
	q := ParseQuote(map[string]any{"amount_toman": 270000.0, "usd_amount": 2.7, "usd_toman_rate": -5.0, "ton_usd_rate": "x", "ton_amount": "0.781", "discount_pct": 15.0})
	if q == nil || q.AmountToman != 270000 || q.UsdTomanRate != nil || q.TonUsdRate != nil || q.TonAmount != "0.781" || q.DiscountPct != 15 || !q.TonEnabled {
		t.Fatalf("%+v", q)
	}
	if ParseQuote(map[string]any{"amount_toman": "1"}) != nil {
		t.Fatal("no amount, no quote")
	}
	good := map[string]any{"order_id": strings.Repeat("A", 24), "wallet_address": "UQ" + strings.Repeat("b", 46), "ton_nano": "781000000", "memo": "KNK-12345", "ton_amount": "0.781"}
	o, err := ParseOrder(good)
	if err != nil || o.URI != "ton://transfer/UQ"+strings.Repeat("b", 46)+"?amount=781000000&text=KNK-12345" {
		t.Fatalf("%v %+v", err, o)
	}
	for k, v := range map[string]string{"wallet_address": "evil&amount=1", "ton_nano": "1e9", "memo": "x y", "order_id": "../x"} {
		bad := map[string]any{}
		for a, b := range good {
			bad[a] = b
		}
		bad[k] = v
		if _, err := ParseOrder(bad); err == nil {
			t.Errorf("%s=%q made an order", k, v)
		}
	}
	for _, c := range []struct {
		code int
		m    map[string]any
		want Status
	}{
		{200, map[string]any{"status": "paid", "activation_code": "kanki-7-abcdefghij"}, Status{"paid", "kanki-7-abcdefghij"}},
		{200, map[string]any{"status": "paid", "activation_code": "javascript:alert(1)"}, Status{"pending", ""}},
		{200, map[string]any{"status": "pending", "activation_code": "kanki-7-abcdefghij"}, Status{"pending", ""}},
		{200, map[string]any{"status": "rejected"}, Status{"rejected", ""}},
		{200, map[string]any{"status": "hacked"}, Status{"pending", ""}},
		{404, map[string]any{}, Status{"expired", ""}},
	} {
		if got := ParseStatus(c.code, c.m); got != c.want {
			t.Errorf("%v: %+v, want %+v", c.m, got, c.want)
		}
	}
}

// An order goes to ONE host at a time: a host without the app API (404), or one that does not answer, moves on to
// the next; the order is made exactly once, never raced to every host.
func TestAnOrderIsNeverMadeTwice(t *testing.T) {
	var made atomic.Int32
	noAPI := httptest.NewTLSServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) { http.NotFound(w, r) }))
	defer noAPI.Close()
	panel := httptest.NewTLSServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Method == "POST" && r.URL.Path == "/api/app/orders" {
			made.Add(1)
			time.Sleep(50 * time.Millisecond)
			w.Write([]byte(`{"order_id":"AAAAAAAAAAAAAAAAAAAAAAAA","wallet_address":"UQbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb","ton_nano":"1000","memo":"KNK-123456"}`))
			return
		}
		w.WriteHeader(400)
		w.Write([]byte(`{"error":"invalid_body"}`))
	}))
	defer panel.Close()
	twin := httptest.NewTLSServer(panel.Config.Handler)
	defer twin.Close()
	c := sub.NewClient()
	c.HTTP = panel.Client()
	c.HTTP.Transport.(*http.Transport).TLSClientConfig.InsecureSkipVerify = true
	api := API{C: c, Hosts: []string{"https://127.0.0.1:1", noAPI.URL, panel.URL, twin.URL}}
	o, err := api.TonOrder(context.Background(), 12, "", "", "0123456789abcdef0123456789abcdef")
	if err != nil || o.ID != strings.Repeat("A", 24) {
		t.Fatalf("%v %+v", err, o)
	}
	if n := made.Load(); n != 1 {
		t.Fatalf("the order was made %d times", n)
	}
	// a real refusal (400) is the answer: the next host is not asked
	if _, err := api.Quote(context.Background(), 12, "", "dev"); err == nil || err.Error() != "invalid_body" {
		t.Fatalf("%v", err)
	}
	if _, err := api.Quote(context.Background(), 12, "bad code<script>", "dev"); err == nil || err.Error() != "invalid_discount_code" {
		t.Fatalf("a bad discount code went to the panel: %v", err)
	}
	if _, err := c.AppCall(context.Background(), api.Hosts, "GET", "/sub/kanki-1-x", nil); err == nil {
		t.Fatal("not an app path")
	}
}
