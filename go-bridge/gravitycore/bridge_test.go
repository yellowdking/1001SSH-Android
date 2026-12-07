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
	if err := json.Unmarshal([]byte(Init(dir, dir, "test", "2.2.1", key)), &r); err != nil || !r.OK {
		t.Fatalf("init failed: %v %+v", err, r)
	}
	defer Shutdown()
	if err := json.Unmarshal([]byte(CallJSON("getVaultLockState", "{}")), &r); err != nil || !r.OK {
		t.Fatalf("getVaultLockState failed: %v %+v", err, r)
	}
	if err := json.Unmarshal([]byte(CallJSON("listTunnels", `{"serverId":""}`)), &r); err != nil || !r.OK {
		t.Fatalf("listTunnels failed: %v %+v", err, r)
	}
	if err := json.Unmarshal([]byte(CallJSON("listVaultSnapshots", "{}")), &r); err != nil || !r.OK {
		t.Fatalf("listVaultSnapshots failed: %v %+v", err, r)
	}
	if got := WaitEvents(1, 8); got != "[]" {
		t.Fatalf("unexpected events: %s", got)
	}
	if WriteInput("missing", []byte("x")) != -1 {
		t.Fatal("WriteInput on unknown session should fail")
	}
	SetSuspended(false)
}
