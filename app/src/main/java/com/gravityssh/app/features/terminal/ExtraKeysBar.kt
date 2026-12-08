package com.gravityssh.app.features.terminal

import androidx.compose.animation.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import com.gravityssh.app.features.terminal.CursorDir
import com.gravityssh.app.shared.components.agLiquidGelCapsule
import com.gravityssh.app.shared.components.agLiquidGlassBar
import com.gravityssh.app.shared.components.agLiquidGlassLens
import com.gravityssh.app.shared.theme.*

private data class CompactKey(val label: String, val seq: String = "", val arrow: CursorDir? = null)
private data class FnKey(val label: String, val seq: String = "", val ctrl: Boolean = false, val alt: Boolean = false, val red: Boolean = false)

private val COMPACT_KEYS = listOf(
  CompactKey("/", "/"),
  CompactKey("←", arrow = CursorDir.LEFT),
  CompactKey("↑", arrow = CursorDir.UP),
  CompactKey("↓", arrow = CursorDir.DOWN),
  CompactKey("→", arrow = CursorDir.RIGHT),
  CompactKey("ESC", "\u001B")
)

private val FN_ROW_1 = listOf(
  FnKey("TAB", "\t"), FnKey("CTRL", ctrl = true), FnKey("ALT", alt = true),
  FnKey("^C", "\u0003", red = true), FnKey("^D", "\u0004"), FnKey("^Z", "\u001A"), FnKey("^L", "\u000C")
)

private val FN_ROW_2 = listOf(
  FnKey("|", "|"), FnKey("-", "-"), FnKey("~", "~"),
  FnKey("HOME", "\u001B[H"), FnKey("END", "\u001B[F"), FnKey("PGUP", "\u001B[5~"), FnKey("PGDN", "\u001B[6~")
)

@Composable
fun ExtraKeysBar(
  onSendArrow: (CursorDir) -> Unit,
  onSendSequence: (String) -> Unit,
  modifier: Modifier = Modifier
) {
  val haptic = LocalHapticFeedback.current
  val isGlass = AgThemeState.currentSkin.isGlass
  val keyRadius = if (isGlass) 9.dp else 7.dp
  val keyShape = RoundedCornerShape(keyRadius)
  Row(
    modifier
      .fillMaxWidth()
      .then(if (isGlass) Modifier.agLiquidGlassBar(topEdgeHighlight = true, bottomEdgeHighlight = false) else Modifier.background(AgSurface))
      .padding(horizontal = 6.dp, vertical = 4.dp),
    Arrangement.spacedBy(5.dp),
    Alignment.CenterVertically
  ) {
    COMPACT_KEYS.forEach { k ->
      Surface(
        onClick = {
          haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
          if (k.arrow != null) onSendArrow(k.arrow) else onSendSequence(k.seq)
        },
        shape = keyShape,
        color = if (isGlass) Color(0x80FFFFFF) else AgElevated,
        border = if (isGlass) null else BorderStroke(1.dp, AgBorder),
        modifier = Modifier
          .weight(1f)
          .height(34.dp)
          .then(
            if (isGlass) Modifier.agLiquidGlassLens(cornerRadius = keyRadius, shape = keyShape, elevatedShadow = false)
            else Modifier
          )
      ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
          Text(
            k.label, color = AgText, fontFamily = MonoFontFamily,
            fontWeight = if (k.arrow != null || k.label == "/") FontWeight.Bold else FontWeight.Medium,
            fontSize = if (k.arrow != null) 14.sp else 12.sp, maxLines = 1, softWrap = false
          )
        }
      }
    }
  }
}

@Composable
fun ExpandedFunctionKeysPanel(
  visible: Boolean,
  ctrlActive: Boolean,
  altActive: Boolean,
  onToggleCtrl: () -> Unit,
  onToggleAlt: () -> Unit,
  onSendSequence: (String) -> Unit,
  modifier: Modifier = Modifier
) {
  AnimatedVisibility(visible, modifier, expandVertically() + fadeIn(), shrinkVertically() + fadeOut()) {
    Column(Modifier.fillMaxWidth().background(AgPanel)) {
      Column(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 5.dp), Arrangement.spacedBy(4.dp)) {
        FnKeysRow(FN_ROW_1, ctrlActive, altActive, onToggleCtrl, onToggleAlt, onSendSequence)
        FnKeysRow(FN_ROW_2, ctrlActive, altActive, onToggleCtrl, onToggleAlt, onSendSequence)
      }
      HorizontalDivider(color = AgBorder)
    }
  }
}

