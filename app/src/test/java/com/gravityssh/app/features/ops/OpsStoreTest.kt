package com.gravityssh.app.features.ops

import com.gravityssh.app.FakeCoreBridgeClient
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class OpsStoreTest {
    private val core = FakeCoreBridgeClient()
    private val toaster = Toaster()

    private fun TestScope.newStore() =
        OpsStore(core, backgroundScope + UnconfinedTestDispatcher(testScheduler), toaster)

    private fun TestScope.collectToasts(): MutableList<String> {
        val out = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            toaster.events.collect { out += it }
        }
        return out
    }

    private val snapJson = """
        {
          "ports":[{"proto":"tcp","localAddr":"0.0.0.0","port":22,"pid":901,"process":"sshd"}],
          "processes":[{"pid":2048,"user":"root","cpuPercent":12.5,"memPercent":3.2,"command":"nginx"}],
          "containers":[{"id":"abcdef123456","name":"web","image":"nginx:alpine","state":"running","status":"Up 2 hours","ports":"80/tcp"}],
          "dockerAvailable":true,
          "collectedAt":"2026-12-07T06:00:00Z"
        }
    """.trimIndent()

    @Test
    fun inspectKillDockerActionLogsAndVaultLock() = runTest(UnconfinedTestDispatcher()) {
        core.respond("opsInspect", snapJson)
        core.respond("opsKillProcess")
        core.respond("opsDockerAction")
        core.respond("opsDockerLogs", "\"line1\\nline2\"")

        val toasts = collectToasts()
        val store = newStore()

        store.inspect("sess-1")
        advanceUntilIdle()
        val snap = store.state.value.snapshots["sess-1"]!!
        assertEquals(1, snap.ports.size)
        assertEquals(22, snap.ports.single().port)
        assertEquals(2048, snap.processes.single().pid)
        assertEquals("web", snap.containers.single().name)
        assertTrue(snap.dockerAvailable)

        // Kill process -> sends RPC and refreshes "processes"
        var killOk: Boolean? = null
        store.killProcess("sess-1", 2048, force = false) { killOk = it }
        advanceUntilIdle()
        assertEquals(true, killOk)
        val killPayload = core.callsOf("opsKillProcess").single().payload
        assertEquals("sess-1", killPayload["sessionId"]!!.jsonPrimitive.content)
        assertEquals(2048, killPayload["pid"]!!.jsonPrimitive.int)
        assertFalse(killPayload["force"]!!.jsonPrimitive.boolean)
        assertEquals("processes", core.callsOf("opsInspect").last().payload["section"]!!.jsonPrimitive.content)

        // Docker restart -> sends RPC and refreshes "docker"
        var dockerOk: Boolean? = null
        store.dockerAction("sess-1", "abcdef123456", "restart") { dockerOk = it }
        advanceUntilIdle()
        assertEquals(true, dockerOk)
        val dockerPayload = core.callsOf("opsDockerAction").single().payload
        assertEquals("abcdef123456", dockerPayload["containerId"]!!.jsonPrimitive.content)
        assertEquals("restart", dockerPayload["action"]!!.jsonPrimitive.content)
        assertEquals("docker", core.callsOf("opsInspect").last().payload["section"]!!.jsonPrimitive.content)

        // Docker logs
        store.loadDockerLogs("sess-1", "abcdef123456", "web", tail = 120)
        advanceUntilIdle()
        assertEquals("web", store.state.value.logsTitle)
        assertEquals("line1\nline2", store.state.value.logsContent)
        assertFalse(store.state.value.logsLoading)
        store.dismissLogs()
        assertNull(store.state.value.logsTitle)
        assertNull(store.state.value.logsContent)

        assertEquals(listOf("已结束进程 2048", "操作完成"), toasts)

        // Vault lock clears cached snapshots
        store.onVaultLocked()
        advanceUntilIdle()
        assertTrue(store.state.value.snapshots.isEmpty())
    }
}
