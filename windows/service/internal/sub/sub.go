// Package sub reads the user's subscription page on the Kanki panel
// (/sub/<code>) the same way the Android app does (SubscriptionApi.kt), and
// downloads the config of one server.
package sub

import (
	"context"
	"crypto/x509"
	"encoding/json"
	"errors"
	"fmt"
	"html"
	"io"
	"net"
	"net/http"
	"net/netip"
	"regexp"
	"strconv"
	"strings"
	"sync"
	"time"
)

// PanelHosts are the Kanki panel's addresses (comma separated https:// origins). None is in the source: the
// release build sets it from the KANKI_PANEL_HOSTS secret with -ldflags "-X .../sub.PanelHosts=...". Each one
// serves the same page and config links (plus the panel's own sub_base, if the admin sets one). Empty = only the
// panel of the user's own link.
var PanelHosts = ""

// configured the valid origins of PanelHosts, in order (each cut to https://host[:port]: see Origin)
func configured() []string {
	return Hosts(PanelHosts)
}

// isConfigured: host is one of this build's panel addresses
func isConfigured(host string) bool {
	for _, h := range configured() {
		if h == host {
			return true
		}
	}
	return false
}

// Server is one config the Windows client can run.
type Server struct {
	ID      string  `json:"id"`    // stable key: node + protocol
	Node    string  `json:"node"`  // panel node id ("local", "n3", "n3@tunnel"...)
	Name    string  `json:"name"`  // heading on the page, like GERMANY-GAMING
	Proto   string  `json:"proto"` // wireguard | amneziawg
	Country string  `json:"cc,omitempty"`
	City    string  `json:"city,omitempty"`
	Tunnel  bool    `json:"tunnel"` // goes through a server inside Iran
	Lat     float64 `json:"lat,omitempty"`
	Lon     float64 `json:"lon,omitempty"`
	// URL (config download) or Link (vless:// comes inside the page):
	// both carry the user's key and are cleared before they go to the UI
	URL  string `json:"url,omitempty"`
	Link string `json:"link,omitempty"`
}

// Account is what the page says about the user.
type Account struct {
	Base     string  `json:"base"`
	Code     string  `json:"code,omitempty"`
	Username string  `json:"username"`
	Status   string  `json:"status"`
	Expires  int64   `json:"expires"` // unix seconds; 0 = never
	LimitGB  float64 `json:"limit_gb"`
	UsedGB   float64 `json:"used_gb"`
	Notice   string  `json:"notice,omitempty"`
	Support  string  `json:"support,omitempty"`
	MaxConn  int     `json:"max_conn,omitempty"`
	// connections in use now and when the account was made (the app's subscription page: «0 / 3» and the time ring)
	Online  int      `json:"online"`
	Created int64    `json:"created,omitempty"`
	Servers []Server `json:"servers"`
	SubBase string   `json:"sub_base,omitempty"`
	Fetched int64    `json:"fetched"`
}

// Normalize takes a full link or just the code and gives (panel address, code). A bare code or a hashed
// link needs the panel to name the full code: Client.Resolve does that.
func Normalize(input string) (string, string, error) {
	in, ok := ParseInput(input)
	if !ok {
		return "", "", errors.New("not a subscription link or code")
	}
	if in.Kind != KindCode {
		return "", "", errors.New("this link needs the panel to name its code")
	}
	if in.Origin != "" {
		return in.Origin, in.Value, nil
	}
	hs := configured()
	if len(hs) == 0 {
		return "", "", errors.New("enter the full subscription link (this build knows no panel address: KANKI_PANEL_HOSTS)")
	}
	return hs[0], in.Value, nil
}

// Client fetches pages; it races every Kanki host and remembers the winner.
type Client struct {
	HTTP *http.Client
	// DeviceID goes with every request (the panel can count and limit devices)
	DeviceID  string
	mu        sync.Mutex
	preferred string
	subBase   string
}

