package com.ssh1001.app

import com.ssh1001.app.core.AppSettings
import com.ssh1001.app.core.CompletionItem
import com.ssh1001.app.core.ComposeImageUpdateItem
import com.ssh1001.app.core.ComposeUpdateProgressEvent
import com.ssh1001.app.core.ComposeUpdatePrompt
import com.ssh1001.app.core.CoreEvent
import com.ssh1001.app.core.CoreJson
import com.ssh1001.app.core.DockerContainerUpdateStatus
import com.ssh1001.app.core.DockerUpdateSummary
import com.ssh1001.app.core.InMemoryKeyValueStore
import com.ssh1001.app.core.LocalPrefs
import com.ssh1001.app.core.LocalSettings
import com.ssh1001.app.core.ProxyConfig
import com.ssh1001.app.core.ProxyTestResult
import com.ssh1001.app.core.RpcResult
import com.ssh1001.app.core.ServerView
import com.ssh1001.app.core.SessionInfo
import com.ssh1001.app.core.SessionStatus
import com.ssh1001.app.core.SetipComboPreset
import com.ssh1001.app.core.SetipInspectResult
import com.ssh1001.app.core.SetipListCacheStatus
import com.ssh1001.app.core.SetipRuleSpec
import com.ssh1001.app.core.SetipRunMode
import com.ssh1001.app.core.SetipServerConfig
import com.ssh1001.app.core.SetipSyncPromptEvent
import com.ssh1001.app.core.parseEventBatch
import com.ssh1001.app.features.ops.DEFAULT_SETIP_PROVINCES
import com.ssh1001.app.features.ops.OpsStore
import com.ssh1001.app.features.ops.formatSetipRegionsDisplay
import com.ssh1001.app.features.ops.pickPreferredDockerImage
import com.ssh1001.app.features.settings.SettingsStore
import com.ssh1001.app.features.terminal.TerminalStore
import com.ssh1001.app.features.terminal.resolveCompletionCategoryTag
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
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Executor

@OptIn(ExperimentalCoroutinesApi::class)
class V230FeaturesTest {

    private val directExecutor = Executor { it.run() }

    @Test
    fun eightChipSmartAutocompleteAndTwoCharCategoryTagMapping() = runTest(UnconfinedTestDispatcher()) {
        val core = FakeCoreBridgeClient()
        core.respondWith("connectServer") {
            val info = SessionInfo(
                sessionId = "sess-ac",
                serverId = "srv-1",
                serverName = "Prod-1",
                status = SessionStatus.CONNECTED,
                homeDir = "/root"
            )
            RpcResult(ok = true, data = CoreJson.json.parseToJsonElement(CoreJson.json.encodeToString(info)))
        }
        core.respondWith("suggestCommands") {
            val items = (1..10).map { idx ->
                CompletionItem(
                    command = "cmd-$idx",
                    description = "desc-$idx",
                    category = "命令",
                    source = "builtin",
                    insertText = "cmd-$idx ",
                    score = 900 - idx
                )
            }
            RpcResult(ok = true, data = CoreJson.json.parseToJsonElement(CoreJson.json.encodeToString(items)))
        }

        val store = TerminalStore(
            core = core,
            scope = backgroundScope + UnconfinedTestDispatcher(testScheduler),
            toaster = Toaster(),
            appSettings = MutableStateFlow(AppSettings()),
            localSettings = MutableStateFlow(LocalSettings()),
            writeExecutor = directExecutor
        )

        store.openSession(ServerView(id = "srv-1", name = "Prod-1"))
        store.requestCompletions("sess-ac", "c")
        runCurrent()

        assertEquals(8, store.state.value.completions.size)
        assertEquals(
            (1..8).map { "cmd-$it" },
            store.state.value.completions.map { it.command }
        )

        // Verify all 13 crisp 2-char category tags map accurately across unified Go core categories & sources
        val expectedTags = listOf(
            CompletionItem(source = "dir") to "目录",
            CompletionItem(source = "file") to "文件",
            CompletionItem(source = "subcmd", category = "容器") to "容器",
            CompletionItem(source = "subcmd", category = "镜像") to "镜像",
            CompletionItem(source = "subcmd", category = "服务") to "服务",
            CompletionItem(source = "subcmd", category = "Compose") to "编排",
            CompletionItem(source = "subcmd", category = "分支") to "分支",
            CompletionItem(source = "subcmd", category = "端口") to "端口",
            CompletionItem(source = "subcmd", category = "地区") to "区域",
            CompletionItem(source = "flag") to "参数",
            CompletionItem(source = "builtin", category = "命令") to "命令",
            CompletionItem(source = "shortcut", category = "快捷") to "快捷",
            CompletionItem(source = "history_local", category = "本机历史") to "历史"
        )
        for ((item, tag) in expectedTags) {
            val (resolvedTag, _) = resolveCompletionCategoryTag(item)
            assertEquals(tag, resolvedTag)
            assertEquals(2, resolvedTag.length)
        }
    }

