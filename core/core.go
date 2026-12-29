// Package core is the gomobile bridge between the Android app and Mihomo.
package core

import (
	"fmt"
	"io"
	"net/netip"
	"sync"

	"github.com/metacubex/mihomo/constant"
	"github.com/metacubex/mihomo/hub"
	"github.com/metacubex/mihomo/hub/executor"
	LC "github.com/metacubex/mihomo/listener/config"
	"github.com/metacubex/mihomo/listener/sing_tun"
	"github.com/metacubex/mihomo/tunnel"
	"gopkg.in/yaml.v3"
)

var (
	coreMu     sync.Mutex
	tunListener io.Closer
)

// Start parses the profile, starts Mihomo, and attaches the Android-owned TUN.
// The descriptor is passed directly to sing_tun.New so TUN creation errors are
// returned to Android instead of being hidden by listener.ReCreateTun.
func Start(profile []byte, home string, fd int) error {
	coreMu.Lock()
	defer coreMu.Unlock()

	if tunListener != nil {
		_ = tunListener.Close()
		tunListener = nil
	}
	executor.Shutdown()

	cfg := map[string]any{}
	if err := yaml.Unmarshal(profile, &cfg); err != nil {
		return err
	}

	// Android owns the VPN interface and routing. Disable Mihomo's config-driven
	// TUN listener; it logs startup failures internally instead of returning them.
	tun, ok := cfg["tun"].(map[string]any)
	if !ok {
		tun = map[string]any{}
	}
	tun["enable"] = false
	delete(tun, "file-descriptor")
	cfg["tun"] = tun

	dns, ok := cfg["dns"].(map[string]any)
	if !ok {
		dns = map[string]any{}
	}
	dns["enable"] = true
	if _, exists := dns["enhanced-mode"]; !exists {
		dns["enhanced-mode"] = "fake-ip"
	}
	if _, exists := dns["nameserver"]; !exists {
		dns["nameserver"] = []string{
			"https://1.1.1.1/dns-query",
			"https://8.8.8.8/dns-query",
		}
	}
	dns["fake-ip-range"] = "198.18.0.1/16"
	cfg["dns"] = dns

	cfg["ipv6"] = false
	cfg["allow-lan"] = false
	cfg["find-process-mode"] = "off"
	for _, key := range []string{"external-controller", "external-controller-tls", "external-controller-unix", "external-ui"} {
		delete(cfg, key)
	}

	out, err := yaml.Marshal(cfg)
	if err != nil {
		return err
	}
	constant.SetHomeDir(home)
	if err := hub.Parse(out); err != nil {
		executor.Shutdown()
		return fmt.Errorf("parse Mihomo profile: %w", err)
	}

	prefix, err := netip.ParsePrefix("172.19.0.1/30")
	if err != nil {
		executor.Shutdown()
		return err
	}

	// Match the Android VpnService.Builder interface. The app package itself is
	// excluded by Android, preventing Mihomo's own outbound sockets from looping
	// back into its TUN.
	tunOptions := LC.Tun{
		Enable:              true,
		Device:              sing_tun.InterfaceName,
		Stack:               constant.TunGvisor,
		DNSHijack:           []string{"0.0.0.0:53"},
		AutoRoute:           false,
		AutoDetectInterface: false,
		MTU:                 1500,
		Inet4Address:        []netip.Prefix{prefix},
		FileDescriptor:      fd,
	}

	listener, err := sing_tun.New(tunOptions, tunnel.Tunnel)
	if err != nil {
		executor.Shutdown()
		return fmt.Errorf("attach Android TUN: %w", err)
	}
	tunListener = listener
	return nil
}

// Stop closes the Android TUN before shutting down Mihomo's listeners.
func Stop() {
	coreMu.Lock()
	defer coreMu.Unlock()

	if tunListener != nil {
		_ = tunListener.Close()
		tunListener = nil
	}
	executor.Shutdown()
}