// Resolver sends DNS queries from this process itself (not through the
// system's DNS Client service), so they still work while the kill switch
// blocks everything else.
var Resolver = &net.Resolver{PreferGo: true}

func NewClient() *Client {
	tr := http.DefaultTransport.(*http.Transport).Clone()
	tr.DialContext = dial
	return &Client{HTTP: &http.Client{Timeout: 25 * time.Second, Transport: tr}}
}

// filtered is the address Iran's DNS gives for a blocked name (10.10.34.34-36
// and its IPv6 twin); dialing it only wastes time.
func filtered(a netip.Addr) bool {
	a = a.Unmap()
	if a.Is4() {
		return netip.MustParsePrefix("10.10.34.0/24").Contains(a)
	}
	return netip.MustParsePrefix("2001:4188:2:600::/64").Contains(a)
}

// lookup asks Windows' own DNS first (what the browser and the Android app
// use), then this process's resolver (works while the kill switch is on).
// IPv4 first: IPv6 is often broken on Iranian networks.
func lookup(ctx context.Context, host string) ([]netip.Addr, error) {
	var lastErr error
	for _, r := range []*net.Resolver{net.DefaultResolver, Resolver} {
		lctx, cancel := context.WithTimeout(ctx, 8*time.Second)
		as, err := r.LookupNetIP(lctx, "ip", host)
		cancel()
		if err != nil {
			lastErr = err
			continue
		}
		var v4, v6 []netip.Addr
		for _, a := range as {
			switch {
			case filtered(a):
			case a.Unmap().Is4():
				v4 = append(v4, a.Unmap())
			default:
				v6 = append(v6, a)
			}
		}
		if len(v4)+len(v6) > 0 {
			return append(v4, v6...), nil
		}
		lastErr = fmt.Errorf("%s is blocked (DNS gives the filter address)", host)
	}
	return nil, lastErr
}

// dial tries every address of the host in turn, like Android's HttpURLConnection.
func dial(ctx context.Context, network, addr string) (net.Conn, error) {
	host, port, err := net.SplitHostPort(addr)
	if err != nil {
		return nil, err
	}
	d := &net.Dialer{Timeout: 8 * time.Second}
	if _, err := netip.ParseAddr(host); err == nil {
		return d.DialContext(ctx, network, addr)
	}
	ips, err := lookup(ctx, host)
	if err != nil {
		return nil, err
	}
	var lastErr error
	for _, ip := range ips {
		c, err := d.DialContext(ctx, "tcp", net.JoinHostPort(ip.String(), port))
		if err == nil {
			return c, nil
		}
		lastErr = err
		if ctx.Err() != nil {
			break
		}
	}
	return nil, lastErr
}

func (c *Client) kankiHosts() []string {
	c.mu.Lock()
	defer c.mu.Unlock()
	hs := configured()
	if c.subBase != "" {
		hs = append(hs, c.subBase)
	}
	if c.preferred != "" {
		hs = append([]string{c.preferred}, hs...)
	}
	return dedupe(hs)
}

func dedupe(ss []string) []string {
	seen := map[string]bool{}
	var out []string
	for _, s := range ss {
		if !seen[s] {
			seen[s] = true
			out = append(out, s)
		}
	}
	return out
}

func (c *Client) isKanki(base string) bool {
	for _, h := range c.kankiHosts() {
		if h == base {
			return true
		}
	}
	return false
}

// alternates gives the same path on every Kanki host (only for Kanki hosts).
func (c *Client) alternates(base, path string) []string {
	if !c.isKanki(base) {
		return []string{base + path}
	}
	var out []string
	for _, h := range append([]string{base}, c.kankiHosts()...) {
		out = append(out, h+path)
	}
	return dedupe(out)
}

// HTTPError is a panel answer that is not 200.
type HTTPError struct{ Code int }

