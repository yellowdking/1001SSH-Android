package com.gravityssh.app.features.sync

import com.gravityssh.app.FakeCoreBridgeClient
import com.gravityssh.app.core.CoreEvent
import com.gravityssh.app.core.CoreJson
import com.gravityssh.app.core.RpcResult
import com.gravityssh.app.core.SyncFlowStatus
import com.gravityssh.app.core.SyncInboxItem
import com.gravityssh.app.core.SyncReceivePreview
import com.gravityssh.app.shared.Toaster
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SyncStoreTest {

    private val summaryJson =
        """{"mode":"merge","serversAdded":2,"serversUpdated":1,"keysAdded":0,"keysUpdated":0,"shortcutsAdded":3,"shortcutsUpdated":0,"templatesAdded":0,"templatesUpdated":0}"""

    @Test
    fun flowStateStringsMapToStages() {
        assertEquals(SyncFlowStage.WAITING_PEER, mapSyncFlowStage("waiting_peer"))
        assertEquals(SyncFlowStage.AWAITING_SAS_INPUT, mapSyncFlowStage("awaiting_sas_input"))
        assertEquals(SyncFlowStage.AWAITING_SAS_CONFIRM, mapSyncFlowStage("awaiting_sas_confirm"))
        assertEquals(SyncFlowStage.TRANSFERRING, mapSyncFlowStage("transferring"))
        assertEquals(SyncFlowStage.READY_PREVIEW, mapSyncFlowStage("ready_preview"))
        assertEquals(SyncFlowStage.COMPLETED, mapSyncFlowStage("completed"))
        assertEquals(SyncFlowStage.ERROR, mapSyncFlowStage("error"))
        assertEquals(SyncFlowStage.IDLE, mapSyncFlowStage("cancelled"))
        assertEquals(SyncFlowStage.IDLE, mapSyncFlowStage(""))
    }

    @Test
    fun flowEventsUpdateState() = runTest(UnconfinedTestDispatcher()) {
        val fake = FakeCoreBridgeClient()
        val store = SyncStore(fake, backgroundScope, Toaster())
        store.onVaultUnlocked()

        fake.emit(
            CoreEvent.SyncFlow(
                SyncFlowStatus(
                    sessionId = "s1",
                    purpose = "oneshot",
                    role = "initiator",
                    mode = 2,
                    state = "waiting_peer",
                    roomCode = "ABCD1234",
                    expiresAt = "2030-01-01T00:00:00Z"
                )
            )
        )
        var st = store.state.value
        assertEquals(SyncFlowStage.WAITING_PEER, st.flowStage)
        assertEquals("s1", st.flowSessionId)
        assertEquals("ABCD1234", st.roomCode)
        assertEquals(2, st.flowMode)
        assertEquals(1893456000L, st.expiresAtEpochSec)

        fake.emit(CoreEvent.SyncFlow(SyncFlowStatus(sessionId = "s1", state = "awaiting_sas_confirm", sas = "123456")))
        st = store.state.value
        assertEquals(SyncFlowStage.AWAITING_SAS_CONFIRM, st.flowStage)
        assertEquals("123456", st.sasCode)
        assertEquals("oneshot", st.flowPurpose)

        fake.emit(
            CoreEvent.SyncFlow(
                SyncFlowStatus(
                    sessionId = "s1",
                    state = "ready_preview",
                    preview = SyncReceivePreview(previewId = "p1", serverCount = 4)
                )
            )
        )
        st = store.state.value
        assertEquals(SyncFlowStage.READY_PREVIEW, st.flowStage)
        assertEquals("p1", st.pendingPreview?.previewId)

        fake.emit(CoreEvent.SyncFlow(SyncFlowStatus(sessionId = "s1", state = "cancelled")))
        st = store.state.value
        assertEquals(SyncFlowStage.IDLE, st.flowStage)
        assertNull(st.pendingPreview)
        assertEquals("", st.flowSessionId)
    }

    @Test
    fun errorEventSurfacesMessage() = runTest(UnconfinedTestDispatcher()) {
        val fake = FakeCoreBridgeClient()
        val store = SyncStore(fake, backgroundScope, Toaster())
        store.onVaultUnlocked()
        fake.emit(CoreEvent.SyncFlow(SyncFlowStatus(sessionId = "s2", state = "error", message = "失败#secret")))
        val st = store.state.value
        assertEquals(SyncFlowStage.ERROR, st.flowStage)
        assertEquals("失败", st.errorMessage)
    }

    @Test
    fun inboxEventReplacesItems() = runTest(UnconfinedTestDispatcher()) {
        val fake = FakeCoreBridgeClient()
        val store = SyncStore(fake, backgroundScope, Toaster())
        store.onVaultUnlocked()
        fake.emit(CoreEvent.SyncInbox(listOf(SyncInboxItem(itemId = "i1"), SyncInboxItem(itemId = "i2"))))
        assertEquals(listOf("i1", "i2"), store.state.value.inboxItems.map { it.itemId })
    }

    @Test
    fun applySyncReceiveSetsBusyAndSummary() = runTest(UnconfinedTestDispatcher()) {
        val fake = FakeCoreBridgeClient()
        val toaster = Toaster()
        val toasts = mutableListOf<String>()
        backgroundScope.launch { toaster.events.collect { toasts += it } }
        val store = SyncStore(fake, backgroundScope, toaster)
        store.onVaultUnlocked()
        fake.emit(
            CoreEvent.SyncFlow(
                SyncFlowStatus(
                    sessionId = "s1",
                    state = "ready_preview",
                    preview = SyncReceivePreview(previewId = "p1")
                )
            )
        )

        var busyDuringCall = false
        fake.respondWith("applySyncReceive") {
            busyDuringCall = store.state.value.actionBusy
            RpcResult(ok = true, data = CoreJson.json.parseToJsonElement(summaryJson))
        }
        store.applyPendingPreview("merge")

        val call = fake.callsOf("applySyncReceive").single()
        assertEquals("p1", call.payload["previewId"]?.jsonPrimitive?.content)
        assertEquals("merge", call.payload["mode"]?.jsonPrimitive?.content)
        assertTrue(busyDuringCall)
        val st = store.state.value
        assertFalse(st.actionBusy)
        assertEquals(2, st.lastSummary?.serversAdded)
        assertNull(st.pendingPreview)
        assertEquals(SyncFlowStage.IDLE, st.flowStage)
        assertTrue(toasts.contains("同步导入完成"))
    }

    @Test
    fun applyWithoutPreviewIsNoop() = runTest(UnconfinedTestDispatcher()) {
        val fake = FakeCoreBridgeClient()
        val store = SyncStore(fake, backgroundScope, Toaster())
        store.onVaultUnlocked()
        store.applyPendingPreview("merge")
        assertTrue(fake.callsOf("applySyncReceive").isEmpty())
    }

    @Test
    fun unlockOfficialRelaySendsTrimmedCode() = runTest(UnconfinedTestDispatcher()) {
        val fake = FakeCoreBridgeClient()
        fake.respond("unlockOfficialSyncRelay", """{"mode":"default","officialUnlocked":true}""")
        val store = SyncStore(fake, backgroundScope, Toaster())
        store.onVaultUnlocked()

        var result: Result<Unit>? = null
        store.unlockOfficialRelay("  1001xxbox ") { result = it }

        val call = fake.callsOf("unlockOfficialSyncRelay").single()
        assertEquals("1001xxbox", call.payload["code"]?.jsonPrimitive?.content)
        assertTrue(result?.isSuccess == true)
        assertEquals("default", store.state.value.relay.mode)
        assertTrue(store.state.value.relay.officialUnlocked)
    }

    @Test
    fun unlockOfficialRelayFailureReported() = runTest(UnconfinedTestDispatcher()) {
        val fake = FakeCoreBridgeClient()
        fake.fail("unlockOfficialSyncRelay", "口令错误")
        val store = SyncStore(fake, backgroundScope, Toaster())
        store.onVaultUnlocked()
        var result: Result<Unit>? = null
        store.unlockOfficialRelay("bad") { result = it }
        assertTrue(result?.isFailure == true)
        assertEquals("口令错误", result?.exceptionOrNull()?.message)
        assertEquals("disabled", store.state.value.relay.mode)
    }

    @Test
    fun saveCustomRelayNormalizesInput() = runTest(UnconfinedTestDispatcher()) {
        val fake = FakeCoreBridgeClient()
        fake.respond("setCustomSyncRelay", """{"mode":"custom","endpoint":"https://r.example:1"}""")
        val store = SyncStore(fake, backgroundScope, Toaster())
        store.onVaultUnlocked()
        store.saveCustomRelay("  synctool://relay?v=1\n&u=x #k=abc ")
        val raw = fake.callsOf("setCustomSyncRelay").single().payload["rawUri"]?.jsonPrimitive?.content
        assertEquals("synctool://relay?v=1&u=x#k=abc", raw)
        assertEquals("custom", store.state.value.relay.mode)
    }

    @Test
    fun vaultLockClearsState() = runTest(UnconfinedTestDispatcher()) {
        val fake = FakeCoreBridgeClient()
        fake.respond(
            "getSyncOverview",
            """{"localDeviceId":"d1","localDeviceLabel":"手机","relay":{"mode":"custom"},"pairedDevices":[{"deviceId":"p1","label":"PC"}],"serverCount":5,"keyCount":2,"shortcutCount":7,"templateCount":3,"tunnelCount":4}"""
        )
        val store = SyncStore(fake, backgroundScope, Toaster())
        store.onVaultUnlocked()
        assertEquals("手机", store.state.value.localDeviceLabel)
        assertEquals(1, store.state.value.pairedDevices.size)
        assertEquals(5, store.state.value.serverCount)
        assertEquals(2, store.state.value.keyCount)
        assertEquals(7, store.state.value.shortcutCount)
        assertEquals(4, store.state.value.tunnelCount)
        fake.emit(CoreEvent.SyncInbox(listOf(SyncInboxItem(itemId = "i1"))))
        fake.emit(CoreEvent.SyncFlow(SyncFlowStatus(sessionId = "s1", state = "waiting_peer")))

        store.onVaultLocked()

        assertEquals(SyncUiState(), store.state.value)
        // events after lock are ignored
        fake.emit(CoreEvent.SyncInbox(listOf(SyncInboxItem(itemId = "i9"))))
        fake.emit(CoreEvent.SyncFlow(SyncFlowStatus(sessionId = "s9", state = "waiting_peer")))
        assertTrue(store.state.value.inboxItems.isEmpty())
        assertEquals(SyncFlowStage.IDLE, store.state.value.flowStage)
    }

    @Test
    fun foregroundBackgroundControlsInboxWatch() = runTest(UnconfinedTestDispatcher()) {
        val fake = FakeCoreBridgeClient()
        val store = SyncStore(fake, backgroundScope, Toaster())
        store.onVaultUnlocked()
        assertEquals(1, fake.callsOf("startWatchSyncInbox").size)
        store.onAppBackground()
        assertEquals(1, fake.callsOf("stopWatchSyncInbox").size)
        store.onAppForeground()
        assertEquals(2, fake.callsOf("startWatchSyncInbox").size)
    }

    @Test
    fun cancelFlowSendsSessionId() = runTest(UnconfinedTestDispatcher()) {
        val fake = FakeCoreBridgeClient()
        val store = SyncStore(fake, backgroundScope, Toaster())
        store.onVaultUnlocked()
        fake.emit(CoreEvent.SyncFlow(SyncFlowStatus(sessionId = "s1", state = "waiting_peer")))
        store.cancelFlow()
        assertEquals("s1", fake.callsOf("cancelSyncFlow").single().payload["sessionId"]?.jsonPrimitive?.content)
        assertEquals(SyncFlowStage.IDLE, store.state.value.flowStage)
        assertNotNull(store.state.value)
    }
}
