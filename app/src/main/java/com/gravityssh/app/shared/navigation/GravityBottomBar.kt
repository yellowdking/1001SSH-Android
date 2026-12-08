package com.gravityssh.app.shared.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.gravityssh.app.shared.components.AgIcons
import com.gravityssh.app.shared.components.agLiquidGlassBar
import com.gravityssh.app.shared.theme.AgAccent
import com.gravityssh.app.shared.theme.AgMuted
import com.gravityssh.app.shared.theme.AgSurface
import com.gravityssh.app.shared.theme.AgThemeState

private data class NavTab(val route: String, val label: String, val icon: ImageVector)

private val BOTTOM_TABS = listOf(
    NavTab(Routes.SERVERS, "主机", AgIcons.Dns),
    NavTab(Routes.TERMINAL, "终端", AgIcons.Terminal),
    NavTab(Routes.SETTINGS, "设置", Icons.Rounded.Settings)
)

@Composable
fun GravityBottomBar(
    currentRoute: String,
    activeSessionCount: Int,
    onSelect: (String) -> Unit
) {
    // Use referential equality so even if a caller ever passed two distinct instances that compare
    // structurally equal (e.g., Kotlin FunctionReference), item click handlers invoke the latest one.
    val latestOnSelectState = remember {
        mutableStateOf(onSelect, referentialEqualityPolicy())
    }
    latestOnSelectState.value = onSelect
    val isGlass = AgThemeState.currentSkin.isGlass

    NavigationBar(
        modifier = if (isGlass) Modifier.agLiquidGlassBar(topEdgeHighlight = true, bottomEdgeHighlight = false) else Modifier,
        containerColor = if (isGlass) Color.Transparent else AgSurface,
        tonalElevation = 0.dp
    ) {
        BOTTOM_TABS.forEach { tab ->
            val selected = isTopLevelTabSelected(currentRoute, tab.route)
            NavigationBarItem(
                selected = selected,
                onClick = { latestOnSelectState.value(tab.route) },
                icon = {
                    if (tab.route == Routes.TERMINAL && activeSessionCount > 0) {
                        BadgedBox(
                            badge = {
                                Badge(containerColor = AgAccent, contentColor = Color.White) {
                                    Text(activeSessionCount.toString())
                                }
                            }
                        ) { Icon(tab.icon, contentDescription = tab.label) }
                    } else {
                        Icon(tab.icon, contentDescription = tab.label)
                    }
                },
                label = {
                    Text(
                        text = tab.label,
                        fontWeight = if (isGlass && selected) FontWeight.SemiBold else FontWeight.Normal
                    )
                },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = if (isGlass) Color.White else AgAccent,
                    selectedTextColor = AgAccent,
                    unselectedIconColor = AgMuted,
                    unselectedTextColor = AgMuted,
                    indicatorColor = if (isGlass) AgAccent.copy(alpha = 0.88f) else AgAccent.copy(alpha = 0.14f)
                )
            )
        }
    }
}
