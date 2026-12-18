package com.ssh1001.app.features.hosts

import com.ssh1001.app.FakeCoreBridgeClient
import com.ssh1001.app.core.JumpMode
import com.ssh1001.app.core.ServerLatencyResult
import com.ssh1001.app.core.ServerSaveRequest
import com.ssh1001.app.core.ServerView
import com.ssh1001.app.features.keys.KeysStore
import com.ssh1001.app.shared.Toaster
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.plus
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HostsStoreTest {
    private val core = FakeCoreBridgeClient()
    private val toaster = Toaster()

    private fun TestScope.newStore() =
        HostsStore(core, backgroundScope + UnconfinedTestDispatcher(testScheduler), toaster)

    private fun TestScope.collectToasts(): MutableList<String> {
        val out = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { toaster.events.collect { out += it } }
        return out
    }

    private val listJson = """[{"id":"a","name":"A","host":"h","hasPassword":true}]"""

    @Test
    fun refreshLoadsServers() = runTest(UnconfinedTestDispatcher()) {
        core.respond("listServers", listJson)
        val store = newStore()
        store.refresh()
        assertEquals(listOf("a"), store.state.value.servers.map { it.id })
        assertFalse(store.state.value.loading)
    }

    @Test
    fun unlockRefreshesAndLockClears() = runTest(UnconfinedTestDispatcher()) {
        core.respond("listServers", listJson)
        val store = newStore()
        store.onVaultUnlocked()
        assertEquals(1, store.state.value.servers.size)
        store.onVaultLocked()
        assertTrue(store.state.value.servers.isEmpty())
        assertNull(store.state.value.sshCache)
    }

    @Test
    fun saveServerSendsRequestToastsAndRefreshes() = runTest(UnconfinedTestDispatcher()) {
        core.respond("saveServer", """{"id":"a","name":"A"}""")
        core.respond("listServers", listJson)
        val toasts = collectToasts()
        val store = newStore()
        var ok: Boolean? = null
        store.saveServer(ServerSaveRequest(name = "A", host = "h", keepExistingPassword = true)) { ok = it }
        assertEquals(true, ok)
        assertEquals(listOf("已保存主机 A"), toasts)
        val payload = core.callsOf("saveServer").single().payload
        assertEquals("h", payload["host"]!!.jsonPrimitive.content)
        assertEquals("true", payload["keepExistingPassword"]!!.jsonPrimitive.content)
        assertEquals(1, core.callsOf("listServers").size)
        assertEquals(1, store.state.value.servers.size)
    }

    @Test
    fun saveServerFailureReportsFalse() = runTest(UnconfinedTestDispatcher()) {
        core.fail("saveServer", "名称重复")
        val toasts = collectToasts()
        val store = newStore()
        var ok: Boolean? = null
        store.saveServer(ServerSaveRequest(host = "h")) { ok = it }
        assertEquals(false, ok)
        assertEquals(listOf("保存失败: 名称重复"), toasts)
        assertTrue(core.callsOf("listServers").isEmpty())
    }

    @Test
    fun deleteServerSendsIdAndRefreshes() = runTest(UnconfinedTestDispatcher()) {
        core.respond("deleteServer")
        core.respond("listServers", "[]")
        val toasts = collectToasts()
        val store = newStore()
        var mutatedCount = 0
        store.onMutated = { mutatedCount++ }
        store.deleteServer("a")
        assertEquals("a", core.callsOf("deleteServer").single().payload["id"]!!.jsonPrimitive.content)
        assertEquals(listOf("已删除主机"), toasts)
        assertEquals(1, core.callsOf("listServers").size)
        assertEquals(1, mutatedCount)
    }

    @Test
    fun deleteServerRefreshesKeysStoreToClearUsageCountAndAllowKeyDelete() = runTest(UnconfinedTestDispatcher()) {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val keysStore = KeysStore(core, backgroundScope + dispatcher, toaster)
        val hostsStore = newStore()
        hostsStore.onMutated = { keysStore.refresh() }

        core.respond(
            "listSSHKeys",
            """[{"id":"k1","name":"k1","keyType":"ed25519","fingerprint":"SHA256:x","publicKey":"ssh-ed25519 AAA","usageCount":1}]"""
        )
        keysStore.refresh()
        assertEquals(1, keysStore.state.value.keys.single().usageCount)

        core.respond("deleteServer")
        core.respond("listServers", "[]")
        core.respond(
            "listSSHKeys",
            """[{"id":"k1","name":"k1","keyType":"ed25519","fingerprint":"SHA256:x","publicKey":"ssh-ed25519 AAA","usageCount":0}]"""
        )
        hostsStore.deleteServer("srv-1")
        assertEquals(0, keysStore.state.value.keys.single().usageCount)

        core.respond("deleteSSHKey", "true")
        keysStore.delete("k1")
        assertTrue(keysStore.state.value.keys.isEmpty())
    }

    @Test
    fun testConnectionReturnsMessageOrError() = runTest(UnconfinedTestDispatcher()) {
        core.respond("testServerConnection", "\"连接成功\"")
        val store = newStore()
        assertEquals("连接成功", store.testConnection(ServerSaveRequest(host = "h")).getOrThrow())
        core.fail("testServerConnection", "超时")
        assertEquals("超时", store.testConnection(ServerSaveRequest(host = "h")).exceptionOrNull()?.message)
    }

    @Test
    fun sshCacheLoadAndClearHost() = runTest(UnconfinedTestDispatcher()) {
        core.respond("getSSHCacheInfo", """{"count":1,"knownHostCount":2}""")
        core.respond("clearSSHHostCache", """{"removed":1}""")
        val toasts = collectToasts()
        val store = newStore()
        store.loadSshCache()
        assertEquals(2, store.state.value.sshCache?.knownHostCount)
        store.clearHostKey("h", 22)
        val p = core.callsOf("clearSSHHostCache").single().payload
        assertEquals("h", p["host"]!!.jsonPrimitive.content)
        assertEquals("22", p["port"]!!.jsonPrimitive.content)
        assertEquals(listOf("已清除主机指纹"), toasts)
    }

    @Test
    fun clearHostNotFoundToast() = runTest(UnconfinedTestDispatcher()) {
        core.respond("clearSSHHostCache", """{"removed":0,"removedKnownHosts":0}""")
        core.respond("getSSHCacheInfo", "{}")
        val toasts = collectToasts()
        newStore().clearHostKey("h", 22)
        assertEquals(listOf("未找到主机指纹"), toasts)
    }

    @Test
    fun deleteKnownHostAndClearAll() = runTest(UnconfinedTestDispatcher()) {
        core.respond("deleteKnownHostKey")
        core.respond("clearAllSSHCache", """{"removed":2,"removedKnownHosts":2}""")
        core.respond("getSSHCacheInfo", "{}")
        val toasts = collectToasts()
        val store = newStore()
        var mutatedCount = 0
        store.onMutated = { mutatedCount++ }
        store.deleteKnownHostKey("h:22")
        assertEquals("h:22", core.callsOf("deleteKnownHostKey").single().payload["hostPort"]!!.jsonPrimitive.content)
        store.clearAllKnownHosts()
        assertEquals(listOf("已清除 h:22", "已清除 2 条主机指纹"), toasts)
        assertEquals(0, mutatedCount)
    }

    @Test
    fun draftKeepsExistingPasswordOnlyWhenUntouched() {
        val view = ServerView(id = "a", host = "h", hasPassword = true)
        val draft = view.toDraft()
        assertEquals("", draft.password)
        val untouched = draft.toSaveRequest()
        assertTrue(untouched.keepExistingPassword)
        assertEquals("", untouched.password)
        val changed = draft.copy(password = "x").toSaveRequest()
        assertFalse(changed.keepExistingPassword)
        assertEquals("x", changed.password)
    }

    @Test
    fun jumpCycleDetection() {
        val a = ServerView(id = "a", jumpHost = com.ssh1001.app.core.JumpHostView(mode = JumpMode.SERVER, serverId = "b"))
        val b = ServerView(id = "b")
        assertTrue(ServerRules.wouldCreateJumpCycle("b", "a", listOf(a, b)))
        assertFalse(ServerRules.wouldCreateJumpCycle("a", "b", listOf(a, b)))
        assertTrue(ServerRules.wouldCreateJumpCycle("a", "a", listOf(a, b)))
    }

    @Test
    fun probeLatencyPopulatesLatenciesAndClearsOnLock() = runTest(UnconfinedTestDispatcher()) {
        core.respond(
            "probeServersLatency",
            """
            [
              {"serverId":"a","reachable":true,"latencyMs":38,"checkedAt":"2026-12-07T06:00:00Z"},
              {"serverId":"b","reachable":false,"latencyMs":0,"checkedAt":"2026-12-07T06:00:00Z","error":"timeout"}
            ]
            """.trimIndent()
        )
        val store = newStore()
        store.probeLatency()
        advanceUntilIdle()

        assertFalse(store.state.value.probingLatency)
        val latA = store.state.value.latencies["a"]!!
        val latB = store.state.value.latencies["b"]!!
        assertTrue(latA.reachable)
        assertEquals(38L, latA.latencyMs)
        assertEquals("38ms", formatLatencyBadgeText(latA))
        assertFalse(latB.reachable)
        assertEquals("超时", formatLatencyBadgeText(latB))

        store.onVaultLocked()
        advanceUntilIdle()
        assertTrue(store.state.value.latencies.isEmpty())
    }

    @Test
    fun tmuxFieldsRoundTripThroughDraftEditorAndSaveRequest() {
        val view = ServerView(
            id = "srv-tmux",
            host = "10.0.0.5",
            tmuxAutoAttach = false,
            tmuxSessionName = ""
        )
        var tmuxAutoAttach = view.toDraft().tmuxAutoAttach
        var tmuxSessionName = view.toDraft().tmuxSessionName
        assertFalse(tmuxAutoAttach)
        assertEquals("", tmuxSessionName)

        // Simulate ServerEditorSheet rememberSaveable state + updateDraft()
        val updateDraft: (ServerDraft) -> Unit = { next ->
            tmuxAutoAttach = next.tmuxAutoAttach
            tmuxSessionName = next.tmuxSessionName
        }
        val currentDraft = {
            view.toDraft().copy(
                tmuxAutoAttach = tmuxAutoAttach,
                tmuxSessionName = tmuxSessionName
            )
        }
        updateDraft(currentDraft().copy(tmuxAutoAttach = true))
        updateDraft(currentDraft().copy(tmuxSessionName = "prod_ops"))

        val saveReq = currentDraft().toSaveRequest()
        assertTrue(saveReq.tmuxAutoAttach)
        assertEquals("prod_ops", saveReq.tmuxSessionName)

        val editorSrc = sequenceOf(
            java.io.File("src/main/java/com/ssh1001/app/features/hosts/ServerEditorSheet.kt"),
            java.io.File("app/src/main/java/com/ssh1001/app/features/hosts/ServerEditorSheet.kt")
        ).first { it.isFile }.readText()
        assertTrue(editorSrc.contains("var tmuxAutoAttach by rememberSaveable(draftKey)"))
        assertTrue(editorSrc.contains("var tmuxSessionName by rememberSaveable(draftKey)"))
        assertTrue(editorSrc.contains("tmuxAutoAttach = next.tmuxAutoAttach"))
        assertTrue(editorSrc.contains("tmuxSessionName = next.tmuxSessionName"))
    }
}
