package com.gravityssh.app.shared.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gravityssh.app.shared.theme.AgAccent
import com.gravityssh.app.shared.theme.AgBorder
import com.gravityssh.app.shared.theme.AgInputBg
import com.gravityssh.app.shared.theme.AgMuted
import com.gravityssh.app.shared.theme.AgPanel
import com.gravityssh.app.shared.theme.AgSubtle
import com.gravityssh.app.shared.theme.AgText
import com.gravityssh.app.shared.theme.AgThemeState
import com.gravityssh.app.shared.theme.MonoFontFamily

/**
 * Optical Apple visionOS / macOS Tahoe Smoked-Silver Liquid Glass lens modifier (active when `isGlass` is true):
 * 1. Smoked-slate ambient optical shadow
 * 2. Subtle smoked-quartz refraction sheen (`0x42F4F8FC`, `0x1AE2E8F0`, `0x2EC2CFE0`)
 * 3. Outer `0.6.dp` dark optical refraction hairline (`0x2E0F172A`)
 * 4. Inner directional meniscus highlight (`0xADFFFFFF` top-left -> `0x2EFFFFFF` mid -> `0x4DC2D8F0` bottom-right)
 * 5. Soft top specular hairline (`0x99FFFFFF`)
 */
fun Modifier.agLiquidGlassLens(
    cornerRadius: Dp = 14.dp,
    shape: Shape = RoundedCornerShape(cornerRadius),
    elevatedShadow: Boolean = true,
    tintRimColor: Color? = null
): Modifier {
    if (!AgThemeState.currentSkin.isGlass) return this
    val base = if (elevatedShadow) {
        this.graphicsLayer(
            shadowElevation = 10f,
            shape = shape,
            clip = false,
            ambientShadowColor = Color(0x260F172A),
            spotShadowColor = Color(0x2A0F172A)
        )
    } else {
        this
    }
    return base
        .drawBehind {
            val cr = CornerRadius(cornerRadius.toPx(), cornerRadius.toPx())
            if (elevatedShadow) {
                drawRoundRect(
                    color = Color(0x1A0F172A),
                    topLeft = Offset(0f, 2.dp.toPx()),
                    size = size,
                    cornerRadius = cr
                )
            }
            drawRoundRect(
                brush = Brush.linearGradient(
                    colors = listOf(
                        Color(0x42F4F8FC),
                        Color(0x1AE2E8F0),
                        Color(0x2EC2CFE0)
                    ),
                    start = Offset.Zero,
                    end = Offset(size.width, size.height)
                ),
                cornerRadius = cr
            )
        }
        .drawWithContent {
            drawContent()
            val rPx = cornerRadius.toPx()
            val outerStrokePx = 0.6.dp.toPx()
            val outerHalf = outerStrokePx * 0.5f
            drawRoundRect(
                color = Color(0x2E0F172A),
                topLeft = Offset(outerHalf, outerHalf),
                size = Size(
                    (size.width - outerStrokePx).coerceAtLeast(1f),
                    (size.height - outerStrokePx).coerceAtLeast(1f)
                ),
                cornerRadius = CornerRadius((rPx - outerHalf).coerceAtLeast(0f), (rPx - outerHalf).coerceAtLeast(0f)),
                style = Stroke(width = outerStrokePx)
            )
            val strokePx = 1.1.dp.toPx()
            val inset = outerStrokePx + strokePx * 0.5f
            val w = (size.width - inset * 2f).coerceAtLeast(1f)
            val h = (size.height - inset * 2f).coerceAtLeast(1f)
            val cr = CornerRadius((rPx - inset).coerceAtLeast(0f), (rPx - inset).coerceAtLeast(0f))
            val rimColors = if (tintRimColor != null && tintRimColor != AgBorder) {
                listOf(
                    Color(0xADFFFFFF),
                    tintRimColor.copy(alpha = 0.52f),
                    tintRimColor.copy(alpha = 0.78f)
                )
            } else {
                listOf(
                    Color(0xADFFFFFF),
                    Color(0x2EFFFFFF),
                    Color(0x4DC2D8F0)
                )
            }
            drawRoundRect(
                brush = Brush.linearGradient(
                    colors = rimColors,
                    start = Offset.Zero,
                    end = Offset(size.width, size.height)
                ),
                topLeft = Offset(inset, inset),
                size = Size(w, h),
                cornerRadius = cr,
                style = Stroke(width = strokePx)
            )
            val insetX = (rPx * 0.65f).coerceAtMost(size.width * 0.28f)
            if (size.width > insetX * 2f + 4f) {
                val topY = outerStrokePx + strokePx + 0.6.dp.toPx()
                drawLine(
                    brush = Brush.horizontalGradient(
                        colors = listOf(
                            Color.Transparent,
                            Color(0x99FFFFFF),
                            Color(0x99FFFFFF),
                            Color.Transparent
                        ),
                        startX = insetX,
                        endX = size.width - insetX
                    ),
                    start = Offset(insetX, topY),
                    end = Offset(size.width - insetX, topY),
                    strokeWidth = 0.9.dp.toPx()
                )
            }
        }
}

