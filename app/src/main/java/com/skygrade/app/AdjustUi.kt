package com.skygrade.app

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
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
import com.skygrade.app.grade.BarSize
import com.skygrade.app.grade.BarStyle
import com.skygrade.app.grade.FilmBars
import com.skygrade.app.grade.Tool
import com.skygrade.app.grade.Trim

private const val TRIM = "Trim"
private const val BARS = "Film bars"

/** The [offered] sliders, film bars and trim. Pick a tool, then use it. One at a time leaves the picture in view. */
@Composable
fun AdjustBar(
    offered: List<Tool>, adjust: Adjustments, hasLut: Boolean, hdr: Boolean, landscape: Boolean, trim: Trim?, duration: Long,
    bars: FilmBars, onBars: (FilmBars) -> Unit,
    onChange: (Tool, Float) -> Unit, onTrim: (start: Long, end: Long, showStart: Boolean) -> Unit, onTrimDone: () -> Unit,
    onTrimReset: () -> Unit, onAdjusting: (Boolean) -> Unit,
) {
    var picked by rememberSaveable { mutableStateOf(Tool.Exposure.label) }
    val sliders = if (hdr) emptyList() else offered
    // The last clip may have had a slider that this one doesn't.
    val tool = if (picked == BARS || picked == TRIM || sliders.any { it.label == picked }) picked
        else if (hdr) TRIM else Tool.Exposure.label
    val tools = @Composable { modifier: Modifier ->
        ToolRow(
            sliders.map { Item(it.label, it.text(adjust[it]), adjust[it] != it.default) } + Item(BARS, bars.style.label, bars.on),
            Item(TRIM, formatTimeExact(trim?.length ?: duration), trim != null), tool, modifier,
        ) { picked = it }
    }
    val panel = @Composable { modifier: Modifier ->
        AnimatedContent(tool, modifier, { Motion.swap() }, Alignment.Center, "tool") { shown ->
            val slider = sliders.find { it.label == shown }
            if (shown == BARS) BarsPicker(bars, hdr, landscape, onBars)
            else Box(Modifier.fillMaxWidth().height(48.dp), Alignment.Center) {
                if (slider == null) TrimSlider(trim, duration, onTrim, onTrimDone, onTrimReset, onAdjusting)
                else if (slider == Tool.Strength && !hasLut) Text("Pick a LUT first, then set how strong it is", color = Mist, fontSize = 14.sp)
                else ToolSlider(slider, adjust[slider], { onChange(slider, it) }, onAdjusting)
            }
        }
    }
    if (landscape) Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
        tools(Modifier.width(if (hdr) 170.dp else 400.dp))
        Spacer(Modifier.width(16.dp))
        panel(Modifier.weight(1f))
    } else Column {
        tools(Modifier.fillMaxWidth().padding(horizontal = 12.dp))
        panel(Modifier.fillMaxWidth().padding(horizontal = 24.dp))
    }
}

/** How to set the bars: what they look like, and under that how wide the film is. */
@Composable
private fun BarsPicker(bars: FilmBars, hdr: Boolean, landscape: Boolean, onChange: (FilmBars) -> Unit) {
    val styles = if (hdr) BarStyle.entries.filter { it != BarStyle.White } else BarStyle.entries
    val style = if (bars.style in styles) bars.style else BarStyle.Black
    val look = @Composable { modifier: Modifier ->
        Choices("Style", styles.map { it.label }, styles.indexOf(style), Amber, Ink, modifier) { onChange(bars.copy(style = styles[it])) }
    }
    // Picking a size also turns the bars on.
    val size = @Composable { modifier: Modifier ->
        Choices("Size", BarSize.entries.map { it.label }, if (bars.on) bars.size.ordinal else -1, Color.White.copy(alpha = 0.2f), Color.White, modifier) {
            onChange(FilmBars(if (bars.on) bars.style else BarStyle.Black, BarSize.entries[it]))
        }
    }
    if (landscape) {
        val scroll = rememberScrollState()
        Row(Modifier.fillMaxWidth().height(48.dp).fadingEnds(scroll).horizontalScroll(scroll), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            look(Modifier.width(52.dp * styles.size))
            size(Modifier.width(60.dp * BarSize.entries.size))
        }
    } else Column(Modifier.fillMaxWidth().padding(vertical = 6.dp), Arrangement.spacedBy(8.dp)) {
        look(Modifier.fillMaxWidth())
        size(Modifier.fillMaxWidth())
    }
}