@Composable
private fun FnKeysRow(
  keys: List<FnKey>, ctrlActive: Boolean, altActive: Boolean,
  onToggleCtrl: () -> Unit, onToggleAlt: () -> Unit, onSendSequence: (String) -> Unit
) {
  val haptic = LocalHapticFeedback.current
  val isGlass = AgThemeState.currentSkin.isGlass
  val keyRadius = if (isGlass) 8.dp else 6.dp
  val keyShape = RoundedCornerShape(keyRadius)
  Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
    keys.forEach { k ->
      val active = (k.ctrl && ctrlActive) || (k.alt && altActive)
      val bg = when {
        active -> AgAccent
        k.red -> AgDanger.copy(alpha = 0.14f)
        isGlass -> Color(0x78FFFFFF)
        else -> AgElevated
      }
      val border = if (active) AgCyan else if (k.red) AgDanger.copy(alpha = 0.55f) else AgBorder
      val fg = if (active) Color.White else if (k.red) AgDanger else AgText
      Surface(
        onClick = {
          haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
          when { k.ctrl -> onToggleCtrl(); k.alt -> onToggleAlt(); else -> onSendSequence(k.seq) }
        },
        shape = keyShape,
        color = bg,
        border = if (isGlass && !k.red) null else BorderStroke(1.dp, border),
        modifier = Modifier
          .weight(1f)
          .height(31.dp)
          .then(
            when {
              !isGlass || k.red -> Modifier
              active -> Modifier.agLiquidGelCapsule(cornerRadius = keyRadius, gelColor = AgAccent)
              else -> Modifier.agLiquidGlassLens(cornerRadius = keyRadius, shape = keyShape, elevatedShadow = false)
            }
          )
      ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
          Text(
            k.label, color = fg, fontFamily = MonoFontFamily,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
            fontSize = 11.sp, maxLines = 1, softWrap = false
          )
        }
      }
    }
  }
}

fun applyArrowModifiers(dir: CursorDir, ctrl: Boolean, alt: Boolean): String {
  val code = when (dir) {
    CursorDir.UP -> 'A'
    CursorDir.DOWN -> 'B'
    CursorDir.RIGHT -> 'C'
    CursorDir.LEFT -> 'D'
  }
  if (!ctrl && !alt) return "\u001B[$code"
  val mod = 1 + (if (alt) 2 else 0) + (if (ctrl) 4 else 0)
  return "\u001B[1;$mod$code"
}

fun applyTerminalModifiers(input: String, ctrl: Boolean, alt: Boolean): String {
  if ((!ctrl && !alt) || input.isEmpty()) return input
  val mod = 1 + (if (alt) 2 else 0) + (if (ctrl) 4 else 0)
  when (input) {
    "\u001B[A", "\u001BOA" -> return "\u001B[1;${mod}A"
    "\u001B[B", "\u001BOB" -> return "\u001B[1;${mod}B"
    "\u001B[C", "\u001BOC" -> return "\u001B[1;${mod}C"
    "\u001B[D", "\u001BOD" -> return "\u001B[1;${mod}D"
    "\u001B[H", "\u001BOH" -> return "\u001B[1;${mod}H"
    "\u001B[F", "\u001BOF" -> return "\u001B[1;${mod}F"
    "\u001B[5~" -> return "\u001B[5;${mod}~"
    "\u001B[6~" -> return "\u001B[6;${mod}~"
  }
  if (input.length > 1 && input[0] == '\u001B') return input
  val first = applySingleCharModifier(input[0], ctrl, alt)
  return if (input.length == 1) first else first + input.substring(1)
}

private fun applySingleCharModifier(ch: Char, ctrl: Boolean, alt: Boolean): String {
  var out = ch.toString()
  if (ctrl) {
    val upper = ch.uppercaseChar()
    out = when {
      upper in 'A'..'Z' -> (upper.code - 64).toChar().toString()
      ch == '[' -> "\u001B"
      ch == '\\' -> "\u001C"
      ch == ']' -> "\u001D"
      ch == '^' || ch == '~' -> "\u001E"
      ch == '/' || ch == '_' || ch == '-' -> "\u001F"
      ch == ' ' || ch == '@' -> "\u0000"
      ch == '?' -> "\u007F"
      else -> out
    }
  }
  return if (alt) "\u001B$out" else out
}
