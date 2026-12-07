package com.gravityssh.app.features.terminal

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.gravityssh.app.core.CompletionItem
import com.gravityssh.app.shared.components.AgBadge
import com.gravityssh.app.shared.theme.*
import kotlin.math.roundToInt

private val HIDE_DESC = setOf("dir", "file", "history", "history_local")

data class FloatingAutocompleteState(
    val visible: Boolean,
    val suggestions: List<CompletionItem>,
    val onPick: (CompletionItem) -> Unit,
    val onDismiss: () -> Unit,
    val activePrefix: String = "",
    val inputLine: String = ""
)

internal data class ParsedInputContext(
    val fullTrimmed: String,
    val activeSegment: String,
    val unquotedCurrentToken: String,
    val pathNamePrefix: String
)

internal object AutocompleteHighlightHelper {

    fun parseInputContext(inputLine: String): ParsedInputContext {
        val fullTrimmed = inputLine.trimStart()
        val n = inputLine.length
        var segStart = 0
        var inSegLeadingWs = true
        var inTok = false
        var q = '\u0000'
        var endsWithSpace = false
        val tokBuf = StringBuilder()

        var i = 0
        while (i < n) {
            val c = inputLine[i]
            if (q != '\u0000') {
                if (c == q) {
                    q = '\u0000'
                } else if (q == '"' && c == '\\' && i + 1 < n && "\\\"$`".indexOf(inputLine[i + 1]) >= 0) {
                    i++
                    tokBuf.append(inputLine[i])
                } else {
                    tokBuf.append(c)
                }
                i++
                continue
            }

            if ((c == '&' || c == '|') && i + 1 < n && (inputLine[i + 1] == c || (c == '|' && inputLine[i + 1] == '&'))) {
                tokBuf.setLength(0)
                inTok = false
                segStart = i + 2
                inSegLeadingWs = true
                endsWithSpace = false
                i += 2
                continue
            }
            if (c == ';' || c == '|' || (c == '&' && (i == 0 || (inputLine[i - 1] != '>' && inputLine[i - 1] != '<')) && (i + 1 >= n || inputLine[i + 1] != '>'))) {
                tokBuf.setLength(0)
                inTok = false
                segStart = i + 1
                inSegLeadingWs = true
                endsWithSpace = false
                i++
                continue
            }

            if (c == ' ' || c == '\t') {
                if (inSegLeadingWs) {
                    segStart = i + 1
                } else {
                    if (inTok) {
                        tokBuf.setLength(0)
                        inTok = false
                    }
                    endsWithSpace = true
                }
                i++
                continue
            }

            inSegLeadingWs = false
            endsWithSpace = false
            if (!inTok) {
                inTok = true
                tokBuf.setLength(0)
            }
            when (c) {
                '\'', '"' -> q = c
                '\\' -> {
                    if (i + 1 < n) {
                        i++
                        tokBuf.append(inputLine[i])
                    }
                }
                else -> tokBuf.append(c)
            }
            i++
        }

        val activeSeg = inputLine.substring(segStart)
        val curTok = if (endsWithSpace || !inTok) "" else tokBuf.toString()
        val pathPrefix = curTok.substringAfterLast('/')
        return ParsedInputContext(
            fullTrimmed = fullTrimmed,
            activeSegment = activeSeg,
            unquotedCurrentToken = curTok,
            pathNamePrefix = pathPrefix
        )
    }

    /**
     * Returns the character index in [command] up to which [query] matches as a case-insensitive
     * whitespace-normalized prefix (matching Go `normWS` behavior across multiple spaces/tabs).
     */
    fun computeWhitespaceNormalizedPrefixEnd(command: String, query: String): Int {
        val qTrimStart = query.trimStart()
        if (qTrimStart.isEmpty()) return 0
        var ci = 0
        while (ci < command.length && (command[ci] == ' ' || command[ci] == '\t')) ci++
        var qi = 0
        var qq = '\u0000'
        var cq = '\u0000'

        while (qi < qTrimStart.length) {
            val qc = qTrimStart[qi]
            if (qq == '\u0000' && (qc == ' ' || qc == '\t')) {
                while (qi < qTrimStart.length && (qTrimStart[qi] == ' ' || qTrimStart[qi] == '\t')) qi++
                if (ci >= command.length || cq != '\u0000' || (command[ci] != ' ' && command[ci] != '\t')) {
                    return 0
                }
                while (ci < command.length && (command[ci] == ' ' || command[ci] == '\t')) ci++
                continue
            }
            if (ci >= command.length) return 0
            val cc = command[ci]

            if (qq != '\u0000') {
                if (qc == qq) qq = '\u0000'
                else if (qq == '"' && qc == '\\' && qi + 1 < qTrimStart.length) {
                    if (cc != '\\' || ci + 1 >= command.length) return 0
                    qi++
                    ci++
                    if (!qTrimStart[qi].equals(command[ci], ignoreCase = true)) return 0
                    qi++
                    ci++
                    continue
                }
            } else if (qc == '\'' || qc == '"') {
                qq = qc
            } else if (qc == '\\' && qi + 1 < qTrimStart.length) {
                if (cc != '\\' || ci + 1 >= command.length) return 0
                qi++
                ci++
                if (!qTrimStart[qi].equals(command[ci], ignoreCase = true)) return 0
                qi++
                ci++
                continue
            }

            if (cq != '\u0000') {
                if (cc == cq) cq = '\u0000'
            } else if (cc == '\'' || cc == '"') {
                cq = cc
            }

            if (!qc.equals(cc, ignoreCase = true)) return 0
            qi++
            ci++
        }
        return ci
    }

