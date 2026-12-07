package sub

import (
	"context"
	"crypto/x509"
	"fmt"
	"net/http"
	"net/http/httptest"
	"os"
	"strings"
	"testing"
	"time"
)

// A page shaped like the panel's sub_page (assets/web/sub.html + proto_row).
const page = `<!doctype html><html><head><style>h3{}</style></head><body>
<main class="sub-shell" data-token="kanki-12-abcd1234" data-expires="2026-12-13T05:21:37Z" data-traffic-limit="50.000000" data-traffic-used="12.500000" data-status="Active">
<div class="hi"><h1 id="un">ali</h1></div>
<section class="node" data-node="local"><h3>GERMANY-GAMING<small data-i18n="main_server"></small></h3>
<div class="row proto" data-proto="wireguard"><div class="ph"><b>WireGuard</b></div><div class="acts">
<a class="btn" href="/api/config/12/wireguard?sub=kanki-12-abcd1234&amp;node=local">Download config</a>
<button data-url="/api/config/12/wireguard/qr?sub=kanki-12-abcd1234&amp;node=local">QR Code</button>
<button data-url="/api/config/12/wireguard/uri?sub=kanki-12-abcd1234&amp;node=local">Get URI</button>
</div></div>
<div class="row proto" data-proto="amneziawg"><div class="acts">
<a class="btn" href="/api/config/12/amneziawg?sub=kanki-12-abcd1234&amp;node=local">Download config</a></div></div>
<div class="row proto" data-proto="hysteria2"><button data-url="/api/config/12/hysteria2/qr?sub=kanki-12-abcd1234&amp;node=local">QR</button></div>
<div class="row proto" data-proto="kankimix"><i hidden data-url="/api/config/12/kankimix?sub=kanki-12-abcd1234&amp;node=local"></i></div>
<div class="row proto" data-proto="openvpn"><a href="/api/config/12/openvpn?sub=kanki-12-abcd1234&amp;node=local">x</a></div>
</section>
<section class="node" data-node="n3"><h3>FINLAND</h3>
<a class="btn" href="/api/config/12/amneziawg?sub=kanki-12-abcd1234&amp;node=n3@tunnel">Download config</a>
<a class="btn" href="https://evil.example/api/config/12/amneziawg?sub=kanki-12-abcd1234&amp;node=n9">x</a>
</section>
</main>
<script id="data" type="application/json">{"sub_base":"https://s9.example.com:2053/","app_msg":{"id":"1","text":" hello "},
"support":"https://t.me/kanki","max_conn":2,"online":1,"created_ts":1793958432,
"nodes":[{"id":"local","name":"GERMANY-GAMING","exit_cc":"de","exit_city":"Frankfurt","exit_lat":50.1,"exit_lon":8.7,"mtun":"mtun://K@1.2.3.4:5000?ip=10.79.0.2/16"},{"id":"n3","exit_cc":"FI","mtun":null}],
"xray":[{"name":"KANKI-XRAY Reality","link":"vless://id@de1.example.net:443?security=reality","exit_cc":"DE"},{"name":"vm","link":"vmess://abc"}]}</script>
</body></html>`

