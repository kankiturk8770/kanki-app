// Command xray is the official Xray-core with only the parts the app uses, so libxray.so is a fraction of the full one.
// It is started as the full one is: «run -c stdin:», and «run -test -c stdin:» only checks the config.
//
// In: a local SOCKS5 inbound. Out: VLESS, VMess, Trojan, Shadowsocks (2022 too), Hysteria2 and the blackhole; every transport
// and finalmask a link can ask for, except the noise mask's Lua scripts. No CLI commands, API, statistics, DNS server, GeoIP/GeoSite, WireGuard, TUN or direct outbound.
package main

import (
	"context"
	"encoding/json"
	goerrors "errors"
	"flag"
	"fmt"
	"io"
	"log"
	"net"
	"net/netip"
	"os"
	"os/signal"
	"runtime"
	"runtime/debug"
	"strings"
	"sync/atomic"
	"syscall"
	"time"

	"github.com/xtls/xray-core/app/dispatcher"
	"github.com/xtls/xray-core/app/dns/localdns"
	applog "github.com/xtls/xray-core/app/log"
	"github.com/xtls/xray-core/app/policy"
	"github.com/xtls/xray-core/app/proxyman"
	"github.com/xtls/xray-core/app/proxyman/inbound"
	"github.com/xtls/xray-core/app/proxyman/outbound"
	"github.com/xtls/xray-core/app/router"
	"github.com/xtls/xray-core/app/stats"
	"github.com/xtls/xray-core/common"
	"github.com/xtls/xray-core/common/buf"
	"github.com/xtls/xray-core/common/errors"
	xnet "github.com/xtls/xray-core/common/net"
	"github.com/xtls/xray-core/common/platform"
	"github.com/xtls/xray-core/common/serial"
	"github.com/xtls/xray-core/common/session"
	"github.com/xtls/xray-core/common/version"
	xruntime "github.com/xtls/xray-core/core/runtime"
	"github.com/xtls/xray-core/infra/conf"
	"github.com/xtls/xray-core/proxy"
	hysteriaproxy "github.com/xtls/xray-core/proxy/hysteria"
	"github.com/xtls/xray-core/proxy/shadowsocks"
	"github.com/xtls/xray-core/proxy/shadowsocks_2022"
	"github.com/xtls/xray-core/proxy/socks"
	"github.com/xtls/xray-core/proxy/trojan"
	vless "github.com/xtls/xray-core/proxy/vless/outbound"
	vmess "github.com/xtls/xray-core/proxy/vmess/outbound"
	"github.com/xtls/xray-core/transport/internet"
	"github.com/xtls/xray-core/transport/internet/grpc"
	"github.com/xtls/xray-core/transport/internet/httpupgrade"
	"github.com/xtls/xray-core/transport/internet/hysteria"
	"github.com/xtls/xray-core/transport/internet/kcp"
	"github.com/xtls/xray-core/transport/internet/raw"
	"github.com/xtls/xray-core/transport/internet/splithttp"
	"github.com/xtls/xray-core/transport/internet/websocket"
	"google.golang.org/protobuf/proto"
	"google.golang.org/protobuf/types/known/emptypb"
)

// exitConfig is upstream's exit code for a config it refuses.
const exitConfig = 23

// dnsEnv holds the DNS servers of the phone's network, separated by commas.
const dnsEnv = "KANKI_DNS"

// config is a whole config file of the app: the parts Xray.kt and XrayProbe.kt write, and nothing else.
type config struct {
	Log       *conf.LogConfig             `json:"log"`
	Inbounds  []conf.InboundDetourConfig  `json:"inbounds"`
	Outbounds []conf.OutboundDetourConfig `json:"outbounds"`
	Routing   json.RawMessage             `json:"routing"`
}

// transports is the table of upstream's core/transports.go without masque and xdrive. The app only dials, and listens on one plain
// port (the SOCKS inbound).
var transports = map[string]internet.Transport{
	"raw":            {NewConfig: func() any { return new(raw.Config) }, NewDialer: internet.DialerFromFunc(raw.Dial), Listen: listenPlain},
	"websocket":      {NewConfig: func() any { return new(websocket.Config) }, NewDialer: internet.DialerFromFunc(websocket.Dial)},
	"httpupgrade":    {NewConfig: func() any { return new(httpupgrade.Config) }, NewDialer: internet.DialerFromFunc(httpupgrade.Dial)},
	"xhttp":          {NewConfig: func() any { return new(splithttp.Config) }, NewDialer: splithttp.NewDialer},
	"grpc":           {NewConfig: func() any { return new(grpc.Config) }, NewDialer: grpc.NewDialer},
	kcp.ProtocolName: {NewConfig: kcp.NewConfig, NewDialer: internet.DialerFromFunc(kcp.DialKCP)},
	"hysteria":       {NewConfig: hysteria.NewConfig, NewDialer: hysteria.NewDialer},
}

// acceptPause is upstream's wait after an accept that failed, as when the process has no free file descriptor.
const acceptPause = 500 * time.Millisecond