func (e *HTTPError) Error() string {
	switch {
	case e.Code == 401 || e.Code == 403 || e.Code == 404 || e.Code == 410:
		return fmt.Sprintf("HTTP %d: the panel does not know this subscription code", e.Code)
	case e.Code == 405 || e.Code >= 502 && e.Code <= 504:
		return fmt.Sprintf("HTTP %d: the subscription relay did not pass the request on", e.Code)
	}
	return fmt.Sprintf("HTTP %d", e.Code)
}

// fallback: the host does not know /sub/me or the header (an older panel or relay): the code goes in the path
func fallback(err error) bool {
	var he *HTTPError
	return errors.As(err, &he) && (he.Code == 400 || he.Code == 401 || he.Code == 403 || he.Code == 404 || he.Code == 405)
}

const maxRedirects = 3

// sameOrigin lets a redirect through only on the same scheme, host and port, and never from https to http
// (the code is in a header and must not reach another host).
func sameOrigin(req *http.Request, via []*http.Request) error {
	if len(via) > maxRedirects {
		return errors.New("too many redirects")
	}
	first := via[0].URL
	if req.URL.User != nil || !strings.EqualFold(req.URL.Scheme, first.Scheme) || !strings.EqualFold(req.URL.Hostname(), first.Hostname()) || portOf(req.URL.Scheme, req.URL.Port()) != portOf(first.Scheme, first.Port()) {
		return fmt.Errorf("redirect to another origin refused")
	}
	return nil
}

func portOf(scheme, port string) string {
	if port != "" {
		return port
	}
	if strings.EqualFold(scheme, "http") {
		return "80"
	}
	return "443"
}

func (c *Client) get(ctx context.Context, url string) (string, error) {
	return c.fetch(ctx, url, codeOf(url), "", true)
}

// fetch is one request: header = the code for X-Kanki-Sub ("" none), code = the code that opens a sealed answer,
// seal = ask for a sealed answer.
func (c *Client) fetch(ctx context.Context, url, code, header string, seal bool) (string, error) {
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, url, nil)
	if err != nil {
		return "", err
	}
	req.Header.Set("User-Agent", "KankiVPN-Windows")
	if c.DeviceID != "" {
		req.Header.Set("X-Kanki-Device", c.DeviceID)
	}
	if header != "" {
		req.Header.Set("X-Kanki-Sub", header)
	}
	// a panel that knows sealed configs answers with one (see seal.go)
	if seal {
		req.Header.Set("X-Kanki-Seal", sealVersion)
	}
	hc := *c.HTTP
	hc.CheckRedirect = sameOrigin
	resp, err := hc.Do(req)
	if err != nil {
		return "", err
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return "", &HTTPError{Code: resp.StatusCode}
	}
	b, err := io.ReadAll(io.LimitReader(resp.Body, 4<<20))
	if err != nil {
		return "", err
	}
	if isSealed(b) {
		if code == "" || code == "me" || code == "h" {
			return "", errors.New("sealed answer without a code to open it")
		}
		return open(b, code, c.DeviceID)
	}
	return string(b), nil
}

// page is the subscription page of one account on one host: /sub/me with the code in X-Kanki-Sub, then (only when
// the host refuses that) /sub/<code>.
func (c *Client) page(ctx context.Context, origin, code string) (string, error) {
	b, err := c.fetch(ctx, origin+"/sub/me", code, code, true)
	if err != nil && fallback(err) {
		b, err = c.fetch(ctx, origin+"/sub/"+code, code, "", true)
	}
	return b, err
}

// discover is the full code of a bare code or a hashed link, read from the account's own page (not sealed:
// the panel seals with the full code, which is not known yet).
func (c *Client) discover(ctx context.Context, origin string, in Input) (string, error) {
	var b string
	var err error
	switch in.Kind {
	case KindCode:
		return in.Value, nil
	case KindBare:
		b, err = c.fetch(ctx, origin+"/sub/me", "", in.Value, false)
		if err != nil && fallback(err) {
			return "", fmt.Errorf("this panel does not know a short code; enter the full kanki-… code: %w", err)
		}
	case KindHash:
		b, err = c.fetch(ctx, origin+"/sub/h/"+in.Value, "", "", false)
	}
	if err != nil {
		return "", err
	}
	if !looksLikePage(b) {
		return "", errors.New("the answer is not a subscription page")
	}
	end := ""
	if in.Kind == KindBare {
		end = in.Value
	}
	code := codeInPage(b, end)
	if code == "" {
		return "", errors.New("the page does not name the subscription code")
	}
	return code, nil
}

