package com.skygrade.app

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.skygrade.app.grade.Adjustments
import com.skygrade.app.grade.Tool
import com.skygrade.app.grade.Trim

/** Trim and the [offered] sliders. Pick a tool, then use its slider. One slider at a time leaves the picture in view. */
@Composable
fun AdjustBar(
    offered: List<Tool>, adjust: Adjustments, hasLut: Boolean, hdr: Boolean, landscape: Boolean, trim: Trim?, duration: Long,
    onChange: (Tool, Float) -> Unit, onTrim: (start: Long, end: Long, showStart: Boolean) -> Unit, onTrimDone: () -> Unit,
    onTrimReset: () -> Unit, onAdjusting: (Boolean) -> Unit,
) {
    // Null means trim.
    var picked by rememberSaveable { mutableStateOf<Tool?>(Tool.Exposure) }
    val shownTools = if (hdr) emptyList() else offered
    // The last clip may have had a slider that this one doesn't.
    val tool = if (hdr) null else picked?.let { if (it in shownTools) it else Tool.Exposure }
    val tools = @Composable { modifier: Modifier ->
        ToolRow(shownTools, tool, adjust, formatTimeExact(trim?.length ?: duration), trim != null, modifier) { picked = it }
    }
    val slider = @Composable { modifier: Modifier ->
        AnimatedContent(tool, modifier.height(48.dp), { Motion.swap() }, Alignment.Center, "tool slider") { shown ->
            if (shown == null) TrimSlider(trim, duration, onTrim, onTrimDone, onTrimReset, onAdjusting)
            else if (shown == Tool.Strength && !hasLut) Box(Modifier.fillMaxSize(), Alignment.Center) {
                Text("Pick a LUT first, then set how strong it is", color = Mist, fontSize = 14.sp)
            } else ToolSlider(shown, adjust[shown], { onChange(shown, it) }, onAdjusting)
        }
    }
    if (landscape) Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
        tools(Modifier.width(if (hdr) 90.dp else 400.dp))
        Spacer(Modifier.width(16.dp))
        slider(Modifier.weight(1f))
    } else Column {
        tools(Modifier.fillMaxWidth().padding(horizontal = 12.dp))
        slider(Modifier.fillMaxWidth().padding(horizontal = 24.dp))
    }
}

/** The sliders scroll if they don't fit. Trim stays put at the end, so it's always one tap away. */
@Composable
private fun ToolRow(
    tools: List<Tool>, picked: Tool?, adjust: Adjustments, trimText: String, trimmed: Boolean,
    modifier: Modifier, onPick: (Tool?) -> Unit,
) = BoxWithConstraints(modifier) {
    val gap = 4.dp
    val trimWidth = if (tools.isEmpty()) maxWidth else 72.dp
    val room = maxWidth - trimWidth - gap
    val even = (room - gap * (tools.size - 1)) / tools.size.coerceAtLeast(1)
    // If they don't all fit, one is cut in half, which shows that there's more.
    val each = if (even >= 66.dp) even else (room - gap * 4) / 4.5f
    val scroll = rememberScrollState()
    val density = LocalDensity.current
    val index = tools.indexOf(picked)
    LaunchedEffect(index, each) {
        if (index < 0) return@LaunchedEffect
        with(density) {
            val start = ((each + gap) * index).toPx()
            val end = start + each.toPx()
            // In the middle, so its neighbours show too.
            if (start < scroll.value || end > scroll.value + room.toPx()) scroll.animateScrollTo(((start + end - room.toPx()) / 2).toInt(), Motion.soft())
        }
    }
    // One highlight that glides to the picked slider, and fades out where it is when it's trim's turn.
    var last by remember { mutableIntStateOf(index.coerceAtLeast(0)) }
    if (index >= 0) last = index
    val spot = animateFloatAsState(last.toFloat(), Motion.soft(), label = "tool")
    val onSlider = animateFloatAsState(if (picked == null) 0f else 1f, Motion.quick(), label = "slider or trim")
    fun DrawScope.highlight(x: Float, width: Float, alpha: Float) =
        drawRoundRect(Color.White.copy(alpha = 0.16f * alpha), Offset(x, 0f), Size(width, size.height), CornerRadius(14.dp.toPx()))
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(gap)) {
        if (tools.isNotEmpty()) Row(
            Modifier.width(room).fadingEnds(scroll).horizontalScroll(scroll).drawBehind {
                highlight(spot.value * (each + gap).toPx(), each.toPx(), onSlider.value)
            },
            Arrangement.spacedBy(gap),
        ) { for (t in tools) ToolButton(t.label, t.text(adjust[t]), adjust[t] != t.default, t == picked, Modifier.width(each)) { onPick(t) } }
        ToolButton("Trim", trimText, trimmed, picked == null, Modifier.width(trimWidth).drawBehind { highlight(0f, size.width, 1f - onSlider.value) }) { onPick(null) }
    }
}

