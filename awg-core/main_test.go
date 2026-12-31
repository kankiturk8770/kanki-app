package main

import (
	"io"
	"net"
	"os"
	"path/filepath"
	"strings"
	"syscall"
	"testing"
	"time"

	"github.com/amnezia-vpn/amneziawg-go/v3/tun"
)

// one packet per read and write over a SEQPACKET pair, like the app's gate
func TestPacketEnds(t *testing.T) {
	fds, err := syscall.Socketpair(syscall.AF_UNIX, syscall.SOCK_SEQPACKET, 0)
	if err != nil {
		t.Fatal(err)
	}
	a := os.NewFile(uintptr(fds[0]), "a")
	d := newPktDev(os.NewFile(uintptr(fds[1]), "b"), 1320)
	defer d.Close()
	defer a.Close()
	if _, err := a.Write([]byte("one")); err != nil {
		t.Fatal(err)
	}
	if _, err := a.Write([]byte("second")); err != nil {
		t.Fatal(err)
	}
	buf := [][]byte{make([]byte, 64)}
	sz := []int{0}
	for _, want := range []string{"one", "second"} {
		if n, err := d.Read(buf, sz, 16); err != nil || n != 1 || string(buf[0][16:16+sz[0]]) != want {
			t.Fatalf("read %q: n=%d err=%v got %q", want, n, err, buf[0][16:16+sz[0]])
		}
	}
	p := make([]byte, 16+4)
	copy(p[16:], "back")
	if n, err := d.Write([][]byte{p}, 16); err != nil || n != 1 {
		t.Fatal(n, err)
	}
	b := make([]byte, 64)
	if n, _ := a.Read(b); string(b[:n]) != "back" {
		t.Fatalf("got %q", b[:n])
	}
	if mtu, _ := d.MTU(); mtu != 1320 {
		t.Fatal(mtu)
	}
}

func TestFlags(t *testing.T) {
	f := flags([]string{"--sock", "y", "--mtu", "1300"})
	if f["sock"] != "y" || f["mtu"] != "1300" {
		t.Fatal(f)
	}
}

// the settings come whole from stdin; none, or an endless stream, is refused
func TestReadSettings(t *testing.T) {
	want := "private_key=ab\nlisten_port=0\n"
	if got, err := readSettings(strings.NewReader(want)); err != nil || got != want {
		t.Fatal(got, err)
	}
	for name, in := range map[string]string{"empty": "", "too long": strings.Repeat("a", maxSettings+1)} {
		if _, err := readSettings(strings.NewReader(in)); err == nil {
			t.Fatal(name + " settings accepted")
		}
	}
}

// an app that froze before it wrote its settings never leaves a core waiting for ever
func TestSettingsHaveADeadline(t *testing.T) {
	r, w := io.Pipe()
	defer w.Close()
	start := time.Now()
	if text, err := settingsWithin(r, 50*time.Millisecond); err == nil {
		t.Fatal("settings from nowhere: " + text)
	}
	if d := time.Since(start); d > 2*time.Second {
		t.Fatalf("waited %v", d)
	}
	want := "private_key=ab\n"
	if got, err := settingsWithin(strings.NewReader(want), 5*time.Second); err != nil || got != want {
		t.Fatal(got, err)
	}
}

// a core killed with SIGKILL leaves its socket file behind: the next one still opens the same path
func TestTakeOnePastAStaleSocket(t *testing.T) {
	path := filepath.Join(t.TempDir(), "awg.sock")
	dead, err := net.ListenUnix("unix", &net.UnixAddr{Name: path, Net: "unix"})
	if err != nil {
		t.Fatal(err)
	}
	dead.SetUnlinkOnClose(false)
	dead.Close()
	if _, err := os.Stat(path); err != nil {
		t.Fatal("no stale file to test with: ", err)
	}
	errc := make(chan error, 1)
	go func() {
		f, err := takeOne(path)
		if f != nil {
			f.Close()
		}
		errc <- err
	}()
	for i := 0; i < 200; i++ {
		if c, err := net.Dial("unix", path); err == nil {
			c.Close()
			break
		}
		time.Sleep(10 * time.Millisecond)
	}
	handOver(t, path).Close()
	if err := <-errc; err != nil {
		t.Fatal(err)
	}
}

