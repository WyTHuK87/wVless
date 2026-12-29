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
	cfg["tun"] = map[string]any{
		"enable":                true,
		"stack":                 "gvisor",
		"file-descriptor":       fd,
		"mtu":                   1500,
		"auto-route":            false,
		"auto-detect-interface": false,
		"dns-hijack":            []string{"0.0.0.0:53"},
	}
	dns, ok := cfg["dns"].(map[string]any)
	if !ok || dns["enable"] != true {
		dns = map[string]any{
			"enable":        true,
			"enhanced-mode": "fake-ip",
			"nameserver":    []string{"https://1.1.1.1/dns-query", "https://8.8.8.8/dns-query"},
		}
	}
	// Mihomo derives the TUN address from this range; it must match the VpnService address.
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

// Stop shuts the core down.
func Stop() {
	executor.Shutdown()
}