// Resolve reads any input shape and gives (panel address, full code), asking the panel when needed.
func (c *Client) Resolve(ctx context.Context, input string) (string, string, error) {
	in, ok := ParseInput(input)
	if !ok {
		return "", "", errors.New("not a subscription link or code")
	}
	base := in.Origin
	if base == "" {
		hs := configured()
		if len(hs) == 0 {
			return "", "", errors.New("enter the full subscription link (this build knows no panel address: KANKI_PANEL_HOSTS)")
		}
		base = hs[0]
	}
	if in.Kind == KindCode {
		return base, in.Value, nil
	}
	host, code, err := c.raceWith(ctx, c.hostsFor(base), func(ctx context.Context, h string) (string, error) { return c.discover(ctx, h, in) })
	if err != nil {
		return "", "", err
	}
	if in.Kind == KindHash {
		base = host
	}
	return base, code, nil
}

// hostsFor is every host to try for an account on base: all Kanki hosts when base is one, else base alone
func (c *Client) hostsFor(base string) []string {
	if !c.isKanki(base) {
		return []string{base}
	}
	return dedupe(append([]string{base}, c.kankiHosts()...))
}

// race asks all urls; the first good answer wins. The first url starts 300ms
// early so a healthy preferred host always stays the one in use.
func (c *Client) race(ctx context.Context, urls []string) (string, string, error) {
	return c.raceWith(ctx, urls, func(ctx context.Context, u string) (string, error) { return c.get(ctx, u) })
}

// raceWith runs fn on every item at once (the first 300ms early) and gives the first good answer.
func (c *Client) raceWith(ctx context.Context, items []string, fn func(context.Context, string) (string, error)) (string, string, error) {
	if len(items) == 0 {
		return "", "", errors.New("no panel address to try")
	}
	ctx, cancel := context.WithCancel(ctx)
	defer cancel()
	type res struct {
		item, body string
		err        error
	}
	ch := make(chan res, len(items))
	for i, u := range items {
		go func(i int, u string) {
			if i > 0 {
				select {
				case <-time.After(300 * time.Millisecond):
				case <-ctx.Done():
					ch <- res{u, "", ctx.Err()}
					return
				}
			}
			b, err := fn(ctx, u)
			ch <- res{u, b, err}
		}(i, u)
	}
	var errs []string
	for range items {
		r := <-ch
		if r.err == nil {
			for _, h := range c.kankiHosts() {
				if r.item == h || strings.HasPrefix(r.item, h+"/") {
					c.mu.Lock()
					c.preferred = h
					c.mu.Unlock()
				}
			}
			return r.item, r.body, nil
		}
		errs = append(errs, hostOf(r.item)+": "+short(r.err))
	}
	// every host's reason, not only the last one (that is all the user can send us)
	return "", "", errors.New(strings.Join(errs, " | "))
}

func hostOf(u string) string {
	if i := strings.Index(u, "://"); i >= 0 {
		u = u[i+3:]
	}
	if i := strings.IndexByte(u, '/'); i >= 0 {
		u = u[:i]
	}
	return u
}

// short drops the URL (with the user's code) that Go puts in front of the reason.
func short(err error) string {
	// Windows checks certificates itself and leaves the dates out: say them, so a
	// wrong computer clock is told apart from a certificate that really ended
	var ce x509.CertificateInvalidError
	if errors.As(err, &ce) && ce.Reason == x509.Expired && ce.Cert != nil {
		return certDates(ce.Cert, time.Now())
	}
	var ue interface{ Unwrap() error }
	if errors.As(err, &ue) && strings.HasPrefix(err.Error(), "Get ") {
		if in := ue.Unwrap(); in != nil {
			return in.Error()
		}
	}
	return err.Error()
}

