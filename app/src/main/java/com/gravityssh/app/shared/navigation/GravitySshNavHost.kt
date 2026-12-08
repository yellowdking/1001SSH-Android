package com.gravityssh.app.shared.navigation

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.gravityssh.app.core.AppGraph
import com.gravityssh.app.features.keys.KeyVaultScreen
import com.gravityssh.app.features.lock.VaultLockScreen
import com.gravityssh.app.features.hosts.ServersScreen
import com.gravityssh.app.features.settings.SettingsScreen
import com.gravityssh.app.features.sync.SyncScreen
import com.gravityssh.app.features.terminal.TerminalWorkspaceScreen
import com.gravityssh.app.features.tools.ToolsScreen
import com.gravityssh.app.features.tunnels.TunnelsScreen
import com.gravityssh.app.shared.theme.AgAccent
import com.gravityssh.app.shared.theme.AgBg
import com.gravityssh.app.shared.theme.AgElevated
import com.gravityssh.app.shared.theme.AgText
import com.gravityssh.app.shared.theme.AgThemeState

internal fun NavHostController.navigateTopLevelTab(route: String) {
    val startDest = runCatching { graph.findStartDestination() }.getOrNull() ?: return
    executeTopLevelTabNavigation(
        targetRoute = route,
        hasStartDestination = { true },
        currentRoute = { currentDestination?.route },
        popSubRouteDiscardState = { subRoute ->
            popBackStack(subRoute, inclusive = true, saveState = false)
        },
        popToServersSaveState = {
            popBackStack(Routes.SERVERS, inclusive = false, saveState = true)
        },
        navigateSaveAndRestoreState = { target ->
            navigate(target) {
                popUpTo(startDest.id) { saveState = true }
                launchSingleTop = true
                restoreState = true
            }
        }
    )
}

@Composable
fun GravitySshRoot(graph: AppGraph) {
    val lockState by graph.lock.state.collectAsStateWithLifecycle()
    val activeCount by graph.activeSessionCount.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var bottomBarHeightDp by remember { mutableStateOf(0.dp) }

    LaunchedEffect(graph) {
        graph.toaster.events.collect { msg ->
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(msg)
        }
    }

    LaunchedEffect(lockState.initialized, lockState.locked) {
        if (!lockState.initialized || lockState.locked) {
            bottomBarHeightDp = 0.dp
            graph.terminal.setActiveSessionId(null)
        }
    }

    val isGlass = AgThemeState.currentSkin.isGlass
    val rootBg = if (isGlass) Color.Transparent else AgBg

    Box(modifier = Modifier.fillMaxSize().background(AgBg)) {
        if (isGlass) {
            AppleGlassBackdrop(modifier = Modifier.fillMaxSize())
        }
        when {
            !lockState.initialized -> {
                VaultSplashLoadingScreen(containerColor = rootBg)
            }
            lockState.locked -> {
                VaultLockScreen(
                    lockState = lockState,
                    masterKeyProvider = graph.masterKeyProvider,
                    onUnlockPassword = { pw, done -> graph.lock.unlockWithPassword(pw, done) },
                    onUnlockBiometric = { done -> graph.lock.unlockWithBiometricVerified(done) },
                    onResetCorruptedVault = { done -> graph.lock.resetVault(done) }
                )
            }
            else -> {
                GravityUnlockedContent(
                    graph = graph,
                    activeCount = activeCount,
                    onBottomBarHeightChange = { bottomBarHeightDp = it }
                )
            }
        }

        val snackbarModifier = if (bottomBarHeightDp > 0.dp) {
            Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = bottomBarHeightDp)
        } else {
            Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .imePadding()
        }
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = snackbarModifier
        ) { data ->
            Snackbar(
                snackbarData = data,
                containerColor = AgElevated,
                contentColor = AgText,
                actionColor = AgAccent
            )
        }
    }
}

