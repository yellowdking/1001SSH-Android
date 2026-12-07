package com.gravityssh.app.features.diagnostics

import com.gravityssh.app.FakeCoreBridgeClient
import com.gravityssh.app.shared.Toaster
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DiagnosticsStoreTest {

    @Test
    fun refreshCopyClearAndStatusLine() = runTest(UnconfinedTestDispatcher()) {
        val core = FakeCoreBridgeClient()
        core.respond(
            "getDiagnostics",
            """{"totalRecorded":7,"errorCount":2,"entries":[{"seq":1,"timestamp":"2026-01-01T00:00:00Z","level":"error","domain":"ssh","stage":"dial","code":"ssh_dial","durationMs":12,"source":"x","detail":"timeout"}]}"""
        )
        core.respond("exportDiagnostics", """"seq=1 ssh.dial timeout"""")
        core.respond("clearDiagnostics", "true")

        val toaster = Toaster()
        val store = DiagnosticsStore(core, backgroundScope, toaster)

        store.refresh()
        advanceUntilIdle()
        assertFalse(store.state.value.loading)
        assertEquals(7L, store.state.value.summary.totalRecorded)
        assertEquals(2, store.state.value.summary.errorCount)
        assertEquals(1, store.state.value.summary.entries.size)
        assertEquals("记录 7 · 异常 2", diagnosticsStatusLine(7L, 2))

        var copied = ""
        val toastWait = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { toaster.events.first() }
        store.copy { copied = it }
        advanceUntilIdle()
        toastWait.join()
        assertEquals("seq=1 ssh.dial timeout", copied)

        store.clear()
        advanceUntilIdle()
        assertEquals(0L, store.state.value.summary.totalRecorded)
        assertEquals(1, core.callsOf("clearDiagnostics").size)
    }
}