// certDates is the reason of an expired / not yet valid certificate with its dates.
func certDates(c *x509.Certificate, now time.Time) string {
	const day = "2006-01-02 15:04 UTC"
	switch {
	case now.Before(c.NotBefore):
		return fmt.Sprintf("certificate not valid yet: it starts %s, this computer's clock says %s (set the date and time of Windows)", c.NotBefore.UTC().Format(day), now.UTC().Format(day))
	case now.After(c.NotAfter):
		return fmt.Sprintf("the server's certificate ended %s (now %s)", c.NotAfter.UTC().Format(day), now.UTC().Format(day))
	}
	return fmt.Sprintf("certificate %s – %s refused by Windows (now %s)", c.NotBefore.UTC().Format(day), c.NotAfter.UTC().Format(day), now.UTC().Format(day))
}

// Load fetches and reads the subscription page.
func (c *Client) Load(ctx context.Context, base, code string) (*Account, error) {
	host, body, err := c.raceWith(ctx, c.hostsFor(base), func(ctx context.Context, h string) (string, error) { return c.page(ctx, h, code) })
	if err != nil {
		return nil, err
	}
	a, err := Parse(body, host)
	if err != nil {
		return nil, err
	}
	a.Base, a.Code = base, code
	c.learn(a, host)
	return a, nil
}

// learn keeps a page's sub_base only when the page came from a Kanki host (1.3.2 security review):
// a page from any other panel could otherwise add a host that later receives a Kanki account's code.
func (c *Client) learn(a *Account, host string) {
	if a.SubBase == "" {
		return
	}
	c.mu.Lock()
	defer c.mu.Unlock()
	if isConfigured(host) || (c.subBase != "" && host == c.subBase) {
		c.subBase = a.SubBase
		return
	}
	a.SubBase = ""
}

// Reset forgets the hosts learned from an earlier account (a new subscription or a logout).
func (c *Client) Reset() {
	c.mu.Lock()
	c.subBase, c.preferred = "", ""
	c.mu.Unlock()
}

// Config downloads the config text of one server, trying every host.
func (c *Client) Config(ctx context.Context, a *Account, s Server) (string, error) {
	for _, h := range c.kankiHosts() {
		if strings.HasPrefix(s.URL, h+"/") {
			_, body, err := c.race(ctx, c.alternates(h, strings.TrimPrefix(s.URL, h)))
			return body, err
		}
	}
	return c.get(ctx, s.URL)
}

var (
	scriptRe  = regexp.MustCompile(`(?is)<script.*?</script>|<style.*?</style>`)
	dataRe    = regexp.MustCompile(`(?is)<script[^>]*id="data"[^>]*>(.*?)</script>`)
	tagRe     = regexp.MustCompile(`<[^>]+>`)
	h1Re      = regexp.MustCompile(`(?is)<h1[^>]*>(.*?)</h1>`)
	h3Re      = regexp.MustCompile(`(?is)<h3[^>]*>(.*?)</h3>`)
	linkRe    = regexp.MustCompile(`(?:https?://[^"'\s<>]+)?/api/config/(\d+)/([a-z0-9]+(?:/[a-z0-9]+)?)\?[^"'\s<>]+`)
	nodeRe    = regexp.MustCompile(`[?&]node=([^&]+)`)
	statusSet = map[string]bool{"Active": true, "Expired": true, "Disabled": true, "Limited": true, "Frozen": true, "Inactive": true, "Suspended": true}
)

// suffix of the node id of a config that goes through the server's tunnel
const tunnelSuffix = "@tunnel"

func strip(s string) string {
	return strings.TrimSpace(html.UnescapeString(tagRe.ReplaceAllString(s, "")))
}

func attr(page, name string) string {
	m := regexp.MustCompile(name + `="([^"]*)"`).FindStringSubmatch(page)
	if m == nil {
		return ""
	}
	return strings.TrimSpace(m[1])
}

