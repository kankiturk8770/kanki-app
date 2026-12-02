package sub

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"io"
	"net/http"
	"strings"
)

// The panel's app API (/api/app/*): the store (plans, price, TON order, toman through the bot) the same way the
// Android app calls it (AppApi.kt call). A request goes to ONE host at a time, never raced: an order or a toman
// handover made twice would be two purchases. A network error, or a host without this API (404, 405, 5xx from a
// relay, an answer that is not JSON) moves to the next host; any other answer, even 409 or 400, is the answer.

const maxAppBody = 256 << 10

// AppReply is one answer of the app API.
type AppReply struct {
	Status int
	JSON   map[string]any
}

// notHere: this host has no app API, or its relay did not pass the request on
var notHere = map[int]bool{404: true, 405: true, 421: true, 502: true, 503: true, 504: true,
	520: true, 521: true, 522: true, 523: true, 524: true, 525: true, 526: true}

// AppHosts are the hosts to try for the app API (AppApi.hosts): the signed-in account's own panel first (it already
// has the code), then the build's Kanki hosts. Signed out: only the build's hosts.
func (c *Client) AppHosts(base string) []string {
	if strings.HasPrefix(base, "https://") {
		return dedupe(append([]string{base}, c.kankiHosts()...))
	}
	return c.kankiHosts()
}

// AppCall sends method path with body (JSON, or nil) to the hosts one by one (see above).
func (c *Client) AppCall(ctx context.Context, hosts []string, method, path string, body any) (*AppReply, error) {
	if len(hosts) == 0 {
		return nil, errors.New("this build has no panel address")
	}
	if !strings.HasPrefix(path, "/api/app/") || strings.Contains(path, "..") {
		return nil, errors.New("not an app API path")
	}
	var raw []byte
	if body != nil {
		b, err := json.Marshal(body)
		if err != nil {
			return nil, err
		}
		raw = b
	}
	var last error
	var lastReply *AppReply
	for _, h := range hosts {
		r, err := c.appOnce(ctx, strings.TrimRight(h, "/")+path, method, raw)
		if err != nil {
			last = err
			if ctx.Err() != nil {
				break
			}
			continue
		}
		if r.JSON == nil || notHere[r.Status] {
			lastReply = r
			continue
		}
		return r, nil
	}
	if lastReply != nil {
		if lastReply.JSON == nil {
			lastReply.JSON = map[string]any{}
		}
		return lastReply, nil
	}
	if last == nil {
		last = errors.New("no panel host answered")
	}
	return nil, last
}

func (c *Client) appOnce(ctx context.Context, url, method string, raw []byte) (*AppReply, error) {
	var rd io.Reader
	if raw != nil {
		rd = bytes.NewReader(raw)
	}
	req, err := http.NewRequestWithContext(ctx, method, url, rd)
	if err != nil {
		return nil, err
	}
	req.Header.Set("User-Agent", "KankiVPN-Windows")
	req.Header.Set("Accept", "application/json")
	if raw != nil {
		req.Header.Set("Content-Type", "application/json")
	}
	hc := *c.HTTP
	hc.CheckRedirect = sameOrigin
	resp, err := hc.Do(req)
	if err != nil {
		return nil, err
	}
	defer resp.Body.Close()
	b, err := io.ReadAll(io.LimitReader(resp.Body, maxAppBody+1))
	if err != nil {
		return nil, err
	}
	if len(b) > maxAppBody {
		return nil, errors.New("the panel's answer is too large")
	}
	r := &AppReply{Status: resp.StatusCode}
	var m map[string]any
	if json.Unmarshal(b, &m) == nil {
		r.JSON = m
	}
	return r, nil
}
