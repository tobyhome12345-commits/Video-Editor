package com.skygrade.app

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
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
        // One highlight that glides to the picked tool.
        val count = shownTools.size + 1
        val spot = animateFloatAsState(if (tool == null) count - 1f else shownTools.indexOf(tool).toFloat(), Motion.soft(), label = "tool")
        Row(modifier.drawBehind {
            val gap = 4.dp.toPx()
            val each = (size.width - gap * (count - 1)) / count
            drawRoundRect(Color.White.copy(alpha = 0.16f), Offset(spot.value * (each + gap), 0f), Size(each, size.height), CornerRadius(14.dp.toPx()))
        }, Arrangement.spacedBy(4.dp)) {
            for (t in shownTools)
                ToolButton(t.label, t.text(adjust[t]), adjust[t] != t.default, t == tool, Modifier.weight(1f)) { picked = t }
            ToolButton("Trim", formatTimeExact(trim?.length ?: duration), trim != null, tool == null, Modifier.weight(1f)) { picked = null }
        }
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
        tools(Modifier.width(if (hdr) 90.dp else 80.dp * (shownTools.size + 1)))
        Spacer(Modifier.width(16.dp))
        slider(Modifier.weight(1f))
    } else Column {
        tools(Modifier.fillMaxWidth().padding(horizontal = 12.dp))
        slider(Modifier.fillMaxWidth().padding(horizontal = 24.dp))
    }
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
