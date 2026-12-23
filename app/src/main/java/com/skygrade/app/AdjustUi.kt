package com.skygrade.app

import android.view.HapticFeedbackConstants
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
import androidx.compose.ui.platform.LocalView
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
import kotlin.math.abs
import kotlin.math.min

/** Pick a tool, then use its slider. One slider at a time leaves the picture in view. */
@Composable
fun AdjustBar(
    adjust: Adjustments, hasLut: Boolean, landscape: Boolean, onChange: (Tool, Float) -> Unit, onAdjusting: (Boolean) -> Unit,
) {
    var tool by rememberSaveable { mutableStateOf(Tool.Exposure) }
    val tools = @Composable { modifier: Modifier ->
        Row(modifier, Arrangement.spacedBy(4.dp)) {
            for (t in Tool.entries) ToolButton(t, adjust[t], t == tool, Modifier.weight(1f)) { tool = t }
        }
    }
    val slider = @Composable { modifier: Modifier ->
        Box(modifier.height(48.dp), Alignment.Center) {
            if (tool == Tool.Strength && !hasLut) Text("Pick a LUT first, then set how strong it is", color = Mist, fontSize = 14.sp)
            else key(tool) { ToolSlider(tool, adjust[tool], { onChange(tool, it) }, onAdjusting) }
        }
    }
    if (landscape) Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
        tools(Modifier.width(360.dp))
        Spacer(Modifier.width(16.dp))
        slider(Modifier.weight(1f))
    } else Column {
        tools(Modifier.fillMaxWidth().padding(horizontal = 16.dp))
        slider(Modifier.fillMaxWidth().padding(horizontal = 24.dp))
    }
}

@Composable
private fun ToolButton(tool: Tool, value: Float, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.height(50.dp).clip(RoundedCornerShape(14.dp))
            .background(if (selected) Color.White.copy(alpha = 0.16f) else Color.Transparent)
            .selectable(selected, role = Role.Tab, onClick = onClick),
        Arrangement.Center, Alignment.CenterHorizontally,
    ) {
        // Amber numbers show at a glance what's been changed.
        Text(tool.text(value), color = if (value == tool.default) Color.White else Amber, maxLines = 1,
            style = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum"))
        Text(tool.label, color = if (selected) Color.White else Mist, fontSize = 12.sp, maxLines = 1)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ToolSlider(tool: Tool, value: Float, onChange: (Float) -> Unit, onAdjusting: (Boolean) -> Unit) {
    val view = LocalView.current
    fun part(v: Float) = (v - tool.min) / (tool.max - tool.min)
    // Leaving mid-drag, for example by turning the phone, never calls onValueChangeFinished.
    DisposableEffect(Unit) { onDispose { onAdjusting(false) } }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Slider(
            value = value,
            onValueChange = {
                onAdjusting(true)
                val new = tool.snap(it)
                if (new != value) {
                    // A little tick you can feel when it lands on "no change".
                    if (new == tool.default) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    onChange(new)
                }
            },
            onValueChangeFinished = { onAdjusting(false) },
            valueRange = tool.min..tool.max,
            modifier = Modifier.weight(1f).semantics {
                contentDescription = "${tool.label} slider"
                stateDescription = tool.text(value)
            },
            thumb = { Box(Modifier.size(22.dp).background(Color.White, CircleShape)) },
            track = {
                Box(Modifier.fillMaxWidth().height(14.dp).drawBehind {
                    val line = 4.dp.toPx()
                    val round = CornerRadius(line / 2)
                    val top = (size.height - line) / 2
                    drawRoundRect(Color.White.copy(alpha = 0.22f), Offset(0f, top), Size(size.width, line), round)
                    // Strength fills from the left. The others fill from the middle, where nothing changes.
                    val from = if (tool == Tool.Strength) 0f else part(tool.default) * size.width
                    val to = part(value) * size.width
                    drawRoundRect(Amber, Offset(min(from, to), top), Size(abs(to - from), line), round)
                    if (tool != Tool.Strength) drawRoundRect(Color.White.copy(alpha = 0.7f), Offset(from - 1.dp.toPx(), 0f), Size(2.dp.toPx(), size.height))
                })
            },
        )
        // Always takes up its space, so the slider doesn't jump under your finger.
        val changed = value != tool.default
        IconButton({ onChange(tool.default) }, Modifier.size(44.dp), enabled = changed) {
            if (changed) Icon(painterResource(R.drawable.ic_replay), "Reset ${tool.label.lowercase()}", Modifier.size(20.dp), tint = Mist)
        }
    }
}
