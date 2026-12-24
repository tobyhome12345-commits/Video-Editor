package com.skygrade.app

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.ui.input.pointer.isPrimaryPressed
import kotlin.math.abs
import kotlin.math.min

/** Slides a value back to where it started. */
@Stable
class SmoothReset(private val scope: CoroutineScope) {
    private var job: Job? = null
    /** Set while it's on its way, and always reached, even if the slider disappears first. */
    private var goal: Float? = null
    internal var value = 0f
    internal var onChange: (Float) -> Unit = {}

    fun run(to: Float) {
        job?.cancel()
        goal = to
        job = scope.launch {
            animate(value, to, animationSpec = Motion.exact()) { now, _ -> if (now != to) onChange(now) }
            finish()
        }
    }

    /** A hand on the slider always wins. */
    fun stop() { job?.cancel(); goal = null }

    internal fun finish() { goal?.let { goal = null; onChange(it) } }
}

@Composable
fun rememberSmoothReset(value: Float, onChange: (Float) -> Unit): SmoothReset {
    val scope = rememberCoroutineScope()
    val reset = remember { SmoothReset(scope) }
    SideEffect { reset.value = value; reset.onChange = onChange }
    DisposableEffect(reset) { onDispose { reset.finish() } }
    return reset
}

/**
 * The slider that everything adjustable uses. Its number pops up above it, scrolling moves it by one [step], and a
 * double-click takes it back to [default]. Fills from [fillFrom], which also gets a mark if [marked].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ValueSlider(
    name: String, value: Float, range: ClosedFloatingPointRange<Float>, default: Float, text: String, snap: (Float) -> Float,
    reset: SmoothReset, modifier: Modifier, fillFrom: Float = default, marked: Boolean = true,
    onChange: (Float) -> Unit, onAdjusting: (Boolean) -> Unit, step: Float = 0.01f,
) {
    var held by remember { mutableStateOf(false) }
    // Leaving mid-drag, for example by resizing the window, never calls onValueChangeFinished.
    DisposableEffect(Unit) { onDispose { onAdjusting(false) } }
    // The number also shows for a moment after scrolling.
    var rolled by remember { mutableIntStateOf(0) }
    var rolling by remember { mutableStateOf(false) }
    LaunchedEffect(rolled) { if (rolled > 0) { rolling = true; delay(700); rolling = false } }
    val mouse = remember { MutableInteractionSource() }
    val hovered by mouse.collectIsHoveredAsState()
    fun part(v: Float) = (v - range.start) / (range.endInclusive - range.start)
    Slider(
        value = value,
        onValueChange = {
            reset.stop()
            held = true
            onAdjusting(true)
            val new = snap(it)
            if (new != value) {
                onChange(new)
            }
        },
        onValueChangeFinished = { held = false; onAdjusting(false) },
        valueRange = range,
        interactionSource = mouse,
        modifier = modifier.hoverable(mouse).onWheelChange(value, step, range) {
            reset.stop()
            rolled++
            onChange(it)
        }.onDoubleTap {
            reset.run(default)
        }.semantics {
            contentDescription = "$name slider"
            stateDescription = text
        },
        thumb = {
            val grown = animateFloatAsState(if (held || rolling) 1f else 0f, Motion.bouncy(), label = "thumb")
            val near = animateFloatAsState(if (hovered) 0.1f else 0f, Motion.bouncy(), label = "hover")
            Box(Modifier.size(22.dp)) {
                Box(Modifier.fillMaxSize().graphicsLayer { scaleX = 1f + maxOf(0.2f * grown.value, near.value); scaleY = scaleX }.background(Color.White, CircleShape))
                val showing by remember { derivedStateOf { grown.value > 0.01f } }
                if (showing) Text(
                    text, Modifier.align(Alignment.TopCenter).floating(14).graphicsLayer {
                        alpha = grown.value.coerceIn(0f, 1f)
                        scaleX = 0.5f + 0.5f * grown.value; scaleY = scaleX
                        transformOrigin = TransformOrigin(0.5f, 1.2f)
                    }.background(Color.White, CircleShape).padding(horizontal = 14.dp, vertical = 6.dp).clearAndSetSemantics {},
                    color = Ink, maxLines = 1, softWrap = false,
                    style = TextStyle(fontFamily = Roboto, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                )
            }
        },
        track = {
            Box(Modifier.fillMaxWidth().height(14.dp).drawBehind {
                val line = 4.dp.toPx()
                val round = CornerRadius(line / 2)
                val top = (size.height - line) / 2
                drawRoundRect(Color.White.copy(alpha = 0.22f), Offset(0f, top), Size(size.width, line), round)
                val from = part(fillFrom) * size.width
                val to = part(value) * size.width
                drawRoundRect(Amber, Offset(min(from, to), top), Size(abs(to - from), line), round)
                if (marked) drawRoundRect(Color.White.copy(alpha = 0.7f), Offset(part(default) * size.width - 1.dp.toPx(), 0f), Size(2.dp.toPx(), size.height))
            })
        },
    )
}

/** Sits just above its parent without taking up any room. */
private fun Modifier.floating(gap: Int) = layout { measurable, _ ->
    val it = measurable.measure(Constraints())
    layout(0, 0) { it.place(-it.width / 2, -it.height - gap.dp.roundToPx()) }
}

/** Watches for two quick taps in one place. The first tap still does its normal thing, so nothing has to wait. */
private fun Modifier.onDoubleTap(action: () -> Unit) = composedAction(action) { latest ->
    pointerInput(Unit) {
        var tapped = Long.MIN_VALUE / 2
        var where = Offset.Zero
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (!currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
            if (down.uptimeMillis - tapped < viewConfiguration.doubleTapTimeoutMillis && (down.position - where).getDistance() < 32.dp.toPx()) {
                tapped = Long.MIN_VALUE / 2
                down.consume()
                latest.value()
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    event.changes.forEach { it.consume() }
                } while (event.changes.any { it.pressed })
                return@awaitEachGesture
            }
            var moved = false
            var up: Long
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val finger = event.changes.first()
                if ((finger.position - down.position).getDistance() > viewConfiguration.touchSlop) moved = true
                up = finger.uptimeMillis
            } while (event.changes.any { it.pressed })
            if (!moved && up - down.uptimeMillis < viewConfiguration.longPressTimeoutMillis) { tapped = up; where = down.position }
        }
    }
}

private fun Modifier.composedAction(action: () -> Unit, build: Modifier.(State<() -> Unit>) -> Modifier): Modifier =
    composed { build(rememberUpdatedState(action)) }