/** A row where one thing is picked, with a highlight that glides to it. */
@Composable
private fun Choices(name: String, options: List<String>, picked: Int, highlight: Color, onHighlight: Color, modifier: Modifier, onPick: (Int) -> Unit) {
    var last by remember { mutableIntStateOf(picked.coerceAtLeast(0)) }
    if (picked >= 0) last = picked
    val spot = animateFloatAsState(last.toFloat(), Motion.soft(), label = name)
    val shown = animateFloatAsState(if (picked >= 0) 1f else 0f, Motion.quick(), label = "$name picked")
    Row(modifier.height(40.dp).semantics { contentDescription = name }.drawBehind {
        val round = CornerRadius(12.dp.toPx())
        drawRoundRect(Color.White.copy(alpha = 0.08f), cornerRadius = round)
        val each = size.width / options.size
        drawRoundRect(highlight, Offset(spot.value * each, 0f), Size(each, size.height), round, alpha = shown.value)
    }) {
        options.forEachIndexed { i, option ->
            Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(12.dp)).selectable(i == picked, role = Role.RadioButton) { onPick(i) }, Alignment.Center) {
                val color by animateColorAsState(if (i == picked) onHighlight else Color.White, Motion.quick(), label = option)
                Text(option, color = color, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1)
            }
        }
    }
}

/** What a tool's button says. */
private class Item(val label: String, val value: String, val changed: Boolean)

/** The tools scroll if they don't fit. The [last] one stays put at the end, so it's always one tap away. */
@Composable
private fun ToolRow(tools: List<Item>, last: Item, picked: String, modifier: Modifier, onPick: (String) -> Unit) = BoxWithConstraints(modifier) {
    val gap = 4.dp
    val lastWidth = 72.dp
    val room = maxWidth - lastWidth - gap
    val even = (room - gap * (tools.size - 1)) / tools.size
    // If they don't all fit, one is cut in half, which shows that there's more.
    val each = if (even >= 66.dp) even else (room - gap * 4) / 4.5f
    val scroll = rememberScrollState()
    val density = LocalDensity.current
    val index = tools.indexOfFirst { it.label == picked }
    LaunchedEffect(index, each) {
        if (index < 0) return@LaunchedEffect
        with(density) {
            val start = ((each + gap) * index).toPx()
            val end = start + each.toPx()
            // In the middle, so its neighbours show too.
            if (start < scroll.value || end > scroll.value + room.toPx()) scroll.animateScrollTo(((start + end - room.toPx()) / 2).toInt(), Motion.soft())
        }
    }
    // One highlight that glides to the picked tool, and fades out where it is when it's the last one's turn.
    var place by remember { mutableIntStateOf(index.coerceAtLeast(0)) }
    if (index >= 0) place = index
    val spot = animateFloatAsState(place.toFloat(), Motion.soft(), label = "tool")
    val scrolling = animateFloatAsState(if (index < 0) 0f else 1f, Motion.quick(), label = "tool or last")
    fun DrawScope.highlight(x: Float, width: Float, alpha: Float) =
        drawRoundRect(Color.White.copy(alpha = 0.16f * alpha), Offset(x, 0f), Size(width, size.height), CornerRadius(14.dp.toPx()))
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(gap)) {
        Row(
            Modifier.width(room).fadingEnds(scroll).horizontalScroll(scroll).drawBehind {
                highlight(spot.value * (each + gap).toPx(), each.toPx(), scrolling.value)
            },
            Arrangement.spacedBy(gap),
        ) { for (t in tools) ToolButton(t, t.label == picked, Modifier.width(each)) { onPick(t.label) } }
        ToolButton(last, index < 0, Modifier.width(lastWidth).drawBehind { highlight(0f, size.width, 1f - scrolling.value) }) { onPick(last.label) }
    }
}

/** Fades out the sides where there's more to scroll to. */
private fun Modifier.fadingEnds(scroll: ScrollState) = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
    drawContent()
    val edge = 14.dp.toPx()
    fun fade(from: Float, to: Float, more: Int) {
        if (more > 0) drawRect(Brush.horizontalGradient(listOf(Color.Black.copy(alpha = 1f - (more / edge).coerceAtMost(1f)), Color.Black), from, to), blendMode = BlendMode.DstIn)
    }
    fade(0f, edge, scroll.value)
    fade(size.width, size.width - edge, scroll.maxValue - scroll.value)
}

@Composable
private fun ToolButton(item: Item, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.height(50.dp).clip(RoundedCornerShape(14.dp))
            .selectable(selected, role = Role.Tab, onClick = onClick),
        Arrangement.Center, Alignment.CenterHorizontally,
    ) {
        // Amber numbers show at a glance what's been changed.
        Text(item.value, color = if (item.changed) Amber else Color.White, maxLines = 1,
            style = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum"))
        Text(item.label, color = if (selected) Color.White else Mist, fontSize = 12.sp, maxLines = 1)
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