    @Test
    fun composeUpdatePromptBarSlotDirectProxyDismissAndCwdTransitionHide() = runTest(UnconfinedTestDispatcher()) {
        val core = FakeCoreBridgeClient()
        core.respondWith("connectServer") {
            val info = SessionInfo(
                sessionId = "sess-1",
                serverId = "srv-1",
                serverName = "Docker-1",
                status = SessionStatus.CONNECTED,
                homeDir = "/opt/app"
            )
            RpcResult(ok = true, data = CoreJson.json.parseToJsonElement(CoreJson.json.encodeToString(info)))
        }
        core.respond("composeRunUpdate", "true")
        core.respond("setipPushLists", """{"serverId":"srv-1","mode":"local","rules":[],"lastPushedListAt":"2026-12-08T00:00:00Z"}""")

        val store = TerminalStore(
            core = core,
            scope = backgroundScope + UnconfinedTestDispatcher(testScheduler),
            toaster = Toaster(),
            appSettings = MutableStateFlow(AppSettings()),
            localSettings = MutableStateFlow(LocalSettings()),
            writeExecutor = directExecutor
        )

        store.openSession(ServerView(id = "srv-1", name = "Docker-1", defaultRemotePath = "/opt/app"))

        // 1. Parse & emit compose:update-available
        val rawAvailable = """
            [{
              "type":"compose:update-available",
              "sessionId":"sess-1",
              "dir":"/opt/app",
              "composePrompt":{
                "sessionId":"sess-1",
                "serverId":"srv-1",
                "dir":"/opt/app",
                "composeFile":"docker-compose.yml",
                "images":[{"service":"web","image":"nginx:alpine","hasUpdate":true}],
                "checkedAt":"2026-12-08T00:00:00Z"
              }
            }]
        """.trimIndent()
        val parsedAvail = parseEventBatch(rawAvailable)
        assertEquals(1, parsedAvail.size)
        assertTrue(parsedAvail[0] is CoreEvent.ComposeUpdateAvailable)

        core.emit(parsedAvail[0])
        runCurrent()

        val activePrompt = store.state.value.activeComposePrompt("sess-1", "/opt/app")
        assertNotNull(activePrompt)
        assertEquals("nginx:alpine", activePrompt!!.images.first().image)

        // 2. Progress event occupies slot while !done and clears when done
        val rawProgress = """
            [{
              "type":"compose:update-progress",
              "sessionId":"sess-1",
              "dir":"/opt/app",
              "composeProgress":{"sessionId":"sess-1","dir":"/opt/app","mode":"proxy","stage":"pull","percent":48,"message":"拉取镜像 48%","done":false}
            }]
        """.trimIndent()
        core.emit(parseEventBatch(rawProgress).single())
        runCurrent()
        assertEquals("拉取镜像 48%", store.state.value.activeComposeProgress("sess-1")?.message)

        // 3. Proxy update action dispatches composeRunUpdate with mode="proxy"
        store.runComposeUpdate("sess-1", "proxy")
        advanceUntilIdle()
        val runCall = core.callsOf("composeRunUpdate").single().payload
        assertEquals("sess-1", runCall["sessionId"]?.jsonPrimitive?.content)
        assertEquals("/opt/app", runCall["dir"]?.jsonPrimitive?.content)
        assertEquals("proxy", runCall["mode"]?.jsonPrimitive?.content)
        assertEquals("nginx:alpine", runCall["images"]?.jsonArray?.single()?.jsonPrimitive?.content)
        assertNull(store.state.value.activeComposePrompt("sess-1", "/opt/app"))

        // 4. Re-emit prompt and test Direct update mode="direct"
        core.emit(parsedAvail[0])
        runCurrent()
        assertNotNull(store.state.value.activeComposePrompt("sess-1", "/opt/app"))
        store.runComposeUpdate("sess-1", "direct")
        advanceUntilIdle()
        assertEquals("direct", core.callsOf("composeRunUpdate").last().payload["mode"]?.jsonPrimitive?.content)

        // 5. Re-emit prompt and test Dismiss ('✕') records "$sessionId|$dir" in dismissedComposeDirs
        core.emit(parsedAvail[0])
        runCurrent()
        assertNotNull(store.state.value.activeComposePrompt("sess-1", "/opt/app"))
        store.dismissComposePrompt("sess-1", "/opt/app")
        assertTrue("sess-1|/opt/app" in store.state.value.dismissedComposeDirs)
        assertNull(store.state.value.activeComposePrompt("sess-1", "/opt/app"))

        // 6. Move to /srv/api, emit prompt there, then transition CWD to /var/log -> auto-hides & clears!
        core.emit(CoreEvent.SessionCwd("sess-1", "/srv/api"))
        runCurrent()
        core.emit(
            CoreEvent.ComposeUpdateAvailable(
                ComposeUpdatePrompt(
                    sessionId = "sess-1",
                    serverId = "srv-1",
                    dir = "/srv/api",
                    composeFile = "compose.yml",
                    images = listOf(ComposeImageUpdateItem(service = "api", image = "ghcr.io/org/api:latest", hasUpdate = true))
                )
            )
        )
        runCurrent()
        assertNotNull(store.state.value.activeComposePrompt("sess-1"))

        core.emit(CoreEvent.SessionCwd("sess-1", "/var/log"))
        runCurrent()
        assertNull(store.state.value.activeComposePrompt("sess-1"))
        assertFalse("sess-1" in store.state.value.composePromptsBySession)

        // 7. compose:update-cleared event clears active prompt
        core.emit(CoreEvent.SessionCwd("sess-1", "/srv/db"))
        core.emit(
            CoreEvent.ComposeUpdateAvailable(
                ComposeUpdatePrompt(
                    sessionId = "sess-1",
                    serverId = "srv-1",
                    dir = "/srv/db",
                    composeFile = "docker-compose.yml",
                    images = listOf(ComposeImageUpdateItem(service = "db", image = "postgres:16", hasUpdate = true))
                )
            )
        )
        runCurrent()
        assertNotNull(store.state.value.activeComposePrompt("sess-1"))

        val clearedBatch = parseEventBatch("""[{"type":"compose:update-cleared","sessionId":"sess-1","dir":"/srv/db"}]""")
        core.emit(clearedBatch.single())
        runCurrent()
        assertNull(store.state.value.activeComposePrompt("sess-1"))

        // 8. setip:sync-prompt event parsing, push action & dismiss
        val setipBatch = parseEventBatch(
            """[{"type":"setip:sync-prompt","sessionId":"sess-1","setipPrompt":{"sessionId":"sess-1","serverId":"srv-1","serverName":"Docker-1","needsListRefresh":true}}]"""
        )
        core.emit(setipBatch.single())
        runCurrent()
        assertNotNull(store.state.value.activeSetipPrompt("sess-1"))
        store.pushSetipListsFromPrompt("sess-1")
        advanceUntilIdle()
        assertEquals(1, core.callsOf("setipPushLists").size)
        assertNull(store.state.value.activeSetipPrompt("sess-1"))
    }