// the app closing its end must end the device's event stream, or dev.Wait() never returns
func TestEOFClosesEvents(t *testing.T) {
	fds, err := syscall.Socketpair(syscall.AF_UNIX, syscall.SOCK_SEQPACKET, 0)
	if err != nil {
		t.Fatal(err)
	}
	a := os.NewFile(uintptr(fds[0]), "a")
	d := newPktDev(os.NewFile(uintptr(fds[1]), "b"), 1320)
	defer d.Close()
	if ev := <-d.Events(); ev != tun.EventUp {
		t.Fatal(ev)
	}
	if err := a.Close(); err != nil {
		t.Fatal(err)
	}
	if _, err := d.Read([][]byte{make([]byte, 64)}, []int{0}, 0); err == nil {
		t.Fatal("read after the peer closed must fail")
	}
	select {
	case _, ok := <-d.Events():
		if ok {
			t.Fatal("events still open")
		}
	case <-time.After(time.Second):
		t.Fatal("events not closed")
	}
}

func handOver(t *testing.T, path string) *os.File {
	t.Helper()
	c, err := net.DialUnix("unix", nil, &net.UnixAddr{Name: path, Net: "unix"})
	if err != nil {
		t.Fatal(err)
	}
	defer c.Close()
	r, w, err := os.Pipe()
	if err != nil {
		t.Fatal(err)
	}
	defer w.Close()
	if _, _, err := c.WriteMsgUnix([]byte{1}, syscall.UnixRights(int(r.Fd())), nil); err != nil {
		t.Fatal(err)
	}
	return r
}

// the socket is 0600 from birth and the same uid can hand the packet end over
func TestTakeOneSameUID(t *testing.T) {
	path := filepath.Join(t.TempDir(), "awg.sock")
	got := make(chan *os.File, 1)
	errc := make(chan error, 1)
	go func() {
		f, err := takeOne(path)
		errc <- err
		got <- f
	}()
	for i := 0; i < 100; i++ {
		if _, err := os.Stat(path); err == nil {
			break
		}
		time.Sleep(10 * time.Millisecond)
	}
	st, err := os.Stat(path)
	if err != nil {
		t.Fatal(err)
	}
	if st.Mode().Perm()&0o077 != 0 {
		t.Fatalf("socket mode %v", st.Mode().Perm())
	}
	r := handOver(t, path)
	defer r.Close()
	if err := <-errc; err != nil {
		t.Fatal(err)
	}
	f := <-got
	if f == nil {
		t.Fatal("no file")
	}
	f.Close()
}

// a peer whose uid is not the expected one is refused before any descriptor is read
func TestRecvFDRejectsForeignUID(t *testing.T) {
	fds, err := syscall.Socketpair(syscall.AF_UNIX, syscall.SOCK_STREAM, 0)
	if err != nil {
		t.Fatal(err)
	}
	fa, fb := os.NewFile(uintptr(fds[0]), "a"), os.NewFile(uintptr(fds[1]), "b")
	defer fa.Close()
	defer fb.Close()
	cb, err := net.FileConn(fb)
	if err != nil {
		t.Fatal(err)
	}
	defer cb.Close()
	uc := cb.(*net.UnixConn)
	if uid, err := peerUID(uc); err != nil || uid != uint32(os.Getuid()) {
		t.Fatalf("peer uid %d err %v", uid, err)
	}
	if f, err := recvFD(uc, uint32(os.Getuid())+1); err == nil || f != nil {
		t.Fatal("foreign uid accepted")
	}
	// a message with no descriptor is refused too
	if _, err := fa.Write([]byte{1}); err != nil {
		t.Fatal(err)
	}
	if f, err := recvFD(uc, uint32(os.Getuid())); err == nil || f != nil {
		t.Fatal("message without a descriptor accepted")
	}
}

