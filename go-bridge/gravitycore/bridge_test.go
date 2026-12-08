package gravitycore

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
	if err := json.Unmarshal([]byte(Init(dir, dir, "test", "2.5.1", key)), &r); err != nil || !r.OK {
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
	if err := json.Unmarshal([]byte(CallJSON("saveSettings", `{"theme":"celadon_jade","terminalFontSize":14}`)), &r); err != nil || !r.OK {
		t.Fatalf("saveSettings failed: %v %+v", err, r)
	}
	if !strings.Contains(string(r.Data), `"theme":"celadon_jade"`) {
		t.Fatalf("expected celadon_jade theme in saved settings, got: %s", string(r.Data))
	}
	if err := json.Unmarshal([]byte(CallJSON("getSettings", "{}")), &r); err != nil || !r.OK {
		t.Fatalf("getSettings failed: %v %+v", err, r)
	}
	if !strings.Contains(string(r.Data), `"theme":"celadon_jade"`) {
		t.Fatalf("expected celadon_jade theme in getSettings, got: %s", string(r.Data))
	}
	if got := WaitEvents(1, 8); got != "[]" {
		t.Fatalf("unexpected events: %s", got)
	}
	if WriteInput("missing", []byte("x")) != -1 {
		t.Fatal("WriteInput on unknown session should fail")
	}
	SetSuspended(false)
}
