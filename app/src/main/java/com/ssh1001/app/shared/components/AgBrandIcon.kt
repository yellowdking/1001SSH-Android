package com.ssh1001.app.shared.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Composable
fun AgBrandIcon(
    modifier: Modifier = Modifier,
    size: Dp = 28.dp,
    @Suppress("UNUSED_PARAMETER") showTile: Boolean = false
) {
    Canvas(modifier = modifier.size(size)) {
        val sx = this.size.width / 100f
        val sy = this.size.height / 100f
        val u = (sx + sy) * 0.5f

        drawRoundRect(
            brush = Brush.linearGradient(
                colors = listOf(Color(0xFF1D4ED8), Color(0xFF172554), Color(0xFF0A1022)),
                start = Offset(10f * sx, 0f),
                end = Offset(92f * sx, 100f * sy)
            ),
            topLeft = Offset(3f * sx, 3f * sy),
            size = Size(94f * sx, 94f * sy),
            cornerRadius = CornerRadius(23f * sx, 23f * sy)
        )

        drawRoundRect(
            brush = Brush.linearGradient(
                colors = listOf(Color(0xFF93C5FD).copy(alpha = 0.24f), Color.Transparent),
                start = Offset(20f * sx, 4f * sy),
                end = Offset(72f * sx, 56f * sy)
            ),
            topLeft = Offset(8f * sx, 8f * sy),
            size = Size(84f * sx, 84f * sy),
            cornerRadius = CornerRadius(19f * sx, 19f * sy)
        )

        drawRoundRect(
            brush = Brush.linearGradient(
                colors = listOf(Color(0xFF93C5FD).copy(alpha = 0.55f), Color(0xFF3B82F6).copy(alpha = 0.22f)),
                start = Offset(0f, 0f),
                end = Offset(this.size.width, this.size.height)
            ),
            topLeft = Offset(3.5f * sx, 3.5f * sy),
            size = Size(93f * sx, 93f * sy),
            cornerRadius = CornerRadius(22.5f * sx, 22.5f * sy),
            style = Stroke(width = 2.2f * u)
        )

        drawRoundRect(
            color = Color(0xFF070D1D).copy(alpha = 0.55f),
            topLeft = Offset(15f * sx, 17f * sy),
            size = Size(70f * sx, 66f * sy),
            cornerRadius = CornerRadius(14f * sx, 14f * sy)
        )
        drawRoundRect(
            color = Color(0xFF60A5FA).copy(alpha = 0.35f),
            topLeft = Offset(15f * sx, 17f * sy),
            size = Size(70f * sx, 66f * sy),
            cornerRadius = CornerRadius(14f * sx, 14f * sy),
            style = Stroke(width = 1.6f * u)
        )

        val strokePx = 7.4f * u
        val chevronPath = Path().apply {
            moveTo(29f * sx, 38f * sy)
            lineTo(46f * sx, 50f * sy)
            lineTo(29f * sx, 62f * sy)
        }
        drawPath(
            path = chevronPath,
            color = Color(0xFFF8FAFC),
            style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )

        val underscorePath = Path().apply {
            moveTo(52f * sx, 62f * sy)
            lineTo(71f * sx, 62f * sy)
        }
        drawPath(
            path = underscorePath,
            color = Color(0xFF38BDF8),
            style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
}