func TestParse(t *testing.T) {
	a, err := Parse(page, "https://p.example.com:2053")
	if err != nil {
		t.Fatal(err)
	}
	if a.Username != "ali" || a.Status != "Active" || a.LimitGB != 50 || a.UsedGB != 12.5 || a.Expires != 1797139297 {
		t.Fatalf("account: %+v", a)
	}
	if a.SubBase != "https://s9.example.com:2053" || a.Notice != "hello" {
		t.Fatalf("data json: %+v", a)
	}
	byProto := map[string]Server{}
	for _, s := range a.Servers {
		byProto[s.Proto+map[bool]string{true: "@t"}[s.Tunnel]] = s
	}
	// an old panel's microtun link (gone in 1.44) is left out
	// and an old panel's KANKI MIX row (retired with panel 3.85) too
	if len(a.Servers) != 5 {
		t.Fatalf("want wg, awg, hy2, awg tunnel, vless; got %+v", a.Servers)
	}
	if byProto["openvpn"].ID != "" {
		t.Fatal("OpenVPN must not be offered")
	}
	if h := byProto["hysteria2"]; h.URL != "https://p.example.com:2053/api/config/12/hysteria2?sub=kanki-12-abcd1234&node=local" {
		t.Fatalf("hy2: %+v", h)
	}
	if k, ok := byProto["kankimix"]; ok {
		t.Fatalf("KANKI MIX must not be offered: %+v", k)
	}
	if h := byProto["hysteria2"]; h.Lat != 50.1 {
		t.Fatalf("hy2 exit: %+v", h)
	}
	if _, ok := byProto["microtun"]; ok {
		t.Fatal("microtun is gone")
	}
	if v := byProto["vless"]; v.Link == "" || v.Country != "DE" || v.Name != "KANKI-XRAY Reality" {
		t.Fatalf("vless: %+v", v)
	}
	if a.Online != 1 || a.Created != 1793958432 {
		t.Fatalf("online %d created %d", a.Online, a.Created)
	}
	if a.Support != "https://t.me/kanki" || a.MaxConn != 2 {
		t.Fatalf("account: %+v", a)
	}
	wg, awg, tun := byProto["wireguard"], byProto["amneziawg"], byProto["amneziawg@t"]
	if wg.Proto != "wireguard" || wg.Name != "GERMANY-GAMING" || wg.Country != "DE" || wg.City != "Frankfurt" {
		t.Fatalf("wg: %+v", wg)
	}
	if wg.URL != "https://p.example.com:2053/api/config/12/wireguard?sub=kanki-12-abcd1234&node=local" {
		t.Fatalf("url: %s", wg.URL)
	}
	if awg.Proto != "amneziawg" || awg.ID != "local/amneziawg" {
		t.Fatalf("awg: %+v", awg)
	}
	if !tun.Tunnel || tun.Name != "FINLAND" || tun.Country != "FI" {
		t.Fatalf("tunnel: %+v", tun)
	}
	for _, s := range a.Servers {
		if strings.Contains(s.URL, "evil") {
			t.Fatal("a config link on another host was kept (it would carry the private key away)")
		}
	}
}

func TestParseRejectsOtherPages(t *testing.T) {
	if _, err := Parse("<html><body>404</body></html>", "https://x"); err == nil {
		t.Fatal("accepted")
	}
}

func TestNormalize(t *testing.T) {
	b, c, err := Normalize("  https://p.example.com:2053/sub/kanki-12-abcd1234  ")
	if err != nil || b != "https://p.example.com:2053" || c != "kanki-12-abcd1234" {
		t.Fatal(b, c, err)
	}
	// a bare code: only with a panel address in the build, else the full link is asked for
	restore := withHosts("")
	if _, _, err = Normalize("code: kanki-12-abcd1234"); err == nil {
		t.Fatal("a bare code without any known panel was accepted")
	}
	restore()
	defer withHosts("https://p1.example:2053")()
	b, c, err = Normalize("code: kanki-12-abcd1234")
	if err != nil || b != "https://p1.example:2053" || c != "kanki-12-abcd1234" {
		t.Fatal(b, c, err)
	}
	if _, _, err = Normalize("hello"); err == nil {
		t.Fatal("accepted junk")
	}
	// a user part is never taken as the host: the code goes to the host the user sees
	// a user part is never taken as a host: the code then goes to this build's own panel
	b, _, _ = Normalize("https://fi.example:2053@evil.example/sub/kanki-12-abcd1234")
	if b != "https://p1.example:2053" {
		t.Fatal("host with @:", b)
	}
}

func TestLoadAndConfig(t *testing.T) {
	var srv *httptest.Server
	srv = httptest.NewTLSServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch {
		case r.URL.Path == "/sub/kanki-12-abcd1234":
			fmt.Fprint(w, page)
		case strings.HasPrefix(r.URL.Path, "/api/config/12/"):
			fmt.Fprint(w, "[Interface]\n")
		default:
			http.NotFound(w, r)
		}
	}))
	defer srv.Close()
	c := NewClient()
	c.HTTP = srv.Client()
	a, err := c.Load(context.Background(), srv.URL, "kanki-12-abcd1234")
	if err != nil || len(a.Servers) != 5 {
		t.Fatal(a, err)
	}
	text, err := c.Config(context.Background(), a, a.Servers[0])
	if err != nil || text != "[Interface]\n" {
		t.Fatal(text, err)
	}
}

func TestSealedConfig(t *testing.T) {
	sealed, err := Seal([]byte("[Interface]\nPrivateKey = x\n"), "kanki-12-abcd1234", "dev-1", make([]byte, 12))
	if err != nil {
		t.Fatal(err)
	}
	srv := httptest.NewTLSServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Header.Get("X-Kanki-Device") == "" || r.Header.Get("X-Kanki-Seal") != "kseal1" {
			http.Error(w, "headers", 400)
			return
		}
		fmt.Fprint(w, sealed)
	}))
	defer srv.Close()
	c := NewClient()
	c.HTTP, c.DeviceID = srv.Client(), "dev-1"
	text, err := c.get(context.Background(), srv.URL+"/api/config/12/wireguard?sub=kanki-12-abcd1234&node=local")
	if err != nil || text != "[Interface]\nPrivateKey = x\n" {
		t.Fatal(text, err)
	}
	// another device (or a wrong code) cannot open it
	c.DeviceID = "dev-2"
	if _, err := c.get(context.Background(), srv.URL+"/api/config/12/wireguard?sub=kanki-12-abcd1234"); err == nil {
		t.Fatal("opened with the wrong device")
	}
}

