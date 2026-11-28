package com.gravityssh.app.ui.navigation

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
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
import com.gravityssh.app.model.SessionStatus
import com.gravityssh.app.ui.AppViewModel
import com.gravityssh.app.ui.resetCorruptedVault
import com.gravityssh.app.ui.unlockVault
import com.gravityssh.app.ui.unlockVaultWithBiometric
import com.gravityssh.app.ui.keys.KeyVaultScreen
import com.gravityssh.app.ui.lock.VaultLockScreen
import com.gravityssh.app.ui.servers.ServersScreen
import com.gravityssh.app.ui.settings.SettingsScreen
import com.gravityssh.app.ui.sync.SyncScreen
import com.gravityssh.app.ui.terminal.TerminalWorkspaceScreen
import com.gravityssh.app.ui.theme.AgAccent
import com.gravityssh.app.ui.theme.AgBg
import com.gravityssh.app.ui.theme.AgElevated
import com.gravityssh.app.ui.theme.AgText
import com.gravityssh.app.ui.tools.ToolsScreen
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

object Routes {
    const val SERVERS = "servers"
    const val TERMINAL = "terminal"
    const val KEYS = "keys"
    const val TOOLS = "tools"
    const val SETTINGS = "settings"
    const val SYNC = "sync"
}

internal fun isSettingsSubRoute(route: String?): Boolean =
    route == Routes.SYNC || route == Routes.KEYS || route == Routes.TOOLS

internal fun shouldHideBottomBar(currentRoute: String, imeCoversBottomBar: Boolean): Boolean =
    isSettingsSubRoute(currentRoute) || (currentRoute == Routes.TERMINAL && imeCoversBottomBar)

internal fun resolveCurrentRoute(
    backStackRoute: String?,
    liveDestinationRoute: String?
): String = backStackRoute ?: liveDestinationRoute ?: Routes.SERVERS

internal inline fun executeTopLevelTabNavigation(
    targetRoute: String,
    hasStartDestination: () -> Boolean,
    currentRoute: () -> String?,
    popSubRouteDiscardState: (subRoute: String) -> Boolean,
    popToServersSaveState: () -> Boolean,
    navigateSaveAndRestoreState: (route: String) -> Unit
) {
    if (!hasStartDestination()) return
    val curRoute = currentRoute()
    if (curRoute != null && isSettingsSubRoute(curRoute)) {
        popSubRouteDiscardState(curRoute)
    }
    if (currentRoute() == targetRoute) return
    if (targetRoute == Routes.SERVERS && popToServersSaveState()) {
        return
    }
    navigateSaveAndRestoreState(targetRoute)
}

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
fun GravitySshRoot(viewModel: AppViewModel) {
    val lockState by remember(viewModel) {
        viewModel.vaultState.map { it.lockState }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = viewModel.vaultState.value.lockState)
    val activeCount by remember(viewModel) {
        viewModel.sessionTabs
            .map { tabs ->
                tabs.count { it.status == SessionStatus.CONNECTED || it.status == SessionStatus.CONNECTING }
            }
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = 0)
    val snackbarHostState = remember { SnackbarHostState() }
    var bottomBarHeightDp by remember { mutableStateOf(0.dp) }

    LaunchedEffect(viewModel) {
        viewModel.toastEvents.collect { msg ->
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(msg)
        }
    }

    LaunchedEffect(lockState.initialized, lockState.locked) {
        if (!lockState.initialized || lockState.locked) {
            bottomBarHeightDp = 0.dp
            viewModel.container.sshSessionManager.setActiveSessionId(null)
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(AgBg)) {
        when {
            !lockState.initialized -> {
                VaultSplashLoadingScreen()
            }
            lockState.locked -> {
                VaultLockScreen(
                    lockState = lockState,
                    masterKeyProvider = viewModel.container.vaultRepository.masterKeyProvider,
                    onUnlockPassword = { pw, done -> viewModel.unlockVault(pw, done) },
                    onUnlockBiometric = { done -> viewModel.unlockVaultWithBiometric(done) },
                    onResetCorruptedVault = { done -> viewModel.resetCorruptedVault(done) }
                )
            }
            else -> {
                GravityUnlockedContent(
                    viewModel = viewModel,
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
private fun VaultSplashLoadingScreen() {
    Box(
        modifier = Modifier.fillMaxSize().background(AgBg),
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
    viewModel: AppViewModel,
    activeCount: Int,
    onBottomBarHeightChange: (Dp) -> Unit
) {
    val navController = rememberNavController()
    val backStack by navController.currentBackStackEntryAsState()
    val currentRoute = resolveCurrentRoute(
        backStackRoute = backStack?.destination?.route,
        liveDestinationRoute = navController.currentDestination?.route
    )
    val activeSessionId by viewModel.activeSessionId.collectAsStateWithLifecycle()
    val visibleTerminalSessionId = if (currentRoute == Routes.TERMINAL) activeSessionId else null

    LaunchedEffect(visibleTerminalSessionId) {
        viewModel.container.sshSessionManager.setActiveSessionId(visibleTerminalSessionId)
    }
    DisposableEffect(viewModel) {
        onDispose {
            viewModel.container.sshSessionManager.setActiveSessionId(null)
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
    val hideBottomBar = shouldHideBottomBar(currentRoute, imeCoversBottomBar)

    LaunchedEffect(hideBottomBar) {
        if (hideBottomBar) onBottomBarHeightChange(0.dp)
    }

    val onSelectTab: (String) -> Unit = remember(navController) {
        { route -> navController.navigateTopLevelTab(route) }
    }

    Scaffold(
        containerColor = AgBg,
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
                .background(AgBg)
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
        ) {
            NavHost(
                navController = navController,
                startDestination = Routes.SERVERS,
                enterTransition = { EnterTransition.None },
                exitTransition = { ExitTransition.None },
                popEnterTransition = { EnterTransition.None },
                popExitTransition = { EnterTransition.None }
            ) {
                composable(Routes.SERVERS) {
                    ServersScreen(
                        viewModel = viewModel,
                        onConnectAndOpenTerminal = { server ->
                            viewModel.openServerSession(server)
                            onSelectTab(Routes.TERMINAL)
                        }
                    )
                }
                composable(Routes.TERMINAL) {
                    TerminalWorkspaceScreen(
                        viewModel = viewModel,
                        onJumpToServers = { onSelectTab(Routes.SERVERS) }
                    )
                }
                composable(Routes.KEYS) {
                    KeyVaultScreen(
                        viewModel = viewModel,
                        onBack = { navController.popBackStack(Routes.KEYS, inclusive = true) }
                    )
                }
                composable(Routes.TOOLS) {
                    ToolsScreen(
                        viewModel = viewModel,
                        onJumpToTerminal = { onSelectTab(Routes.TERMINAL) },
                        onBack = { navController.popBackStack(Routes.TOOLS, inclusive = true) }
                    )
                }
                composable(Routes.SETTINGS) {
                    SettingsScreen(
                        viewModel = viewModel,
                        onOpenSync = { navController.navigate(Routes.SYNC) { launchSingleTop = true } },
                        onOpenKeys = { navController.navigate(Routes.KEYS) { launchSingleTop = true } },
                        onOpenTools = { navController.navigate(Routes.TOOLS) { launchSingleTop = true } }
                    )
                }
                composable(Routes.SYNC) {
                    SyncScreen(
                        viewModel = viewModel,
                        onBack = { navController.popBackStack(Routes.SYNC, inclusive = true) }
                    )
                }
            }
        }
    }
}