@Composable
fun AppleGlassBackdrop(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width.coerceAtLeast(1f)
        val h = size.height.coerceAtLeast(1f)
        val span = maxOf(w, h)
        // 1. Silky diagonal Tahoe / iOS 26 pearlescent base light field
        drawRect(
            brush = Brush.linearGradient(
                colors = listOf(
                    Color(0xFFDCEEFF),
                    Color(0xFFEEF4FF),
                    Color(0xFFE0F6FA),
                    Color(0xFFF0EAFF)
                ),
                start = Offset.Zero,
                end = Offset(w, h)
            )
        )
        // 2. Sunlit Apple Blue caustic (top-left)
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(Color(0x3D007AFF), Color.Transparent),
                center = Offset(w * 0.14f, h * 0.12f),
                radius = span * 0.62f
            )
        )
        // 3. Sky Aqua refraction bloom (top-right)
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(Color(0x4232ADE6), Color.Transparent),
                center = Offset(w * 0.88f, h * 0.24f),
                radius = span * 0.56f
            )
        )
        // 4. Periwinkle Iris ambient caustic (bottom-right)
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(Color(0x337D7AFF), Color.Transparent),
                center = Offset(w * 0.84f, h * 0.85f),
                radius = span * 0.60f
            )
        )
        // 5. Crystal Mint refraction (bottom-left)
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(Color(0x292DD4BF), Color.Transparent),
                center = Offset(w * 0.18f, h * 0.82f),
                radius = span * 0.54f
            )
        )
        // 6. Warm pearl sunlight highlight (upper-center)
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(Color(0x66FFFFFF), Color.Transparent),
                center = Offset(w * 0.50f, h * 0.18f),
                radius = span * 0.48f
            )
        )
    }
}

@Composable
private fun VaultSplashLoadingScreen(containerColor: Color = AgBg) {
    Box(
        modifier = Modifier.fillMaxSize().background(containerColor),
        contentAlignment = Alignment.Center
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(32.dp),
            strokeWidth = 2.5.dp,
            color = AgAccent
        )
    }
}

