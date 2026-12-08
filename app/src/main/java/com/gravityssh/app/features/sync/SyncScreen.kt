package com.gravityssh.app.features.sync

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gravityssh.app.shared.components.AgBadge
import com.gravityssh.app.shared.components.AgStatusBanner
import com.gravityssh.app.shared.components.agLiquidGlassBar
import com.gravityssh.app.shared.theme.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SyncScreen(sync: SyncStore, onBack: () -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val state by sync.state.collectAsStateWithLifecycle()
    val actionBusy = state.actionBusy
    val lastSummary = state.lastSummary

    // Default to Mode 0 (Paired Devices) when pairedDevices is non-empty, else Mode 1 (One-Shot Send)
    var userTabChoice by rememberSaveable { mutableStateOf<Int?>(null) }
    val selectedTab = userTabChoice ?: if (state.pairedDevices.isNotEmpty() || state.inboxItems.isNotEmpty()) 0 else 1

    DisposableEffect(lifecycleOwner, sync, context) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    sync.refreshOverview()
                    sync.refreshInbox(silent = true)
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            val changingConfig = context.findSyncActivity()?.isChangingConfigurations == true
            if (!changingConfig) {
                val curStage = sync.state.value.flowStage
                if (curStage == SyncFlowStage.WAITING_PEER ||
                    curStage == SyncFlowStage.AWAITING_SAS_INPUT ||
                    curStage == SyncFlowStage.AWAITING_SAS_CONFIRM
                ) {
                    sync.cancelFlow()
                } else {
                    sync.clearTransientBanners()
                }
                sync.clearLastSummary()
            }
        }
    }

    val isGlass = AgThemeState.currentSkin.isGlass

    Scaffold(
        containerColor = if (isGlass) Color.Transparent else AgBg,
        topBar = {
            TopAppBar(
                modifier = if (isGlass) Modifier.agLiquidGlassBar(topEdgeHighlight = false, bottomEdgeHighlight = false) else Modifier,
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回", tint = AgText)
                    }
                },
                title = { Text("多端同步", style = MaterialTheme.typography.titleLarge, color = AgText) },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = if (isGlass) Color.Transparent else AgSurface
                )
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding)
                .imePadding()
        ) {
            TabRow(
                selectedTabIndex = selectedTab,
                modifier = if (isGlass) Modifier.agLiquidGlassBar(topEdgeHighlight = false, bottomEdgeHighlight = true) else Modifier,
                containerColor = if (isGlass) Color.Transparent else AgSurface,
                contentColor = AgAccent
            ) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { userTabChoice = 0 },
                    text = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                "已配对设备",
                                color = if (selectedTab == 0) AgText else AgMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (state.inboxItems.isNotEmpty()) {
                                AgBadge(text = "${state.inboxItems.size}", color = AgCyan)
                            }
                        }
                    }
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { userTabChoice = 1 },
                    text = {
                        Text("发送", color = if (selectedTab == 1) AgText else AgMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                )
                Tab(
                    selected = selectedTab == 2,
                    onClick = { userTabChoice = 2 },
                    text = {
                        Text("接收", color = if (selectedTab == 2) AgText else AgMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                SyncRelayCard(sync = sync, state = state)

                state.errorMessage?.takeIf { it.isNotBlank() && state.flowStage != SyncFlowStage.AWAITING_SAS_INPUT }?.let { err ->
                    AgStatusBanner(message = err.substringBefore('#'), color = AgDanger)
                }

                if (state.flowStage == SyncFlowStage.COMPLETED && state.statusMessage.isNotBlank()) {
                    AgStatusBanner(
                        message = state.statusMessage,
                        color = AgSuccess,
                        icon = Icons.Rounded.CheckCircle
                    )
                }

                lastSummary?.let { summary ->
                    SyncSummaryBanner(
                        summary = summary,
                        onDismiss = { sync.clearLastSummary() }
                    )
                }

                val preview = state.pendingPreview
                if (state.flowStage == SyncFlowStage.READY_PREVIEW && preview != null) {
                    SyncPreviewCard(
                        preview = preview,
                        busy = actionBusy,
                        onMerge = { sync.applyPendingPreview("merge") },
                        onOverwrite = { sync.applyPendingPreview("overwrite") },
                        onDiscard = { sync.clearPendingPreview() }
                    )
                }

                when (selectedTab) {
                    0 -> SyncPairedCard(sync = sync, state = state, actionBusy = actionBusy)
                    1 -> SyncSendCard(sync = sync, state = state)
                    else -> SyncReceiveCard(sync = sync, state = state)
                }
            }
        }
    }

    SyncSasDialogs(state = state, sync = sync)
}

private tailrec fun Context.findSyncActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findSyncActivity()
    else -> null
}
