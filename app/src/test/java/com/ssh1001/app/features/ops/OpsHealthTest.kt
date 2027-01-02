package com.ssh1001.app.features.ops

import com.ssh1001.app.FakeCoreBridgeClient
import com.ssh1001.app.core.CoreEvent
import com.ssh1001.app.core.HealthCheckItem
import com.ssh1001.app.core.ServerHealthReport
import com.ssh1001.app.shared.Toaster
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class OpsHealthTest {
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

    @Test
    fun mobileSafeCleanupAllowlistRejectsAllNonCleanupActions() {
        val mixed = listOf(
            "clean_journal",
            "upgrade_security",
            "upgrade_all",
            "upgrade_kernel",
            "create_swap",
            "reboot_server",
            "disable_ssh_password",
            "clean_pkg_cache",
            "clean_docker_dangling",
            "clean_journal"
        )
        assertEquals(
            listOf("clean_journal", "clean_pkg_cache", "clean_docker_dangling"),
            filterMobileSafeCleanupActions(mixed)
        )
        assertTrue(
            filterMobileSafeCleanupActions(listOf("upgrade_security", "reboot_server", "create_swap")).isEmpty()
        )
        assertTrue(isMobileStandaloneActionAllowed("upgrade_security"))
        assertTrue(isMobileStandaloneActionAllowed("upgrade_kernel"))
        assertTrue(isMobileStandaloneActionAllowed("upgrade_all"))
        assertTrue(isMobileStandaloneActionAllowed("reboot_server"))
        assertFalse(isMobileStandaloneActionAllowed("create_swap"))
        assertFalse(isMobileStandaloneActionAllowed("disable_ssh_password"))
        assertEquals(HealthPillUi("更新中", HealthPillTone.INFO), formatHealthPill(null, "upgrade_security"))
        assertEquals(HealthPillUi("重启中", HealthPillTone.WARNING), formatHealthPill(null, "reboot_server"))
        assertEquals(HealthPillUi("清理中", HealthPillTone.INFO), formatHealthPill(null, "cleanup"))
    }

    @Test
    fun policyPartitionsItemsAndFormatsQuietMonitorPill() {
        val report = ServerHealthReport(
            sessionId = "sess-1",
            supported = true,
            securityUpdates = 3,
            totalUpdates = 7,
            hasKernelUpdate = true,
            issueCount = 2,
            hasCritical = true,
            items = listOf(
                HealthCheckItem(id = "failed_units", category = "system", title = "异常服务", severity = "critical", detail = "nginx.service"),
                HealthCheckItem(id = "clean_journal", category = "cleanup", title = "日志清理", severity = "warn", actionable = true, actionId = "clean_journal", defaultChecked = true),
                HealthCheckItem(id = "swap", category = "tuning", title = "Swap", severity = "info", actionable = true, actionId = "create_swap", defaultChecked = false),
                HealthCheckItem(id = "updates", category = "updates", title = "系统更新", severity = "warn", actionable = true, actionId = "upgrade_security"),
                HealthCheckItem(id = "disk_usage", category = "system", title = "磁盘", severity = "ok")
            )
        )

        val cleanup = selectMobileSafeCleanupItems(report)
        assertEquals(listOf("clean_journal"), cleanup.map { it.actionId })
        assertEquals(setOf("clean_journal"), defaultMobileCleanupSelection(report))

        val alerts = selectMobileAlertItems(report)
        assertEquals(listOf("failed_units", "swap"), alerts.map { it.id })
        assertTrue(supportsIssueLogCopy(alerts[0]))
        assertFalse(supportsIssueLogCopy(alerts[1]))

        val okItems = selectMobileOkItems(report)
        assertEquals(listOf("disk_usage"), okItems.map { it.id })

        assertEquals(HealthPillUi("异常 2", HealthPillTone.DANGER), formatHealthPill(report))
        assertEquals(
            HealthPillUi("安全更新 3", HealthPillTone.WARNING),
            formatHealthPill(report.copy(issueCount = 0, hasCritical = false))
        )
        assertEquals(
            HealthPillUi("需重启", HealthPillTone.WARNING),
            formatHealthPill(report.copy(issueCount = 0, hasCritical = false, securityUpdates = 0, rebootRequired = true))
        )
        assertEquals(
            HealthPillUi("可清理 1", HealthPillTone.INFO),
            formatHealthPill(report.copy(issueCount = 0, hasCritical = false, securityUpdates = 0, rebootRequired = false))
        )
        assertEquals(
            HealthPillUi("可更新 7", HealthPillTone.INFO),
            formatHealthPill(report.copy(issueCount = 0, hasCritical = false, securityUpdates = 0, rebootRequired = false, items = emptyList()))
        )
        assertNull(
            formatHealthPill(report.copy(issueCount = 0, hasCritical = false, securityUpdates = 0, totalUpdates = 0, rebootRequired = false, items = emptyList()))
        )
        assertNull(formatHealthPill(report.copy(supported = false)))
    }

    @Test
    fun storeHandlesHealthEventsLoadLogsAndAllowlistedCleanup() = runTest(UnconfinedTestDispatcher()) {
        val toasts = collectToasts()
        val store = newStore()

        // 1. Passive auto-probe event updates state silently
        core.emit(
            CoreEvent.HealthReport(
                ServerHealthReport(
                    sessionId = "sess-1",
                    supported = true,
                    osName = "Debian 12",
                    issueCount = 1
                )
            )
        )
        advanceUntilIdle()
        assertEquals("Debian 12", store.state.value.healthReportsBySession["sess-1"]?.osName)

        // 2. Inspect issue logs
        core.respond("opsHealthInspectIssueLogs", "\"=== Failed Units ===\\nnginx.service failed\"")
        var copiedLogs = ""
        store.inspectHealthIssueLogs("sess-1", "failed_units", "nginx.service") { copiedLogs = it }
        advanceUntilIdle()
        assertTrue(copiedLogs.contains("nginx.service failed"))
        assertTrue(toasts.contains("已复制异常日志"))

        // 3. Forbidden-only actions never reach core RPC
        var forbiddenDone: Boolean? = null
        store.runSafeHealthCleanup("sess-1", listOf("upgrade_security", "reboot_server")) { forbiddenDone = it }
        advanceUntilIdle()
        assertEquals(false, forbiddenDone)
        assertTrue(core.callsOf("opsHealthOptimize").isEmpty())

        // 4. Mixed action list is strictly filtered to safe L1 cleanup before calling RPC
        core.respond(
            "opsHealthOptimize",
            """
            {
              "sessionId":"sess-1",
              "results":[{"actionId":"clean_journal","title":"清理系统日志","ok":true,"durationMs":320}],
              "report":{"sessionId":"sess-1","supported":true,"osName":"Debian 12","issueCount":0,"items":[]}
            }
            """.trimIndent()
        )
        var cleanupDone: Boolean? = null
        store.runSafeHealthCleanup("sess-1", listOf("clean_journal", "upgrade_kernel", "create_swap")) {
            cleanupDone = it
        }
        advanceUntilIdle()
        assertEquals(true, cleanupDone)
        val sentIds = core.callsOf("opsHealthOptimize").single().payload["actionIds"]!!.jsonArray.map { it.jsonPrimitive.content }
        assertEquals(listOf("clean_journal"), sentIds)
        assertEquals(0, store.state.value.healthReportsBySession["sess-1"]?.issueCount)
        assertEquals(1, store.state.value.healthLastResultsBySession["sess-1"]?.size)

        // 5. Standalone upgrade & preview & blocked desktop-only actions
        core.respond(
            "opsHealthPreviewUpdates",
            """{"osFamily":"debian","totalCount":2,"securityCount":1,"hasKernelUpdate":true,"packages":[{"name":"openssl","security":true},{"name":"linux-image-6.1","kernel":true}]}"""
        )
        store.loadHealthUpdatePreview("sess-1")
        advanceUntilIdle()
        assertEquals(2, store.state.value.healthUpdatePreviewBySession["sess-1"]?.packages?.size)

        var blockedSwap: Boolean? = null
        store.runStandaloneHealthAction("sess-1", "create_swap") { blockedSwap = it }
        advanceUntilIdle()
        assertEquals(false, blockedSwap)

        var upgradeOk: Boolean? = null
        store.runStandaloneHealthAction("sess-1", "upgrade_security") { upgradeOk = it }
        advanceUntilIdle()
        assertEquals(true, upgradeOk)
        assertNull(store.state.value.healthUpdatePreviewBySession["sess-1"])

        // 6. Load failure records error cleanly
        core.fail("opsHealthCheck", "context deadline exceeded")
        store.loadHealthReport("sess-2")
        advanceUntilIdle()
        assertNull(store.state.value.healthReportsBySession["sess-2"])
        assertEquals("context deadline exceeded", store.state.value.healthErrorBySession["sess-2"])

        // 6. Vault lock clears all health caches
        store.onVaultLocked()
        advanceUntilIdle()
        assertTrue(store.state.value.healthReportsBySession.isEmpty())
        assertTrue(store.state.value.healthErrorBySession.isEmpty())
    }
}
