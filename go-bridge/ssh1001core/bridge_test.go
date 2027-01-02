package ssh1001core

import (
	"encoding/json"
	"strings"
	"testing"
)

type rpcResp struct {
	OK    bool            `json:"ok"`
	Data  json.RawMessage `json:"data"`
	Error string          `json:"error"`
}

func TestBridgeInitAndCall(t *testing.T) {
	dir := t.TempDir()
	key := strings.Repeat("ab", 32)
	var r rpcResp
	if err := json.Unmarshal([]byte(Init(dir, dir, "test", "2.5.4", key)), &r); err != nil || !r.OK {
		t.Fatalf("init failed: %v %+v", err, r)
	}
	defer Shutdown()
	if err := json.Unmarshal([]byte(CallJSON("getVaultLockState", "{}")), &r); err != nil || !r.OK {
		t.Fatalf("getVaultLockState failed: %v %+v", err, r)
	}
	if err := json.Unmarshal([]byte(CallJSON("sessionProxyGetStatus", `{"sessionId":"missing"}`)), &r); err != nil || !r.OK {
		t.Fatalf("sessionProxyGetStatus failed: %v %+v", err, r)
	}
	if !strings.Contains(string(r.Data), `"enabled":false`) {
		t.Fatalf("expected enabled:false in sessionProxyGetStatus, got: %s", string(r.Data))
	}
	if err := json.Unmarshal([]byte(CallJSON("listTunnels", `{"serverId":""}`)), &r); err != nil || !r.OK {
		t.Fatalf("listTunnels failed: %v %+v", err, r)
	}
	if err := json.Unmarshal([]byte(CallJSON("listVaultSnapshots", "{}")), &r); err != nil || !r.OK {
		t.Fatalf("listVaultSnapshots failed: %v %+v", err, r)
	}
	if err := json.Unmarshal([]byte(CallJSON("saveSettings", `{"theme":"jade_ice","terminalFontSize":14}`)), &r); err != nil || !r.OK {
		t.Fatalf("saveSettings failed: %v %+v", err, r)
	}
	if !strings.Contains(string(r.Data), `"theme":"obsidian"`) {
		t.Fatalf("expected legacy jade_ice to normalize to obsidian in saved settings, got: %s", string(r.Data))
	}
	if err := json.Unmarshal([]byte(CallJSON("saveSettings", `{"theme":"daylight","terminalFontSize":14,"autoHealthCheck":false}`)), &r); err != nil || !r.OK {
		t.Fatalf("saveSettings daylight failed: %v %+v", err, r)
	}
	if !strings.Contains(string(r.Data), `"theme":"daylight"`) || !strings.Contains(string(r.Data), `"autoHealthCheck":false`) {
		t.Fatalf("expected daylight theme and autoHealthCheck:false in saved settings, got: %s", string(r.Data))
	}
	if err := json.Unmarshal([]byte(CallJSON("getSettings", "{}")), &r); err != nil || !r.OK {
		t.Fatalf("getSettings failed: %v %+v", err, r)
	}
	if !strings.Contains(string(r.Data), `"theme":"daylight"`) || !strings.Contains(string(r.Data), `"autoHealthCheck":false`) {
		t.Fatalf("expected daylight theme and autoHealthCheck:false in getSettings, got: %s", string(r.Data))
	}
	if got := WaitEvents(1, 8); got != "[]" {
		t.Fatalf("unexpected events: %s", got)
	}
	if WriteInput("missing", []byte("x")) != -1 {
		t.Fatal("WriteInput on unknown session should fail")
	}
	SetSuspended(false)
}