type pageData struct {
	SubBase string `json:"sub_base"`
	AppMsg  *struct {
		Text string `json:"text"`
	} `json:"app_msg"`
	Support string `json:"support"`
	MaxConn int    `json:"max_conn"`
	// the account numbers (the page no longer has data-traffic-* attributes)
	LimitGB *float64 `json:"limit_gb"`
	UsedGB  *float64 `json:"used_gb"`
	Expires *int64   `json:"expires_ts"`
	Created *int64   `json:"created_ts"`
	Online  *int     `json:"online"`
	Nodes   []struct {
		ID      string   `json:"id"`
		Name    string   `json:"name"`
		ExitCC  string   `json:"exit_cc"`
		ExitCty string   `json:"exit_city"`
		Lat     *float64 `json:"exit_lat"`
		Lon     *float64 `json:"exit_lon"`
		// where each main config goes: "tunnel" (an Iran address) or "direct" (panel 3.9.5+)
		Via    map[string]string `json:"via_proto"`
		AwgVia string            `json:"awg_via"`
	} `json:"nodes"`
	Xray []struct {
		Name    string   `json:"name"`
		Link    string   `json:"link"`
		ExitCC  string   `json:"exit_cc"`
		ExitCty string   `json:"exit_city"`
		Lat     *float64 `json:"exit_lat"`
		Lon     *float64 `json:"exit_lon"`
	} `json:"xray"`
}

type exit struct {
	cc, city string
	lat, lon float64
}

func exitOf(cc, city string, lat, lon *float64) (exit, bool) {
	cc = strings.ToUpper(strings.TrimSpace(cc))
	if len(cc) != 2 {
		return exit{}, false
	}
	e := exit{cc: cc, city: city}
	if lat != nil && lon != nil {
		e.lat, e.lon = *lat, *lon
	}
	return e, true
}

