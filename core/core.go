// Package core is the gomobile bridge between the Android app and Mihomo.
package core

import (
	"github.com/metacubex/mihomo/constant"
	"github.com/metacubex/mihomo/hub"
	"github.com/metacubex/mihomo/hub/executor"
	"gopkg.in/yaml.v3"
)

// Start runs Mihomo with the given profile on an already opened Android TUN descriptor.
func Start(profile []byte, home string, fd int) error {
	cfg := map[string]any{}
	if err := yaml.Unmarshal(profile, &cfg); err != nil {
		return err
	}

	// Preserve user TUN settings where possible, but Android owns the interface
	// and routes, so Mihomo must consume the descriptor without auto-routing.
	tun, ok := cfg["tun"].(map[string]any)
	if !ok {
		tun = map[string]any{}
	}
	tun["enable"] = true
	tun["stack"] = "gvisor"
	tun["file-descriptor"] = fd
	tun["mtu"] = 1500
	tun["auto-route"] = false
	tun["auto-detect-interface"] = false
	tun["dns-hijack"] = []string{"0.0.0.0:53"}
	cfg["tun"] = tun

	// Android's virtual DNS address is deliberately outside Mihomo's fake-IP
	// pool. The TUN interface itself uses 172.19.0.1/30.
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
	return hub.Parse(out)
}

// Stop shuts the core down and releases its listeners, including the TUN listener.
func Stop() {
	executor.Shutdown()
}