/**
 * 3D Liquid-Gel specular highlight overlay for active capsules, primary buttons, and selected chips.
 */
fun Modifier.agLiquidGelCapsule(
    cornerRadius: Dp = 10.dp,
    gelColor: Color = Color(0xFF0B63CE)
): Modifier {
    if (!AgThemeState.currentSkin.isGlass) return this
    val defaultAppleBlue = gelColor == Color(0xFF0B63CE)
    return this
        .drawBehind {
            val cr = CornerRadius(cornerRadius.toPx(), cornerRadius.toPx())
            drawRoundRect(
                color = gelColor.copy(alpha = 0.24f),
                topLeft = Offset(0f, 2.dp.toPx()),
                size = size,
                cornerRadius = cr
            )
            if (defaultAppleBlue) {
                drawRoundRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            Color(0xFF2578DB),
                            Color(0xFF0B63CE),
                            Color(0xFF0952B0)
                        )
                    ),
                    cornerRadius = cr
                )
            }
        }
        .drawWithContent {
            drawContent()
            val rPx = cornerRadius.toPx()
            val strokePx = 1.1.dp.toPx()
            val half = strokePx * 0.5f
            val w = (size.width - strokePx).coerceAtLeast(1f)
            val h = (size.height - strokePx).coerceAtLeast(1f)
            drawRoundRect(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color(0xA6FFFFFF),
                        Color(0x22FFFFFF),
                        (if (defaultAppleBlue) Color(0xFF0952B0) else gelColor).copy(alpha = 0.60f)
                    )
                ),
                topLeft = Offset(half, half),
                size = Size(w, h),
                cornerRadius = CornerRadius((rPx - half).coerceAtLeast(0f), (rPx - half).coerceAtLeast(0f)),
                style = Stroke(width = strokePx)
            )
        }
}

/**
 * Smoked-quartz meniscus bar sheen & top/bottom refractive hairline for navigation and top bars.
 */
fun Modifier.agLiquidGlassBar(topEdgeHighlight: Boolean = true, bottomEdgeHighlight: Boolean = false): Modifier {
    if (!AgThemeState.currentSkin.isGlass) return this
    return this
        .drawBehind {
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color(0x42F4F8FC),
                        Color(0x1AE2E8F0),
                        Color(0x2EC2CFE0)
                    )
                )
            )
        }
        .drawWithContent {
            drawContent()
            val darkPx = 0.6.dp.toPx()
            val specPx = 0.9.dp.toPx()
            if (topEdgeHighlight) {
                drawLine(
                    color = Color(0x2E0F172A),
                    start = Offset(0f, darkPx * 0.5f),
                    end = Offset(size.width, darkPx * 0.5f),
                    strokeWidth = darkPx
                )
                drawLine(
                    brush = Brush.horizontalGradient(
                        colors = listOf(Color(0x78FFFFFF), Color(0xADFFFFFF), Color(0x4DC2D8F0))
                    ),
                    start = Offset(0f, darkPx + specPx * 0.5f),
                    end = Offset(size.width, darkPx + specPx * 0.5f),
                    strokeWidth = specPx
                )
            }
            if (bottomEdgeHighlight) {
                val darkY = (size.height - darkPx * 0.5f).coerceAtLeast(0f)
                val specY = (size.height - darkPx - specPx * 0.5f).coerceAtLeast(0f)
                drawLine(
                    brush = Brush.horizontalGradient(
                        colors = listOf(Color(0x78FFFFFF), Color(0x4DC2D8F0), Color(0x78FFFFFF))
                    ),
                    start = Offset(0f, specY),
                    end = Offset(size.width, specY),
                    strokeWidth = specPx
                )
                drawLine(
                    color = Color(0x2E0F172A),
                    start = Offset(0f, darkY),
                    end = Offset(size.width, darkY),
                    strokeWidth = darkPx
                )
            }
        }
}

