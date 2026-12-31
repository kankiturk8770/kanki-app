package main

import (
	"context"
	"net"
	"os"
	"path/filepath"
	"runtime"
	"slices"
	"syscall"
	"testing"
	"time"

	"github.com/xtls/xray-core/app/dns/localdns"
	dns "github.com/xtls/xray-core/app/dns/types"
	xnet "github.com/xtls/xray-core/common/net"
	"github.com/xtls/xray-core/transport/internet"
)

// A phone's list can hold anything: an address with the interface it belongs to, an empty entry, no address at all. The rest still counts.
func TestAnOddEntryNeverCostsTheOthers(t *testing.T) {
	for list, want := range map[string][]string{
		"": nil, ",,": nil, "0.0.0.0,::": nil, "192.0.2.1%rmnet0": nil, "fe80::1%": nil, "dns.example": nil,
		"192.0.2.1":             {"192.0.2.1:53"},
		"192.0.2.1,2001:db8::1": {"192.0.2.1:53", "[2001:db8::1]:53"},
		"192.0.2.9%wlan0,, 192.0.2.8,x,::,2001:db8:0:0:0:0:0:1,192.0.2.1": {"[2001:db8::1]:53", "192.0.2.1:53"},
	} {
		if got := dnsServers(list); !slices.Equal(got, want) {
			t.Errorf("%q: %q, not %q", list, got, want)
		}
	}
}

// asked is what the app saw of one socket when it was asked to take it out of the VPN.
type asked struct {
	inode     uint64
	kind      int
	connected bool
}

// app is the other end of the protect socket, as ProtectSocket.kt answers it: one question after the other.
type app struct {
	path  string
	l     *net.UnixListener
	seen  chan asked
	quiet chan struct{}
}

// openApp has the socket, but nobody reads it yet: backlog questions fit.
func openApp(t *testing.T, backlog int) *app {
	t.Helper()
	// t.TempDir would be named after the test, and a unix socket's path has room for about a hundred letters
	dir, err := os.MkdirTemp("", "kanki")
	if err != nil {
		t.Fatal(err)
	}
	a := &app{path: filepath.Join(dir, "protect.sock"), seen: make(chan asked, 256), quiet: make(chan struct{})}
	if a.l, err = net.ListenUnix("unix", &net.UnixAddr{Name: a.path, Net: "unix"}); err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { close(a.quiet); a.l.Close(); os.RemoveAll(dir) })
	raw, err := a.l.SyscallConn()
	if err != nil {
		t.Fatal(err)
	}
	if cerr := raw.Control(func(fd uintptr) { err = syscall.Listen(int(fd), backlog) }); cerr != nil || err != nil {
		t.Fatal(cerr, err)
	}
	return a
}

// serve gives every question the same answer; nil: it is read, and never answered.
func (a *app) serve(t *testing.T, answer []byte) {
	for {
		c, err := a.l.AcceptUnix()
		if err != nil {
			return
		}
		s, err := look(c)
		if err != nil {
			t.Error(err)
			return
		}
		a.seen <- s
		if answer == nil {
			<-a.quiet
		} else if _, err := c.Write(answer); err != nil {
			t.Error(err)
		}
		c.Close()
	}
}

func newApp(t *testing.T, answer []byte) *app {
	t.Helper()
	a := openApp(t, 50)
	go a.serve(t, answer)
	return a
}

// look takes the one descriptor of a question, and closes it again.
func look(c *net.UnixConn) (asked, error) {
	b, oob := make([]byte, 16), make([]byte, syscall.CmsgSpace(4*4))
	_, n, _, _, err := c.ReadMsgUnix(b, oob)
	if err != nil {
		return asked{}, err
	}
	msgs, err := syscall.ParseSocketControlMessage(oob[:n])
	if err != nil {
		return asked{}, err
	}
	fds, err := syscall.ParseUnixRights(&msgs[0])
	if err != nil {
		return asked{}, err
	}
	defer syscall.Close(fds[0])
	var st syscall.Stat_t
	if err := syscall.Fstat(fds[0], &st); err != nil {
		return asked{}, err
	}
	kind, err := syscall.GetsockoptInt(fds[0], syscall.SOL_SOCKET, syscall.SO_TYPE)
	if err != nil {
		return asked{}, err
	}
	_, err = syscall.Getpeername(fds[0])
	return asked{st.Ino, kind, err == nil}, nil
}

func inode(t *testing.T, c any) uint64 {
	t.Helper()
	raw, err := c.(syscall.Conn).SyscallConn()
	if err != nil {
		t.Fatal(err)
	}
	var st syscall.Stat_t
	if cerr := raw.Control(func(fd uintptr) { err = syscall.Fstat(int(fd), &st) }); cerr != nil || err != nil {
		t.Fatal(cerr, err)
	}
	return st.Ino
}

// network gives the core the network settings of one run, and takes them back after the test.
func network(t *testing.T, dns, protect string) {
	t.Helper()
	controllers, preferGo, dial := internet.Controllers, net.DefaultResolver.PreferGo, net.DefaultResolver.Dial
	t.Cleanup(func() {
		internet.Controllers = controllers
		net.DefaultResolver.PreferGo, net.DefaultResolver.Dial = preferGo, dial
	})
	if err := useNetwork(dns, protect); err != nil {
		t.Fatal(err)
	}
}

func server(t *testing.T) (*net.TCPListener, xnet.Destination) {
	t.Helper()
	l, err := net.ListenTCP("tcp", &net.TCPAddr{IP: net.IPv4(127, 0, 0, 1)})
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { l.Close() })
	return l, xnet.DestinationFromAddr(l.Addr())
}

