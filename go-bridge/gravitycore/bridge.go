package gravitycore

import "github.com/yellowdking/GravitySSH/core/engine"

var globalEngine = engine.NewEngine()

// Init initializes the unified core. Returns {ok,data,error,errorCode} JSON.
func Init(dataDir, tempDir, deviceName, appVersion, deviceKeyHex string) string {
	return globalEngine.InitSimple(dataDir, tempDir, deviceName, appVersion, deviceKeyHex, "yellowdking/GravitySSH-Android")
}

// CallJSON dispatches one RPC and returns {ok,data,error,errorCode} JSON.
func CallJSON(method, payloadJSON string) string {
	return globalEngine.CallJSON(method, payloadJSON)
}

// WriteInput writes raw bytes to a terminal session. Returns 0 on success, -1 on failure.
func WriteInput(sessionID string, data []byte) int32 {
	return int32(globalEngine.WriteInput(sessionID, data))
}

// WaitEvents blocks up to timeoutMs and returns a JSON array of CoreEventEnvelope.
func WaitEvents(timeoutMs, maxBatch int32) string {
	return globalEngine.WaitEvents(int(timeoutMs), int(maxBatch))
}

// SetSuspended toggles background suspension.
func SetSuspended(suspended bool) {
	globalEngine.SetSuspended(suspended)
}

// Shutdown stops the core.
func Shutdown() {
	globalEngine.Shutdown()
}
