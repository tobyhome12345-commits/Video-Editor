package com.skygrade.app

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.skygrade.app.grade.Border
import com.skygrade.app.grade.FilmBars
import com.skygrade.app.grade.Fit
import com.skygrade.app.grade.MiniTool
import com.skygrade.app.grade.Miniature
import com.skygrade.app.grade.Steps
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.tan

/** Everything about tilt-shift: how things move and how fast, and under that the sliders. [onShown] says whether you're looking at it. */
@Composable
fun MiniPanel(
    mini: Miniature, onChange: (Miniature) -> Unit, landscape: Boolean, hdr: Boolean, onShown: (Boolean) -> Unit, onAdjusting: (Boolean) -> Unit,
) {
    DisposableEffect(Unit) {
        onShown(true)
        onDispose { onShown(false) }
    }
    val now by rememberUpdatedState(mini)
    var picked by rememberSaveable { mutableStateOf(MiniTool.Blur) }
    // HDR clips keep their own colours.
    val tools = MiniTool.entries.filter { it != MiniTool.Paint || !hdr }
    val tool = if (picked in tools) picked else MiniTool.Blur
    val movement = @Composable { modifier: Modifier ->
        Choices("Movement", Steps.entries.map { if (landscape) it.short else it.label }, mini.steps.ordinal, modifier) { onChange(now.copy(steps = Steps.entries[it])) }
    }
    val speed = @Composable { modifier: Modifier ->
        Choices("Speed", Miniature.SPEEDS.map { "$it×" }, Miniature.SPEEDS.indexOf(mini.speed), modifier) { onChange(now.copy(speed = Miniature.SPEEDS[it])) }
    }
    val sliders = @Composable { modifier: Modifier ->
        ToolPanel(landscape, modifier, tools.map { Item(it.label, it.text(mini[it]), mini[it] != it.default) }, tools.indexOf(tool), { picked = tools[it] }, buttonRoom = 1.4f) { at ->
            val each = tools[at]
            ToolSlider(each, if (each == MiniTool.Paint) "Toy colour" else "Tilt-shift ${each.label.lowercase()}", mini[each], { onChange(now.with(each, it)) }, onAdjusting)
        }
    }
    if (landscape) Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        movement(Modifier.width(180.dp))
        speed(Modifier.width(102.dp))
        sliders(Modifier.weight(1f))
    } else Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp), Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            movement(Modifier.weight(0.7f))
            speed(Modifier.weight(0.3f))
        }
        sliders(Modifier.fillMaxWidth())
    }
}

/** Two faint lines on the picture, where the blur starts. Each has a grip to drag it with. */
@Composable
fun BlurLines(mini: Miniature, onChange: (Miniature) -> Unit, aspect: Float, bars: FilmBars, border: Border, onAdjusting: (Boolean) -> Unit) {
    // The picture may have moved over for a border.
    val fit = Fit.of(bars, border, aspect)
    val size by animateFloatAsState(fit.size, Motion.long(), label = "picture size")
    val middle by animateFloatAsState(fit.y, Motion.long(), label = "picture middle")
    val lean = tan(mini.angle * PI.toFloat() / 180f)
    /** How far down the frame a line is, at a place across it. */
    fun height(line: MiniTool, x: Float): Float {
        val inPicture = (if (line == MiniTool.Top) mini.top else 1f - mini.bottom) - (x - 0.5f) / size * aspect * lean
        return middle + (inPicture - 0.5f) * size
    }
    val now by rememberUpdatedState(mini)
    val change by rememberUpdatedState(onChange)
    val adjusting by rememberUpdatedState(onAdjusting)
    val scale by rememberUpdatedState(size)
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds().drawBehind {
        val dashes = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx()))
        for (line in LINES) {
            val from = Offset(0f, height(line, 0f) * this.size.height)
            val to = Offset(this.size.width, height(line, 1f) * this.size.height)
            // A shadow, to see it on a bright sky too.
            drawLine(Color.Black.copy(alpha = 0.35f), from, to, 2.5.dp.toPx(), pathEffect = dashes)
            drawLine(Color.White.copy(alpha = 0.75f), from, to, 1.dp.toPx(), pathEffect = dashes)
        }
    }) {
        val wide = constraints.maxWidth
        val tall = constraints.maxHeight
        val reach = with(LocalDensity.current) { IntOffset(GRIP_WIDTH.roundToPx(), GRIP_HEIGHT.roundToPx()) }
        for (line in LINES) key(line) {
            var held by remember { mutableStateOf(false) }
            val grown = animateFloatAsState(if (held) 1.25f else 1f, Motion.bouncy(), label = "grip")
            // Next to each other, so neither covers the other when the lines are close. The before/after line starts between them.
            val x = if (line == MiniTool.Top) 0.36f else 0.64f
            Box(
                Modifier.offset {
                    IntOffset((x * wide - reach.x / 2f).roundToInt(), (height(line, x) * tall).coerceAtMost(tall - 12.dp.toPx()).coerceAtLeast(12.dp.toPx()).roundToInt() - reach.y / 2)
                }.size(GRIP_WIDTH, GRIP_HEIGHT).semantics { contentDescription = "${line.label} blur line" }.pointerInput(line, tall) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        down.consume()
                        held = true
                        adjusting(true)
                        var value = now[line]
                        try {
                            verticalDrag(down.id) {
                                val moved = (it.position.y - it.previousPosition.y) / (tall * scale).coerceAtLeast(1f)
                                value += if (line == MiniTool.Top) moved else -moved
                                change(now.with(line, line.snap(value.coerceIn(line.min, line.max))))
                                it.consume()
                            }
                        } finally {
                            held = false
                            adjusting(false)
                        }
                    }
                }, Alignment.Center,
            ) {
                Box(Modifier.size(34.dp, 14.dp).graphicsLayer { scaleX = grown.value; scaleY = grown.value }.shadow(4.dp, CircleShape).background(Color.White, CircleShape), Alignment.Center) {
                    Box(Modifier.size(14.dp, 2.dp).background(Ink.copy(alpha = 0.5f), CircleShape))
                }
            }
        }
    }
}

private val LINES = listOf(MiniTool.Top, MiniTool.Bottom)
private val GRIP_WIDTH = 64.dp
private val GRIP_HEIGHT = 48.dp
