package main

import (
	"io"
	"net"
	"syscall"
	"time"

	"github.com/xtls/xray-core/common/errors"
)

// protectEnv is the app's unix socket (ProtectSocket.kt) that takes this core's own sockets out of the app's VPN. It is unset when
// no VPN of the app is meant: the pings before a connection, and the tests.
const protectEnv = "KANKI_PROTECT"

const (
	// protectWait is the limit of one question, the wait for a free slot included. The app answers in about a millisecond.
	protectWait = 5 * time.Second
	// protectSlots questions wait at the app at the same time. Its socket holds 50 and turns away the rest, which a page that opens
	// a hundred connections would reach.
	protectSlots = 8
	// protected is the app's answer for a socket that Android took out of the VPN; every other one is a no.
	protected = 1
)

// protector asks the app, for each socket the core opens, to take it out of the VPN before it connects.
type protector struct {
	path  string
	slots chan struct{}
	wait  time.Duration
}

func newProtector(path string) *protector {
	return &protector{path: path, slots: make(chan struct{}, protectSlots), wait: protectWait}
}

// control is a net.Dialer.Control: a socket that stays in the VPN never connects, as its packets would only come back to this core.
func (p *protector) control(_, _ string, c syscall.RawConn) error {
	var asked error
	if err := c.Control(func(fd uintptr) { asked = p.ask(int(fd)) }); err != nil {
		return err
	}
	if asked != nil {
		return errors.New("the app did not take a socket out of the VPN").Base(asked)
	}
	return nil
}

// ask sends fd to the app (SCM_RIGHTS) and waits for its one byte.
func (p *protector) ask(fd int) error {
	end := time.Now().Add(p.wait)
	late := time.NewTimer(p.wait)
	defer late.Stop()
	select {
	case p.slots <- struct{}{}:
		defer func() { <-p.slots }()
	case <-late.C:
		return errors.New("the app is busy")
	}
	d := net.Dialer{Deadline: end}
	conn, err := d.Dial("unix", p.path)
	if err != nil {
		return err
	}
	defer conn.Close()
	if err := conn.SetDeadline(end); err != nil {
		return err
	}
	app, ok := conn.(*net.UnixConn)
	if !ok {
		return errors.New("not a unix socket: ", p.path)
	}
	if _, _, err := app.WriteMsgUnix([]byte{1}, syscall.UnixRights(fd), nil); err != nil {
		return err
	}
	answer := make([]byte, 1)
	if _, err := io.ReadFull(conn, answer); err != nil {
		return err
	}
	if answer[0] != protected {
		return errors.New("refused by Android")
	}
	return nil
}