    @Test
    fun appSettingsProxyFieldsSerializationAndConnectivityTest() = runTest(UnconfinedTestDispatcher()) {
        val rawJson = """
            {
              "autocompleteEnabled":true,
              "terminalFontSize":14,
              "appProxyEnabled":true,
              "appProxyType":"socks5",
              "appProxyHost":"127.0.0.1",
              "appProxyPort":10808,
              "appProxyUsername":"ops",
              "appProxyPassword":"secret"
            }
        """.trimIndent()
        val decoded = CoreJson.json.decodeFromString<AppSettings>(rawJson)
        assertTrue(decoded.appProxyEnabled)
        assertEquals("socks5", decoded.appProxyType)
        assertEquals("127.0.0.1", decoded.appProxyHost)
        assertEquals(10808, decoded.appProxyPort)
        assertEquals("ops", decoded.appProxyUsername)
        assertEquals("secret", decoded.appProxyPassword)

        val core = FakeCoreBridgeClient()
        core.respond("getSettings", rawJson)
        core.respondWith("saveSettings") { payload ->
            RpcResult(ok = true, data = CoreJson.json.parseToJsonElement(payload))
        }
        core.respondWith("testAppProxy") { payload ->
            val cfg = CoreJson.json.decodeFromString<ProxyConfig>(payload)
            assertEquals("socks5", cfg.type)
            assertEquals("127.0.0.1", cfg.host)
            assertEquals(10808, cfg.port)
            RpcResult(
                ok = true,
                data = CoreJson.json.parseToJsonElement(
                    CoreJson.json.encodeToString(ProxyTestResult(ok = true, latencyMs = 142, message = "已连通"))
                )
            )
        }

        val store = SettingsStore(core, backgroundScope, Toaster(), LocalPrefs(InMemoryKeyValueStore()))
        store.onVaultUnlocked()
        advanceUntilIdle()
        assertTrue(store.appSettings.value.appProxyEnabled)
        assertEquals(10808, store.appSettings.value.appProxyPort)

        store.testAppProxy()
        advanceUntilIdle()
        val status = store.proxyTestStatus.value
        assertNotNull(status)
        assertTrue(status!!.ok)
        assertEquals(142L, status.latencyMs)

        store.update { it.copy(appProxyType = "http", appProxyPort = 7890) }
        advanceUntilIdle()
        val savedPayload = core.callsOf("saveSettings").single().payload
        assertEquals("http", savedPayload["appProxyType"]?.jsonPrimitive?.content)
        assertEquals(7890, savedPayload["appProxyPort"]?.jsonPrimitive?.int)
    }

