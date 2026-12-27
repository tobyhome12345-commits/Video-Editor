package com.skygrade.app

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.skygrade.app.grade.Adjustments
import com.skygrade.app.grade.BarSize
import com.skygrade.app.grade.BarStyle
import com.skygrade.app.grade.Border
import com.skygrade.app.grade.ColourMix
import com.skygrade.app.grade.FilmBars
import com.skygrade.app.grade.Hue
import com.skygrade.app.grade.HuePart
import com.skygrade.app.grade.Knob
import com.skygrade.app.grade.Title
import com.skygrade.app.grade.Tool
import com.skygrade.app.grade.Trim

/** Everything there is to change, in groups that fit the screen without scrolling. The bigger the [weight], the wider its tab. */
private enum class Tab(val label: String, val icon: Int, val weight: Float = 1f, val tools: List<Tool> = emptyList()) {
    Mini("Tilt-shift", R.drawable.ic_tilt, 1.2f),
    Steady("Steady", R.drawable.ic_steady),
    Luts("LUTs", R.drawable.ic_look),
    Light("Light", R.drawable.ic_light, tools = listOf(Tool.Exposure, Tool.Contrast, Tool.Highlights, Tool.Shadows, Tool.Vignette, Tool.Glow)),
    Colour("Colour", R.drawable.ic_colour, tools = listOf(Tool.Strength, Tool.Saturation, Tool.Warmth)),
    OneColour("One colour", R.drawable.ic_one_colour, 1.4f),
    Frame("Frame", R.drawable.ic_bars),
    Trim("Trim", R.drawable.ic_trim),
}

/** Every tab gets the same room, so nothing on screen moves when switching. Landscape has less of it to give. */
private val PanelHeight = 148.dp
private val PanelHeightWide = 62.dp

/**
 * Stabilising, LUTs, the [offered] sliders, single colours, what goes around and on the picture, and trim. Pick a tab, then a tool, then use it.
 * The tabs are at the bottom, so they stay under your thumb while what's above them changes. [steady], [luts] and [mini] are
 * only there if this clip has a use for them.
 */
@Composable
fun AdjustBar(
    steady: (@Composable () -> Unit)?, isSteady: Boolean, luts: (@Composable () -> Unit)?,
    offered: List<Tool>, adjust: Adjustments, hasLut: Boolean, hdr: Boolean, landscape: Boolean, trim: Trim?, duration: Long,
    bars: FilmBars, onBars: (FilmBars) -> Unit, border: Border, onBorder: (Border) -> Unit,
    title: Title, onTitle: (Title) -> Unit, onEditTitle: (Boolean) -> Unit,
    mini: (@Composable () -> Unit)?, isMini: Boolean, speed: Int,
    onChange: (Tool, Float) -> Unit, onMix: (Hue, HuePart, Float) -> Unit,
    onTrim: (start: Long, end: Long, showStart: Boolean) -> Unit, onTrimDone: () -> Unit,
    onTrimReset: () -> Unit, onAdjusting: (Boolean) -> Unit,
) {
    var picked by rememberSaveable { mutableStateOf(Tab.Luts) }
    var light by rememberSaveable { mutableStateOf(Tool.Exposure) }
    var colour by rememberSaveable { mutableStateOf(Tool.Saturation) }
    var hue by rememberSaveable { mutableStateOf(Hue.Orange) }
    var part by rememberSaveable { mutableStateOf(HuePart.Richness) }
    var frame by rememberSaveable { mutableStateOf(FramePart.Bars) }
    val tabs = Tab.entries.filter {
        when (it) { Tab.Mini -> mini != null; Tab.Steady -> steady != null; Tab.Luts -> luts != null; Tab.Frame, Tab.Trim -> true; else -> !hdr }
    }
    // The last clip may have had a tab that this one doesn't.
    val tab = if (picked in tabs) picked else if (mini != null) Tab.Mini else if (hdr) Tab.Trim else Tab.Light
    val side = Modifier.fillMaxWidth().padding(horizontal = if (landscape) 24.dp else 12.dp)
    Column {
        AnimatedContent(tab, Modifier.fillMaxWidth().height(if (landscape) PanelHeightWide else PanelHeight), { Motion.swap() }, Alignment.Center, "tab") { shown ->
            Box(Modifier.fillMaxSize(), Alignment.Center) { when (shown) {
                Tab.Mini -> mini?.invoke()
                Tab.Steady -> steady?.invoke()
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
                        parts(side)
                    }
                }
                Tab.Frame -> FramePanel(frame, { frame = it }, when (frame) {
                    FramePart.Bars -> null
                    FramePart.Border -> border.style.label.takeIf { border.on }
                    FramePart.Title -> title.time.note.takeIf { title.on }
                },
                    { when (it) { FramePart.Bars -> bars.on; FramePart.Border -> border.on; FramePart.Title -> title.on } }, landscape) { part ->
                    when (part) {
                        FramePart.Bars -> BarsPicker(bars, landscape, onBars)
                        FramePart.Border -> BorderPicker(border, landscape, onBorder)
                        FramePart.Title -> TitlePicker(title, landscape, onTitle, onEditTitle)
                    }
                }
                Tab.Trim -> Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    val length = @Composable { Text(
                        (trim?.length ?: duration).let { "Keeping ${formatTimeExact(it)}" + if (speed > 1) ", ${formatTimeExact(it / speed)} at $speed×" else "" }, color = if (trim != null) Amber else Mist,
                        style = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum"),
                    ) }
                    if (!landscape) length()
                    Row(Modifier.height(48.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                        if (landscape) length()
                        TrimSlider(trim, duration, onTrim, onTrimDone, onTrimReset, onAdjusting)
                    }
                }
            } }
        }
        Spacer(Modifier.height(if (landscape) 4.dp else 8.dp))
        TabRow(tabs, tab, landscape, { when (it) {
            Tab.Mini -> isMini
            Tab.Steady -> isSteady
            Tab.Luts -> hasLut
            Tab.Light, Tab.Colour -> it.tools.any { tool -> tool in offered && adjust[tool] != tool.default }
            Tab.OneColour -> adjust.mix.active
            Tab.Frame -> bars.on || border.on || title.on
            Tab.Trim -> trim != null
        } }, if (landscape) side else Modifier.fillMaxWidth().padding(horizontal = 8.dp)) { picked = it }
    }
}

