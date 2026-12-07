package com.gravityssh.app.features.sync

import com.gravityssh.app.core.SyncRelayStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncUiPolicyTest {

    @Test
    fun relayUnlockNeedsSevenTapsWithinWindow() {
        var count = 0
        var at = 0L
        var triggered = false
        for (i in 1..7) {
            val now = i * 200L
            val (next, fired) = advanceRelayUnlockTap(count, at, now)
            count = next
            at = now
            triggered = fired
        }
        assertTrue(triggered)
        assertEquals(0, count)
    }

    @Test
    fun relayUnlockTapCounterResetsAfterWindow() {
        val (c1, _) = advanceRelayUnlockTap(3, 0L, 5000L)
        assertEquals(1, c1)
    }

    @Test
    fun normalizeKeepsPlainTextAndStripsUriWhitespace() {
        assertEquals("ABCD-1234", normalizeSyncInput("  ABCD-1234 \n"))
        assertEquals("synctool://pair?a=1&b=2#s=x", normalizeSyncInput(" synctool://pair?a=1\n&b=2 #s=x "))
    }

    @Test
    fun redactHidesFragment() {
        assertEquals("synctool://relay?v=1#***", redactUri("synctool://relay?v=1#k=secret"))
        assertEquals("https://h:1", redactUri("https://h:1"))
    }

    @Test
    fun roomCodeOrPairUriValidation() {
        assertTrue(isValidRoomCodeOrPairUri("ABCD-1234"))
        assertTrue(isValidRoomCodeOrPairUri("synctool://pair?v=1#s=x"))
        assertFalse(isValidRoomCodeOrPairUri("synctool://pair"))
        assertFalse(isValidRoomCodeOrPairUri("synctool://pair?v=1"))
        assertFalse(isValidRoomCodeOrPairUri("synctool://relay?v=1"))
        assertFalse(isValidRoomCodeOrPairUri("ABC"))
        assertFalse(isValidRoomCodeOrPairUri(" "))
        assertTrue(isValidGravitySshQrPayload("synctool://pair?v=1&r=ABCD1234#s=sec", SyncQrKind.PAIR))
        assertFalse(isValidGravitySshQrPayload("synctool://pair?v=1", SyncQrKind.PAIR))
        assertTrue(isValidGravitySshQrPayload("synctool://relay?v=1&u=https%3A%2F%2Fr#k=sec", SyncQrKind.RELAY))
        assertFalse(isValidGravitySshQrPayload("synctool://relay?v=1", SyncQrKind.RELAY))
    }

    @Test
    fun rfc3339Parsing() {
        assertEquals(1893456000L, parseRfc3339EpochSec("2030-01-01T00:00:00Z"))
        assertEquals(1893456000L, parseRfc3339EpochSec("2030-01-01T08:00:00+08:00"))
        assertEquals(0L, parseRfc3339EpochSec(""))
        assertEquals(0L, parseRfc3339EpochSec("nope"))
    }

    @Test
    fun relaySubtitleAndRoomCodeFormat() {
        assertEquals("官方默认中继", formatSyncRelayCardSubtitle(SyncRelayStatus(mode = "default")))
        assertEquals("未配置中继", formatSyncRelayCardSubtitle(SyncRelayStatus(mode = "disabled")))
        assertEquals("自定义中继", formatSyncRelayCardSubtitle(SyncRelayStatus(mode = "custom")))
        assertEquals("ABCD-1234", formatSyncRoomCode("abcd1234"))
        assertEquals("0 B", formatSyncBytes(0))
    }
}
