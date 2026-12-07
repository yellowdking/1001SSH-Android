package com.gravityssh.app.features.tools

import com.gravityssh.app.FakeCoreBridgeClient
import com.gravityssh.app.core.BuiltinTemplate
import com.gravityssh.app.core.CommandShortcut
import com.gravityssh.app.core.CoreEvent
import com.gravityssh.app.shared.Toaster
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ToolsStoreTest {
    private val core = FakeCoreBridgeClient()
    private val toaster = Toaster()
    private val scope = TestScope(UnconfinedTestDispatcher())
    private val toasts = mutableListOf<String>()
    private val store: ToolsStore

    init {
        scope.launch { toaster.events.collect { toasts += it } }
        store = ToolsStore(core, scope, toaster)
    }

    private fun scJson(id: String, name: String, pinned: Boolean = false) =
        """{"id":"$id","name":"$name","command":"ls","pinned":$pinned}"""

    private fun tplJson(id: String, name: String) =
        """{"id":"$id","name":"$name","command":"uptime"}"""

    private fun recJson(id: String) = """{"id":"$id","command":"ls","serverName":"n"}"""

    @Test
    fun refreshLoadsAllLists() {
        core.respond("listShortcuts", "[${scJson("s1", "a")}]")
        core.respond("listOpsTemplates", "[${tplJson("t1", "x")}]")
        core.respond("listCommandHistory", "[${recJson("h1")},${recJson("h2")}]")
        store.refresh()
        val s = store.state.value
        assertEquals(listOf("s1"), s.shortcuts.map { it.id })
        assertEquals(listOf("t1"), s.templates.map { it.id })
        assertEquals(listOf("h1", "h2"), s.history.map { it.id })
        assertEquals("", core.callsOf("listCommandHistory").single().payload["serverId"]!!.jsonPrimitive.content)
        assertEquals(200, core.callsOf("listCommandHistory").single().payload["limit"]!!.jsonPrimitive.int)
        assertFalse(s.loading)
    }

    @Test
    fun saveShortcutSendsFieldsAndUpserts() {
        core.respond("saveShortcut", scJson("s1", "new", pinned = true))
        store.saveShortcut(CommandShortcut(name = "new", command = "ls", autoExecute = true, pinned = true))
        val p = core.callsOf("saveShortcut").single().payload
        assertEquals("new", p["name"]!!.jsonPrimitive.content)
        assertEquals("ls", p["command"]!!.jsonPrimitive.content)
        assertEquals(true, p["autoExecute"]!!.jsonPrimitive.boolean)
        assertEquals(true, p["pinned"]!!.jsonPrimitive.boolean)
        assertEquals(listOf("s1"), store.state.value.shortcuts.map { it.id })
        assertEquals(listOf("已保存快捷命令 new"), toasts)
    }

    @Test
    fun saveShortcutFailureToasts() {
        core.fail("saveShortcut", "x")
        store.saveShortcut(CommandShortcut(name = "n", command = "c"))
        assertTrue(store.state.value.shortcuts.isEmpty())
        assertEquals(listOf("保存失败: x"), toasts)
    }

    @Test
    fun deleteShortcutRemoves() {
        core.respond("listShortcuts", "[${scJson("s1", "a")},${scJson("s2", "b")}]")
        core.respond("listOpsTemplates", "[]")
        core.respond("listCommandHistory", "[]")
        store.refresh()
        core.respond("deleteShortcut", "true")
        store.deleteShortcut("s1")
        assertEquals("s1", core.callsOf("deleteShortcut").single().payload["id"]!!.jsonPrimitive.content)
        assertEquals(listOf("s2"), store.state.value.shortcuts.map { it.id })
        assertEquals(listOf("已删除快捷命令"), toasts)
    }

    @Test
    fun runShortcutPayload() {
        core.respond("runShortcut", "true")
        core.respond("listShortcuts", "[]")
        store.runShortcut("sess", "s1", true)
        val p = core.callsOf("runShortcut").single().payload
        assertEquals("sess", p["sessionId"]!!.jsonPrimitive.content)
        assertEquals("s1", p["shortcutId"]!!.jsonPrimitive.content)
        assertEquals(true, p["execute"]!!.jsonPrimitive.boolean)
    }

    @Test
    fun runShortcutFailureToasts() {
        core.fail("runShortcut", "无会话")
        store.runShortcut("sess", "s1", false)
        assertEquals(listOf("无会话"), toasts)
    }

    @Test
    fun runCommandWritesToPty() {
        assertTrue(store.runCommand("s", "ls -l", true))
        assertEquals("s", core.writes.single().first)
        assertEquals("ls -l\r", String(core.writes.single().second))
    }

    @Test
    fun runCommandFillOnlyRefusesMultiline() {
        assertFalse(store.runCommand("s", "a\nb", false))
        assertTrue(core.writes.isEmpty())
        assertEquals(1, toasts.size)
        assertTrue(store.runCommand("s", "a", false))
        assertEquals("a", String(core.writes.single().second))
    }

    @Test
    fun runCommandMultilineExecuteJoinsWithCr() {
        assertTrue(store.runCommand("s", "a\nb\n", true))
        assertEquals("a\rb\r", String(core.writes.single().second))
    }

    @Test
    fun runCommandWithoutSessionToasts() {
        assertFalse(store.runCommand("", "ls", true))
        assertTrue(core.writes.isEmpty())
        assertEquals(1, toasts.size)
    }

    @Test
    fun templateSaveDeleteAndPresets() {
        core.respond("saveOpsTemplate", tplJson("t1", "x"))
        store.saveTemplate(BuiltinTemplate(name = "x", command = "uptime"))
        val p = core.callsOf("saveOpsTemplate").single().payload
        assertEquals("x", p["name"]!!.jsonPrimitive.content)
        assertEquals("uptime", p["command"]!!.jsonPrimitive.content)
        assertEquals(listOf("t1"), store.state.value.templates.map { it.id })

        core.respond("deleteOpsTemplate", "true")
        store.deleteTemplate("t1")
        assertTrue(store.state.value.templates.isEmpty())

        core.respond("loadPresetTemplates", """{"added":3,"skipped":1,"templates":[]}""")
        core.respond("listOpsTemplates", "[${tplJson("t2", "p")}]")
        store.loadPresetTemplates()
        assertEquals(listOf("t2"), store.state.value.templates.map { it.id })
        assertEquals(
            listOf("已保存运维模板 x", "已删除运维模板", "预置模板加载完成：新增 3 项，跳过 1 项"),
            toasts
        )
    }

    @Test
    fun historyClearAndDelete() {
        core.respond("listCommandHistory", "[${recJson("h1")},${recJson("h2")}]")
        store.refreshHistory("srv")
        assertEquals("srv", core.callsOf("listCommandHistory").last().payload["serverId"]!!.jsonPrimitive.content)
        core.respond("deleteHistoryEntry", "true")
        store.deleteHistory("h1")
        assertEquals(listOf("h2"), store.state.value.history.map { it.id })

        core.respond("clearHistory", "true")
        store.clearHistory()
        assertEquals("", core.callsOf("clearHistory").single().payload["serverId"]!!.jsonPrimitive.content)
        assertTrue(store.state.value.history.isEmpty())
        assertEquals(listOf("已清空命令历史"), toasts)
    }

    @Test
    fun historyUpdatedEventRefreshesDebounced() = runBlocking<Unit> {
        core.respond("listCommandHistory", "[${recJson("h1")}]")
        core.emit(CoreEvent.HistoryUpdated("a"))
        core.emit(CoreEvent.HistoryUpdated("a"))
        scope.testScheduler.advanceUntilIdle()
        assertEquals(1, core.callsOf("listCommandHistory").size)
        assertEquals(listOf("h1"), store.state.value.history.map { it.id })
    }

    @Test
    fun vaultLockClearsState() {
        core.respond("listShortcuts", "[${scJson("s1", "a")}]")
        core.respond("listOpsTemplates", "[]")
        core.respond("listCommandHistory", "[]")
        store.onVaultUnlocked()
        assertEquals(1, store.state.value.shortcuts.size)
        store.onVaultLocked()
        assertTrue(store.state.value.shortcuts.isEmpty())
    }

    @Test
    fun sshPortTemplateHelpers() {
        assertTrue(isSshPortTemplate(BuiltinTemplate(presetId = "tpl-ssh-port")))
        assertTrue(isSshPortTemplate(BuiltinTemplate(command = "x $SSH_PORT_PLACEHOLDER")))
        assertFalse(isSshPortTemplate(BuiltinTemplate(command = "ls")))
        assertEquals("x 2222", resolveSshPortCommand("x $SSH_PORT_PLACEHOLDER", 2222))
    }
}
