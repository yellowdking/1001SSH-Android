package com.ssh1001.core.ssh1001core;

/**
 * Compile/test-time stand-in with the exact gobind-generated signatures of
 * {@code ssh1001core.aar}. The real native class from app/libs/ssh1001core.aar
 * replaces it at packaging time (CI: gomobile bind).
 */
public abstract class Ssh1001core {
    private Ssh1001core() {}

    public static void touch() {}

    private static UnsupportedOperationException unavailable() {
        return new UnsupportedOperationException("ssh1001core.aar not linked");
    }

    public static String callJSON(String method, String payloadJSON) { throw unavailable(); }

    public static String init(String dataDir, String tempDir, String deviceName, String appVersion, String deviceKeyHex) { throw unavailable(); }

    public static void setSuspended(boolean suspended) { throw unavailable(); }

    public static void shutdown() { throw unavailable(); }

    public static String waitEvents(int timeoutMs, int maxBatch) { throw unavailable(); }

    public static int writeInput(String sessionID, byte[] data) { throw unavailable(); }
}
