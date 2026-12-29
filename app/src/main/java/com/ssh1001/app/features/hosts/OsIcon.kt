package com.ssh1001.app.features.hosts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ssh1001.app.shared.theme.AgMuted

internal fun formatOsDisplayName(osId: String): String = when (osId.lowercase()) {
    "ubuntu" -> "Ubuntu"
    "debian" -> "Debian"
    "centos" -> "CentOS"
    "rocky" -> "Rocky Linux"
    "alma" -> "AlmaLinux"
    "alpine" -> "Alpine"
    "fedora" -> "Fedora"
    "arch" -> "Arch Linux"
    "openwrt" -> "OpenWrt"
    "opensuse" -> "openSUSE"
    "kali" -> "Kali Linux"
    "raspbian" -> "Raspberry Pi OS"
    "synology" -> "Synology"
    "macos" -> "macOS"
    "freebsd" -> "FreeBSD"
    "openbsd" -> "OpenBSD"
    "windows" -> "Windows"
    "linux" -> "Linux"
    else -> ""
}

@Composable
internal fun HostOsIcon(
    osId: String,
    modifier: Modifier = Modifier,
    size: Dp = 16.dp,
    tint: Color = AgMuted
) {
    val id = osId.lowercase()
    val label = formatOsDisplayName(id)
    Canvas(
        modifier = modifier
            .size(size)
            .semantics {
                if (label.isNotEmpty()) contentDescription = label
            }
    ) {
        val u = this.size.minDimension / 16f
        val stroke = Stroke(width = 1.4f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
        when (id) {
            "ubuntu" -> {
                drawCircle(tint, radius = 4.4f * u, center = Offset(8f * u, 8f * u), style = stroke)
                drawCircle(tint, radius = 1.2f * u, center = Offset(8f * u, 2.5f * u))
                drawCircle(tint, radius = 1.2f * u, center = Offset(3.3f * u, 10.7f * u))
                drawCircle(tint, radius = 1.2f * u, center = Offset(12.7f * u, 10.7f * u))
            }
            "debian" -> {
                drawCircle(tint, radius = 5.4f * u, center = Offset(8f * u, 8f * u), style = stroke)
                drawCircle(tint, radius = 2.4f * u, center = Offset(8.5f * u, 7.6f * u), style = stroke)
            }
            "centos", "rocky", "alma" -> {
                val p = Path().apply {
                    moveTo(8f * u, 2f * u)
                    lineTo(13.5f * u, 5.2f * u)
                    lineTo(13.5f * u, 10.8f * u)
                    lineTo(8f * u, 14f * u)
                    lineTo(2.5f * u, 10.8f * u)
                    lineTo(2.5f * u, 5.2f * u)
                    close()
                }
                drawPath(p, tint, style = stroke)
                drawLine(tint.copy(alpha = 0.45f), Offset(8f * u, 2f * u), Offset(8f * u, 14f * u), strokeWidth = 1.1f * u)
            }
            "alpine" -> {
                val p = Path().apply {
                    moveTo(2f * u, 12f * u)
                    lineTo(6.8f * u, 4.5f * u)
                    lineTo(10.5f * u, 10.5f * u)
                    lineTo(12f * u, 8.2f * u)
                    lineTo(14f * u, 12f * u)
                    close()
                }
                drawPath(p, tint, style = stroke)
            }
            "fedora" -> {
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(2.5f * u, 2.5f * u),
                    size = Size(11f * u, 11f * u),
                    cornerRadius = CornerRadius(3.2f * u, 3.2f * u),
                    style = stroke
                )
                drawLine(tint, Offset(8.5f * u, 11.5f * u), Offset(8.5f * u, 5.5f * u), strokeWidth = 1.4f * u, cap = StrokeCap.Round)
                drawLine(tint, Offset(6.5f * u, 8.3f * u), Offset(10.8f * u, 8.3f * u), strokeWidth = 1.4f * u, cap = StrokeCap.Round)
            }
            "arch" -> {
                val p = Path().apply {
                    moveTo(8f * u, 2.2f * u)
                    lineTo(13.2f * u, 13.5f * u)
                    lineTo(8f * u, 11.4f * u)
                    lineTo(2.8f * u, 13.5f * u)
                    close()
                }
                drawPath(p, tint, style = stroke)
            }
            "openwrt" -> {
                drawArc(tint, startAngle = -140f, sweepAngle = 100f, useCenter = false, topLeft = Offset(2f * u, 4f * u), size = Size(12f * u, 12f * u), style = stroke)
                drawArc(tint, startAngle = -140f, sweepAngle = 100f, useCenter = false, topLeft = Offset(4.5f * u, 6.5f * u), size = Size(7f * u, 7f * u), style = stroke)
                drawCircle(tint, radius = 1.3f * u, center = Offset(8f * u, 12f * u))
            }
            "synology" -> {
                drawRoundRect(tint, Offset(2.5f * u, 3f * u), Size(11f * u, 10f * u), CornerRadius(2f * u, 2f * u), style = stroke)
                drawLine(tint, Offset(6f * u, 3f * u), Offset(6f * u, 13f * u), strokeWidth = 1.3f * u)
                drawLine(tint, Offset(8.8f * u, 6.5f * u), Offset(11.2f * u, 6.5f * u), strokeWidth = 1.3f * u, cap = StrokeCap.Round)
                drawLine(tint, Offset(8.8f * u, 9.5f * u), Offset(11.2f * u, 9.5f * u), strokeWidth = 1.3f * u, cap = StrokeCap.Round)
            }
            "macos" -> {
                drawCircle(tint, radius = 4.3f * u, center = Offset(8f * u, 9.2f * u), style = stroke)
                drawLine(tint, Offset(8f * u, 4.5f * u), Offset(10f * u, 2.2f * u), strokeWidth = 1.5f * u, cap = StrokeCap.Round)
            }
            "freebsd", "openbsd" -> {
                drawCircle(tint, radius = 4.3f * u, center = Offset(8f * u, 8.8f * u), style = stroke)
                drawLine(tint, Offset(4.5f * u, 5.8f * u), Offset(3f * u, 2.8f * u), strokeWidth = 1.4f * u, cap = StrokeCap.Round)
                drawLine(tint, Offset(11.5f * u, 5.8f * u), Offset(13f * u, 2.8f * u), strokeWidth = 1.4f * u, cap = StrokeCap.Round)
            }
            "windows" -> {
                val r = CornerRadius(0.6f * u, 0.6f * u)
                drawRoundRect(tint, Offset(2.5f * u, 2.8f * u), Size(4.6f * u, 4.6f * u), r, style = stroke)
                drawRoundRect(tint, Offset(8.9f * u, 2.8f * u), Size(4.6f * u, 4.6f * u), r, style = stroke)
                drawRoundRect(tint, Offset(2.5f * u, 8.8f * u), Size(4.6f * u, 4.6f * u), r, style = stroke)
                drawRoundRect(tint, Offset(8.9f * u, 8.8f * u), Size(4.6f * u, 4.6f * u), r, style = stroke)
            }
            "opensuse", "kali", "raspbian", "linux" -> {
                drawOval(tint, Offset(4.2f * u, 2.4f * u), Size(7.6f * u, 10.8f * u), style = stroke)
                drawCircle(tint, radius = 0.8f * u, center = Offset(6.7f * u, 6f * u))
                drawCircle(tint, radius = 0.8f * u, center = Offset(9.3f * u, 6f * u))
                drawLine(tint, Offset(6.8f * u, 8.2f * u), Offset(9.2f * u, 8.2f * u), strokeWidth = 1.2f * u, cap = StrokeCap.Round)
            }
            else -> {
                // Generic minimalist server icon
                val r = CornerRadius(1.4f * u, 1.4f * u)
                drawRoundRect(tint, Offset(2.5f * u, 2.6f * u), Size(11f * u, 4.6f * u), r, style = stroke)
                drawRoundRect(tint, Offset(2.5f * u, 8.8f * u), Size(11f * u, 4.6f * u), r, style = stroke)
                drawCircle(tint, radius = 0.8f * u, center = Offset(5f * u, 4.9f * u))
                drawCircle(tint, radius = 0.8f * u, center = Offset(5f * u, 11.1f * u))
            }
        }
    }
}
