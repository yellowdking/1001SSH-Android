package com.gravityssh.app.features.hosts

import com.gravityssh.app.core.ServerLatencyResult

internal fun formatLatencyBadgeText(latency: ServerLatencyResult): String =
    if (latency.reachable) "${latency.latencyMs}ms" else "超时"
