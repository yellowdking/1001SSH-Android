package com.ssh1001.app.features.ops

import com.ssh1001.app.FakeCoreBridgeClient
import com.ssh1001.app.core.CoreJson
import com.ssh1001.app.core.RpcResult
import com.ssh1001.app.core.SetipComboPreset
import com.ssh1001.app.core.SetipInspectResult
import com.ssh1001.app.core.SetipListCacheStatus
import com.ssh1001.app.core.SetipRuleSpec
import com.ssh1001.app.core.SetipRunMode
import com.ssh1001.app.core.SetipServerConfig
import com.ssh1001.app.shared.Toaster
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.plus
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class OpsSetipTest {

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
}