// Parse reads a subscription page. base is the host it came from: config
// links carry private keys, so only links on that host are kept.
func Parse(page, base string) (*Account, error) {
	clean := scriptRe.ReplaceAllString(page, "")
	a := &Account{Fetched: time.Now().Unix()}
	if m := h1Re.FindStringSubmatch(clean); m != nil {
		a.Username = strip(m[1])
	}
	a.Status = attr(page, "data-status")
	if !statusSet[a.Status] {
		a.Status = ""
		for _, line := range strings.Split(html.UnescapeString(tagRe.ReplaceAllString(clean, "\n")), "\n") {
			if l := strings.TrimSpace(line); statusSet[l] {
				a.Status = l
				break
			}
		}
	}
	if t, err := time.Parse(time.RFC3339, attr(page, "data-expires")); err == nil && t.Year() >= 2000 {
		a.Expires = t.Unix()
	}
	a.LimitGB, _ = strconv.ParseFloat(attr(page, "data-traffic-limit"), 64)
	a.UsedGB, _ = strconv.ParseFloat(attr(page, "data-traffic-used"), 64)

	var data pageData
	if m := dataRe.FindStringSubmatch(page); m != nil {
		_ = json.Unmarshal([]byte(m[1]), &data)
	}
	if b := strings.TrimRight(strings.TrimSpace(data.SubBase), "/"); strings.HasPrefix(b, "https://") && len(b) < 120 && !strings.Contains(b, " ") {
		a.SubBase = b
	}
	if data.AppMsg != nil {
		a.Notice = strings.TrimSpace(data.AppMsg.Text)
	}
	a.Support, a.MaxConn = strings.TrimSpace(data.Support), data.MaxConn
	// panel 3.x puts the numbers in the page data; the old data-traffic-* attributes win when they are there
	if attr(page, "data-traffic-limit") == "" && data.LimitGB != nil {
		a.LimitGB = *data.LimitGB
	}
	if attr(page, "data-traffic-used") == "" && data.UsedGB != nil {
		a.UsedGB = *data.UsedGB
	}
	if a.Expires == 0 && data.Expires != nil && *data.Expires > 0 {
		a.Expires = *data.Expires
	}
	if data.Created != nil && *data.Created > 946684800 {
		a.Created = *data.Created
	}
	if data.Online != nil && *data.Online >= 0 && *data.Online < 100000 {
		a.Online = *data.Online
	}
	exits := map[string]exit{}
	via := map[string]map[string]string{}
	for _, n := range data.Nodes {
		via[n.ID] = n.Via
		if e, ok := exitOf(n.ExitCC, n.ExitCty, n.Lat, n.Lon); ok {
			exits[n.ID] = e
		}
	}

	type heading struct {
		at   int
		name string
	}
	var heads []heading
	for _, m := range h3Re.FindAllStringSubmatchIndex(clean, -1) {
		name := strip(clean[m[2]:m[3]])
		switch strings.ToLower(name) {
		case "openvpn", "wireguard", "amneziawg", "hysteria2":
			continue
		}
		heads = append(heads, heading{m[0], name})
	}
	seen := map[string]bool{}
	for _, m := range linkRe.FindAllStringSubmatchIndex(clean, -1) {
		proto, extra, _ := strings.Cut(clean[m[4]:m[5]], "/")
		raw := html.UnescapeString(clean[m[0]:m[1]])
		switch proto {
		case "wireguard", "amneziawg":
			if extra != "" {
				continue // the QR and URI buttons of the same config
			}
		case "kankimix", "hysteria2":
			// the page only has their QR button; the same address without /qr gives the link text
			raw = strings.Replace(raw, "/"+proto+"/"+extra+"?", "/"+proto+"?", 1)
		default:
			continue // OpenVPN is not part of the Windows client
		}
		url := raw
		if !strings.HasPrefix(raw, "http") {
			url = base + raw
		}
		if !strings.HasPrefix(url, base+"/") || seen[url] {
			continue
		}
		seen[url] = true
		node := "local"
		if nm := nodeRe.FindStringSubmatch(raw); nm != nil {
			node = nm[1]
		}
		name := node
		for _, h := range heads {
			if h.at < m[0] {
				name = h.name
			}
		}
		s := Server{
			ID: node + "/" + proto, Node: node, Name: name, Proto: proto, URL: url,
			// the second copy of a server (@tunnel) goes through Iran, and so does a main config the panel says goes there
			Tunnel: strings.HasSuffix(node, tunnelSuffix) || via[node][proto] == "tunnel",
		}
		s.setExit(exits[strings.TrimSuffix(node, tunnelSuffix)])
		a.Servers = append(a.Servers, s)
	}
	// Xray: only VLESS runs on Windows
	for i, x := range data.Xray {
		l := strings.TrimSpace(x.Link)
		if !strings.HasPrefix(strings.ToLower(l), "vless://") {
			continue
		}
		s := Server{ID: fmt.Sprintf("xray/%d/%s", i, x.Name), Node: "xray", Name: x.Name, Proto: "vless", Link: l}
		e, _ := exitOf(x.ExitCC, x.ExitCty, x.Lat, x.Lon)
		s.setExit(e)
		a.Servers = append(a.Servers, s)
	}
	if a.Username == "" && len(a.Servers) == 0 {
		return nil, errors.New("this is not a Kanki subscription page")
	}
	return a, nil
}

func (s *Server) setExit(e exit) {
	if e.cc != "" {
		s.Country, s.City, s.Lat, s.Lon = e.cc, e.city, e.lat, e.lon
	}
}

// codeOf finds the subscription code in a panel address (/sub/CODE or ?sub=CODE).
func codeOf(u string) string {
	if i := strings.Index(u, "/sub/"); i >= 0 {
		return strings.SplitN(u[i+5:], "?", 2)[0]
	}
	if m := regexp.MustCompile(`[?&]sub=([^&]+)`).FindStringSubmatch(u); m != nil {
		return m[1]
	}
	return ""
}
