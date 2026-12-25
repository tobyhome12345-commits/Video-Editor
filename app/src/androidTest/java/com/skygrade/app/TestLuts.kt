package com.skygrade.app

import com.skygrade.app.grade.Adjustments
import com.skygrade.app.grade.ColourMix
import com.skygrade.app.grade.CubeLut
import com.skygrade.app.grade.Hue
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.sin

/** A strong, lopsided look, so mixed-up colour channels or a flipped axis can't go unnoticed. */
fun testLook(r: Float, g: Float, b: Float) = floatArrayOf(
    (0.9f * r.pow(0.7f) + 0.1f * b), (0.2f + 0.7f * g * g), (0.8f * b.pow(1.5f) + 0.15f * r))

fun testLut(size: Int): CubeLut {
    val rgb = FloatArray(size * size * size * 3)
    var i = 0
    val n = size - 1f
    for (b in 0 until size) for (g in 0 until size) for (r in 0 until size) {
        testLook(r / n, g / n, b / n).copyInto(rgb, i)
        i += 3
    }
    return CubeLut(size, rgb, floatArrayOf(0f, 0f, 0f), floatArrayOf(1f, 1f, 1f))
}

fun CubeLut.toCubeFile(): ByteArray = buildString(rgb.size * 9) {
    append("TITLE \"Test $size\"\nLUT_3D_SIZE $size\n")
    for (i in rgb.indices step 3) append(rgb[i]).append(' ').append(rgb[i + 1]).append(' ').append(rgb[i + 2]).append('\n')
}.toByteArray()

/** Plain trilinear lookup on the CPU, to check the GPU against. */
fun CubeLut.lookUp(r: Float, g: Float, b: Float): FloatArray {
    val p = floatArrayOf(r, g, b).map { it.coerceIn(0f, 1f) * (size - 1) }
    val low = p.map { it.toInt().coerceAtMost(size - 2) }
    val out = FloatArray(3)
    for (corner in 0..7) {
        var weight = 1f
        val at = IntArray(3) { axis ->
            val high = corner shr axis and 1
            val f = p[axis] - low[axis]
            weight *= if (high == 1) f else 1 - f
            low[axis] + high
        }
        val i = (at[0] + size * (at[1] + size * at[2])) * 3
        for (c in 0..2) out[c] += weight * rgb[i + c]
    }
    return out
}

private fun toLight(code: Double) = (2.0.pow(code * 8.43446) - 1) / 345
private fun toCode(light: Double) = log2(light * 345 + 1) / 8.43446

private fun samsungToLight(code: Double) =
    if (code >= 0.206561909) 10.0.pow((code - 0.720504856) / 0.258984868) - 0.0003645 else 0.016904 - 10.0.pow((code + 0.24597) / -0.20942)
private fun samsungToCode(light: Double) =
    if (light >= 0.01) 0.258984868 * log10(light + 0.0003645) + 0.720504856 else -0.20942 * log10(0.016904 - light) - 0.24597

