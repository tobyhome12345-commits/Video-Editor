package com.skygrade.app

import android.content.Context
import android.provider.Settings
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer

/**
 * Every animation takes its timing from here, so the whole app moves as one.
 *
 * Compose follows Android's "Remove animations" setting by itself. Anything that doesn't run in Compose uses [scale].
 * Where possible, animated values are only read while drawing, so nothing is laid out again for each frame.
 */
object Motion {
    /** Small things that change on the spot, in milliseconds. */
    const val QUICK = 150
    const val MEDIUM = 240
    /** The most that anything you'd wait for takes. */
    const val LONG = 340

    private val curve = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    fun ease(part: Float) = curve.transform(part)

    fun <T> quick(delay: Int = 0): TweenSpec<T> = tween(QUICK, delay, curve)
    fun <T> medium(): TweenSpec<T> = tween(MEDIUM, 0, curve)
    fun <T> long(delay: Int = 0): TweenSpec<T> = tween(LONG, delay, curve)

    /** Overshoots a little, for things you pick or grab. */
    fun <T> bouncy(): SpringSpec<T> = spring(dampingRatio = 0.55f, stiffness = 700f)
    /** Lands softly, for panels and anything that travels. */
    fun <T> soft(visible: T? = null): SpringSpec<T> = spring(dampingRatio = 0.86f, stiffness = 520f, visibilityThreshold = visible)
    /** Never overshoots, for numbers and progress. */
    fun <T> exact(): SpringSpec<T> = spring(dampingRatio = 1f, stiffness = 600f)

    val fromTop = slideInVertically(soft()) { -it / 3 } + fadeIn(quick())
    val toTop = slideOutVertically(medium()) { -it / 3 } + fadeOut(quick())
    val fromBottom = slideInVertically(soft()) { it / 4 } + fadeIn(quick())
    val toBottom = slideOutVertically(medium()) { it / 4 } + fadeOut(quick())
    val popIn = scaleIn(bouncy(), 0.9f) + fadeIn(quick())
    val popOut = scaleOut(quick(), 0.96f) + fadeOut(quick())

    /** One thing takes the place of another. Doesn't clip, as numbers can pop up outside. */
    fun swap() = ContentTransform(fadeIn(quick()), fadeOut(quick()), sizeTransform = SizeTransform(clip = false) { _, _ -> soft() })

    /** Forward slides in from the right, and going back slides in from the left. */
    fun turnPage(forward: Boolean): ContentTransform {
        val way = if (forward) 1 else -1
        return (slideInHorizontally(soft()) { way * it / 6 } + fadeIn(medium())) togetherWith
            (slideOutHorizontally(medium()) { -way * it / 6 } + fadeOut(quick()))
    }

    /** 0 when the user removed animations. Developer options can also make them faster or slower. */
    fun scale(context: Context): Float = Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
}

/** Shrinks a touch while it's held, like a real button. */
fun Modifier.pressable(source: InteractionSource, to: Float = 0.95f): Modifier = composed {
    val pressed by source.collectIsPressedAsState()
    val size = animateFloatAsState(if (pressed) to else 1f, Motion.bouncy(), label = "press")
    graphicsLayer { scaleX = size.value; scaleY = size.value }
}

/** Pops in once, when it first shows up. */
fun Modifier.appear(): Modifier = composed {
    val shown = remember { Animatable(0f) }
    LaunchedEffect(Unit) { shown.animateTo(1f, Motion.soft()) }
    graphicsLayer {
        alpha = shown.value.coerceIn(0f, 1f)
        val size = 0.92f + 0.08f * shown.value
        scaleX = size; scaleY = size
    }
}

/** The last value that wasn't null, so something on its way out can still show it. */
@Composable
fun <T : Any> rememberLast(value: T?): T? {
    val last = remember { arrayOfNulls<Any>(1) }
    if (value != null) last[0] = value
    @Suppress("UNCHECKED_CAST") return last[0] as T?
}
