package com.gravityssh.app.shared.navigation

import com.gravityssh.app.core.SyncRelayStatus
import com.gravityssh.app.shared.runCatchingNonCancel
import com.gravityssh.app.features.sftp.sanitizeUploadDisplayName
import com.gravityssh.app.features.hosts.shouldShowServerEditorBottomBar
import com.gravityssh.app.features.sync.advanceRelayUnlockTap
import com.gravityssh.app.features.sync.computeQrScannerPreviewHeightDp
import com.gravityssh.app.features.sync.formatCustomRelayResetLabel
import com.gravityssh.app.features.sync.formatEpochSecShort
import com.gravityssh.app.features.sync.formatSettingsRelaySubtitle
import com.gravityssh.app.features.sync.formatSyncBytes
import com.gravityssh.app.features.sync.formatSyncRelayCardSubtitle
import com.gravityssh.app.features.sync.formatSyncRoomCode
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class NavigationPolicyTest {

    /**
     * Stateful simulator of Jetpack Navigation's back stack + savedState behavior for top-level
     * tabs and settings sub-routes, wired directly to production [executeTopLevelTabNavigation].
     */
    private class SimulatedNavController(
        initialGraphReady: Boolean = true
    ) {
        var graphReady: Boolean = initialGraphReady
        val backStack: ArrayDeque<String> = ArrayDeque(listOf(Routes.SERVERS))
        val savedStates: MutableMap<String, List<String>> = LinkedHashMap()
        var launchSingleTopOnServersCount: Int = 0
        var navigateCalls: Int = 0

        val currentRoute: String?
            get() = backStack.lastOrNull()

        fun openSubRouteSingleTop(route: String) {
            if (currentRoute != route) {
                backStack.addLast(route)
            }
        }

        fun popBackStack(route: String, inclusive: Boolean, saveState: Boolean = false): Boolean {
            val idx = backStack.indexOfLast { it == route }
            if (idx < 0) return false
            val removeStart = if (inclusive) idx else idx + 1
            if (removeStart >= backStack.size) return false

            val poppedBottomToTop = ArrayList<String>(backStack.size - removeStart)
            for (i in removeStart until backStack.size) {
                poppedBottomToTop.add(backStack[i])
            }
            repeat(backStack.size - removeStart) {
                backStack.removeLast()
            }
            if (saveState && poppedBottomToTop.isNotEmpty()) {
                savedStates[poppedBottomToTop.first()] = poppedBottomToTop
            }
            return true
        }

        fun navigateTopLevelSavingAndRestoringState(targetRoute: String) {
            navigateCalls++
            // Pop up to startDestination (Routes.SERVERS, inclusive = false) with saveState = true
            popBackStack(Routes.SERVERS, inclusive = false, saveState = true)
            if (targetRoute == Routes.SERVERS && currentRoute == Routes.SERVERS) {
                // Tracks if ComposeNavigator.onLaunchSingleTop (b/421095236) would ever be hit on SERVERS
                launchSingleTopOnServersCount++
                return
            }
            val restored = savedStates.remove(targetRoute)
            if (restored != null) {
                for (entry in restored) {
                    backStack.addLast(entry)
                }
            } else if (currentRoute != targetRoute) {
                backStack.addLast(targetRoute)
            }
        }

        fun navigateTopLevelTab(route: String) {
            executeTopLevelTabNavigation(
                targetRoute = route,
                hasStartDestination = { graphReady },
                currentRoute = { currentRoute },
                popSubRouteDiscardState = { subRoute ->
                    popBackStack(subRoute, inclusive = true, saveState = false)
                },
                popToServersSaveState = {
                    popBackStack(Routes.SERVERS, inclusive = false, saveState = true)
                },
                navigateSaveAndRestoreState = { target ->
                    navigateTopLevelSavingAndRestoringState(target)
                }
            )
        }
    }

    /**
     * Simulates Compose Strong-Skipping SlotTable memoization (`ComposerImpl.changed(callback)`):
     * retains the initial `onClick` lambda whenever `previousCallback == nextCallback`.
     */
    private class SimulatedBottomBarSlotTable(initialOnSelect: (String) -> Unit) {
        private var cachedOnSelect: (String) -> Unit = initialOnSelect
        private val itemClickHandlers: Map<String, () -> Unit> = LinkedHashMap<String, () -> Unit>().apply {
            for (tabRoute in listOf(Routes.SERVERS, Routes.TERMINAL, Routes.SETTINGS)) {
                put(tabRoute) { cachedOnSelect(tabRoute) }
            }
        }

        fun recompose(nextOnSelect: (String) -> Unit) {
            if (cachedOnSelect != nextOnSelect) {
                cachedOnSelect = nextOnSelect
            }
        }

        fun tap(tabRoute: String) {
            itemClickHandlers.getValue(tabRoute).invoke()
        }
    }

    @Test
    fun coldStartTabSwitchingNeverFreezesServersAndAvoidsLaunchSingleTopHazard() {
        val nav = SimulatedNavController()
        // Mirrors `remember(navController) { { route -> navController.navigateTopLevelTab(route) } }`
        val onSelectTab: (String) -> Unit = { route -> nav.navigateTopLevelTab(route) }
        var slotTable = SimulatedBottomBarSlotTable(onSelectTab)

        assertEquals(Routes.SERVERS, nav.currentRoute)
        assertTrue(isTopLevelTabSelected(Routes.SERVERS, Routes.SERVERS))
        assertFalse(isTopLevelTabSelected(Routes.SERVERS, Routes.TERMINAL))

        // Cold start: servers -> terminal -> servers (previously froze `servers` on cold start)
        slotTable.tap(Routes.TERMINAL)
        slotTable.recompose(onSelectTab)
        assertEquals(listOf(Routes.SERVERS, Routes.TERMINAL), nav.backStack.toList())

        slotTable.tap(Routes.SERVERS)
        slotTable.recompose(onSelectTab)
        assertEquals(listOf(Routes.SERVERS), nav.backStack.toList())
        assertEquals(0, nav.launchSingleTopOnServersCount)
        assertEquals(listOf(Routes.TERMINAL), nav.savedStates[Routes.TERMINAL])

        // Continue cycling across all 3 tabs repeatedly
        slotTable.tap(Routes.SETTINGS)
        slotTable.recompose(onSelectTab)
        assertEquals(listOf(Routes.SERVERS, Routes.SETTINGS), nav.backStack.toList())

        slotTable.tap(Routes.SERVERS)
        slotTable.recompose(onSelectTab)
        assertEquals(listOf(Routes.SERVERS), nav.backStack.toList())
        assertEquals(0, nav.launchSingleTopOnServersCount)

        slotTable.tap(Routes.TERMINAL)
        slotTable.recompose(onSelectTab)
        assertEquals(listOf(Routes.SERVERS, Routes.TERMINAL), nav.backStack.toList())

        slotTable.tap(Routes.SETTINGS)
        slotTable.recompose(onSelectTab)
        assertEquals(listOf(Routes.SERVERS, Routes.SETTINGS), nav.backStack.toList())

        slotTable.tap(Routes.SERVERS)
        slotTable.recompose(onSelectTab)
        assertEquals(listOf(Routes.SERVERS), nav.backStack.toList())
        assertEquals(0, nav.launchSingleTopOnServersCount)

        // Tapping the already-selected tab is an idempotent no-op
        val navCallsBeforeNoOp = nav.navigateCalls
        slotTable.tap(Routes.SERVERS)
        assertEquals(Routes.SERVERS, nav.currentRoute)
        assertEquals(navCallsBeforeNoOp, nav.navigateCalls)

        // Stable identity check
        val rememberedRef = onSelectTab
        assertSame(rememberedRef, onSelectTab)
    }

    @Test
    fun terminalImeHideShowRemountNeverFreezesTerminalTab() {
        val nav = SimulatedNavController()
        val onSelectTab: (String) -> Unit = { route -> nav.navigateTopLevelTab(route) }
        var slotTable: SimulatedBottomBarSlotTable? = SimulatedBottomBarSlotTable(onSelectTab)

        // Switch to terminal
        slotTable!!.tap(Routes.TERMINAL)
        assertEquals(Routes.TERMINAL, nav.currentRoute)
        assertFalse(shouldHideBottomBar(Routes.TERMINAL, imeCoversBottomBar = false))

        // Soft keyboard rises above bottom bar -> bottomBar leaves composition
        assertTrue(shouldHideBottomBar(Routes.TERMINAL, imeCoversBottomBar = true))
        assertFalse(shouldHideBottomBar(Routes.SERVERS, imeCoversBottomBar = true))
        assertFalse(shouldHideBottomBar(Routes.SETTINGS, imeCoversBottomBar = true))
        slotTable = null

        // Soft keyboard closes while on `terminal` -> GravityBottomBar remounts fresh!
        assertFalse(shouldHideBottomBar(Routes.TERMINAL, imeCoversBottomBar = false))
        slotTable = SimulatedBottomBarSlotTable(onSelectTab)

        // terminal -> settings -> terminal -> servers -> terminal must all succeed
        slotTable.tap(Routes.SETTINGS)
        slotTable.recompose(onSelectTab)
        assertEquals(Routes.SETTINGS, nav.currentRoute)

        slotTable.tap(Routes.TERMINAL)
        slotTable.recompose(onSelectTab)
        assertEquals(Routes.TERMINAL, nav.currentRoute)

        slotTable.tap(Routes.SERVERS)
        slotTable.recompose(onSelectTab)
        assertEquals(Routes.SERVERS, nav.currentRoute)

        slotTable.tap(Routes.TERMINAL)
        slotTable.recompose(onSelectTab)
        assertEquals(Routes.TERMINAL, nav.currentRoute)
    }

    @Test
    fun settingsSubRoutesBackAndDirectTabJumpNeverFreezeSettingsOrPolluteSavedState() {
        val nav = SimulatedNavController()
        val onSelectTab: (String) -> Unit = { route -> nav.navigateTopLevelTab(route) }
        var slotTable: SimulatedBottomBarSlotTable? = SimulatedBottomBarSlotTable(onSelectTab)

        // 1. settings -> keys -> Back -> servers -> settings -> terminal -> settings
        slotTable!!.tap(Routes.SETTINGS)
        assertEquals(Routes.SETTINGS, nav.currentRoute)

        nav.openSubRouteSingleTop(Routes.KEYS)
        assertEquals(listOf(Routes.SERVERS, Routes.SETTINGS, Routes.KEYS), nav.backStack.toList())
        assertTrue(isSettingsSubRoute(Routes.KEYS))
        assertTrue(shouldHideBottomBar(Routes.KEYS, imeCoversBottomBar = false))
        assertTrue(isTopLevelTabSelected(Routes.KEYS, Routes.SETTINGS))
        slotTable = null // bottom bar unmounted on sub-route

        // User presses Back from Keys -> GravityBottomBar remounts fresh while on `settings`
        assertTrue(nav.popBackStack(Routes.KEYS, inclusive = true, saveState = false))
        assertEquals(Routes.SETTINGS, nav.currentRoute)
        assertFalse(shouldHideBottomBar(Routes.SETTINGS, imeCoversBottomBar = false))
        slotTable = SimulatedBottomBarSlotTable(onSelectTab)

        slotTable.tap(Routes.SERVERS)
        slotTable.recompose(onSelectTab)
        assertEquals(Routes.SERVERS, nav.currentRoute)

        slotTable.tap(Routes.SETTINGS)
        slotTable.recompose(onSelectTab)
        assertEquals(Routes.SETTINGS, nav.currentRoute)

        slotTable.tap(Routes.TERMINAL)
        slotTable.recompose(onSelectTab)
        assertEquals(Routes.TERMINAL, nav.currentRoute)

        slotTable.tap(Routes.SETTINGS)
        slotTable.recompose(onSelectTab)
        assertEquals(Routes.SETTINGS, nav.currentRoute)

        // 2. Direct tab jump from ToolsScreen (`onJumpToTerminal = { onSelectTab(Routes.TERMINAL) }`)
        // must discard `tools` BEFORE saving `settings` state so future `settings` taps never restore into `tools`.
        nav.openSubRouteSingleTop(Routes.TOOLS)
        assertEquals(listOf(Routes.SERVERS, Routes.SETTINGS, Routes.TOOLS), nav.backStack.toList())
        onSelectTab(Routes.TERMINAL)
        assertEquals(listOf(Routes.SERVERS, Routes.TERMINAL), nav.backStack.toList())
        assertEquals(listOf(Routes.SETTINGS), nav.savedStates[Routes.SETTINGS])

        // Tapping `settings` restores cleanly to `settings` (with visible bottom bar), NOT `tools`!
        onSelectTab(Routes.SETTINGS)
        assertEquals(listOf(Routes.SERVERS, Routes.SETTINGS), nav.backStack.toList())
        assertFalse(shouldHideBottomBar(nav.currentRoute!!, imeCoversBottomBar = false))

        // 3. Selecting `settings` while inside `sync` pops `sync` without redundant navigation
        nav.openSubRouteSingleTop(Routes.SYNC)
        assertEquals(listOf(Routes.SERVERS, Routes.SETTINGS, Routes.SYNC), nav.backStack.toList())
        val navCallsBefore = nav.navigateCalls
        onSelectTab(Routes.SETTINGS)
        assertEquals(listOf(Routes.SERVERS, Routes.SETTINGS), nav.backStack.toList())
        assertEquals(navCallsBefore, nav.navigateCalls)

        // 4. Nested sub-route `settings -> tools -> tunnels` unwinds all sub-routes cleanly on tab switch
        nav.openSubRouteSingleTop(Routes.TOOLS)
        nav.openSubRouteSingleTop(Routes.TUNNELS)
        assertTrue(isSettingsSubRoute(Routes.TUNNELS))
        assertTrue(shouldHideBottomBar(Routes.TUNNELS, imeCoversBottomBar = false))
        assertEquals(listOf(Routes.SERVERS, Routes.SETTINGS, Routes.TOOLS, Routes.TUNNELS), nav.backStack.toList())
        onSelectTab(Routes.TERMINAL)
        assertEquals(listOf(Routes.SERVERS, Routes.TERMINAL), nav.backStack.toList())
        assertEquals(listOf(Routes.SETTINGS), nav.savedStates[Routes.SETTINGS])
    }

    @Test
    fun resolveCurrentRouteAndUninitializedGraphGuard() {
        assertEquals(Routes.SERVERS, resolveCurrentRoute(null, null))
        assertEquals(Routes.TERMINAL, resolveCurrentRoute(null, Routes.TERMINAL))
        assertEquals(Routes.SETTINGS, resolveCurrentRoute(Routes.SETTINGS, Routes.SERVERS))

        val unreadyNav = SimulatedNavController(initialGraphReady = false)
        unreadyNav.navigateTopLevelTab(Routes.TERMINAL)
        assertEquals(listOf(Routes.SERVERS), unreadyNav.backStack.toList())
        assertEquals(0, unreadyNav.navigateCalls)
    }

    @Test
    fun fullScreenEditorAndSftpOverlaysHideBottomBarAndRemountCleanly() {
        val nav = SimulatedNavController()
        val onSelectTab: (String) -> Unit = { route -> nav.navigateTopLevelTab(route) }
        var slotTable: SimulatedBottomBarSlotTable? = SimulatedBottomBarSlotTable(onSelectTab)

        // 1. Opening "新建主机" / "编辑主机" on `servers` hides GravityBottomBar so it never covers or shrinks the sheet
        assertEquals(Routes.SERVERS, nav.currentRoute)
        assertFalse(shouldHideBottomBar(Routes.SERVERS, imeCoversBottomBar = false, fullScreenOverlayOpen = false))
        assertTrue(shouldHideBottomBar(Routes.SERVERS, imeCoversBottomBar = false, fullScreenOverlayOpen = true))
        assertTrue(shouldHideBottomBar(Routes.SERVERS, imeCoversBottomBar = true, fullScreenOverlayOpen = true))
        slotTable = null

        // Closing ServerEditorSheet remounts GravityBottomBar cleanly with working tab switches
        assertFalse(shouldHideBottomBar(Routes.SERVERS, imeCoversBottomBar = false, fullScreenOverlayOpen = false))
        slotTable = SimulatedBottomBarSlotTable(onSelectTab)
        slotTable.tap(Routes.TERMINAL)
        slotTable.recompose(onSelectTab)
        assertEquals(Routes.TERMINAL, nav.currentRoute)

        // 2. Opening SftpSheet on `terminal` hides GravityBottomBar even when IME is closed
        assertFalse(shouldHideBottomBar(Routes.TERMINAL, imeCoversBottomBar = false, fullScreenOverlayOpen = false))
        assertTrue(shouldHideBottomBar(Routes.TERMINAL, imeCoversBottomBar = false, fullScreenOverlayOpen = true))
        slotTable = null

        // Closing SftpSheet remounts GravityBottomBar cleanly
        assertFalse(shouldHideBottomBar(Routes.TERMINAL, imeCoversBottomBar = false, fullScreenOverlayOpen = false))
        slotTable = SimulatedBottomBarSlotTable(onSelectTab)
        slotTable.tap(Routes.SERVERS)
        slotTable.recompose(onSelectTab)
        assertEquals(Routes.SERVERS, nav.currentRoute)

        // 3. ServerEditorSheet sticky bottom "测试连接" action bar visibility policy
        assertTrue(shouldShowServerEditorBottomBar(imeVisible = false, screenHeightDp = 780))
        assertTrue(shouldShowServerEditorBottomBar(imeVisible = true, screenHeightDp = 780))
        assertTrue(shouldShowServerEditorBottomBar(imeVisible = true, screenHeightDp = 640))
        assertTrue(shouldShowServerEditorBottomBar(imeVisible = true, screenHeightDp = 480))
        assertTrue(shouldShowServerEditorBottomBar(imeVisible = false, screenHeightDp = 360))
        assertFalse(shouldShowServerEditorBottomBar(imeVisible = true, screenHeightDp = 479))
        assertFalse(shouldShowServerEditorBottomBar(imeVisible = true, screenHeightDp = 360))
    }

    @Test
    fun fullScreenSheetsUseSafeDrawingAndFlowRowWithoutSecondaryDialogWindow() {
        val uiDir = sequenceOf(
            File("src/main/java/com/gravityssh/app/features"),
            File("app/src/main/java/com/gravityssh/app/features")
        ).firstOrNull { it.isDirectory }
            ?: error("Could not locate com/gravityssh/app/features source directory from ${File(".").absolutePath}")

        val fullScreenSheetFiles = listOf(
            File(uiDir, "hosts/ServerEditorSheet.kt"),
            File(uiDir, "sftp/SftpSheet.kt"),
            File(uiDir, "sftp/SftpEditorDialog.kt")
        )
        for (sheetFile in fullScreenSheetFiles) {
            assertTrue("Missing ${sheetFile.path}", sheetFile.isFile)
            val src = sheetFile.readText()
            assertFalse(
                "${sheetFile.name} must not use secondary Compose Dialog window (b/391393405 clipping)",
                src.contains("androidx.compose.ui.window.Dialog") || Regex("""\bDialog\s*\(""").containsMatchIn(src)
            )
            assertTrue("${sheetFile.name} must apply WindowInsets.safeDrawing", src.contains("WindowInsets.safeDrawing"))
            assertTrue("${sheetFile.name} must register BackHandler", src.contains("BackHandler"))
        }

        val basicTabText = File(uiDir, "hosts/ServerBasicTab.kt").readText()
        assertTrue("ServerBasicTab must wrap option chips & color swatches via FlowRow", basicTabText.contains("FlowRow("))
        assertFalse("ServerBasicTab must not hide options off-screen via horizontalScroll", basicTabText.contains("horizontalScroll"))

        val securitySectionText = File(uiDir, "settings/SettingsSecuritySection.kt").readText()
        assertTrue("SettingsSecuritySection auto-lock chips must wrap via FlowRow", securitySectionText.contains("FlowRow("))
        assertFalse("SettingsSecuritySection must not hide chips via horizontalScroll", securitySectionText.contains("horizontalScroll"))

        val touchCursorCardText = File(uiDir, "settings/SettingsTouchCursorCard.kt").readText()
        assertTrue("SettingsTouchCursorCard mode & sensitivity chips must wrap via FlowRow", touchCursorCardText.contains("FlowRow("))

        val lockScreenText = File(uiDir, "lock/VaultLockScreen.kt").readText()
        assertTrue("VaultLockScreen must apply WindowInsets.safeDrawing", lockScreenText.contains("WindowInsets.safeDrawing"))

        val qrDialogText = File(uiDir, "sync/QrScannerDialog.kt").readText()
        assertTrue("QrScannerDialog must apply WindowInsets.safeDrawing", qrDialogText.contains("WindowInsets.safeDrawing"))

        val sasDialogText = File(uiDir, "sync/SyncSasDialogs.kt").readText()
        assertTrue("SyncSasDialogs must apply WindowInsets.safeDrawing", sasDialogText.contains("WindowInsets.safeDrawing"))

        // Adaptive QR scanner viewfinder height across compact landscape & full portrait viewports
        assertEquals(180, computeQrScannerPreviewHeightDp(320))
        assertEquals(187, computeQrScannerPreviewHeightDp(360))
        assertEquals(249, computeQrScannerPreviewHeightDp(480))
        assertEquals(300, computeQrScannerPreviewHeightDp(780))

        // Thread-safe epoch, room-code & byte formatting policies
        assertEquals("--", formatEpochSecShort(0L))
        assertEquals("--", formatEpochSecShort(-5L))
        assertEquals(formatEpochSecShort(1_735_689_600L), formatEpochSecShort(1_735_689_600_000L))
        assertEquals("ABCD-1234", formatSyncRoomCode("abcd 1234"))
        assertEquals("0 B", formatSyncBytes(0L))
        assertEquals("1.5 KiB", formatSyncBytes(1536L))
    }

    @Test
    fun uiSourceTreeHasZeroComposableLocalFunctionReferencesAndValidVersion() {
        val uiDir = sequenceOf(
            File("src/main/java/com/gravityssh/app/features"),
            File("app/src/main/java/com/gravityssh/app/features")
        ).firstOrNull { it.isDirectory }
            ?: error("Could not locate com/gravityssh/app/features source directory from ${File(".").absolutePath}")

        val sharedDir = File(uiDir.parentFile, "shared")
        val ktFiles = (uiDir.walkTopDown() + sharedDir.walkTopDown()).filter { it.isFile && it.extension == "kt" }.toList()
        assertTrue("Expected at least 30 UI Kotlin files, found ${ktFiles.size}", ktFiles.size >= 30)

        val forbiddenRefs = listOf(
            "::navigateTab",
            "::requestDismiss",
            "::updateDraft",
            "::deliverPaste",
            "::toggleKeyboard",
            "::submitPassword",
            "::submit",
            "::requestClose",
            "::closeShortcutEditor",
            "::closeTemplateEditor"
        )
        val nestedFunDeclRegex = Regex("""^\s{4,}fun\s+([A-Za-z_][A-Za-z0-9_]*)\s*\(""", RegexOption.MULTILINE)
        val anyCallableRefRegex = Regex("""(?<!Char)::(?!class\b)([A-Za-z_][A-Za-z0-9_]*)\b""")
        val violations = ArrayList<String>()

        for (file in ktFiles) {
            val text = file.readText()
            if (text.contains("默认官方中继")) {
                violations.add("${file.name}: contains non-canonical '默认官方中继' (expected '官方默认中继')")
            }
            if (!text.contains("@Composable")) continue

            for (forbidden in forbiddenRefs) {
                if (text.contains(forbidden)) {
                    violations.add("${file.name}: contains forbidden local function reference '$forbidden'")
                }
            }

            val nestedFunNames = nestedFunDeclRegex.findAll(text).map { it.groupValues[1] }.toSet()
            for (fnName in nestedFunNames) {
                val refPattern = Regex("""(?<![A-Za-z0-9_.])::${Regex.escape(fnName)}\b""")
                if (refPattern.containsMatchIn(text)) {
                    violations.add("${file.name}: contains '::$fnName' referencing nested function '$fnName'")
                }
            }

            for (match in anyCallableRefRegex.findAll(text)) {
                violations.add("${file.name}: contains @Composable FunctionReference '${match.value}'")
            }
        }

        assertTrue(
            "Found Kotlin FunctionReference or copy hazards inside @Composable files:\n${violations.joinToString("\n")}",
            violations.isEmpty()
        )

        val versionFile = sequenceOf(File("../VERSION"), File("VERSION")).firstOrNull { it.isFile }
            ?: error("Could not locate root VERSION file")
        val versionName = versionFile.readText().trim()
        assertEquals("2.5.1", versionName)
        val parts = versionName.substringBefore('+').substringBefore('-').split('.').map { it.toInt() }
        assertEquals(3, parts.size)
        val versionCode = parts[0] * 10000 + parts[1] * 100 + parts[2]
        assertEquals(20501, versionCode)

        val navHostText = File(sharedDir, "navigation/GravitySshNavHost.kt").readText()
        assertFalse(
            "GravityUnlockedContent must NOT clear activeSessionId when switching tabs",
            navHostText.contains("visibleTerminalSessionId")
        )

        val relayCardText = File(uiDir, "sync/SyncRelayCard.kt").readText()
        assertTrue(relayCardText.contains("启用官方中继"))
        assertTrue(relayCardText.contains("indication = null"))
        assertTrue(relayCardText.contains("WindowInsets.safeDrawing"))
        assertTrue(relayCardText.contains("imePadding()"))
        assertFalse(Regex("""\brememberSaveable\s*\(""").containsMatchIn(relayCardText))
    }

    @Test
    fun relayUnlockSevenTapWindowTimeoutAndMinimalistCopyPolicies() {
        var count = 0
        var lastAt = 0L

        // Taps 1..6 within 3000ms intervals increment without triggering
        for (expected in 1..6) {
            val now = expected * 500L
            val (nextCount, triggered) = advanceRelayUnlockTap(count, lastAt, now)
            assertEquals(expected, nextCount)
            assertFalse(triggered)
            count = nextCount
            lastAt = now
        }

        // Wait 3001ms (> 3000ms window) -> resets sequence to tap 1 instead of triggering
        val afterTimeout = lastAt + 3_001L
        val (resetCount, timedOutTrigger) = advanceRelayUnlockTap(count, lastAt, afterTimeout)
        assertEquals(1, resetCount)
        assertFalse(timedOutTrigger)
        count = resetCount
        lastAt = afterTimeout

        // Taps 2..6 at exact 3000ms boundary stay within window
        for (expected in 2..6) {
            val now = lastAt + 3_000L
            val (nextCount, triggered) = advanceRelayUnlockTap(count, lastAt, now)
            assertEquals(expected, nextCount)
            assertFalse(triggered)
            count = nextCount
            lastAt = now
        }

        // 7th tap triggers unlock dialog and resets counter to 0
        val seventhAt = lastAt + 400L
        val (afterTriggerCount, triggered) = advanceRelayUnlockTap(count, lastAt, seventhAt)
        assertEquals(0, afterTriggerCount)
        assertTrue(triggered)

        // Subsequent tap starts fresh at 1
        val (freshCount, freshTriggered) = advanceRelayUnlockTap(afterTriggerCount, seventhAt, seventhAt + 100L)
        assertEquals(1, freshCount)
        assertFalse(freshTriggered)

        // Clock rollback resets safely to 1
        val (rollbackCount, rollbackTriggered) = advanceRelayUnlockTap(4, 5_000L, 4_999L)
        assertEquals(1, rollbackCount)
        assertFalse(rollbackTriggered)

        // Minimalist relay copy across SettingsScreen & SyncRelayCard
        assertEquals("未配置中继", formatSettingsRelaySubtitle("disabled"))
        assertEquals("官方默认中继", formatSettingsRelaySubtitle("default"))
        assertEquals("自定义中继", formatSettingsRelaySubtitle("custom"))

        assertEquals("未配置中继", formatSyncRelayCardSubtitle(SyncRelayStatus(mode = "disabled")))
        assertEquals("官方默认中继", formatSyncRelayCardSubtitle(SyncRelayStatus(mode = "default")))
        assertEquals(
            "https://198.51.100.9:54843",
            formatSyncRelayCardSubtitle(
                SyncRelayStatus(
                    mode = "custom",
                    endpoint = "https://198.51.100.9:54843",
                    redactedUri = "synctool://relay?v=1&u=https%3A%2F%2F198.51.100.9%3A54843#[REDACTED]"
                )
            )
        )
        assertEquals("清除自定义中继", formatCustomRelayResetLabel(officialUnlocked = false))
        assertEquals("恢复官方默认中继", formatCustomRelayResetLabel(officialUnlocked = true))
    }

    @Test
    fun uiAsyncAndUploadPoliciesRethrowCancellationAndSanitizeNames() {
        var cancellationRethrown = false
        try {
            runCatchingNonCancel<Unit> { throw CancellationException("cancelled") }
        } catch (_: CancellationException) {
            cancellationRethrown = true
        }
        assertTrue("runCatchingNonCancel must rethrow CancellationException", cancellationRethrown)

        val failure = runCatchingNonCancel<String> { throw IllegalStateException("boom") }
        assertTrue(failure.isFailure)
        assertEquals("boom", failure.exceptionOrNull()?.message)
        assertEquals("ok", runCatchingNonCancel { "ok" }.getOrNull())

        assertEquals("upload.bin", sanitizeUploadDisplayName(null))
        assertEquals("upload.bin", sanitizeUploadDisplayName(".."))
        assertEquals("upload.bin", sanitizeUploadDisplayName("evil\u0000.sh"))
        assertEquals("config.yaml", sanitizeUploadDisplayName("C:\\temp\\sub/config.yaml"))
    }
}