/** Warmth, highlights and shadows, which come before the LUT. The numbers are the ones in the shader. */
private fun tone(color: DoubleArray, a: Adjustments, film: Int): DoubleArray {
    fun light(c: Double) = when (film) { 1 -> samsungToLight(c) / 12; 2 -> c.pow(2.2); else -> toLight(c) }
    fun code(l: Double) = when (film) { 1 -> samsungToCode(l * 12); 2 -> l.pow(1 / 2.2); else -> toCode(l) }
    var c = color
    if (a.warmth != 0f) {
        val stops = when (film) { 1 -> doubleArrayOf(0.42, 0.06, -0.58); 2 -> doubleArrayOf(0.46, 0.02, -0.62); else -> doubleArrayOf(0.40, 0.0, -0.52) }
        val gain = DoubleArray(3) { 2.0.pow(stops[it] * a.warmth * (if (a.warmth < 0) 0.7 else 1.0)) }
        val grey = gain[0] * 0.2126 + gain[1] * 0.7152 + gain[2] * 0.0722
        c = DoubleArray(3) { val l = light(c[it]); val g = gain[it] / grey; code(l * g / (1 + maxOf(l, 0.0) * (g - 1))) }
    }
    if (a.highlights == 0f && a.shadows == 0f) return c
    fun hill(x: Double, from: Double, to: Double): Double { val t = ((x - from) / (to - from)).coerceIn(0.0, 1.0); return (4 * t * (1 - t)).pow(2) }
    fun move(amount: Float, down: Double, up: Double) = amount * (if (amount < 0) down else up)
    val top = c.max()
    val moved = top + when (film) {
        1 -> hill(top, 0.52, 1.0) * move(a.highlights, 0.095, 0.07) + hill(top, 0.14, 0.57) * move(a.shadows, 0.062, 0.075)
        2 -> hill(top, 0.46, 1.0) * move(a.highlights, 0.105, 0.08) + hill(top, 0.0, 0.52) * move(a.shadows, 0.08, 0.095)
        else -> hill(top, 0.45, 1.0) * move(a.highlights, 0.105, 0.075) + hill(top, 0.10, 0.50) * move(a.shadows, 0.058, 0.07)
    }
    return if (abs(moved - top) < 1e-6) c else DoubleArray(3) { code(light(c[it]) * light(moved) / light(top)) }
}

/** The single colours. */
private fun mixed(c: DoubleArray, mix: ColourMix, pale: Double): DoubleArray {
    val (r, g, b) = DoubleArray(3) { c[it].pow(2.2) }
    val l = cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
    val m = cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
    val s = cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
    val light = 0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s
    val y = 1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s
    val z = 0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s
    val strong = hypot(y, z)
    if (strong < 1e-5) return c
    fun smooth(x: Double) = x.coerceIn(0.0, 1.0).let { it * it * (3 - 2 * it) }
    fun around(x: Double) = ((x % 360) + 360) % 360
    val hue = Math.toDegrees(atan2(z, y))
    // It's always between two of them, which share it.
    val hues = Hue.entries
    val from = hues.indices.first { around(hue - hues[it].middle) < around(hues[(it + 1) % hues.size].middle.toDouble() - hues[it].middle) }
    val to = (from + 1) % hues.size
    val part = smooth(around(hue - hues[from].middle) / around(hues[to].middle.toDouble() - hues[from].middle))
    val all = mix.forShader()
    val (turn, rich, bright) = DoubleArray(3) { all[from * 3 + it] * (1 - part) + all[to * 3 + it] * part }
    val gate = smooth(strong / pale)
    val newLight = light * (1 + bright * gate * (if (bright > 0) 0.9 * (1 - light) else 0.35))
    val more = (if (rich < 0) 1 + rich else 1 + rich / (1 + (strong / 0.08).pow(2)) * (light / 0.35).coerceIn(0.0, 1.0)) *
        strong * newLight / light
    val angle = Math.toRadians(hue + turn)
    val p = more * cos(angle)
    val q = more * sin(angle)
    val l3 = (newLight + 0.3963377774 * p + 0.2158037573 * q).pow(3)
    val m3 = (newLight - 0.1055613458 * p - 0.0638541728 * q).pow(3)
    val s3 = (newLight - 0.0894841775 * p - 1.2914855480 * q).pow(3)
    val rgb = doubleArrayOf(4.0767416621 * l3 - 3.3077115913 * m3 + 0.2309699292 * s3,
        -1.2684380046 * l3 + 2.6097574011 * m3 - 0.3413193965 * s3, -0.0041960863 * l3 - 0.7034186147 * m3 + 1.7076147010 * s3)
    val grey = (0.2126 * rgb[0] + 0.7152 * rgb[1] + 0.0722 * rgb[2]).coerceIn(0.0, 1.0)
    val fits = minOf(1.0, rgb.minOf { (if (it >= grey) 1 - grey else grey) / maxOf(abs(it - grey), 1e-6) })
    return DoubleArray(3) { maxOf(grey + (rgb[it] - grey) * fits, 0.0).pow(1 / 2.2) }
}

