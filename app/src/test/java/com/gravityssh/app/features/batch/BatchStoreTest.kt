package com.gravityssh.app.features.batch

import com.gravityssh.app.FakeCoreBridgeClient
import com.gravityssh.app.core.ServerView
import com.gravityssh.app.shared.Toaster
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BatchStoreTest {
    private val core = FakeCoreBridgeClient()
    private val toaster = Toaster()

    private fun TestScope.newStore() =
        BatchStore(core, backgroundScope + UnconfinedTestDispatcher(testScheduler), toaster)

    private fun TestScope.collectToasts(): MutableList<String> {
        val out = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            toaster.events.collect { out += it }
        }
        return out
    }

    @Test
    fun selectionGroupFilterExecuteAndVaultLock() = runTest(UnconfinedTestDispatcher()) {
        core.respond(
            "batchExecServers",
            """
            [
              {"serverId":"s1","serverName":"A","host":"10.0.0.1","ok":true,"exitCode":0,"durationMs":42,"output":"up"},
              {"serverId":"s2","serverName":"B","host":"10.0.0.2","ok":false,"exitCode":1,"durationMs":90,"output":"","error":"timeout"}
            ]
            """.trimIndent()
        )
        val toasts = collectToasts()
        val store = newStore()
        val servers = listOf(
            ServerView(id = "s1", name = "A", group = "prod"),
            ServerView(id = "s2", name = "B", group = "prod"),
            ServerView(id = "s3", name = "C", group = "dev")
        )

        // Validation guards
        store.execute()
        advanceUntilIdle()
        assertEquals(listOf("请选择主机"), toasts)

        store.setGroup("prod")
        store.selectAll(servers)
        assertEquals(setOf("s1", "s2"), store.state.value.selectedServerIds)

        store.execute()
        advanceUntilIdle()
        assertEquals("请输入命令", toasts.last())

        store.setCommand("uptime")
        store.execute(timeoutSec = 25)
        advanceUntilIdle()

        assertFalse(store.state.value.running)
        assertEquals(2, store.state.value.results.size)
        assertTrue(store.state.value.results[0].ok)
        assertEquals(42L, store.state.value.results[0].durationMs)
        assertFalse(store.state.value.results[1].ok)
        assertEquals("完成 1/2", toasts.last())

        val payload = core.callsOf("batchExecServers").single().payload
        assertEquals("uptime", payload["command"]!!.jsonPrimitive.content)
        assertEquals(25, payload["timeoutSec"]!!.jsonPrimitive.int)
        assertEquals(listOf("s1", "s2"), payload["serverIds"]!!.jsonArray.map { it.jsonPrimitive.content })

        // Vault lock resets selection, command & results
        store.onVaultLocked()
        advanceUntilIdle()
        assertTrue(store.state.value.selectedServerIds.isEmpty())
        assertEquals("", store.state.value.command)
        assertTrue(store.state.value.results.isEmpty())
    }
}
