package com.ssh1001.app.core

import com.ssh1001.app.features.ops.formatRemoteProxyPortRouteSummary
import com.ssh1001.app.features.ops.formatRemoteProxyRouteLabel
import com.ssh1001.app.features.ops.formatSetipVersionBadges
import com.ssh1001.app.features.terminal.formatSetipSyncPromptText
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreEventEnvelopeTest {

    @Test
    fun remoteProxyAndSetipModelsJsonSerializationAndEventParsing() {
        // 1. RemoteProxyStatus wire JSON round-trip
        val proxyJson = """
            {
              "sessionId":"sess-1",
              "enabled":true,
              "listenPort":38123,
              "httpProxyUrl":"http://127.0.0.1:38123",
              "socksProxyUrl":"socks5h://127.0.0.1:38123",
              "viaAppProxy":true,
              "transport":"ssh-reverse",
              "activeConns":3,
              "bytesTransferred":1048576
            }
        """.trimIndent()
        val decodedProxy = CoreJson.json.decodeFromString<RemoteProxyStatus>(proxyJson)
        assertEquals("sess-1", decodedProxy.sessionId)
        assertTrue(decodedProxy.enabled)
        assertEquals(38123, decodedProxy.listenPort)
        assertEquals("http://127.0.0.1:38123", decodedProxy.httpProxyUrl)
        assertEquals("socks5h://127.0.0.1:38123", decodedProxy.socksProxyUrl)
        assertTrue(decodedProxy.viaAppProxy)
        assertEquals("ssh-reverse", decodedProxy.transport)
        assertEquals(3, decodedProxy.activeConns)
        assertEquals(1048576L, decodedProxy.bytesTransferred)
        assertEquals("全局代理", formatRemoteProxyRouteLabel(true))
        assertEquals("本机直连", formatRemoteProxyRouteLabel(false))
        assertEquals("127.0.0.1:38123 · 全局代理", formatRemoteProxyPortRouteSummary(decodedProxy))

        // 2. ProxyDownloadRequest & ProxyDownloadResult round-trip
        val req = ProxyDownloadRequest(
            sessionId = "sess-1",
            url = "https://raw.githubusercontent.com/org/repo/main/install.sh",
            destPath = "/tmp/install.sh",
            executeInTerminal = true,
            scriptArgs = "--fast"
        )
        val reqDecoded = CoreJson.json.decodeFromString<ProxyDownloadRequest>(CoreJson.json.encodeToString(req))
        assertEquals(req, reqDecoded)

        val resJson = """
            {
              "sessionId":"sess-1",
              "url":"https://raw.githubusercontent.com/org/repo/main/install.sh",
              "savedPath":"/tmp/install.sh",
              "bytesWritten":4096,
              "executed":true
            }
        """.trimIndent()
        val resDecoded = CoreJson.json.decodeFromString<ProxyDownloadResult>(resJson)
        assertEquals("/tmp/install.sh", resDecoded.savedPath)
        assertEquals(4096L, resDecoded.bytesWritten)
        assertTrue(resDecoded.executed)

        // 3. Setip script version & upgrade fields
        val cfg = CoreJson.json.decodeFromString<SetipServerConfig>(
            """{"serverId":"srv-1","mode":"local","rules":[],"lastPushedListAt":"2026-12-08T01:00:00Z","lastPushedScriptVersion":"2.1.0"}"""
        )
        assertEquals("2.1.0", cfg.lastPushedScriptVersion)

        val cache = CoreJson.json.decodeFromString<SetipListCacheStatus>(
            """{"ready":true,"scriptVersion":"2.1.0","scriptSha256":"deadbeef","fileCount":38,"comboCount":0,"totalBytes":1234,"combos":[],"provinces":[]}"""
        )
        assertEquals("2.1.0", cache.scriptVersion)
        assertEquals("deadbeef", cache.scriptSha256)

        val insp = CoreJson.json.decodeFromString<SetipInspectResult>(
            """{"serverId":"srv-1","installed":true,"version":"2.0.4","localScriptVersion":"3.0.1","needsScriptUpgrade":true,"legacyDetected":true,"arch":"amd64","unconfirmed":false,"mode":"local","rules":[]}"""
        )
        assertEquals("2.0.4", insp.version)
        assertEquals("3.0.1", insp.localScriptVersion)
        assertTrue(insp.needsScriptUpgrade)
        assertTrue(insp.legacyDetected)
        assertEquals("amd64", insp.arch)
        assertFalse(insp.unconfirmed)
        assertEquals("v2.0.4" to "可更新 v3.0.1", formatSetipVersionBadges(insp))
        assertEquals("v3.0.1" to null, formatSetipVersionBadges(insp.copy(version = "v3.0.1", needsScriptUpgrade = false, legacyDetected = false)))

        // 4. CoreEventEnvelope parsing for proxy:session-status, proxy:download-progress & setip:sync-prompt
        val batchRaw = """
            [
              {
                "type":"proxy:session-status",
                "sessionId":"sess-1",
                "remoteProxy":{
                  "sessionId":"sess-1",
                  "enabled":true,
                  "listenPort":41002,
                  "httpProxyUrl":"http://127.0.0.1:41002",
                  "socksProxyUrl":"socks5h://127.0.0.1:41002",
                  "viaAppProxy":false,
                  "transport":"stdio-bridge",
                  "activeConns":1,
                  "bytesTransferred":2048
                }
              },
              {
                "type":"proxy:download-progress",
                "sessionId":"sess-1",
                "path":"/tmp/install.sh",
                "proxyDownload":{
                  "sessionId":"sess-1",
                  "url":"https://example.com/install.sh",
                  "destPath":"/tmp/install.sh",
                  "bytesRead":512,
                  "totalBytes":1024,
                  "percent":50,
                  "message":"正在传输至服务器...",
                  "done":false
                }
              },
              {
                "type":"setip:sync-prompt",
                "sessionId":"sess-1",
                "setipPrompt":{
                  "sessionId":"sess-1",
                  "serverId":"srv-1",
                  "serverName":"HK-1",
                  "serverScriptVersion":"2.0.4",
                  "localScriptVersion":"2.1.0",
                  "needsScriptUpgrade":true,
                  "needsListRefresh":true
                }
              }
            ]
        """.trimIndent()

        val events = parseEventBatch(batchRaw)
        assertEquals(3, events.size)

        val ev0 = events[0] as CoreEvent.ProxySessionStatus
        assertTrue(ev0.status.enabled)
        assertEquals(41002, ev0.status.listenPort)
        assertEquals("stdio-bridge", ev0.status.transport)
        assertFalse(ev0.status.viaAppProxy)

        val ev1 = events[1] as CoreEvent.ProxyDownloadProgress
        assertEquals(50, ev1.progress.percent)
        assertEquals(512L, ev1.progress.bytesRead)
        assertEquals(1024L, ev1.progress.totalBytes)
        assertFalse(ev1.progress.done)

        val ev2 = events[2] as CoreEvent.SetipSyncPrompt
        assertEquals("2.0.4", ev2.prompt.serverScriptVersion)
        assertEquals("2.1.0", ev2.prompt.localScriptVersion)
        assertTrue(ev2.prompt.needsScriptUpgrade)
        assertEquals("区域限制可更新 v2.1.0", formatSetipSyncPromptText(ev2.prompt))
        assertEquals(
            "区域列表可更新",
            formatSetipSyncPromptText(ev2.prompt.copy(needsScriptUpgrade = false))
        )
    }

    @Test
    fun healthReportAndProgressEventsParseFromEnvelopeData() {
        val batchRaw = """
            [
              {
                "type":"ops:health-report",
                "data":{
                  "sessionId":"sess-9",
                  "serverId":"srv-9",
                  "supported":true,
                  "osName":"Debian GNU/Linux 12",
                  "osFamily":"debian",
                  "kernel":"6.1.0-32-amd64",
                  "isRoot":true,
                  "securityUpdates":2,
                  "totalUpdates":5,
                  "hasKernelUpdate":true,
                  "rebootRequired":false,
                  "issueCount":1,
                  "actionableCount":2,
                  "hasCritical":false,
                  "items":[
                    {
                      "id":"clean_journal",
                      "category":"cleanup",
                      "title":"系统日志占用",
                      "statusText":"420 MB",
                      "severity":"warn",
                      "actionable":true,
                      "actionId":"clean_journal",
                      "riskTier":"L1",
                      "defaultChecked":true,
                      "reclaimBytes":440401920
                    }
                  ]
                }
              },
              {
                "type":"ops:health-progress",
                "data":{
                  "sessionId":"sess-9",
                  "actionId":"clean_journal",
                  "title":"清理系统日志",
                  "status":"running",
                  "message":"正在清理...",
                  "done":false
                }
              }
            ]
        """.trimIndent()

        val events = parseEventBatch(batchRaw)
        assertEquals(2, events.size)

        val repEv = events[0] as CoreEvent.HealthReport
        assertEquals("sess-9", repEv.report.sessionId)
        assertTrue(repEv.report.supported)
        assertEquals(2, repEv.report.securityUpdates)
        assertTrue(repEv.report.hasKernelUpdate)
        assertEquals(1, repEv.report.items.size)
        assertEquals("clean_journal", repEv.report.items.single().actionId)

        val progEv = events[1] as CoreEvent.HealthProgress
        assertEquals("sess-9", progEv.progress.sessionId)
        assertEquals("clean_journal", progEv.progress.actionId)
        assertEquals("running", progEv.progress.status)
        assertFalse(progEv.progress.done)
    }
}