func within(t *testing.T, wait time.Duration) context.Context {
	t.Helper()
	ctx, cancel := context.WithTimeout(context.Background(), wait)
	t.Cleanup(cancel)
	return ctx
}

// Every way this core opens a socket passes the app first, before the socket goes anywhere: to a server over TCP and UDP, and to a DNS server
// both by Go's resolver and by Xray's.
func TestEverySocketPassesTheAppBeforeItConnects(t *testing.T) {
	a := newApp(t, []byte{protected})
	network(t, "127.0.0.1", a.path)
	_, to := server(t)
	ctx := within(t, 10*time.Second)
	next := func(what string, kind int) asked {
		t.Helper()
		select {
		case s := <-a.seen:
			if s.connected || s.kind != kind {
				t.Errorf("%s: %+v", what, s)
			}
			return s
		case <-ctx.Done():
			t.Fatalf("%s: the app was not asked", what)
			panic("unreachable")
		}
	}

	tcp, err := internet.DialSystem(ctx, to, nil)
	if err != nil {
		t.Fatal(err)
	}
	defer tcp.Close()
	if s := next("tcp", syscall.SOCK_STREAM); s.inode != inode(t, tcp) {
		t.Error("tcp: the app was asked about another socket")
	}

	udp, err := internet.DialSystem(ctx, xnet.UDPDestination(xnet.LocalHostIP, 9), nil)
	if err != nil {
		t.Fatal(err)
	}
	defer udp.Close()
	if s := next("udp", syscall.SOCK_DGRAM); s.inode != inode(t, udp.(*xnet.PacketConnWrapper).PacketConn) {
		t.Error("udp: the app was asked about another socket")
	}

	ask, err := net.DefaultResolver.Dial(ctx, "udp", "192.0.2.53:53")
	if err != nil {
		t.Fatal(err)
	}
	defer ask.Close()
	if s := next("dns", syscall.SOCK_DGRAM); s.inode != inode(t, ask) || ask.RemoteAddr().String() != "127.0.0.1:53" {
		t.Error("dns: not a protected socket to the phone's server: ", ask.RemoteAddr())
	}

	// a name nobody answers for: only whom Xray asks counts here, and how
	phone, dial := false, net.DefaultResolver.Dial
	net.DefaultResolver.Dial = func(ctx context.Context, network, address string) (net.Conn, error) {
		phone = true
		return dial(ctx, network, address)
	}
	if _, _, err := localdns.New().LookupIP(within(t, 200*time.Millisecond), "x.example", dns.IPOption{IPv4Enable: true}); err == nil {
		t.Error("nobody serves DNS here")
	}
	next("xray's dns", syscall.SOCK_DGRAM)
	if !phone {
		t.Error("xray's dns: not the phone's servers")
	}
}

// A socket that Android did not take out of the VPN, or that nobody answers for, never connects.
func TestAnUnprotectedSocketNeverConnects(t *testing.T) {
	l, to := server(t)
	for name, path := range map[string]string{
		"refused": newApp(t, []byte{0}).path, "closed": newApp(t, []byte{}).path, "gone": filepath.Join(t.TempDir(), "nobody"),
	} {
		network(t, "", path)
		if c, err := internet.DialSystem(within(t, 10*time.Second), to, nil); err == nil {
			c.Close()
			t.Errorf("%s: connected", name)
		}
		internet.Controllers = nil
	}
	if err := l.SetDeadline(time.Now().Add(50 * time.Millisecond)); err != nil {
		t.Fatal(err)
	}
	if c, err := l.Accept(); err == nil {
		c.Close()
		t.Error("the server saw a connection")
	}
}

// An app that hangs holds a dial for the limit and no longer, however many dials wait with it.
func TestASilentAppIsNotWaitedForForever(t *testing.T) {
	p := newProtector(newApp(t, nil).path)
	p.wait = 300 * time.Millisecond
	const dials = 3 * protectSlots
	ended := make(chan error, dials)
	start := time.Now()
	for range dials {
		go func() {
			d := net.Dialer{Control: p.control}
			c, err := d.Dial("udp", "127.0.0.1:9")
			if err == nil {
				c.Close()
			}
			ended <- err
		}()
	}
	for range dials {
		if err := <-ended; err == nil {
			t.Error("connected without an answer")
		}
	}
	if took := time.Since(start); took > 2*time.Second {
		t.Error("waited ", took)
	}
}

// A page that opens two hundred connections while the app is busy: its socket holds few questions, and none is turned away.
func TestABurstOfConnections(t *testing.T) {
	a := openApp(t, protectSlots)
	p := newProtector(a.path)
	const dials = 200
	ended := make(chan error, dials)
	for range dials {
		go func() {
			d := net.Dialer{Control: p.control}
			c, err := d.Dial("udp", "127.0.0.1:9")
			if err == nil {
				c.Close()
			}
			ended <- err
		}()
	}
	for end := time.Now().Add(protectWait / 2); len(p.slots) < protectSlots && time.Now().Before(end); {
		runtime.Gosched()
	}
	go a.serve(t, []byte{protected})
	for range dials {
		if err := <-ended; err != nil {
			t.Fatal(err)
		}
	}
}

// Without the app's socket (the pings before a connection, the tests) nothing is asked.
func TestWithoutTheAppsSocketNothingIsAsked(t *testing.T) {
	network(t, "192.0.2.1", "")
	if len(internet.Controllers) != 0 {
		t.Error("a control is registered")
	}
	_, to := server(t)
	c, err := internet.DialSystem(within(t, 10*time.Second), to, nil)
	if err != nil {
		t.Fatal(err)
	}
	c.Close()
}
