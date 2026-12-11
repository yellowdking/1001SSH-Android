package com.ssh1001.app.features.hosts

import com.ssh1001.app.core.ServerLatencyResult

internal fun formatLatencyBadgeText(latency: ServerLatencyResult): String =
    if (latency.reachable) "${latency.latencyMs}ms" else "超时"
