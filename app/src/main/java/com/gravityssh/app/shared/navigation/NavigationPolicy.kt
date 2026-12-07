package com.gravityssh.app.shared.navigation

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

internal fun isTopLevelTabSelected(currentRoute: String, tabRoute: String): Boolean =
    currentRoute == tabRoute || (tabRoute == Routes.SETTINGS && isSettingsSubRoute(currentRoute))

internal fun shouldHideBottomBar(
    currentRoute: String,
    imeCoversBottomBar: Boolean,
    fullScreenOverlayOpen: Boolean = false
): Boolean =
    fullScreenOverlayOpen ||
        isSettingsSubRoute(currentRoute) ||
        (currentRoute == Routes.TERMINAL && imeCoversBottomBar)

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
