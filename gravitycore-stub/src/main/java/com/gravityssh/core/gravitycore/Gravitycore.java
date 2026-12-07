package com.gravityssh.core.gravitycore;

/**
 * Compile/test-time stand-in with the exact gobind-generated signatures of
 * {@code gravitycore.aar}. The real native class from app/libs/gravitycore.aar
 * replaces it at packaging time (CI: gomobile bind).
 */
public abstract class Gravitycore {
    private Gravitycore() {}

    public static void touch() {}

    private static UnsupportedOperationException unavailable() {
        return new UnsupportedOperationException("gravitycore.aar not linked");
    }

    public static String callJSON(String method, String payloadJSON) { throw unavailable(); }

    public static String init(String dataDir, String tempDir, String deviceName, String appVersion, String deviceKeyHex) { throw unavailable(); }

    public static void setSuspended(boolean suspended) { throw unavailable(); }

    public static void shutdown() { throw unavailable(); }

    public static String waitEvents(int timeoutMs, int maxBatch) { throw unavailable(); }

    public static int writeInput(String sessionID, byte[] data) { throw unavailable(); }
}
