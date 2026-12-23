package com.skygrade.app

import com.skygrade.app.grade.CubeLut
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