@Composable
fun AgCard(
    modifier: Modifier = Modifier,
    borderColor: Color = AgBorder,
    containerColor: Color = AgPanel,
    content: @Composable ColumnScope.() -> Unit
) {
    val isGlass = AgThemeState.currentSkin.isGlass
    val cardShape = RoundedCornerShape(if (isGlass) 16.dp else 14.dp)
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (isGlass) {
                    Modifier.agLiquidGlassLens(
                        cornerRadius = 16.dp,
                        shape = cardShape,
                        elevatedShadow = true,
                        tintRimColor = borderColor
                    )
                } else {
                    Modifier
                }
            ),
        shape = cardShape,
        color = if (isGlass) containerColor.copy(alpha = (containerColor.alpha * 0.72f).coerceIn(0.32f, 0.78f)) else containerColor,
        border = if (isGlass) null else BorderStroke(1.dp, borderColor)
    ) {
        Column(modifier = Modifier.padding(14.dp), content = content)
    }
}

@Composable
fun AgTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String? = null,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    mono: Boolean = false,
    singleLine: Boolean = true,
    maxLines: Int = if (singleLine) 1 else 6,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    trailingIcon: @Composable (() -> Unit)? = null,
    enabled: Boolean = true
) {
    val isGlass = AgThemeState.currentSkin.isGlass
    val shape = RoundedCornerShape(if (isGlass) 12.dp else 10.dp)
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = label?.let { { Text(it, color = AgMuted) } },
        placeholder = if (placeholder.isNotEmpty()) { { Text(placeholder, color = AgSubtle) } } else null,
        singleLine = singleLine,
        maxLines = maxLines,
        enabled = enabled,
        visualTransformation = visualTransformation,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        trailingIcon = trailingIcon,
        textStyle = if (mono) {
            TextStyle(fontFamily = MonoFontFamily, fontSize = 13.sp, color = AgText)
        } else {
            MaterialTheme.typography.bodyMedium.copy(color = AgText)
        },
        shape = shape,
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = AgAccent,
            unfocusedBorderColor = if (isGlass) Color(0x78FFFFFF) else AgBorder,
            disabledBorderColor = AgBorder.copy(alpha = 0.5f),
            focusedContainerColor = if (isGlass) Color(0x8AC8D2DF) else AgInputBg,
            unfocusedContainerColor = AgInputBg,
            disabledContainerColor = AgInputBg.copy(alpha = 0.6f),
            cursorColor = AgAccent,
            focusedTextColor = AgText,
            unfocusedTextColor = AgText
        ),
        modifier = modifier.fillMaxWidth()
    )
}

@Composable
fun AgPasswordField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    enabled: Boolean = true,
    imeAction: ImeAction = ImeAction.Default,
    onDone: (() -> Unit)? = null
) {
    var visible by remember { mutableStateOf(false) }
    AgTextField(
        value = value,
        onValueChange = onValueChange,
        label = label,
        modifier = modifier,
        placeholder = placeholder,
        enabled = enabled,
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = imeAction),
        keyboardActions = KeyboardActions(onDone = { onDone?.invoke() }),
        trailingIcon = {
            IconButton(onClick = { visible = !visible }, enabled = enabled) {
                Icon(
                    imageVector = if (visible) AgIcons.VisibilityOff else AgIcons.Visibility,
                    contentDescription = if (visible) "隐藏密码" else "显示密码",
                    tint = AgMuted
                )
            }
        }
    )
}

@Composable
fun AgBadge(text: String, color: Color = AgAccent, modifier: Modifier = Modifier) {
    val isGlass = AgThemeState.currentSkin.isGlass
    val shape = RoundedCornerShape(6.dp)
    Box(
        modifier = modifier
            .background(color.copy(alpha = if (isGlass) 0.14f else 0.16f), shape)
            .then(
                if (isGlass) {
                    Modifier.drawWithContent {
                        drawContent()
                        val half = 0.4.dp.toPx()
                        drawRoundRect(
                            color = color.copy(alpha = 0.28f),
                            topLeft = Offset(half, half),
                            size = Size((size.width - half * 2f).coerceAtLeast(1f), (size.height - half * 2f).coerceAtLeast(1f)),
                            cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx()),
                            style = Stroke(width = 0.8.dp.toPx())
                        )
                    }
                } else {
                    Modifier
                }
            )
            .padding(horizontal = 7.dp, vertical = 2.dp)
    ) {
        Text(text, color = color, style = MaterialTheme.typography.labelSmall, fontFamily = MonoFontFamily)
    }
}

