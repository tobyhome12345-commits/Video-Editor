package com.skygrade.app

import com.skygrade.app.grade.Adjustments
import com.skygrade.app.grade.CubeLut
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log2
import kotlin.math.pow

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

private fun expose(code: Double, stops: Double): Double {
    if (stops == 0.0) return code
    val c = toCode(toLight(code) * 2.0.pow(stops))
    val knee = 0.7
    if (stops < 0 || c < knee) return c
    val top = toCode(2.0.pow(stops))
    return 1 - (1 - knee) * (1 - ((c - knee) / (top - knee)).coerceIn(0.0, 1.0)).pow((top - knee) / (1 - knee))
}

/** The whole grade on the CPU: exposure, LUT, strength, contrast, saturation. */
fun grade(color: FloatArray, lut: CubeLut?, a: Adjustments): FloatArray {
    val exposed = DoubleArray(3) { expose(color[it].toDouble(), a.exposure.toDouble()) }
    val looked = lut?.lookUp(exposed[0].toFloat(), exposed[1].toFloat(), exposed[2].toFloat())
    val c = DoubleArray(3) {
        val x = (if (looked == null) exposed[it] else exposed[it] + (looked[it] - exposed[it]) * a.strength).coerceIn(0.0, 1.0)
        val mid = 0.41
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
        val more = a.saturation * (1.5 + (0.35 - 1.5) * t)
        val most = c.minOf { (if (it >= grey) 1 - grey else grey) / maxOf(abs(it - grey), 1e-4) - 1 }.coerceAtLeast(1e-4)
        times = 1 + most * (1 - exp(-more / most))
    }
    return FloatArray(3) { (grey + (c[it] - grey) * times).coerceIn(0.0, 1.0).toFloat() }
}