    fun computeMatchedPrefixLength(item: CompletionItem, ctx: ParsedInputContext): Int {
        val cmd = item.command
        if (cmd.isEmpty()) return 0
        return when (item.source) {
            "history", "history_local" -> {
                val fullEnd = computeWhitespaceNormalizedPrefixEnd(cmd, ctx.fullTrimmed)
                if (fullEnd > 0) {
                    fullEnd
                } else if (ctx.activeSegment != ctx.fullTrimmed) {
                    computeWhitespaceNormalizedPrefixEnd(cmd, ctx.activeSegment)
                } else {
                    0
                }
            }
            "dir", "file" -> {
                val pfx = ctx.pathNamePrefix
                if (pfx.isNotEmpty() && cmd.startsWith(pfx, ignoreCase = true)) {
                    pfx.length.coerceAtMost(cmd.length)
                } else if (ctx.unquotedCurrentToken == "~" && cmd.startsWith("~")) {
                    1
                } else {
                    0
                }
            }
            else -> {
                val pfx = ctx.unquotedCurrentToken
                if (pfx.isNotEmpty() && cmd.startsWith(pfx, ignoreCase = true)) {
                    pfx.length.coerceAtMost(cmd.length)
                } else {
                    0
                }
            }
        }
    }
}

@Composable
fun FloatingAutocompletePopup(
    state: FloatingAutocompleteState, cursorRow: Int, cursorCol: Int,
    cellW: Float, cellH: Float, canvasSize: IntSize, density: Float, modifier: Modifier = Modifier
) {
    if (!state.visible) return
    val items = state.suggestions.take(5)
    if (items.isEmpty() || canvasSize.width <= 0 || canvasSize.height <= 0) return

    val haptic = LocalHapticFeedback.current
    val popH = 68f * density
    val popW = (canvasSize.width - 16f * density).coerceAtLeast(160f * density).coerceAtMost(360f * density)
    val gap = 6f * density
    val m = 8f * density
    val cTop = TERM_PAD_Y + cursorRow * cellH
    val cLeft = TERM_PAD_X + cursorCol * cellW
    val rawY = if (cursorRow > 1 && cTop - popH - gap >= m) cTop - popH - gap else cTop + cellH + gap
    val cY = rawY.coerceIn(m, (canvasSize.height - popH - m).coerceAtLeast(m))
    val cX = (cLeft - 12f * density).coerceIn(m, (canvasSize.width - popW - m).coerceAtLeast(m))

    val parsedCtx = remember(state.inputLine) {
        AutocompleteHighlightHelper.parseInputContext(state.inputLine)
    }

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = AgPanel.copy(alpha = 0.96f),
        border = BorderStroke(1.dp, AgBorderLight),
        shadowElevation = 6.dp,
        modifier = modifier
            .offset { IntOffset(cX.roundToInt(), cY.roundToInt()) }
            .widthIn(min = 180.dp, max = 360.dp)
    ) {
        Column(Modifier.padding(bottom = 6.dp)) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(22.dp)
                    .padding(start = 9.dp, end = 2.dp),
                Arrangement.SpaceBetween,
                Alignment.CenterVertically
            ) {
                Text("智能补全", color = AgMuted, fontSize = 10.sp, fontWeight = FontWeight.Medium)
                IconButton(onClick = state.onDismiss, modifier = Modifier.size(20.dp)) {
                    Icon(Icons.Rounded.Close, "关闭补全", tint = AgMuted, modifier = Modifier.size(12.dp))
                }
            }
            Row(
                modifier = Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 7.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                items.forEach { item ->
                    val (lbl, clr) = when (item.source) {
                        "dir" -> "目录" to AgCyan
                        "file" -> "文件" to AgSuccess
                        "subcmd" -> item.category.ifBlank { "命令" } to AgAccentLight
                        "flag" -> "参数" to AgWarning
                        "history_local" -> "本机历史" to AgMuted
                        "history" -> "历史" to AgMuted
                        else -> item.category.ifBlank { "命令" } to AgAccent
                    }
                    val showD = item.source !in HIDE_DESC && item.description.isNotBlank() && item.description != lbl
                    val matchLen = remember(item.command, item.source, parsedCtx) {
                        AutocompleteHighlightHelper.computeMatchedPrefixLength(item, parsedCtx)
                    }
                    val cmd = remember(item.command, matchLen) {
                        buildAnnotatedString {
                            if (matchLen > 0) {
                                val n = matchLen.coerceAtMost(item.command.length)
                                withStyle(SpanStyle(color = AgCyan, fontWeight = FontWeight.Bold)) {
                                    append(item.command.take(n))
                                }
                                withStyle(SpanStyle(color = AgText)) {
                                    append(item.command.drop(n))
                                }
                            } else {
                                withStyle(SpanStyle(color = AgText)) {
                                    append(item.command)
                                }
                            }
                        }
                    }
                    Surface(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            state.onPick(item)
                        },
                        shape = RoundedCornerShape(7.dp),
                        color = AgElevated,
                        border = BorderStroke(1.dp, AgBorder),
                        modifier = Modifier.height(34.dp)
                    ) {
                        Row(
                            Modifier.padding(horizontal = 8.dp),
                            Arrangement.spacedBy(5.dp),
                            Alignment.CenterVertically
                        ) {
                            Text(
                                cmd,
                                fontFamily = MonoFontFamily,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.widthIn(max = 220.dp)
                            )
                            if (showD) {
                                Text(
                                    item.description,
                                    color = AgMuted,
                                    fontSize = 10.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.widthIn(max = 68.dp)
                                )
                            }
                            AgBadge(text = lbl, color = clr)
                        }
                    }
                }
            }
        }
    }
}
