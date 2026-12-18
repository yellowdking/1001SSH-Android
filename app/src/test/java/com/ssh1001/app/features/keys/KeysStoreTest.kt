package com.ssh1001.app.features.keys

import com.ssh1001.app.FakeCoreBridgeClient
import com.ssh1001.app.shared.Toaster
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class KeysStoreTest {
    private val core = FakeCoreBridgeClient()
    private val toaster = Toaster()
    private val scope = TestScope(UnconfinedTestDispatcher())
    private val toasts = mutableListOf<String>()
    private val store: KeysStore

    init {
        scope.launch { toaster.events.collect { toasts += it } }
        store = KeysStore(core, scope, toaster)
    }

    private fun keyJson(id: String, name: String) =
        """{"id":"$id","name":"$name","keyType":"ed25519","fingerprint":"SHA256:x","publicKey":"ssh-ed25519 AAA"}"""

    @Test
    fun refreshLoadsKeys() {
        core.respond("listSSHKeys", "[${keyJson("k1", "a")},${keyJson("k2", "b")}]")
        store.refresh()
        assertEquals(listOf("k1", "k2"), store.state.value.keys.map { it.id })
        assertFalse(store.state.value.loading)
    }

    @Test
    fun refreshFailureToasts() {
        core.fail("listSSHKeys", "boom")
        store.refresh()
        assertTrue(store.state.value.keys.isEmpty())
        assertEquals(listOf("加载密钥失败: boom"), toasts)
    }

    @Test
    fun generateSendsPayloadAndUpdatesState() {
        core.respond("generateSSHKey", keyJson("k1", "mykey"))
        var ok: Boolean? = null
        store.generate("  mykey\n", "rsa", "pw", "me@x") { ok = it }
        val p = core.callsOf("generateSSHKey").single().payload
        assertEquals("mykey", p["name"]!!.jsonPrimitive.content)
        assertEquals("rsa", p["algorithm"]!!.jsonPrimitive.content)
        assertEquals("pw", p["passphrase"]!!.jsonPrimitive.content)
        assertEquals("me@x", p["comment"]!!.jsonPrimitive.content)
        assertEquals(true, ok)
        assertEquals(listOf("k1"), store.state.value.keys.map { it.id })
        assertEquals(listOf("已生成密钥 mykey"), toasts)
    }

    @Test
    fun generateFailureReportsFalse() {
        core.fail("generateSSHKey", "bad")
        var ok: Boolean? = null
        store.generate("", "ed25519", "", "") { ok = it }
        assertEquals(false, ok)
        assertEquals(listOf("生成密钥失败: bad"), toasts)
    }

    @Test
    fun importSendsPemContent() {
        core.respond("importSSHKey", keyJson("k9", "imp"))
        var ok: Boolean? = null
        store.import("imp", "PEMDATA", "pp", "c") { ok = it }
        val p = core.callsOf("importSSHKey").single().payload
        assertEquals("PEMDATA", p["pemContent"]!!.jsonPrimitive.content)
        assertEquals("imp", p["name"]!!.jsonPrimitive.content)
        assertEquals("pp", p["passphrase"]!!.jsonPrimitive.content)
        assertEquals(true, ok)
        assertEquals(listOf("已导入密钥 imp"), toasts)
    }

    @Test
    fun renameReplacesExistingKey() {
        core.respond("listSSHKeys", "[${keyJson("k1", "a")}]")
        store.refresh()
        core.respond("renameSSHKey", keyJson("k1", "z"))
        store.rename("k1", "z")
        val p = core.callsOf("renameSSHKey").single().payload
        assertEquals("k1", p["id"]!!.jsonPrimitive.content)
        assertEquals("z", p["name"]!!.jsonPrimitive.content)
        assertEquals(listOf("z"), store.state.value.keys.map { it.name })
        assertEquals(listOf("已重命名"), toasts)
    }

    @Test
    fun deleteRemovesKey() {
        core.respond("listSSHKeys", "[${keyJson("k1", "a")},${keyJson("k2", "b")}]")
        store.refresh()
        core.respond("deleteSSHKey", "true")
        store.delete("k1")
        assertEquals("k1", core.callsOf("deleteSSHKey").single().payload["id"]!!.jsonPrimitive.content)
        assertEquals(listOf("k2"), store.state.value.keys.map { it.id })
        assertEquals(listOf("已删除密钥"), toasts)
    }

    @Test
    fun deployPayloadAndResult() = runBlocking<Unit> {
        core.respond(
            "deploySSHKey",
            """[{"serverId":"s1","serverName":"n","ok":true,"message":"done"}]"""
        )
        core.respond("listSSHKeys", "[]")
        val res = store.deploy("k1", listOf("s1", "s2"), newPort = 2222, clearOldKeys = true)
        val p = core.callsOf("deploySSHKey").single().payload
        assertEquals("k1", p["keyId"]!!.jsonPrimitive.content)
        assertEquals(listOf("s1", "s2"), p["serverIds"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals(2222, p["newPort"]!!.jsonPrimitive.int)
        assertEquals(true, p["clearOldKeys"]!!.jsonPrimitive.boolean)
        assertEquals(1, res.getOrThrow().size)
        assertTrue(res.getOrThrow()[0].ok)
        assertFalse(store.state.value.deploying)
        assertEquals(1, core.callsOf("listSSHKeys").size)
    }

    @Test
    fun deployFailureIsResultFailure() = runBlocking<Unit> {
        core.fail("deploySSHKey", "nope")
        val res = store.deploy("k1", listOf("s1"))
        assertTrue(res.isFailure)
        assertEquals("nope", res.exceptionOrNull()?.message)
        assertFalse(store.state.value.deploying)
    }

    @Test
    fun vaultLockClearsState() {
        core.respond("listSSHKeys", "[${keyJson("k1", "a")}]")
        store.onVaultUnlocked()
        assertEquals(1, store.state.value.keys.size)
        store.onVaultLocked()
        assertTrue(store.state.value.keys.isEmpty())
    }

    @Test
    fun vaultLockDiscardsStaleListResponseAndKeepsClearedState() = kotlinx.coroutines.test.runTest(UnconfinedTestDispatcher()) {
        val gate = kotlinx.coroutines.CompletableDeferred<String>()
        val gatedCore = FakeCoreBridgeClient()
        gatedCore.respondSuspend("listSSHKeys") {
            com.ssh1001.app.core.RpcResult(
                ok = true,
                data = com.ssh1001.app.core.CoreJson.json.parseToJsonElement(gate.await())
            )
        }
        val gatedStore = KeysStore(gatedCore, this, toaster)
        gatedStore.refresh()
        gatedStore.onVaultLocked()
        gate.complete("[${keyJson("k1", "stale")}]")
        assertTrue(gatedStore.state.value.keys.isEmpty())
        assertFalse(gatedStore.state.value.loading)
    }

    @Test
    fun keyNameHelpers() {
        assertEquals("a b", sanitizeSshKeyName(" a\tb\n"))
        assertEquals("id_rsa", suggestImportedKeyName("/x/y/id_rsa.pem"))
        assertEquals("", suggestImportedKeyName(".."))
    }
}
