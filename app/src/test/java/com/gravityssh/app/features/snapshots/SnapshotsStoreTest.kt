package com.gravityssh.app.features.snapshots

import com.gravityssh.app.FakeCoreBridgeClient
import com.gravityssh.app.core.VaultSnapshotInfo
import com.gravityssh.app.shared.Toaster
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SnapshotsStoreTest {
    private val core = FakeCoreBridgeClient()
    private val toaster = Toaster()

    private fun TestScope.newStore() =
        SnapshotsStore(core, backgroundScope + UnconfinedTestDispatcher(testScheduler), toaster)

    private fun TestScope.collectToasts(): MutableList<String> {
        val out = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            toaster.events.collect { out += it }
        }
        return out
    }

    private val listJson = """
        [{"id":"snap-1","createdAt":"2026-12-07T06:00:00Z","reason":"手动快照","sizeBytes":2048,"serverCount":3,"keyCount":2,"shortcutCount":4,"tunnelCount":5}]
    """.trimIndent()

    @Test
    fun createRestoreDeleteAndVaultLifecycle() = runTest(UnconfinedTestDispatcher()) {
        core.respond("listVaultSnapshots", listJson)
        core.respond(
            "createVaultSnapshot",
            """{"id":"snap-2","createdAt":"2026-12-07T06:05:00Z","reason":"手动快照","sizeBytes":2048,"serverCount":3,"keyCount":2,"shortcutCount":4,"tunnelCount":5}"""
        )
        core.respond(
            "restoreVaultSnapshot",
            """{"id":"snap-1","createdAt":"2026-12-07T06:00:00Z","reason":"手动快照","sizeBytes":2048,"serverCount":3,"keyCount":2,"shortcutCount":4,"tunnelCount":5}"""
        )
        core.respond("deleteVaultSnapshot")

        val toasts = collectToasts()
        val store = newStore()
        var restoredCount = 0
        store.onRestored = { restoredCount++ }

        store.onVaultUnlocked()
        advanceUntilIdle()
        assertEquals(1, store.state.value.snapshots.size)
        val summary = formatSnapshotSummary(store.state.value.snapshots.single())
        assertTrue(summary.contains("主机 3 · 密钥 2 · 指令 4 · 隧道 5"))
        assertTrue(Regex("""^\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}""").containsMatchIn(summary))

        store.createSnapshot("手动快照")
        advanceUntilIdle()
        assertEquals("手动快照", core.callsOf("createVaultSnapshot").single().payload["reason"]!!.jsonPrimitive.content)

        store.restoreSnapshot("snap-1")
        advanceUntilIdle()
        assertEquals("snap-1", core.callsOf("restoreVaultSnapshot").single().payload["id"]!!.jsonPrimitive.content)
        assertEquals(1, restoredCount)

        store.deleteSnapshot("snap-1")
        advanceUntilIdle()
        assertEquals("snap-1", core.callsOf("deleteVaultSnapshot").single().payload["id"]!!.jsonPrimitive.content)
        assertTrue(store.state.value.snapshots.isEmpty())

        assertEquals(listOf("已创建快照", "已恢复快照", "已删除快照"), toasts)

        // Vault lock clears state
        core.respond("listVaultSnapshots", listJson)
        store.refresh()
        advanceUntilIdle()
        assertEquals(1, store.state.value.snapshots.size)
        store.onVaultLocked()
        advanceUntilIdle()
        assertTrue(store.state.value.snapshots.isEmpty())
    }
}