/** How much light the vignette leaves at a pixel, when film bars cover [covered] of the height. */
fun vignetteAt(x: Int, y: Int, width: Int, height: Int, amount: Float, covered: Float = 0f): Float {
    fun smooth(from: Double, to: Double, v: Double) = ((v - from) / (to - from)).coerceIn(0.0, 1.0).let { it * it * (3 - 2 * it) }
    val tall = height * (1.0 - covered)
    val circle = smooth(0.5, 1.0, amount.toDouble())
    val short = minOf(width.toDouble(), tall)
    val across = ((x + 0.5) / width - 0.5) * 2 * (1 + (width / short - 1) * circle)
    val down = ((y + 0.5) / height - 0.5) * 2 / (1.0 - covered) * (1 + (tall / short - 1) * circle)
    val dark = smooth(0.55 + 0.15 * circle, 1.7 - 0.68 * circle, hypot(across, down))
    return (1 - minOf(amount * 1.35, 1.0) * dark).toFloat()
}

/**
 * The whole grade on the CPU: less exposure, warmth, highlights and shadows, LUT, strength, more exposure, contrast, saturation,
 * single colours. The vignette is in [vignetteAt]. [lutOn] is for a color that already went through a LUT.
 * [film] is 0 for D-Log M, 1 for Samsung Log and 2 for normal video.
 */
fun grade(color: FloatArray, lut: CubeLut?, a: Adjustments, film: Int = 0,
    lutOn: Double = if (lut == null) 0.0 else a.strength.toDouble()): FloatArray {
    val less = 2.0.pow(a.exposure.toDouble())
    fun darker(c: Double) = when (film) {
        1 -> samsungToCode(samsungToLight(c) * less)
        2 -> c * less.pow(1 / 2.2)
        else -> toCode(toLight(c) * less)
    }
    val exposed = tone(DoubleArray(3) { color[it].toDouble().let { c -> if (a.exposure < 0) darker(c) else c } }, a, film)
    val looked = lut?.lookUp(exposed[0].toFloat(), exposed[1].toFloat(), exposed[2].toFloat())
    val graded = DoubleArray(3) {
        (if (looked == null) exposed[it] else exposed[it] + (looked[it] - exposed[it]) * a.strength).coerceIn(0.0, 1.0)
    }
    val top = graded.max().coerceAtLeast(1e-4)
    val brighter = if (a.exposure > 0) (1 - (1 - top).pow(2.0.pow(a.exposure / 2.2))) / top else 1.0
    val c = DoubleArray(3) {
        val x = graded[it] * brighter
        val mid = when (film) { 1 -> 0.528 + (0.455 - 0.528) * lutOn; 2 -> 0.46; else -> 0.41 }
        val power = 2.0.pow(a.contrast.toDouble())
        when {
            a.contrast < 0 -> mid + (x - mid) * (1 + 0.7 * a.contrast)
            x < mid -> mid * (x / mid).pow(power)
            else -> 1 - (1 - mid) * ((1 - x) / (1 - mid)).pow(power)
        }
    }
    val grey = c[0] * 0.2126 + c[1] * 0.7152 + c[2] * 0.0722
    var times = 1.0 + a.saturation
    if (a.saturation > 0) {
        val t = ((c.max() - c.min() - 0.1) / 0.6).coerceIn(0.0, 1.0).let { it * it * (3 - 2 * it) }
        val pale = when (film) { 1 -> 2.2 + (1.1 - 2.2) * lutOn; 2 -> 0.9; else -> 1.5 }
        val rich = when (film) { 1 -> 0.5 + (0.35 - 0.5) * lutOn; 2 -> 0.3; else -> 0.35 }
        val more = a.saturation * (pale + (rich - pale) * t)
        val most = c.minOf { (if (it >= grey) 1 - grey else grey) / maxOf(abs(it - grey), 1e-4) - 1 }.coerceAtLeast(1e-4)
        times = 1 + most * (1 - exp(-more / most))
    }
    val done = DoubleArray(3) { (grey + (c[it] - grey) * times).coerceIn(0.0, 1.0) }
    return (if (a.mix.active) mixed(done, a.mix, if (film == 2) 0.07 else 0.035 + 0.035 * lutOn) else done).let { FloatArray(3) { i -> it[i].toFloat() } }
}