@Composable
private fun GravityUnlockedContent(
    graph: AppGraph,
    activeCount: Int,
    onBottomBarHeightChange: (Dp) -> Unit
) {
    val navController = rememberNavController()
    val backStack by navController.currentBackStackEntryAsState()
    val currentRoute = resolveCurrentRoute(
        backStackRoute = backStack?.destination?.route,
        liveDestinationRoute = navController.currentDestination?.route
    )
    DisposableEffect(graph) {
        onDispose {
            graph.terminal.setActiveSessionId(null)
        }
    }
    val density = LocalDensity.current
    val imeInsets = WindowInsets.ime
    val navInsets = WindowInsets.navigationBars
    // Hide terminal bottom bar only once IME rises past the bottom bar height to avoid a downward jump.
    val imeCoversBottomBar by remember(density, imeInsets, navInsets) {
        val barHeightPx = with(density) { 80.dp.roundToPx() }
        derivedStateOf {
            val imeBottom = imeInsets.getBottom(density)
            val threshold = navInsets.getBottom(density) + barHeightPx
            imeBottom >= threshold
        }
    }
    var serversOverlayOpen by remember { mutableStateOf(false) }
    var terminalOverlayOpen by remember { mutableStateOf(false) }
    val fullScreenOverlayOpen =
        (currentRoute == Routes.SERVERS && serversOverlayOpen) ||
            (currentRoute == Routes.TERMINAL && terminalOverlayOpen)
    val hideBottomBar = shouldHideBottomBar(
        currentRoute = currentRoute,
        imeCoversBottomBar = imeCoversBottomBar,
        fullScreenOverlayOpen = fullScreenOverlayOpen
    )

    LaunchedEffect(hideBottomBar) {
        if (hideBottomBar) onBottomBarHeightChange(0.dp)
    }

    val onSelectTab: (String) -> Unit = remember(navController) {
        { route -> navController.navigateTopLevelTab(route) }
    }

    val rootContainerColor = if (AgThemeState.currentSkin.isGlass) Color.Transparent else AgBg

    Scaffold(
        containerColor = rootContainerColor,
        bottomBar = {
            if (!hideBottomBar) {
                Box(
                    modifier = Modifier.onSizeChanged { size ->
                        onBottomBarHeightChange(with(density) { size.height.toDp() })
                    }
                ) {
                    GravityBottomBar(
                        currentRoute = currentRoute,
                        activeSessionCount = activeCount,
                        onSelect = onSelectTab
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(rootContainerColor)
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
        ) {
            NavHost(
                navController = navController,
                startDestination = Routes.SERVERS,
                enterTransition = { EnterTransition.None },
                exitTransition = { ExitTransition.None },
                popEnterTransition = { EnterTransition.None },
                popExitTransition = { ExitTransition.None }
            ) {
                composable(Routes.SERVERS) {
                    val lockState by graph.lock.state.collectAsStateWithLifecycle()
                    val canLock = lockState.hasPassword || lockState.biometricEnabled
                    ServersScreen(
                        hosts = graph.hosts,
                        keys = graph.keys,
                        batch = graph.batch,
                        tunnels = graph.tunnels,
                        tools = graph.tools,
                        onConnectAndOpenTerminal = { server ->
                            graph.terminal.openSessionAsync(server)
                            onSelectTab(Routes.TERMINAL)
                        },
                        onOverlayOpenChange = { serversOverlayOpen = it },
                        onLock = if (canLock) ({ graph.lock.lockNow() }) else null
                    )
                }
                composable(Routes.TERMINAL) {
                    TerminalWorkspaceScreen(
                        terminal = graph.terminal,
                        sftp = graph.sftp,
                        tools = graph.tools,
                        hosts = graph.hosts,
                        tunnels = graph.tunnels,
                        ops = graph.ops,
                        settings = graph.settings,
                        onJumpToServers = { onSelectTab(Routes.SERVERS) },
                        onOverlayOpenChange = { terminalOverlayOpen = it }
                    )
                }
                composable(Routes.KEYS) {
                    KeyVaultScreen(
                        keys = graph.keys,
                        hosts = graph.hosts,
                        onBack = { navController.popBackStack(Routes.KEYS, inclusive = true) }
                    )
                }
                composable(Routes.TOOLS) {
                    ToolsScreen(
                        tools = graph.tools,
                        hosts = graph.hosts,
                        batch = graph.batch,
                        terminal = graph.terminal,
                        activeSessionId = graph.activeSessionId,
                        onJumpToTerminal = { onSelectTab(Routes.TERMINAL) },
                        onOpenTunnels = { navController.navigate(Routes.TUNNELS) { launchSingleTop = true } },
                        onBack = { navController.popBackStack(Routes.TOOLS, inclusive = true) }
                    )
                }
                composable(Routes.TUNNELS) {
                    TunnelsScreen(
                        tunnels = graph.tunnels,
                        hosts = graph.hosts,
                        onBack = { navController.popBackStack(Routes.TUNNELS, inclusive = true) }
                    )
                }
                composable(Routes.SETTINGS) {
                    SettingsScreen(
                        settings = graph.settings,
                        lock = graph.lock,
                        diagnostics = graph.diagnostics,
                        hosts = graph.hosts,
                        snapshots = graph.snapshots,
                        navSummary = graph.navSummary,
                        onOpenSync = { navController.navigate(Routes.SYNC) { launchSingleTop = true } },
                        onOpenKeys = { navController.navigate(Routes.KEYS) { launchSingleTop = true } },
                        onOpenTools = { navController.navigate(Routes.TOOLS) { launchSingleTop = true } },
                        onOpenTunnels = { navController.navigate(Routes.TUNNELS) { launchSingleTop = true } }
                    )
                }
                composable(Routes.SYNC) {
                    SyncScreen(
                        sync = graph.sync,
                        onBack = { navController.popBackStack(Routes.SYNC, inclusive = true) }
                    )
                }
            }
        }
    }
}