    @Test
    fun opsSetipRpcState31ProvincesComboBuilderAndDockerProxyPull() = runTest(UnconfinedTestDispatcher()) {
        assertEquals(31, DEFAULT_SETIP_PROVINCES.size)
        assertEquals("北京", DEFAULT_SETIP_PROVINCES.first().name)
        assertEquals("新疆", DEFAULT_SETIP_PROVINCES.last().name)
        assertEquals("广东 · 广西 · 湖北", formatSetipRegionsDisplay("gd,gx,hb"))

        val core = FakeCoreBridgeClient()
        core.respond(
            "setipGetCacheStatus",
            CoreJson.json.encodeToString(
                SetipListCacheStatus(
                    ready = true,
                    updatedAt = "2026-12-08T01:00:00Z",
                    fileCount = 32,
                    comboCount = 1,
                    combos = listOf(
                        SetipComboPreset(id = "c-1", name = "两广", regions = listOf("gd", "gx"), comboKey = "gd_gx")
                    ),
                    provinces = DEFAULT_SETIP_PROVINCES
                )
            )
        )
        core.respond(
            "setipInspect",
            CoreJson.json.encodeToString(
                SetipInspectResult(
                    serverId = "srv-1",
                    installed = true,
                    version = "1.4.0",
                    mode = SetipRunMode.LOCAL,
                    paused = false,
                    rules = listOf(SetipRuleSpec(ports = "80,443", regions = "china", enabled = true)),
                    cacheFileCount = 32
                )
            )
        )
        core.respondWith("setipSaveCombo") { payload ->
            val req = CoreJson.json.decodeFromString<SetipComboPreset>(payload)
            val saved = req.copy(id = "c-2", comboKey = req.regions.sorted().joinToString("_"))
            RpcResult(ok = true, data = CoreJson.json.parseToJsonElement(CoreJson.json.encodeToString(saved)))
        }
        core.respond("setipDeleteCombo", "true")
        core.respondWith("setipApply") { payload ->
            val obj = CoreJson.json.parseToJsonElement(payload).jsonObject
            val cfg = CoreJson.json.decodeFromString<SetipServerConfig>(obj["config"].toString())
            RpcResult(ok = true, data = CoreJson.json.parseToJsonElement(CoreJson.json.encodeToString(cfg)))
        }
        core.respond("setipTogglePause", "true")
        core.respond("dockerProxyPullImage", "true")
        core.respond("opsInspect", """{"ports":[],"processes":[],"containers":[],"dockerAvailable":true}""")
        core.respond("checkDockerUpdates", """{"sessionId":"sess-1","serverId":"srv-1","dockerAvailable":true,"totalChecked":1,"updatableCount":0,"items":[]}""")

        val store = OpsStore(
            core = core,
            scope = backgroundScope + UnconfinedTestDispatcher(testScheduler),
            toaster = Toaster()
        )

        store.loadSetipState("sess-1", "srv-1")
        advanceUntilIdle()

        assertEquals(32, store.state.value.setipCacheStatus.fileCount)
        assertEquals(1, store.state.value.setipCacheStatus.combos.size)
        val initialDraft = store.state.value.setipDraftBySession["sess-1"]
        assertNotNull(initialDraft)
        assertEquals(1, initialDraft!!.rules.size)

        // Save 3-province combo ("gd", "gx", "hb")
        store.saveSetipCombo("华南华中", listOf("gd", "gx", "hb"))
        advanceUntilIdle()
        assertEquals(2, store.state.value.setipCacheStatus.combos.size)
        assertEquals("gd_gx_hb", store.state.value.setipCacheStatus.combos.last().comboKey)

        // Delete old combo
        store.deleteSetipCombo("c-1")
        advanceUntilIdle()
        assertEquals(listOf("c-2"), store.state.value.setipCacheStatus.combos.map { it.id })

        // Add port range rule, toggle existing rule, set whitelist & NPM CF Real IP, and apply
        assertTrue(store.addSetipRule("sess-1", "srv-1", "50000-50010", "gd,gx,hb"))
        store.toggleSetipRule("sess-1", 0, false)
        store.updateSetipDraft("sess-1", "srv-1") {
            it.copy(whitelistV4 = "1.1.1.1", enableNpm = true, npmCfRealIp = true)
        }
        store.applySetipConfig("sess-1", "srv-1")
        advanceUntilIdle()

        val appliedCall = core.callsOf("setipApply").single().payload
        assertEquals("sess-1", appliedCall["sessionId"]?.jsonPrimitive?.content)
        val appliedCfg = CoreJson.json.decodeFromString<SetipServerConfig>(appliedCall["config"].toString())
        assertEquals(2, appliedCfg.rules.size)
        assertFalse(appliedCfg.rules[0].enabled)
        assertEquals("50000-50010", appliedCfg.rules[1].ports)
        assertEquals("gd,gx,hb", appliedCfg.rules[1].regions)
        assertEquals("1.1.1.1", appliedCfg.whitelistV4)
        assertTrue(appliedCfg.enableNpm)
        assertTrue(appliedCfg.npmCfRealIp)

        // Toggle pause
        store.toggleSetipPause("sess-1", true)
        advanceUntilIdle()
        assertTrue(store.state.value.setipInspectBySession["sess-1"]!!.paused)
        assertTrue(core.callsOf("setipTogglePause").single().payload["pause"]!!.jsonPrimitive.boolean)

        // Docker proxy pull image
        store.proxyPullImage("sess-1", "redis:7-alpine")
        advanceUntilIdle()
        val pullPayload = core.callsOf("dockerProxyPullImage").single().payload
        assertEquals("sess-1", pullPayload["sessionId"]?.jsonPrimitive?.content)
        assertEquals("redis:7-alpine", pullPayload["image"]?.jsonPrimitive?.content)
    }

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