func TestHandshakeAge(t *testing.T) {
	cases := []struct{ now, sec, want int64 }{
		{100, 0, -1},
		{100, 90, 10},
		{100, 130, 0}, // clock stepped back
		{100, 100, 0},
	}
	for _, c := range cases {
		if got := handshakeAge(c.now, c.sec); got != c.want {
			t.Fatalf("handshakeAge(%d,%d)=%d want %d", c.now, c.sec, got, c.want)
		}
	}
}

// the core must end on SIGTERM: closing the packet end wakes a read that is waiting for a packet, also when the app
// handed over a blocking descriptor (the gate's socket)
func TestCloseWakesRead(t *testing.T) {
	conns, err := syscall.Socketpair(syscall.AF_UNIX, syscall.SOCK_STREAM, 0)
	if err != nil {
		t.Fatal(err)
	}
	fa, fb := os.NewFile(uintptr(conns[0]), "a"), os.NewFile(uintptr(conns[1]), "b")
	defer fa.Close()
	defer fb.Close()
	ca, err := net.FileConn(fa)
	if err != nil {
		t.Fatal(err)
	}
	defer ca.Close()
	cb, err := net.FileConn(fb)
	if err != nil {
		t.Fatal(err)
	}
	defer cb.Close()
	card, err := syscall.Socketpair(syscall.AF_UNIX, syscall.SOCK_SEQPACKET, 0)
	if err != nil {
		t.Fatal(err)
	}
	defer syscall.Close(card[0])
	defer syscall.Close(card[1])
	if _, _, err := ca.(*net.UnixConn).WriteMsgUnix([]byte{1}, syscall.UnixRights(card[1]), nil); err != nil {
		t.Fatal(err)
	}
	f, err := recvFD(cb.(*net.UnixConn), uint32(os.Getuid()))
	if err != nil {
		t.Fatal(err)
	}
	d := newPktDev(f, 1280)
	done := make(chan error, 1)
	go func() {
		_, err := d.Read([][]byte{make([]byte, 1500)}, make([]int, 1), 0)
		done <- err
	}()
	// a packet that arrives proves that the reader runs; it then waits for the next one
	if _, err := syscall.Write(card[0], []byte("one")); err != nil {
		t.Fatal(err)
	}
	if err := <-done; err != nil {
		t.Fatal(err)
	}
	go func() {
		_, err := d.Read([][]byte{make([]byte, 1500)}, make([]int, 1), 0)
		done <- err
	}()
	time.Sleep(50 * time.Millisecond)
	if err := d.Close(); err != nil {
		t.Fatal(err)
	}
	select {
	case err := <-done:
		if err == nil {
			t.Fatal("a closed device returned a packet")
		}
	case <-time.After(2 * time.Second):
		t.Fatal("the read still waits after Close")
	}
}

// an idle tunnel says nothing: each line of the core wakes the app
func TestReportsOnlyWhatMoved(t *testing.T) {
	var m meter
	for i, c := range []struct {
		rx, tx, hs int64
		want       string
	}{
		{0, 0, -1, `STAT {"hs":-1,"rx":0,"tx":0}`},
		{0, 0, -1, ""},
		{0, 148, -1, `STAT {"hs":-1,"rx":0,"tx":148}`},
		{92, 148, 0, `STAT {"hs":0,"rx":92,"tx":148}`},
		{92, 148, 1, ""},
		{92, 148, 60, ""},
		{124, 180, 61, `STAT {"hs":61,"rx":124,"tx":180}`},
	} {
		if got, err := m.report(c.rx, c.tx, c.hs); err != nil || got != c.want {
			t.Errorf("report %d: %q, not %q (%v)", i, got, c.want, err)
		}
	}
}