// listenPlain is upstream's raw listener without what only a server needs: TLS, REALITY (both with their server half), masks and
// headers. A config that asks for one of them on the inbound is refused.
func listenPlain(ctx context.Context, address xnet.Address, port xnet.Port, stream *internet.MemoryStreamConfig, handler internet.ConnHandler) (internet.Listener, error) {
	c, ok := stream.ProtocolSettings.(*raw.Config)
	if !ok || c.HeaderSettings != nil || c.AcceptProxyProtocol || stream.SecurityType != "" || stream.HasMasks() {
		return nil, errors.New("the inbound of this build is a plain port")
	}
	if !address.Family().IsIP() {
		return nil, errors.New("the inbound needs an IP address")
	}
	l, err := internet.ListenSystemTCP(ctx, &net.TCPAddr{IP: address.IP(), Port: int(port)}, stream.SocketSettings)
	if err != nil {
		return nil, errors.New("failed to listen on ", address, ":", port).Base(err)
	}
	go func() {
		for {
			conn, err := l.Accept()
			if err == nil {
				go handler(ctx, conn)
				continue
			}
			if goerrors.Is(err, net.ErrClosed) {
				return
			}
			errors.LogWarningInner(ctx, err, "failed to accept a connection")
			time.Sleep(acceptPause)
		}
	}()
	return l, nil
}

// blackhole drops every connection. Upstream makes it of its direct outbound, which this build must not have.
type blackhole struct{}

func (blackhole) Process(ctx context.Context, link *buf.Link) error {
	outbounds := session.OutboundsFromContext(ctx)
	outbounds[len(outbounds)-1].Name = "blackhole"
	common.Interrupt(link.Writer)
	common.Interrupt(link.Reader)
	return nil
}

// useDNS gives Go's resolver the DNS servers of the phone's network (Cores.kt). Android has no /etc/resolv.conf, and a core built
// without cgo cannot ask the phone. The app looks the servers up itself; only a name inside a link's own settings comes here, as
// the DNS server that an ECH list is asked from. control (nil: none) sees every socket before it connects.
//
// The resolver itself is changed, not replaced: Xray keeps a pointer to it of its own.
func useDNS(list string, control func(network, address string, c syscall.RawConn) error) {
	servers := dnsServers(list)
	if len(servers) == 0 {
		return
	}
	var turn atomic.Uint32
	net.DefaultResolver.PreferGo = true
	net.DefaultResolver.Dial = func(ctx context.Context, network, _ string) (net.Conn, error) {
		d := net.Dialer{Control: control}
		// the resolver asks again when a server stays silent: the next one then
		return d.DialContext(ctx, network, servers[int(turn.Add(1)-1)%len(servers)])
	}
}

// dnsServers reads the list of dnsEnv. What is not an address is left out: one odd entry of a phone's network must not cost the
// connection, as most of them never ask a name.
func dnsServers(list string) []string {
	var servers []string
	for _, s := range strings.Split(list, ",") {
		if s == "" {
			continue
		}
		ip, err := netip.ParseAddr(s)
		if err != nil || ip.IsUnspecified() {
			log.Println("[Warning] an entry of", dnsEnv, "is not the address of a server")
			continue
		}
		servers = append(servers, netip.AddrPortFrom(ip, 53).String())
	}
	return servers
}

func newInbound(ctx context.Context, message *serial.TypedMessage) (proxy.Inbound, proto.Message, error) {
	cfg, err := message.GetInstance()
	if err != nil {
		return nil, nil, err
	}
	c, ok := cfg.(*socks.ServerConfig)
	if !ok {
		return nil, nil, errors.New("this inbound is not in this build: ", message.Type)
	}
	p, err := socks.NewServer(ctx, c)
	return p, cfg, err
}

func newOutbound(ctx context.Context, message *serial.TypedMessage) (proxy.Outbound, proto.Message, error) {
	cfg, err := message.GetInstance()
	if err != nil {
		return nil, nil, err
	}
	var p proxy.Outbound
	switch c := cfg.(type) {
	case *vless.Config:
		p, err = vless.New(ctx, c)
	case *vmess.Config:
		p, err = vmess.New(ctx, c)
	case *trojan.ClientConfig:
		p, err = trojan.NewClient(ctx, c)
	case *shadowsocks.ClientConfig:
		p, err = shadowsocks.NewClient(ctx, c)
	case *shadowsocks_2022.ClientConfig:
		p, err = shadowsocks_2022.NewClient(ctx, c)
	case *hysteriaproxy.ClientConfig:
		p, err = hysteriaproxy.NewClient(ctx, c)
	case *emptypb.Empty:
		p = blackhole{}
	default:
		return nil, nil, errors.New("this outbound is not in this build: ", message.Type)
	}
	return p, cfg, err
}