/** Single colours go up to 100 either way, just like contrast. */
private val MIX = Tool.Contrast

/** The tabs always all fit. A dot shows which ones have something that's been changed. */
@Composable
private fun TabRow(tabs: List<Tab>, picked: Tab, landscape: Boolean, changed: (Tab) -> Boolean, modifier: Modifier, onPick: (Tab) -> Unit) {
    val whole = tabs.sumOf { it.weight.toDouble() }.toFloat()
    val before = tabs.takeWhile { it != picked }.sumOf { it.weight.toDouble() }.toFloat()
    val left = animateFloatAsState(before / whole, Motion.soft(), label = "tab start")
    val wide = animateFloatAsState(picked.weight / whole, Motion.soft(), label = "tab width")
    val shape = RoundedCornerShape(16.dp)
    Row(modifier.height(if (landscape) 40.dp else 58.dp).drawBehind {
        drawRoundRect(Color.White.copy(alpha = 0.12f), Offset(left.value * size.width, 0f), Size(wide.value * size.width, size.height), CornerRadius(16.dp.toPx()))
    }) {
        for (tab in tabs) key(tab) {
            val color by animateColorAsState(if (tab == picked) Color.White else Quiet, Motion.quick(), label = tab.label)
            val dot = animateFloatAsState(if (changed(tab)) 1f else 0f, Motion.bouncy(), label = "changed")
            val icon = @Composable { Box {
                Icon(painterResource(tab.icon), null, Modifier.size(if (landscape) 18.dp else 22.dp), tint = color)
                Box(Modifier.align(Alignment.TopEnd).offset(6.dp, (-1).dp).size(5.dp).graphicsLayer { scaleX = dot.value; scaleY = dot.value }.background(Amber, CircleShape))
            } }
            val label = @Composable { Text(tab.label, color = color, fontSize = if (landscape) 13.sp else 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false) }
            val place = Modifier.weight(tab.weight).fillMaxHeight().clip(shape).selectable(tab == picked, role = Role.Tab) { onPick(tab) }
            if (landscape) Row(place, Arrangement.spacedBy(9.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) { icon(); label() }
            else Column(place, Arrangement.spacedBy(4.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) { icon(); label() }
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
fun ToolPanel(landscape: Boolean, modifier: Modifier, items: List<Item>, picked: Int, onPick: (Int) -> Unit, buttonRoom: Float = 1f, slider: @Composable (Int) -> Unit) {
    val spot = animateFloatAsState(picked.toFloat(), Motion.soft(), label = "tool")
    val buttons = @Composable { width: Modifier ->
        Row(width.drawBehind {
            val each = size.width / items.size
            drawRoundRect(Color.White.copy(alpha = 0.1f), Offset(spot.value * each + 2.dp.toPx(), 0f), Size(each - 4.dp.toPx(), size.height), CornerRadius(14.dp.toPx()))
        }) { items.forEachIndexed { i, item -> ToolButton(item, i == picked, Modifier.weight(1f)) { onPick(i) } } }
    }
    val under = @Composable { width: Modifier ->
        AnimatedContent(picked, width.height(48.dp), { Motion.swap() }, Alignment.Center, "tool slider") { shown ->
            // While one group makes way for another, the old one may be longer.
            if (shown < items.size) Box(Modifier.fillMaxWidth().height(48.dp), Alignment.Center) { slider(shown) }
        }
    }
    if (landscape) Row(modifier, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        buttons(Modifier.weight(buttonRoom))
        under(Modifier.weight(1f))
    } else Column(modifier) {
        buttons(Modifier.fillMaxWidth())
        under(Modifier.fillMaxWidth().padding(horizontal = 12.dp))
    }
}

/** How to set the bars: what they look like, and under that how wide the film is. */
@Composable
private fun BarsPicker(bars: FilmBars, landscape: Boolean, onChange: (FilmBars) -> Unit) {
    val styles = BarStyle.entries
    val look = @Composable { modifier: Modifier ->
        Choices("Style", styles.map { it.label }, bars.style.ordinal, modifier) { onChange(bars.copy(style = styles[it])) }
    }
    // Picking a size also turns the bars on.
    val size = @Composable { modifier: Modifier ->
        Choices("Size", BarSize.entries.map { it.label }, if (bars.on) bars.size.ordinal else -1, modifier) {
            onChange(FilmBars(if (bars.on) bars.style else BarStyle.Crop, BarSize.entries[it]))
        }
    }
    look(if (landscape) Modifier.width(52.dp * styles.size) else Modifier.fillMaxWidth())
    size(if (landscape) Modifier.width(60.dp * BarSize.entries.size) else Modifier.fillMaxWidth())
}

/** A row where one thing is picked, with a highlight that glides to it. */
@Composable
fun Choices(name: String, options: List<String>, picked: Int, modifier: Modifier, fonts: List<FontFamily>? = null, onPick: (Int) -> Unit) {
    var last by remember { mutableIntStateOf(picked.coerceAtLeast(0)) }
    if (picked >= 0) last = picked
    val spot = animateFloatAsState(last.toFloat(), Motion.soft(), label = name)
    val shown = animateFloatAsState(if (picked >= 0) 1f else 0f, Motion.quick(), label = "$name picked")
    Row(modifier.height(44.dp).semantics { contentDescription = name }.drawBehind {
        val round = CornerRadius(12.dp.toPx())
        drawRoundRect(Color.White.copy(alpha = 0.08f), cornerRadius = round)
        val each = size.width / options.size
        drawRoundRect(Color.White.copy(alpha = 0.18f), Offset(spot.value * each, 0f), Size(each, size.height), round, alpha = shown.value)
    }) {
        options.forEachIndexed { i, option ->
            Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(12.dp)).selectable(i == picked, role = Role.RadioButton) { onPick(i) }, Alignment.Center) {
                val color by animateColorAsState(if (i == picked) Color.White else Quiet, Motion.quick(), label = option)
                Text(option, color = color, fontSize = if (fonts == null) 13.sp else 17.sp, fontWeight = FontWeight.Medium, fontFamily = fonts?.get(i), maxLines = 1)
            }
        }
    }
}

/** What a tool's button says. */
class Item(val label: String, val value: String, val changed: Boolean)

/** Fades out the sides where there's more to scroll to. */
fun Modifier.fadingEnds(scroll: ScrollState) = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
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
fun ToolSlider(tool: Knob, name: String, value: Float, onChange: (Float) -> Unit, onAdjusting: (Boolean) -> Unit) {
    val reset = rememberSmoothReset(value, onChange)
    Row(verticalAlignment = Alignment.CenterVertically) {
        // Strength, vignette and glow fill from the left. The others fill from the middle, where nothing changes.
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
                    drawRoundRect(if (trim != null) Amber.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.2f), Offset(from, 0f), Size(size.width * end / duration - from, size.height), round)
                })
            },
        )
        ResetButton(trim != null, "Reset trim", onReset)
    }
}