// An expired certificate names its dates (Windows leaves them out), so a wrong
// computer clock is told apart from a certificate that really ended.
func TestCertDates(t *testing.T) {
	c := &x509.Certificate{NotBefore: time.Date(2026, 8, 1, 0, 0, 0, 0, time.UTC), NotAfter: time.Date(2026, 10, 30, 0, 0, 0, 0, time.UTC)}
	if m := certDates(c, time.Date(2026, 10, 31, 6, 0, 0, 0, time.UTC)); !strings.Contains(m, "ended 2026-10-30") {
		t.Fatal(m)
	}
	if m := certDates(c, time.Date(2025, 1, 1, 0, 0, 0, 0, time.UTC)); !strings.Contains(m, "clock") {
		t.Fatal(m)
	}
	err := fmt.Errorf("Get x: %w", x509.CertificateInvalidError{Cert: c, Reason: x509.Expired})
	if m := short(err); !strings.Contains(m, "2026-10-30") {
		t.Fatal(m)
	}
}

// The real subscription page of panel 3.32 (a German server with an Iran tunnel and the panel's own
// server, a user with every protocol): every config is read, the QR and link buttons are not
// configs of their own, and each config knows whether it goes through Iran.
func TestParseRealPanelPage(t *testing.T) {
	page, err := os.ReadFile("testdata/sub-panel-3.32.html")
	if err != nil {
		t.Fatal(err)
	}
	const base = "https://panel.example.com"
	a, err := Parse(string(page), base)
	if err != nil {
		t.Fatal(err)
	}
	got := map[string]Server{}
	for _, s := range a.Servers {
		if _, dup := got[s.ID]; dup {
			t.Fatalf("config %s twice", s.ID)
		}
		got[s.ID] = s
		if s.URL != "" && !strings.HasPrefix(s.URL, base+"/") {
			t.Fatalf("%s points away from the panel: %s", s.ID, s.URL)
		}
	}
	for _, id := range []string{
		"de/amneziawg", "de@tunnel/amneziawg", "de@tunnel/wireguard", "de/hysteria2", "de@tunnel/hysteria2",
	} {
		if _, ok := got[id]; !ok {
			t.Errorf("missing %s (have %v)", id, len(got))
		}
	}
	if got["de/amneziawg"].Tunnel || !got["de@tunnel/amneziawg"].Tunnel || !got["de@tunnel/wireguard"].Tunnel {
		t.Error("direct and tunnel copies mixed up")
	}
	if !strings.Contains(got["de/hysteria2"].URL, "/hysteria2?") {
		t.Error("Hysteria2 must use the link text, not the QR")
	}
	if _, ok := got["de/kankimix"]; ok {
		t.Error("KANKI MIX must not be offered")
	}
	if a.Status != "Active" || a.LimitGB != 10 || a.UsedGB != 2.5 || a.Expires != 1796550432 {
		t.Errorf("status %q limit %v used %v expires %v", a.Status, a.LimitGB, a.UsedGB, a.Expires)
	}
}

// A sub_base from a page that did not come from a Kanki host must never join the Kanki hosts
// (it would receive the next account's code); Reset forgets learned hosts (1.3.2 security review).
func TestSubBaseOnlyFromKankiHosts(t *testing.T) {
	defer withHosts("https://p1.example:2053,https://p2.example:2053")()
	c := NewClient()
	a := &Account{SubBase: "https://collector.example:8443"}
	c.learn(a, "https://other-panel.example")
	if a.SubBase != "" {
		t.Fatalf("sub_base from another panel kept: %q", a.SubBase)
	}
	for _, h := range c.kankiHosts() {
		if h == "https://collector.example:8443" {
			t.Fatal("foreign sub_base became a Kanki host")
		}
	}
	b := &Account{SubBase: "https://s9.example.com:2053"}
	c.learn(b, "https://p1.example:2053")
	if hs := c.kankiHosts(); len(hs) != 3 || hs[2] != "https://s9.example.com:2053" {
		t.Fatalf("sub_base from the Kanki panel not learned: %v", hs)
	}
	c.Reset()
	if hs := c.kankiHosts(); len(hs) != 2 {
		t.Fatalf("Reset kept learned hosts: %v", hs)
	}
}