@Composable
fun AgSwitchRow(
    label: String,
    checked: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit
) {
    val isGlass = AgThemeState.currentSkin.isGlass
    Row(
        modifier = modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = if (enabled) AgText else AgMuted,
            modifier = Modifier.weight(1f).padding(end = 8.dp)
        )
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange,
            colors = if (isGlass) {
                SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = AgAccent,
                    uncheckedThumbColor = Color.White,
                    uncheckedTrackColor = Color(0x5294B2D8),
                    uncheckedBorderColor = Color(0x99FFFFFF)
                )
            } else {
                SwitchDefaults.colors()
            }
        )
    }
}

@Composable
fun AgStatusBanner(
    message: String,
    color: Color,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null
) {
    val isGlass = AgThemeState.currentSkin.isGlass
    val shape = RoundedCornerShape(10.dp)
    Surface(
        shape = shape,
        color = color.copy(alpha = if (isGlass) 0.12f else 0.14f),
        border = BorderStroke(1.dp, if (isGlass) color.copy(alpha = 0.55f) else color),
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(18.dp))
            }
            Text(message, color = color, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
fun AgFilterChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    selectedColor: Color = AgAccent
) {
    val skin = AgThemeState.currentSkin
    val isLight = skin.isLight
    val isGlass = skin.isGlass
    val chipShape = RoundedCornerShape(if (isGlass) 10.dp else 8.dp)
    FilterChip(
        selected = selected,
        onClick = onClick,
        enabled = enabled,
        shape = chipShape,
        modifier = modifier.then(
            when {
                !isGlass -> Modifier
                selected -> Modifier.agLiquidGelCapsule(cornerRadius = 10.dp, gelColor = selectedColor)
                else -> Modifier.agLiquidGlassLens(cornerRadius = 10.dp, shape = chipShape, elevatedShadow = false)
            }
        ),
        label = {
            Text(
                text = label,
                fontWeight = if (isGlass && selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        colors = FilterChipDefaults.filterChipColors(
            containerColor = if (isGlass) Color(0x52D6DFE9) else Color.Transparent,
            selectedContainerColor = when {
                isGlass -> selectedColor.copy(alpha = 0.88f)
                isLight -> selectedColor.copy(alpha = 0.14f)
                else -> selectedColor.copy(alpha = 0.22f)
            },
            selectedLabelColor = when {
                isGlass -> Color.White
                isLight -> AgText
                else -> Color.White
            },
            labelColor = AgMuted
        ),
        border = if (isGlass) {
            null
        } else {
            FilterChipDefaults.filterChipBorder(
                enabled = enabled,
                selected = selected,
                borderColor = AgBorder,
                selectedBorderColor = selectedColor
            )
        }
    )
}

@Composable
fun AgHapticPill(
    dotColor: Color,
    text: String,
    textColor: Color,
    bgColor: Color,
    borderColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val isGlass = AgThemeState.currentSkin.isGlass
    val pillRadius = if (isGlass) 9.dp else 7.dp
    val pillShape = RoundedCornerShape(pillRadius)
    Surface(
        onClick = {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onClick()
        },
        modifier = modifier
            .height(28.dp)
            .then(
                if (isGlass) {
                    Modifier.agLiquidGlassLens(
                        cornerRadius = pillRadius,
                        shape = pillShape,
                        elevatedShadow = false,
                        tintRimColor = borderColor
                    )
                } else {
                    Modifier
                }
            ),
        shape = pillShape,
        color = if (isGlass) bgColor.copy(alpha = (bgColor.alpha * 0.80f).coerceIn(0.24f, 0.76f)) else bgColor,
        border = if (isGlass) null else BorderStroke(1.dp, borderColor)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            Alignment.CenterVertically
        ) {
            Box(Modifier.size(6.dp).background(dotColor, CircleShape))
            Text(text, color = textColor, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false)
        }
    }
}
