package com.ssh1001.app.features.ops

import com.ssh1001.app.FakeCoreBridgeClient
import com.ssh1001.app.core.AppSettings
import com.ssh1001.app.core.CoreEvent
import com.ssh1001.app.core.CoreJson
import com.ssh1001.app.core.DockerContainerUpdateStatus
import com.ssh1001.app.core.DockerUpdateSummary
import com.ssh1001.app.core.LocalSettings
import com.ssh1001.app.core.RpcResult
import com.ssh1001.app.core.parseEventBatch
import com.ssh1001.app.features.terminal.TerminalStore
import com.ssh1001.app.shared.Toaster
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.plus
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Executor

@OptIn(ExperimentalCoroutinesApi::class)
class DockerUpdatesTest {

    private val directExecutor = Executor { it.run() }

    @Test
    fun dockerUpdateEventsPopupAutoDismissAndBatchOpsSync() = runTest(UnconfinedTestDispatcher()) {
        val summaryRaw = """
            [
              {
                "type": "docker:update-summary",
                "sessionId": "sess-dk",
                "dockerUpdate": {
                  "sessionId": "sess-dk",
                  "serverId": "srv-dk",
                  "dockerAvailable": true,
                  "totalChecked": 2,
                  "updatableCount": 1,
                  "checkedAt": "2026-12-12T04:00:00Z",
                  "items": [
                    {
                      "containerId": "c1",
                      "containerName": "npm",
                      "image": "jc21/nginx-proxy-manager:latest",
                      "localCreated": "2026-10-15T10:00:00Z",
                      "remoteCreated": "2026-12-10T10:00:00Z",
                      "hasUpdate": true
                    },
                    {
                      "containerId": "c2",
                      "containerName": "npm-replica",
                      "image": "jc21/nginx-proxy-manager:latest",
                      "localCreated": "2026-10-15T10:00:00Z",
                      "remoteCreated": "2026-12-10T10:00:00Z",
                      "hasUpdate": true
                    }
                  ]
                }
              }
            ]
        """.trimIndent()
        val parsed = parseEventBatch(summaryRaw)
        assertEquals(1, parsed.size)
        val ev = parsed.single() as CoreEvent.DockerUpdateAvailable
        assertEquals("sess-dk", ev.summary.sessionId)
        assertEquals(1, ev.summary.updatableCount)
        assertEquals("npm", ev.summary.items.first().containerName)

        val core = FakeCoreBridgeClient()
        core.respond("dockerProxyPullImage", "true")
        core.respond("dockerDirectPullImage", "true")
        core.respond("composeRunUpdate", "true")
        core.respond("opsInspect", """{"ports":[],"processes":[],"containers":[],"dockerAvailable":true}""")
        core.respond(
            "checkDockerUpdates",
            CoreJson.json.encodeToString(
                DockerUpdateSummary(
                    sessionId = "sess-dk",
                    serverId = "srv-dk",
                    dockerAvailable = true,
                    totalChecked = 2,
                    updatableCount = 0,
                    items = listOf(
                        DockerContainerUpdateStatus(
                            containerId = "c1",
                            containerName = "npm",
                            image = "jc21/nginx-proxy-manager:latest",
                            hasUpdate = false
                        )
                    )
                )
            )
        )

        val toaster = Toaster()
        val appSettings = MutableStateFlow(AppSettings())
        val localSettings = MutableStateFlow(LocalSettings())
        val terminal = TerminalStore(
            core = core,
            scope = backgroundScope + UnconfinedTestDispatcher(testScheduler),
            toaster = toaster,
            appSettings = appSettings,
            localSettings = localSettings,
            writeExecutor = directExecutor
        )
        val ops = OpsStore(
            core = core,
            scope = backgroundScope + UnconfinedTestDispatcher(testScheduler),
            toaster = toaster
        )

        // Updatable summary stays visible until dismissed or updated
        core.emit(ev)
        runCurrent()
        assertNotNull(terminal.state.value.activeDockerUpdate("sess-dk"))
        assertNotNull(ops.state.value.dockerUpdatesBySession["sess-dk"])

        // OpsStore.updateAllDockerImages deduplicates shared image across c1 & c2 -> single pull RPC
        ops.updateAllDockerImages("sess-dk")
        advanceUntilIdle()
        assertEquals(1, core.callsOf("dockerProxyPullImage").size)

        // Direct update mode uses dockerDirectPullImage on bulk update, manual pull, and popup update
        core.emit(ev)
        runCurrent()
        ops.updateAllDockerImages("sess-dk", "direct")
        advanceUntilIdle()
        assertEquals(1, core.callsOf("dockerDirectPullImage").size)

        ops.directPullImage("sess-dk", "nginx:alpine")
        advanceUntilIdle()
        assertEquals(2, core.callsOf("dockerDirectPullImage").size)

        terminal.updateDockerImage("sess-dk", "jc21/nginx-proxy-manager:latest", "direct")
        advanceUntilIdle()
        assertEquals(3, core.callsOf("dockerDirectPullImage").size)

        // Compose-managed container routes through composeRunUpdate (updating sibling services like metatube-postgres too)
        ops.directPullImage("sess-dk", "ghcr.io/metatube-community/metatube-server:latest", "/opt/metatube")
        advanceUntilIdle()
        assertEquals(1, core.callsOf("composeRunUpdate").size)

        terminal.updateDockerImage("sess-dk", "ghcr.io/metatube-community/metatube-server:latest", "proxy", "/opt/metatube")
        advanceUntilIdle()
        assertEquals(2, core.callsOf("composeRunUpdate").size)

        core.emit(
            CoreEvent.DockerUpdateAvailable(
                DockerUpdateSummary(
                    sessionId = "sess-dk",
                    serverId = "srv-dk",
                    dockerAvailable = true,
                    totalChecked = 2,
                    updatableCount = 2,
                    items = listOf(
                        DockerContainerUpdateStatus(
                            containerId = "m1",
                            containerName = "metatube",
                            image = "ghcr.io/metatube-community/metatube-server:latest",
                            composeDir = "/opt/metatube",
                            hasUpdate = true
                        ),
                        DockerContainerUpdateStatus(
                            containerId = "m2",
                            containerName = "metatube-postgres",
                            image = "postgres:15-alpine",
                            composeDir = "/opt/metatube",
                            hasUpdate = true
                        )
                    )
                )
            )
        )
        runCurrent()
        ops.updateAllDockerImages("sess-dk", "proxy")
        advanceUntilIdle()
        assertEquals(3, core.callsOf("composeRunUpdate").size)

        assertEquals(
            "jc21/nginx-proxy-manager:latest",
            pickPreferredDockerImage(
                "sha256:6b906b29aee05da90feb85cd2bb1e4473df2d6b4498fd8a23abcdef123456789",
                "jc21/nginx-proxy-manager:latest"
            )
        )
        assertEquals(
            "nginx:alpine",
            pickPreferredDockerImage(
                "nginx:alpine",
                "sha256:1111222233334444555566667777888899990000aaaabbbbccccddddeeeeffff"
            )
        )

        // All-up-to-date summary stays visible briefly then auto-dismisses after 6s
        core.emit(
            CoreEvent.DockerUpdateAvailable(
                DockerUpdateSummary(
                    sessionId = "sess-dk",
                    serverId = "srv-dk",
                    dockerAvailable = true,
                    totalChecked = 2,
                    updatableCount = 0,
                    items = listOf(
                        DockerContainerUpdateStatus(
                            containerId = "c1",
                            containerName = "npm",
                            image = "jc21/nginx-proxy-manager:latest",
                            hasUpdate = false
                        )
                    )
                )
            )
        )
        runCurrent()
        assertNotNull(terminal.state.value.activeDockerUpdate("sess-dk"))
        advanceTimeBy(6100L)
        runCurrent()
        assertNull(terminal.state.value.activeDockerUpdate("sess-dk"))

        // Read-only post-update warning event is parsed cleanly and surfaced to OpsStore + Toaster
        val warnRaw = """
            [
              {
                "type": "compose:update-progress",
                "composeProgress": {
                  "sessionId": "sess-dk",
                  "dir": "/opt/metatube",
                  "mode": "proxy",
                  "stage": "done",
                  "percent": 100,
                  "message": "更新完成",
                  "done": true,
                  "warning": "metatube-postgres 检测到排序规则版本不匹配（nocase），建议手工执行 REINDEX 并刷新版本"
                }
              }
            ]
        """.trimIndent()
        val parsedWarn = parseEventBatch(warnRaw)
        assertEquals(1, parsedWarn.size)
        val warnEv = parsedWarn.single() as CoreEvent.ComposeUpdateProgress
        assertTrue(warnEv.progress.warning.contains("nocase"))
        core.respondSuspend("composeRunUpdate") {
            core.emit(warnEv)
            yield()
            RpcResult(ok = true, data = CoreJson.json.parseToJsonElement("true"))
        }
        ops.directPullImage("sess-dk", "ghcr.io/metatube-community/metatube-server:latest", "/opt/metatube")
        advanceUntilIdle()
        assertEquals(
            "metatube-postgres 检测到排序规则版本不匹配（nocase），建议手工执行 REINDEX 并刷新版本",
            ops.state.value.dockerPostUpdateWarningBySession["sess-dk"]
        )
        ops.dismissDockerWarning("sess-dk")
        assertNull(ops.state.value.dockerPostUpdateWarningBySession["sess-dk"])

        // Also cover late event-after-RPC completion ordering (WaitEvents delivers done+warning right after RPC returns)
        core.respondWith("composeRunUpdate") {
            core.tryEmit(warnEv)
            RpcResult(ok = true, data = CoreJson.json.parseToJsonElement("true"))
        }
        ops.directPullImage("sess-dk", "ghcr.io/metatube-community/metatube-server:latest", "/opt/metatube")
        advanceUntilIdle()
        assertEquals(
            "metatube-postgres 检测到排序规则版本不匹配（nocase），建议手工执行 REINDEX 并刷新版本",
            ops.state.value.dockerPostUpdateWarningBySession["sess-dk"]
        )
        ops.dismissDockerWarning("sess-dk")
        assertNull(ops.state.value.dockerPostUpdateWarningBySession["sess-dk"])

        // Also cover non-Postgres post-update warnings (e.g. Nginx config error)
        val nginxWarnEv = parseEventBatch(
            """[{"type":"compose:update-progress","composeProgress":{"sessionId":"sess-dk","dir":"","mode":"proxy","stage":"done","percent":100,"message":"镜像已导入","done":true,"warning":"npm 检测到 Nginx 配置错误，请查看日志"}}]"""
        ).single() as CoreEvent.ComposeUpdateProgress
        core.respondWith("dockerProxyPullImage") {
            core.tryEmit(nginxWarnEv)
            RpcResult(ok = true, data = CoreJson.json.parseToJsonElement("true"))
        }
        ops.proxyPullImage("sess-dk", "jc21/nginx-proxy-manager:latest")
        advanceUntilIdle()
        assertEquals(
            "npm 检测到 Nginx 配置错误，请查看日志",
            ops.state.value.dockerPostUpdateWarningBySession["sess-dk"]
        )
        ops.dismissDockerWarning("sess-dk")
        assertNull(ops.state.value.dockerPostUpdateWarningBySession["sess-dk"])

        terminal.updateDockerImage("sess-dk", "ghcr.io/metatube-community/metatube-server:latest", "proxy", "/opt/metatube")
        advanceUntilIdle()
        assertNull(terminal.state.value.dockerUpdatingImageBySession["sess-dk"])
    }
}
