// libawg.so: WireGuard / AmneziaWG of the Kanki app, a program of its own like libxray.so (its Go runtime never shares
// the app's process). It takes whatever packet end the app hands it: the VPN card, or in gaming mode the socket of the
// gate in front of the card (AppGate), so that only the chosen games get through.
//
//	libawg.so client --sock PATH --mtu N
//	    reads the device settings (amneziawg UAPI, made by the app from the config) from stdin until its end: the
//	    private key is never on disk. Then waits for the packet end on the unix socket PATH (SCM_RIGHTS), brings the
//	    device up and prints "READY". Then "STAT {"rx":…,"tx":…,"hs":…}" (hs: seconds since the last handshake, -1 = none yet), at
//	    most once a second and only when something was received or sent since the last one: an idle tunnel never wakes the app.
package main

import (
	"bufio"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"os"
	"os/signal"
	"strconv"
	"strings"
	"sync"
	"syscall"
	"time"

	"github.com/amnezia-vpn/amneziawg-go/v3/conn"
	"github.com/amnezia-vpn/amneziawg-go/v3/device"
	"github.com/amnezia-vpn/amneziawg-go/v3/tun"
)

// maxSettings: a device's settings are a few KB (keys, junk packets I1-I5)
const maxSettings = 1 << 20

// settingsWait: the app writes the settings right after it starts the core and closes the pipe
const settingsWait = 10 * time.Second

var out sync.Mutex

func say(line string) {
	out.Lock()
	fmt.Println(line)
	out.Unlock()
}

func fail(err error) {
	say("error: " + err.Error())
	os.Exit(1)
}

// pktDev: one packet per read and write on a file (a VPN card or the gate's SEQPACKET socket)
type pktDev struct {
	f      *os.File
	mtu    int
	events chan tun.Event
	once   sync.Once
}

func newPktDev(f *os.File, mtu int) *pktDev {
	d := &pktDev{f: f, mtu: mtu, events: make(chan tun.Event, 1)}
	d.events <- tun.EventUp
	return d
}

func (d *pktDev) File() *os.File { return d.f }

// Read: on EOF (the app closed its end) or any other read error the events channel closes, so the device's event
// reader ends and dev.Wait() returns instead of hanging as a zombie
func (d *pktDev) Read(bufs [][]byte, sizes []int, offset int) (int, error) {
	n, err := d.f.Read(bufs[0][offset:])
	if err != nil {
		d.closeEvents()
		return 0, err
	}
	sizes[0] = n
	return 1, nil
}

func (d *pktDev) Write(bufs [][]byte, offset int) (int, error) {
	for i, b := range bufs {
		if _, err := d.f.Write(b[offset:]); err != nil {
			return i, err
		}
	}
	return len(bufs), nil
}

func (d *pktDev) MTU() (int, error)        { return d.mtu, nil }
func (d *pktDev) Name() (string, error)    { return "kanki", nil }
func (d *pktDev) Events() <-chan tun.Event { return d.events }
func (d *pktDev) BatchSize() int           { return 1 }
func (d *pktDev) closeEvents()             { d.once.Do(func() { close(d.events) }) }
func (d *pktDev) Close() error {
	d.closeEvents()
	return d.f.Close()
}

// takeOne: the first connection to the socket brings the packet end (SCM_RIGHTS)
// The socket file is created under umask 077, so it is 0600 from the first instant (no chmod window), and only a
// peer running as this process's own uid may hand over the packet end.
func takeOne(path string) (*os.File, error) {
	if err := os.Remove(path); err != nil && !errors.Is(err, os.ErrNotExist) {
		return nil, err
	}
	old := syscall.Umask(0o077)
	l, err := net.ListenUnix("unix", &net.UnixAddr{Name: path, Net: "unix"})
	syscall.Umask(old)
	if err != nil {
		return nil, err
	}
	defer l.Close()
	if err := l.SetDeadline(time.Now().Add(20 * time.Second)); err != nil {
		return nil, err
	}
	for {
		c, err := l.AcceptUnix()
		if err != nil {
			return nil, err
		}
		f, err := recvFD(c, uint32(os.Getuid()))
		c.Close()
		if err != nil {
			say("log: handover refused: " + err.Error())
			continue
		}
		return f, nil
	}
}

// peerUID: the uid of the process on the other end (SO_PEERCRED, set by the kernel, cannot be forged)
func peerUID(c *net.UnixConn) (uint32, error) {
	raw, err := c.SyscallConn()
	if err != nil {
		return 0, err
	}
	var cred *syscall.Ucred
	var cerr error
	if err := raw.Control(func(fd uintptr) {
		cred, cerr = syscall.GetsockoptUcred(int(fd), syscall.SOL_SOCKET, syscall.SO_PEERCRED)
	}); err != nil {
		return 0, err
	}
	if cerr != nil {
		return 0, cerr
	}
	return cred.Uid, nil
}

