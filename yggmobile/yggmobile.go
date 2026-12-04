// Package yggmobile embeds a Yggdrasil node into the KEEPER Android app WITHOUT a TUN device or VpnService:
// yggdrasil-go core + gVisor userspace netstack (from yggstack) + a SOCKS5 server on 127.0.0.1:<random port>.
// The app's OkHttp client uses that SOCKS port to reach the NVR's Yggdrasil address.
//
// Built for Android with `gomobile bind` (see ../scripts/build-yggmobile.sh). The API is gomobile-friendly:
// only strings, ints, bools and errors cross the boundary.
//
// Licences: yggdrasil-go and yggstack are LGPLv3 with a static/dynamic linking exception (see their LICENSE files).
package yggmobile

import (
	"context"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"sync"

	"github.com/gologme/log"
	socks5 "github.com/things-go/go-socks5"
	"github.com/yggdrasil-network/yggdrasil-go/src/config"
	"github.com/yggdrasil-network/yggdrasil-go/src/core"
	"github.com/yggdrasil-network/yggstack/src/netstack"
)

// Node is one embedded Yggdrasil node. Create with NewNode, then Start.
type Node struct {
	mu        sync.Mutex
	core      *core.Core
	stack     *netstack.YggdrasilNetstack
	listener  net.Listener
	socksPort int
}

func NewNode() *Node { return &Node{} }

// GeneratePrivateKey returns a new ed25519 private key as hex (store it in the app's Keystore-protected storage:
// the same key gives the same Yggdrasil address every time).
func GeneratePrivateKey() string {
	cfg := config.GenerateConfig()
	return hex.EncodeToString(cfg.PrivateKey)
}

// Start runs the node. privateKeyHex: from GeneratePrivateKey (empty = random, address changes every start).
// peersJSON: JSON array of peer URIs, e.g. ["tls://1.2.3.4:443"]. No inbound listeners, no multicast, no admin socket.
func (n *Node) Start(privateKeyHex string, peersJSON string) error {
	n.mu.Lock()
	defer n.mu.Unlock()
	if n.core != nil {
		return errors.New("already running")
	}
	var peers []string
	if peersJSON != "" {
		if err := json.Unmarshal([]byte(peersJSON), &peers); err != nil {
			return fmt.Errorf("peers: %w", err)
		}
	}
	cfg := config.GenerateConfig()
	if privateKeyHex != "" {
		k, err := hex.DecodeString(privateKeyHex)
		if err != nil || len(k) != 64 {
			return errors.New("bad private key")
		}
		cfg.PrivateKey = config.KeyBytes(k)
		cfg.Certificate = nil
		if err := cfg.GenerateSelfSignedCertificate(); err != nil {
			return fmt.Errorf("certificate: %w", err)
		}
	}
	logger := log.New(io.Discard, "", 0)
	options := []core.SetupOption{core.NodeInfoPrivacy(true)}
	for _, p := range peers {
		options = append(options, core.Peer{URI: p})
	}
	c, err := core.New(cfg.Certificate, logger, options...)
	if err != nil {
		return fmt.Errorf("core: %w", err)
	}
	s, err := netstack.CreateYggdrasilNetstack(c)
	if err != nil {
		c.Stop()
		return fmt.Errorf("netstack: %w", err)
	}
	l, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		c.Stop()
		return fmt.Errorf("socks listen: %w", err)
	}
	server := socks5.NewServer(
		socks5.WithRule(&socks5.PermitCommand{EnableConnect: true}),
		socks5.WithResolver(literalOnly{}),
		socks5.WithDial(func(ctx context.Context, network, addr string) (net.Conn, error) {
			host, _, err := net.SplitHostPort(addr)
			if err != nil {
				return nil, err
			}
			ip := net.ParseIP(host)
			if ip == nil || !isYggdrasil(ip) {
				return nil, errors.New("only Yggdrasil (200::/7) destinations are allowed")
			}
			return s.DialContext(ctx, network, addr)
		}),
	)
	go func() { _ = server.Serve(l) }()
	n.core, n.stack, n.listener = c, s, l
	n.socksPort = l.Addr().(*net.TCPAddr).Port
	return nil
}

// Stop shuts the node and the SOCKS listener down. Safe to call twice.
func (n *Node) Stop() {
	n.mu.Lock()
	defer n.mu.Unlock()
	if n.listener != nil {
		_ = n.listener.Close()
	}
	if n.core != nil {
		n.core.Stop()
	}
	n.core, n.stack, n.listener, n.socksPort = nil, nil, nil, 0
}

// SocksPort is the loopback SOCKS5 port, 0 when stopped.
func (n *Node) SocksPort() int {
	n.mu.Lock()
	defer n.mu.Unlock()
	return n.socksPort
}

// Address is this phone's own Yggdrasil IPv6 address, "" when stopped.
func (n *Node) Address() string {
	n.mu.Lock()
	defer n.mu.Unlock()
	if n.core == nil {
		return ""
	}
	return n.core.Address().String()
}

// PublicKey as hex, "" when stopped.
func (n *Node) PublicKey() string {
	n.mu.Lock()
	defer n.mu.Unlock()
	if n.core == nil {
		return ""
	}
	return hex.EncodeToString(n.core.PublicKey())
}

type peerJSON struct {
	URI       string  `json:"uri"`
	Up        bool    `json:"up"`
	Inbound   bool    `json:"inbound"`
	LastError string  `json:"last_error,omitempty"`
	UptimeSec float64 `json:"uptime_secs"`
	RX        uint64  `json:"rx_bytes"`
	TX        uint64  `json:"tx_bytes"`
}

// PeersJSON returns the configured peers and their state as a JSON array.
func (n *Node) PeersJSON() string {
	n.mu.Lock()
	c := n.core
	n.mu.Unlock()
	out := []peerJSON{}
	if c != nil {
		for _, p := range c.GetPeers() {
			pj := peerJSON{URI: p.URI, Up: p.Up, Inbound: p.Inbound, UptimeSec: p.Uptime.Seconds(), RX: p.RXBytes, TX: p.TXBytes}
			if p.LastError != nil {
				pj.LastError = p.LastError.Error()
			}
			out = append(out, pj)
		}
	}
	b, _ := json.Marshal(out)
	return string(b)
}

// ActivePeers counts peers that are up.
func (n *Node) ActivePeers() int {
	n.mu.Lock()
	c := n.core
	n.mu.Unlock()
	if c == nil {
		return 0
	}
	up := 0
	for _, p := range c.GetPeers() {
		if p.Up {
			up++
		}
	}
	return up
}

// literalOnly resolves only IP literals: the app always dials the NVR by its Yggdrasil address, so no DNS is needed
// (and none can leak).
type literalOnly struct{}

func (literalOnly) Resolve(ctx context.Context, name string) (context.Context, net.IP, error) {
	if ip := net.ParseIP(name); ip != nil {
		return ctx, ip, nil
	}
	return ctx, nil, errors.New("name resolution disabled")
}

func isYggdrasil(ip net.IP) bool {
	ip16 := ip.To16()
	return ip16 != nil && ip.To4() == nil && ip16[0]&0xfe == 0x02
}
