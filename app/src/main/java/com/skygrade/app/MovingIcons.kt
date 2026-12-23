package com.skygrade.app

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.view.HapticFeedbackConstants
import kotlin.math.PI
import kotlin.math.sin

/** A play triangle whose two halves turn into the bars of a pause sign. After the end it turns into replay. */
@Composable
fun PlayPauseIcon(playing: Boolean, ended: Boolean, size: Dp) {
    val pause = animateFloatAsState(if (playing) 1f else 0f, Motion.soft(), label = "pause")
    val replay = animateFloatAsState(if (ended) 1f else 0f, Motion.soft(), label = "replay")
    val label = if (ended) "Replay" else if (playing) "Pause" else "Play"
    val path = remember { Path() }
    Box(Modifier.size(size).semantics { contentDescription = label }, Alignment.Center) {
        Canvas(Modifier.fillMaxSize().graphicsLayer {
            alpha = (1f - replay.value).coerceIn(0f, 1f)
            rotationZ = 90f * replay.value
        }) {
            val u = this.size.width / 24f
            val t = pause.value
            fun mix(a: Float, b: Float) = (a + (b - a) * t) * u
            path.rewind()
            // Left half: from the triangle's blunt end to the first bar.
            path.moveTo(mix(8f, 6f), mix(5f, 5f)); path.lineTo(mix(13.5f, 10f), mix(8.5f, 5f))
            path.lineTo(mix(13.5f, 10f), mix(15.5f, 19f)); path.lineTo(mix(8f, 6f), mix(19f, 19f)); path.close()
            // Right half: from the triangle's tip to the second bar.
            path.moveTo(mix(13.4f, 14f), mix(8.44f, 5f)); path.lineTo(mix(19f, 18f), mix(12f, 5f))
            path.lineTo(mix(19f, 18f), mix(12f, 19f)); path.lineTo(mix(13.4f, 14f), mix(15.56f, 19f)); path.close()
            drawPath(path, Ink)
        }
        Icon(painterResource(R.drawable.ic_replay), null, Modifier.fillMaxSize().graphicsLayer {
            alpha = replay.value.coerceIn(0f, 1f)
            rotationZ = -90f * (1f - replay.value)
        }, tint = Ink)
    }
}

/** A shaky line that settles into a smooth one once the clip is steady. It keeps shaking while that's being worked out. */
@Composable
fun SteadyIcon(steady: Boolean, busy: Boolean, tint: Color, size: Dp = 22.dp) {
    val wobble = animateFloatAsState(if (steady) 0f else 1f, spring(dampingRatio = 0.6f, stiffness = 220f), label = "wobble")
    val shaking = if (busy) rememberInfiniteTransition("shaking").animateFloat(0f, 1f,
        infiniteRepeatable(tween(Motion.LONG, easing = LinearEasing)), "shaking") else null
    val path = remember { Path() }
    Canvas(Modifier.size(size)) {
        val w = this.size.width; val h = this.size.height
        val amount = wobble.value
        // It moves along while it settles, like a hand coming to rest.
        val shift = ((shaking?.value ?: 0f) + (1f - amount)) * 2f * PI.toFloat()
        path.rewind()
        for (i in 0..32) {
            val x = i / 32f
            val shaky = 0.17f * sin(x * 21f + shift) + 0.11f * sin(x * 34f - shift)
            val smooth = 0.14f * sin(x * 2f * PI.toFloat())
            val y = h * (0.5f - shaky * amount - smooth * (1f - amount))
            if (i == 0) path.moveTo(w * 0.08f, y) else path.lineTo(w * (0.08f + 0.84f * x), y)
        }
        drawPath(path, tint, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/** Fills up while exporting. When it's done it turns solid and draws a tick, with a small buzz. */
@Composable
fun ExportRing(progress: Float, done: Boolean, modifier: Modifier = Modifier) {
    val percent = (progress * 100).toInt().coerceIn(0, 100)
    // Only moves when the number changes, so the phone can spend nearly all its time on the export itself.
    val sweep = animateFloatAsState(if (done) 1f else percent / 100f, Motion.exact(), label = "ring")
    val solid = animateFloatAsState(if (done) 1f else 0f, Motion.bouncy(), label = "solid")
    val tick = animateFloatAsState(if (done) 1f else 0f, Motion.long(delay = if (done) Motion.QUICK else 0), label = "tick")
    val view = LocalView.current
    // Not again when the phone is turned.
    val before = remember { done }
    LaunchedEffect(done) { if (done && !before) view.performHapticFeedback(HapticFeedbackConstants.CONFIRM) }
    val whole = remember { Path() }
    val part = remember { Path() }
    val measure = remember { PathMeasure() }
    Box(modifier.size(148.dp).graphicsLayer {
        val pop = 1f + 0.35f * (solid.value - 1f).coerceAtLeast(0f)
        scaleX = pop; scaleY = pop
    }.semantics {
        contentDescription = "Export progress"
        progressBarRangeInfo = ProgressBarRangeInfo(if (done) 1f else progress, 0f..1f)
    }, Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val line = 9.dp.toPx()
            val inside = Size(size.width - line, size.height - line)
            val at = Offset(line / 2, line / 2)
            drawArc(Color.White.copy(alpha = 0.14f), 0f, 360f, false, at, inside, style = Stroke(line))
            drawArc(Amber, -90f, 360f * sweep.value, false, at, inside, style = Stroke(line, cap = StrokeCap.Round))
            if (solid.value > 0f) drawCircle(Amber, (size.width / 2 - line / 2) * solid.value.coerceIn(0f, 1f))
            if (tick.value > 0f) {
                whole.rewind()
                whole.moveTo(size.width * 0.32f, size.height * 0.52f)
                whole.lineTo(size.width * 0.45f, size.height * 0.65f)
                whole.lineTo(size.width * 0.69f, size.height * 0.38f)
                measure.setPath(whole, false)
                part.rewind()
                measure.getSegment(0f, measure.length * tick.value, part, true)
                drawPath(part, Ink, style = Stroke(11.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
        if (!done) Text("$percent%", color = Color.White,
            style = TextStyle(fontSize = 38.sp, fontWeight = FontWeight.Light, fontFeatureSettings = "tnum"))
    }
}
