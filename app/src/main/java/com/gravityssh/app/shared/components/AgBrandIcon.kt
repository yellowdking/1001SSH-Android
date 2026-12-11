package com.gravityssh.app.shared.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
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
    showTile: Boolean = false
) {
    Canvas(modifier = modifier.size(size)) {
        val sx = this.size.width / 100f
        val sy = this.size.height / 100f
        val strokePx = 8.5f * ((sx + sy) * 0.5f)

        if (showTile) {
            drawRoundRect(
                brush = Brush.linearGradient(
                    colors = listOf(Color(0xFFD7E1E3), Color(0xFFBCCAD0)),
                    start = Offset.Zero,
                    end = Offset(this.size.width, this.size.height)
                ),
                topLeft = Offset(2f * sx, 2f * sy),
                size = androidx.compose.ui.geometry.Size(96f * sx, 96f * sy),
                cornerRadius = CornerRadius(20f * sx, 20f * sy)
            )
        }

        val outerPath = Path().apply {
            moveTo(27f * sx, 15f * sy)
            cubicTo(42f * sx, 11f * sy, 58f * sx, 19f * sy, 74f * sx, 15f * sy)
            cubicTo(84f * sx, 13f * sy, 89f * sx, 20f * sy, 87f * sx, 31f * sy)
            cubicTo(84f * sx, 46f * sy, 90f * sx, 59f * sy, 86f * sx, 73f * sy)
            cubicTo(84f * sx, 83f * sy, 77f * sx, 88f * sy, 66f * sx, 86f * sy)
            cubicTo(52f * sx, 83f * sy, 39f * sx, 89f * sy, 25f * sx, 85f * sy)
            cubicTo(15f * sx, 83f * sy, 11f * sx, 76f * sy, 13f * sx, 65f * sy)
            cubicTo(16f * sx, 51f * sy, 10f * sx, 38f * sy, 14f * sx, 26f * sy)
            cubicTo(16f * sx, 18f * sy, 20f * sx, 16f * sy, 27f * sx, 15f * sy)
            close()
        }
        drawPath(
            path = outerPath,
            color = Color(0xFFE1E9EB).copy(alpha = 0.88f)
        )
        drawPath(
            path = outerPath,
            color = Color(0xFF1A6E72),
            style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )

        val chevronPath = Path().apply {
            moveTo(31f * sx, 39f * sy)
            quadraticTo(41f * sx, 45f * sy, 48f * sx, 51f * sy)
            quadraticTo(40f * sx, 57f * sy, 31f * sx, 64f * sy)
        }
        drawPath(
            path = chevronPath,
            color = Color(0xFF132024),
            style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )

        val underscorePath = Path().apply {
            moveTo(54f * sx, 64f * sy)
            quadraticTo(62f * sx, 62.5f * sy, 70f * sx, 64.5f * sy)
        }
        drawPath(
            path = underscorePath,
            color = Color(0xFF1A6E72),
            style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
}