func read(r io.Reader) (*config, error) {
	data, err := io.ReadAll(r)
	if err != nil {
		return nil, errors.New("failed to read the config").Base(err)
	}
	// a part this build does not have is refused, not dropped; what is inside the parts is checked by their own readers
	var parts map[string]json.RawMessage
	if err := json.Unmarshal(data, &parts); err != nil {
		return nil, errors.New("failed to parse json config").Base(err)
	}
	for name := range parts {
		switch name {
		case "log", "inbounds", "outbounds", "routing":
		default:
			return nil, errors.New(`"`, name, `" is not in this build`)
		}
	}
	c := new(config)
	if err := json.Unmarshal(data, c); err != nil {
		return nil, errors.New("failed to parse json config").Base(err)
	}
	return c, nil
}

// build puts the parts together in the order of upstream's core/xray.go.
func build(c *config) (*xruntime.Instance, error) {
	if err := platform.ReloadEnvSettings(); err != nil {
		return nil, errors.New("failed to reload environment settings").Base(err)
	}
	s := xruntime.NewInstance(context.Background())
	logs := conf.DefaultLogConfig()
	if c.Log != nil {
		logs = c.Log.Build()
	}
	var err error
	if s.Logger, err = applog.New(s.Ctx, logs); err != nil {
		return nil, err
	}
	s.Policy, s.Stats = new(policy.Instance), new(stats.Instance)
	if s.Inbound, err = inbound.New(s.Ctx, &proxyman.InboundConfig{}); err != nil {
		return nil, err
	}
	if s.Outbound, err = outbound.New(s.Ctx, &proxyman.OutboundConfig{}); err != nil {
		return nil, err
	}
	s.DNS = localdns.New()
	if s.Router, err = router.New(c.Routing); err != nil {
		return nil, err
	}
	dispatch := new(dispatcher.DefaultDispatcher)
	dispatch.Init(s.Outbound, s.Router, s.Policy, s.Stats, nil)
	s.Dispatcher = dispatch
	s.AddComponents(s.Logger, s.Policy, s.Stats, dispatch, s.Outbound, s.Inbound)

	internet.Transports = transports
	internet.InitSystemDialer(s.DNS, s.Outbound)
	for i := range c.Inbounds {
		cfg, err := c.Inbounds[i].Build()
		if err != nil {
			return nil, errors.New("failed to build inbound config with tag ", c.Inbounds[i].Tag).Base(err)
		}
		h, err := inbound.NewHandler(s.Ctx, cfg, s.Policy, s.Stats, s.Dispatcher, newInbound)
		if err != nil {
			return nil, err
		}
		if err := s.Inbound.AddHandler(s.Ctx, h); err != nil {
			return nil, err
		}
	}
	for i := range c.Outbounds {
		cfg, err := c.Outbounds[i].Build()
		if err != nil {
			return nil, errors.New("failed to build outbound config with tag ", c.Outbounds[i].Tag).Base(err)
		}
		h, err := outbound.NewHandler(s.Ctx, cfg, s.Policy, s.Stats, newOutbound)
		if err != nil {
			return nil, err
		}
		if err := s.Outbound.AddHandler(s.Ctx, h); err != nil {
			return nil, err
		}
	}
	return s, nil
}

// useNetwork sets how this process reaches the network: the DNS servers it asks, and the app's socket (none: "") that each of its own
// sockets passes before it connects.
func useNetwork(dns, protect string) error {
	if protect == "" {
		useDNS(dns, nil)
		return nil
	}
	control := newProtector(protect).control
	useDNS(dns, control)
	return internet.RegisterDialerController(control)
}

func run(args []string) error {
	flags := flag.NewFlagSet("run", flag.ContinueOnError)
	source := flags.String("c", "stdin:", "the config; only stdin: is in this build")
	test := flags.Bool("test", false, "only check the config")
	if len(args) == 0 || args[0] != "run" {
		return errors.New("usage: run [-test] -c stdin:")
	}
	if err := flags.Parse(args[1:]); err != nil {
		return err
	}
	if *source != "stdin:" || flags.NArg() != 0 {
		return errors.New("usage: run [-test] -c stdin:")
	}
	if err := useNetwork(os.Getenv(dnsEnv), os.Getenv(protectEnv)); err != nil {
		return err
	}
	c, err := read(os.Stdin)
	if err != nil {
		return err
	}
	server, err := build(c)
	if err != nil {
		return err
	}
	if *test {
		fmt.Println("Configuration OK.")
		return nil
	}
	stop := make(chan os.Signal, 1)
	signal.Notify(stop, os.Interrupt, syscall.SIGTERM)
	if err := server.Start(); err != nil {
		return err
	}
	// the garbage of reading the config goes back to the phone, as upstream
	runtime.GC()
	debug.FreeOSMemory()
	<-stop
	return server.Close()
}

func main() {
	log.SetFlags(log.Ldate | log.Ltime | log.Lmicroseconds)
	fmt.Println("Xray", version.String(), "(Kanki's parts)", runtime.Version(), runtime.GOOS+"/"+runtime.GOARCH)
	if err := run(os.Args[1:]); err != nil {
		fmt.Println("Failed to start:", err)
		os.Exit(exitConfig)
	}
}
