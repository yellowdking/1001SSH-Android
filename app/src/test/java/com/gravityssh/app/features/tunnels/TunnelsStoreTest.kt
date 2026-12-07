package com.gravityssh.app.features.tunnels

import com.gravityssh.app.FakeCoreBridgeClient
import com.gravityssh.app.core.CoreEvent
import com.gravityssh.app.core.TunnelMode
import com.gravityssh.app.core.TunnelRule
import com.gravityssh.app.core.TunnelStatusValue
import com.gravityssh.app.core.TunnelView
import com.gravityssh.app.core.parseEventBatch
import com.gravityssh.app.shared.Toaster
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TunnelsStoreTest {
    private val core = FakeCoreBridgeClient()
    private val toaster = Toaster()

    private fun TestScope.newStore() =
        TunnelsStore(core, backgroundScope + UnconfinedTestDispatcher(testScheduler), toaster)

    private fun TestScope.collectToasts(): MutableList<String> {
        val out = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            toaster.events.collect { out += it }
        }
        return out
    }

    private val listJson = """
        [{"id":"t1","serverId":"s1","name":"Web","mode":"local","bindHost":"127.0.0.1","listenPort":8080,"targetHost":"127.0.0.1","targetPort":80,"autoStart":true,"serverName":"Prod","status":"stopped","listenAddr":"127.0.0.1:8080","targetAddr":"127.0.0.1:80"}]
    """.trimIndent()

    @Test
    fun unlockRefreshesAndLockClears() = runTest(UnconfinedTestDispatcher()) {
        core.respond("listTunnels", listJson)
        val store = newStore()
        store.onVaultUnlocked()
        advanceUntilIdle()
        assertEquals(1, store.state.value.tunnels.size)
        assertEquals("Web", store.state.value.tunnels.single().name)
        assertFalse(store.state.value.loading)

        store.onVaultLocked()
        advanceUntilIdle()
        assertTrue(store.state.value.tunnels.isEmpty())
    }

    @Test
    fun saveStartStopToggleAndDeleteTunnel() = runTest(UnconfinedTestDispatcher()) {
        core.respond("listTunnels", "[]")
        core.respond(
            "saveTunnel",
            """{"id":"t1","serverId":"s1","name":"SOCKS","mode":"dynamic","bindHost":"127.0.0.1","listenPort":1080,"autoStart":true,"serverName":"Prod","status":"stopped","listenAddr":"127.0.0.1:1080"}"""
        )
        core.respond(
            "startTunnel",
            """{"id":"t1","serverId":"s1","name":"SOCKS","mode":"dynamic","bindHost":"127.0.0.1","listenPort":1080,"autoStart":true,"serverName":"Prod","status":"running","listenAddr":"127.0.0.1:1080"}"""
        )
        core.respond("stopTunnel")
        core.respond("deleteTunnel")

        val toasts = collectToasts()
        val store = newStore()
        store.onVaultUnlocked()
        advanceUntilIdle()

        var savedOk: Boolean? = null
        store.saveTunnel(
            TunnelRule(
                serverId = "s1",
                name = "SOCKS",
                mode = TunnelMode.DYNAMIC,
                bindHost = "127.0.0.1",
                listenPort = 1080,
                autoStart = true
            )
        ) { savedOk = it }
        advanceUntilIdle()
        assertEquals(true, savedOk)
        val savePayload = core.callsOf("saveTunnel").single().payload
        assertEquals("dynamic", savePayload["mode"]!!.jsonPrimitive.content)
        assertEquals(1080, savePayload["listenPort"]!!.jsonPrimitive.int)
        assertTrue(savePayload["autoStart"]!!.jsonPrimitive.boolean)
        assertEquals(TunnelStatusValue.STOPPED, store.state.value.tunnels.single().status)

        // Toggle stopped -> startTunnel
        store.toggleTunnel(store.state.value.tunnels.single())
        advanceUntilIdle()
        assertEquals("t1", core.callsOf("startTunnel").single().payload["id"]!!.jsonPrimitive.content)
        assertEquals(TunnelStatusValue.RUNNING, store.state.value.tunnels.single().status)
        assertEquals(1, store.runningCount.value)

        // stopAll stops active tunnels and resets runningCount to 0
        store.stopAll()
        advanceUntilIdle()
        assertEquals(0, store.runningCount.value)
        assertEquals("t1", core.callsOf("stopTunnel").single().payload["id"]!!.jsonPrimitive.content)
        assertEquals(TunnelStatusValue.STOPPED, store.state.value.tunnels.single().status)

        // Delete
        store.deleteTunnel("t1")
        advanceUntilIdle()
        assertEquals("t1", core.callsOf("deleteTunnel").single().payload["id"]!!.jsonPrimitive.content)
        assertTrue(store.state.value.tunnels.isEmpty())
        assertEquals(listOf("已保存隧道", "已启动", "已删除隧道"), toasts)
    }

    @Test
    fun liveTunnelStatusEventsUpdateUnlockedStateAndParseFromBatch() = runTest(UnconfinedTestDispatcher()) {
        core.respond("listTunnels", listJson)
        val store = newStore()
        store.onVaultUnlocked()
        advanceUntilIdle()

        val rawBatch = """[{"type":"tunnel:status","tunnel":{"id":"t1","serverId":"s1","name":"Web","mode":"local","listenPort":8080,"targetHost":"127.0.0.1","targetPort":80,"status":"running","listenAddr":"127.0.0.1:8080","targetAddr":"127.0.0.1:80","activeConns":3}}]"""
        val parsed = parseEventBatch(rawBatch)
        assertEquals(1, parsed.size)
        val ev = parsed.single() as CoreEvent.TunnelStatus
        assertEquals("running", ev.tunnel.status)
        assertEquals(3, ev.tunnel.activeConns)

        core.emit(ev)
        advanceUntilIdle()
        assertEquals(TunnelStatusValue.RUNNING, store.state.value.tunnels.single().status)
        assertEquals(3, store.state.value.tunnels.single().activeConns)

        // After vault lock, late events are ignored
        store.onVaultLocked()
        advanceUntilIdle()
        core.emit(CoreEvent.TunnelStatus(TunnelView(id = "t1", status = TunnelStatusValue.RUNNING)))
        advanceUntilIdle()
        assertTrue(store.state.value.tunnels.isEmpty())
    }
}