func recvFD(c *net.UnixConn, uid uint32) (*os.File, error) {
	got, err := peerUID(c)
	if err != nil {
		return nil, err
	}
	if got != uid {
		return nil, fmt.Errorf("peer uid %d is not %d", got, uid)
	}
	if err := c.SetReadDeadline(time.Now().Add(5 * time.Second)); err != nil {
		return nil, err
	}
	b, oob := make([]byte, 16), make([]byte, syscall.CmsgSpace(4*4))
	_, oobn, _, _, err := c.ReadMsgUnix(b, oob)
	if err != nil {
		return nil, err
	}
	msgs, err := syscall.ParseSocketControlMessage(oob[:oobn])
	if err != nil {
		return nil, err
	}
	for _, m := range msgs {
		if fds, err := syscall.ParseUnixRights(&m); err == nil && len(fds) > 0 {
			for _, extra := range fds[1:] {
				syscall.Close(extra)
			}
			// non-blocking: only then does Close wake a waiting Read, so the core ends at once when it is told to
			if err := syscall.SetNonblock(fds[0], true); err != nil {
				syscall.Close(fds[0])
				return nil, err
			}
			return os.NewFile(uintptr(fds[0]), "tun"), nil
		}
	}
	return nil, errors.New("no descriptor in the message")
}

// stats from the device's own report: received, sent, seconds since the last handshake (-1: none)
func stats(d *device.Device) (rx, tx, hs int64) {
	s, err := d.IpcGet()
	hs = -1
	if err != nil {
		return
	}
	var sec int64
	sc := bufio.NewScanner(strings.NewReader(s))
	for sc.Scan() {
		k, v, ok := strings.Cut(sc.Text(), "=")
		if !ok {
			continue
		}
		n, err := strconv.ParseInt(v, 10, 64)
		if err != nil {
			continue
		}
		switch k {
		case "rx_bytes":
			rx += n
		case "tx_bytes":
			tx += n
		case "last_handshake_time_sec":
			if n > sec {
				sec = n
			}
		}
	}
	hs = handshakeAge(time.Now().Unix(), sec)
	return
}

// handshakeAge: seconds since the last handshake, -1 if none; a backward clock step never gives a negative age
func handshakeAge(now, sec int64) int64 {
	if sec <= 0 {
		return -1
	}
	if hs := now - sec; hs > 0 {
		return hs
	}
	return 0
}

// meter: what the last STAT said
type meter struct {
	rx, tx int64
	told   bool
}

// report: the STAT line for these counters, "" when they are the ones the app already has
func (m *meter) report(rx, tx, hs int64) (string, error) {
	if m.told && rx == m.rx && tx == m.tx {
		return "", nil
	}
	b, err := json.Marshal(map[string]int64{"rx": rx, "tx": tx, "hs": hs})
	if err != nil {
		return "", err
	}
	*m = meter{rx: rx, tx: tx, told: true}
	return "STAT " + string(b), nil
}

func flags(args []string) map[string]string {
	m := map[string]string{}
	for i := 0; i+1 < len(args); i++ {
		if strings.HasPrefix(args[i], "--") {
			m[args[i][2:]] = args[i+1]
			i++
		}
	}
	return m
}

// settingsWithin: readSettings with a deadline. A core whose app froze before it wrote (or never closed the pipe) ends
// instead of waiting for ever; the read left behind ends with the process.
func settingsWithin(r io.Reader, wait time.Duration) (string, error) {
	type result struct {
		text string
		err  error
	}
	got := make(chan result, 1)
	go func() {
		text, err := readSettings(r)
		got <- result{text, err}
	}()
	late := time.NewTimer(wait)
	defer late.Stop()
	select {
	case g := <-got:
		return g.text, g.err
	case <-late.C:
		return "", fmt.Errorf("no settings from the app in %v", wait)
	}
}

// readSettings: the whole input, never empty and never more than maxSettings
func readSettings(r io.Reader) (string, error) {
	b, err := io.ReadAll(io.LimitReader(r, maxSettings+1))
	if err != nil {
		return "", fmt.Errorf("settings: %w", err)
	}
	if len(b) == 0 {
		return "", errors.New("no settings from the app")
	}
	if len(b) > maxSettings {
		return "", errors.New("settings are too long")
	}
	return string(b), nil
}

func run(f map[string]string, settings io.Reader) error {
	if f["sock"] == "" {
		return errors.New("--sock is needed")
	}
	uapi, err := settingsWithin(settings, settingsWait)
	if err != nil {
		return err
	}
	mtu, err := strconv.Atoi(f["mtu"])
	if err != nil || mtu < 576 || mtu > 9000 {
		mtu = 1280
	}
	say("WAIT")
	tf, err := takeOne(f["sock"])
	if err != nil {
		return fmt.Errorf("no VPN from the app: %w", err)
	}
	logf := func(string, ...any) {}
	dev := device.NewDevice(newPktDev(tf, mtu), conn.NewDefaultBind(), &device.Logger{Verbosef: logf, Errorf: func(s string, a ...any) { say("log: " + fmt.Sprintf(s, a...)) }})
	if err := dev.IpcSet(uapi); err != nil {
		return fmt.Errorf("settings: %w", err)
	}
	if err := dev.Up(); err != nil {
		return err
	}
	say("READY")
	sig := make(chan os.Signal, 1)
	signal.Notify(sig, syscall.SIGINT, syscall.SIGTERM)
	defer signal.Stop(sig)
	tick := time.NewTicker(time.Second)
	defer tick.Stop()
	var told meter
	for {
		select {
		case <-dev.Wait():
			return errors.New("device closed")
		case s := <-sig:
			dev.Close()
			return fmt.Errorf("stopped by %v", s)
		case <-tick.C:
			line, err := told.report(stats(dev))
			if err != nil {
				return err
			}
			if line != "" {
				say(line)
			}
		}
	}
}

func main() {
	if len(os.Args) < 2 || os.Args[1] != "client" {
		fail(errors.New("usage: libawg.so client --sock PATH --mtu N < settings"))
	}
	fail(run(flags(os.Args[2:]), os.Stdin))
}