/** Fades out the sides where there's more to scroll to. */
private fun Modifier.fadingEnds(scroll: ScrollState) = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
    drawContent()
    val edge = 24.dp.toPx()
    fun fade(from: Float, to: Float, more: Int) {
        if (more > 0) drawRect(Brush.horizontalGradient(listOf(Color.Black.copy(alpha = 1f - (more / edge).coerceAtMost(1f)), Color.Black), from, to), blendMode = BlendMode.DstIn)
    }
    fade(0f, edge, scroll.value)
    fade(size.width, size.width - edge, scroll.maxValue - scroll.value)
}

@Composable
private fun ToolButton(label: String, value: String, changed: Boolean, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.height(50.dp).clip(RoundedCornerShape(14.dp))
            .selectable(selected, role = Role.Tab, onClick = onClick),
        Arrangement.Center, Alignment.CenterHorizontally,
    ) {
        // Amber numbers show at a glance what's been changed.
        Text(value, color = if (changed) Amber else Color.White, maxLines = 1,
            style = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum"))
        Text(label, color = if (selected) Color.White else Mist, fontSize = 12.sp, maxLines = 1)
    }
}

@Composable
private fun ToolSlider(tool: Tool, value: Float, onChange: (Float) -> Unit, onAdjusting: (Boolean) -> Unit) {
    val reset = rememberSmoothReset(value, onChange)
    Row(verticalAlignment = Alignment.CenterVertically) {
        // Strength fills from the left. The others fill from the middle, where nothing changes.
        ValueSlider(
            tool.label, value, tool.min..tool.max, tool.default, tool.text(value), tool::snap, reset, Modifier.weight(1f),
            fillFrom = if (tool == Tool.Strength) 0f else tool.default, marked = tool != Tool.Strength, onChange, onAdjusting,
        )
        // Always takes up its space, so the slider doesn't jump under your finger.
        ResetButton(value != tool.default, "Reset ${tool.label.lowercase()}") { reset.run(tool.default) }
    }
}

@Composable
private fun ResetButton(shown: Boolean, label: String, onClick: () -> Unit) = Box(Modifier.size(44.dp)) {
    AnimatedVisibility(shown, enter = Motion.popIn, exit = Motion.popOut) {
        IconButton(onClick, Modifier.size(44.dp), enabled = shown) {
            Icon(painterResource(R.drawable.ic_replay), label, Modifier.size(20.dp), tint = Mist)
        }
    }
}

/** Two handles for the first and last frame to keep. The picture shows the frame under your finger. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TrimSlider(
    trim: Trim?, duration: Long, onTrim: (Long, Long, Boolean) -> Unit, onDone: () -> Unit, onReset: () -> Unit, onAdjusting: (Boolean) -> Unit,
) {
    if (duration <= 0) return
    val start = trim?.start ?: 0
    val end = trim?.end ?: duration
    DisposableEffect(Unit) { onDispose { onAdjusting(false) } }
    val handle = @Composable { Box(Modifier.size(14.dp, 34.dp).background(Color.White, RoundedCornerShape(7.dp)), Alignment.Center) {
        Box(Modifier.size(2.dp, 14.dp).background(Ink.copy(alpha = 0.5f), CircleShape))
    } }
    Row(verticalAlignment = Alignment.CenterVertically) {
        RangeSlider(
            value = start.toFloat()..end.toFloat(),
            onValueChange = {
                onAdjusting(true)
                val newStart = it.start.toLong()
                val newEnd = if (it.endInclusive >= duration.toFloat()) duration else it.endInclusive.toLong()
                if (newStart != start) onTrim(newStart, end, true) else if (newEnd != end) onTrim(start, newEnd, false)
            },
            onValueChangeFinished = { onDone(); onAdjusting(false) },
            valueRange = 0f..duration.toFloat(),
            modifier = Modifier.weight(1f).semantics {
                contentDescription = "Trim slider"
                stateDescription = "Keeping ${formatTimeExact(start)} to ${formatTimeExact(end)}"
            },
            startThumb = { handle() },
            endThumb = { handle() },
            track = {
                Box(Modifier.fillMaxWidth().height(28.dp).drawBehind {
                    val round = CornerRadius(6.dp.toPx())
                    drawRoundRect(Color.White.copy(alpha = 0.14f), cornerRadius = round)
                    val from = size.width * start / duration
                    drawRoundRect(Amber.copy(alpha = 0.75f), Offset(from, 0f), Size(size.width * end / duration - from, size.height), round)
                })
            },
        )
        ResetButton(trim != null, "Reset trim", onReset)
    }
}
