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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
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
import com.skygrade.app.grade.ColourMix
import com.skygrade.app.grade.FilmBars
import com.skygrade.app.grade.Hue
import com.skygrade.app.grade.HuePart
import com.skygrade.app.grade.Tool
import com.skygrade.app.grade.Trim

/** Everything there is to change, in groups that fit the screen without scrolling. The bigger the [weight], the wider its tab. */
private enum class Tab(val label: String, val weight: Float, val tools: List<Tool> = emptyList()) {
    Luts("LUTs", 1f),
    Light("Light", 1f, listOf(Tool.Exposure, Tool.Contrast, Tool.Highlights, Tool.Shadows, Tool.Vignette)),
    Colour("Colour", 1.15f, listOf(Tool.Strength, Tool.Saturation, Tool.Warmth)),
    OneColour("One colour", 1.6f),
    Bars("Bars", 0.95f),
    Trim("Trim", 0.95f),
}

/**
 * The [offered] sliders, single colours, film bars and trim. Pick a tab, then a tool, then use it. The tabs are at the
 * bottom, so they stay under your finger while what's above them changes. [luts] is only there if it needs a tab.
 */
@Composable
fun AdjustBar(
    luts: (@Composable () -> Unit)?,
    offered: List<Tool>, adjust: Adjustments, hasLut: Boolean, hdr: Boolean, landscape: Boolean, trim: Trim?, duration: Long,
    bars: FilmBars, onBars: (FilmBars) -> Unit,
    onChange: (Tool, Float) -> Unit, onMix: (Hue, HuePart, Float) -> Unit,
    onTrim: (start: Long, end: Long, showStart: Boolean) -> Unit, onTrimDone: () -> Unit,
    onTrimReset: () -> Unit, onAdjusting: (Boolean) -> Unit,
) {
    var picked by rememberSaveable { mutableStateOf(Tab.Light) }
    var light by rememberSaveable { mutableStateOf(Tool.Exposure) }
    var colour by rememberSaveable { mutableStateOf(Tool.Saturation) }
    var hue by rememberSaveable { mutableStateOf(Hue.Orange) }
    var part by rememberSaveable { mutableStateOf(HuePart.Richness) }
    val tabs = Tab.entries.filter { if (it == Tab.Luts) luts != null else !hdr || it == Tab.Bars || it == Tab.Trim }
    // The last clip may have had a tab that this one doesn't.
    val tab = if (picked in tabs) picked else if (hdr) Tab.Trim else Tab.Light
    val side = Modifier.fillMaxWidth().padding(horizontal = if (landscape) 24.dp else 12.dp)
    Column {
        AnimatedContent(tab, Modifier.fillMaxWidth(), { Motion.swap() }, Alignment.BottomCenter, "tab") { shown ->
            when (shown) {
                Tab.Luts -> luts?.invoke()
                Tab.Light, Tab.Colour -> {
                    val tools = shown.tools.filter { it in offered }
                    // The last clip may have had a slider that this one doesn't, too.
                    val tool = (if (shown == Tab.Light) light else colour).let { if (it in tools) it else tools.first() }
                    ToolPanel(
                        landscape, side, tools.map { Item(it.label, it.text(adjust[it]), adjust[it] != it.default) }, tools.indexOf(tool),
                        { if (shown == Tab.Light) light = tools[it] else colour = tools[it] },
                    ) { at ->
                        val slider = tools[at]
                        if (slider == Tool.Strength && !hasLut) Text("Pick a LUT first, then set how strong it is", color = Mist, fontSize = 14.sp)
                        else ToolSlider(slider, slider.label, adjust[slider], { onChange(slider, it) }, onAdjusting)
                    }
                }
                Tab.OneColour -> {
                    val parts = @Composable { modifier: Modifier ->
                        ToolPanel(
                            landscape, modifier, HuePart.entries.map { Item(it.label, MIX.text(adjust.mix[hue, it]), adjust.mix[hue, it] != 0f) },
                            part.ordinal, { part = HuePart.entries[it] },
                        ) { at ->
                            val each = HuePart.entries[at]
                            // Another colour is another slider, so one that's gliding back to zero can't land on the wrong one.
                            key(hue) { ToolSlider(MIX, "${hue.label} ${each.label.lowercase()}", adjust.mix[hue, each], { onMix(hue, each, it) }, onAdjusting) }
                        }
                    }
                    if (landscape) Row(side, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                        HuePicker(adjust.mix, hue, Modifier.weight(0.42f)) { hue = it }
                        parts(Modifier.weight(0.58f))
                    } else Column {
                        HuePicker(adjust.mix, hue, side) { hue = it }
                        Spacer(Modifier.height(4.dp))
                        parts(side)
                    }
                }
                Tab.Bars -> BarsPicker(bars, hdr, landscape, onBars)
                Tab.Trim -> Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    val length = @Composable { Text(
                        "Keeping ${formatTimeExact(trim?.length ?: duration)}", color = if (trim != null) Amber else Mist,
                        style = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum"),
                    ) }
                    if (!landscape) Box(Modifier.height(50.dp), Alignment.Center) { length() }
                    Row(Modifier.height(48.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                        if (landscape) length()
                        TrimSlider(trim, duration, onTrim, onTrimDone, onTrimReset, onAdjusting)
                    }
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        TabRow(tabs, tab, { when (it) {
            Tab.Luts -> hasLut
            Tab.Light, Tab.Colour -> it.tools.any { tool -> tool in offered && adjust[tool] != tool.default }
            Tab.OneColour -> adjust.mix.active
            Tab.Bars -> bars.on
            Tab.Trim -> trim != null
        } }, side) { picked = it }
    }
}

/** Single colours go up to 100 either way, just like contrast. */
private val MIX = Tool.Contrast

/** The tabs always all fit. A dot shows which ones have something that's been changed. */
@Composable
private fun TabRow(tabs: List<Tab>, picked: Tab, changed: (Tab) -> Boolean, modifier: Modifier, onPick: (Tab) -> Unit) {
    val whole = tabs.sumOf { it.weight.toDouble() }.toFloat()
    val before = tabs.takeWhile { it != picked }.sumOf { it.weight.toDouble() }.toFloat()
    val left = animateFloatAsState(before / whole, Motion.soft(), label = "tab start")
    val wide = animateFloatAsState(picked.weight / whole, Motion.soft(), label = "tab width")
    Row(modifier.height(40.dp).drawBehind {
        val round = CornerRadius(20.dp.toPx())
        drawRoundRect(Color.White.copy(alpha = 0.08f), cornerRadius = round)
        drawRoundRect(Color.White.copy(alpha = 0.2f), Offset(left.value * size.width, 0f), Size(wide.value * size.width, size.height), round)
    }) {
        for (tab in tabs) key(tab) {
            Box(Modifier.weight(tab.weight).fillMaxHeight().clip(CircleShape).selectable(tab == picked, role = Role.Tab) { onPick(tab) }, Alignment.Center) {
                val color by animateColorAsState(if (tab == picked) Color.White else Color.White.copy(alpha = 0.7f), Motion.quick(), label = tab.label)
                Text(tab.label, color = color, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false)
                val dot = animateFloatAsState(if (changed(tab)) 1f else 0f, Motion.bouncy(), label = "changed")
                Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp).size(4.dp).graphicsLayer { scaleX = dot.value; scaleY = dot.value }.background(Amber, CircleShape))
            }
        }
    }
}

/** A row of colours. The picked one opens up to show its name, and a dot shows which ones have been changed. */
@Composable
private fun HuePicker(mix: ColourMix, picked: Hue, modifier: Modifier, onPick: (Hue) -> Unit) {
    Row(modifier.height(44.dp), Arrangement.spacedBy(2.dp), Alignment.CenterVertically) {
        for (hue in Hue.entries) {
            val open by animateFloatAsState(if (hue == picked) 1f else 0f, Motion.soft(), label = hue.label)
            Box(
                Modifier.weight(1f + 1.1f * open.coerceAtLeast(0f)).fillMaxHeight().clip(RoundedCornerShape(14.dp))
                    .semantics { contentDescription = hue.label }.selectable(hue == picked, role = Role.RadioButton) { onPick(hue) },
                Alignment.Center,
            ) {
                Box(Modifier.widthIn(max = 26.dp + 60.dp * open.coerceAtLeast(0f)).fillMaxWidth().height(26.dp).background(Color(hue.rgb), CircleShape), Alignment.Center) {
                    if (open > 0.5f) Text(hue.label, Modifier.clearAndSetSemantics {}, color = Ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                }
                val dot = animateFloatAsState(if (mix.changed(hue)) 1f else 0f, Motion.bouncy(), label = "changed")
                Box(Modifier.align(Alignment.BottomCenter).size(5.dp).graphicsLayer { scaleX = dot.value; scaleY = dot.value }.background(Amber, CircleShape))
            }
        }
    }
}

/** Buttons that share the width, and the slider for the one that's picked: under them, or next to them in landscape. */
@Composable
private fun ToolPanel(landscape: Boolean, modifier: Modifier, items: List<Item>, picked: Int, onPick: (Int) -> Unit, slider: @Composable (Int) -> Unit) {
    val spot = animateFloatAsState(picked.toFloat(), Motion.soft(), label = "tool")
    val buttons = @Composable { width: Modifier ->
        Row(width.drawBehind {
            val each = size.width / items.size
            drawRoundRect(Color.White.copy(alpha = 0.16f), Offset(spot.value * each + 2.dp.toPx(), 0f), Size(each - 4.dp.toPx(), size.height), CornerRadius(14.dp.toPx()))
        }) { items.forEachIndexed { i, item -> ToolButton(item, i == picked, Modifier.weight(1f)) { onPick(i) } } }
    }
    val under = @Composable { width: Modifier ->
        AnimatedContent(picked, width.height(48.dp), { Motion.swap() }, Alignment.Center, "tool slider") { shown ->
            // While one group makes way for another, the old one may be longer.
            if (shown < items.size) Box(Modifier.fillMaxWidth().height(48.dp), Alignment.Center) { slider(shown) }
        }
    }
    if (landscape) Row(modifier, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        buttons(Modifier.weight(1f))
        under(Modifier.weight(1f))
    } else Column(modifier) {
        buttons(Modifier.fillMaxWidth())
        under(Modifier.fillMaxWidth().padding(horizontal = 12.dp))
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
        Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp).height(50.dp).fadingEnds(scroll).horizontalScroll(scroll), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            look(Modifier.width(52.dp * styles.size))
            size(Modifier.width(60.dp * BarSize.entries.size))
        }
    } else Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 5.dp), Arrangement.spacedBy(8.dp)) {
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
private fun ToolSlider(tool: Tool, name: String, value: Float, onChange: (Float) -> Unit, onAdjusting: (Boolean) -> Unit) {
    val reset = rememberSmoothReset(value, onChange)
    Row(verticalAlignment = Alignment.CenterVertically) {
        // Strength and vignette fill from the left. The others fill from the middle, where nothing changes.
        ValueSlider(
            name, value, tool.min..tool.max, tool.default, tool.text(value), tool::snap, reset, Modifier.weight(1f),
            fillFrom = if (tool.oneWay) 0f else tool.default, marked = !tool.oneWay, onChange, onAdjusting,
        )
        // Always takes up its space, so the slider doesn't jump under your finger.
        ResetButton(value != tool.default, "Reset ${name.lowercase()}") { reset.run(tool.default) }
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
