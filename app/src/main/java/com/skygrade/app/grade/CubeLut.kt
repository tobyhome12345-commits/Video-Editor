package com.skygrade.app.grade

import java.io.BufferedReader
import java.io.InputStream
import java.util.StringTokenizer

/** The message is written for the person using the app. */
class LutException(message: String) : Exception(message)

/** A 3D colour lookup table. [rgb] holds size³ colours, red changing fastest, the same order as in a .cube file. */
class CubeLut(val size: Int, val rgb: FloatArray, val domainMin: FloatArray, val domainMax: FloatArray) {

    /** Puts a picture (ARGB pixels) through the LUT, blending between its points the same way the GPU does. */
    fun applyTo(pixels: IntArray) {
        // Where each of the 256 levels lands: the point below it, and how far it is to the next one.
        val below = Array(3) { IntArray(256) }
        val part = Array(3) { FloatArray(256) }
        for (c in 0..2) for (level in 0..255) {
            val at = ((level / 255f - domainMin[c]) / (domainMax[c] - domainMin[c])).coerceIn(0f, 1f) * (size - 1)
            below[c][level] = at.toInt().coerceAtMost(size - 2)
            part[c][level] = at - below[c][level]
        }
        val nextG = size * 3
        val nextB = size * size * 3
        for (n in pixels.indices) {
            val pixel = pixels[n]
            val r = pixel shr 16 and 255
            val g = pixel shr 8 and 255
            val b = pixel and 255
            val fr = part[0][r]
            val fg = part[1][g]
            val fb = part[2][b]
            val at = below[0][r] * 3 + below[1][g] * nextG + below[2][b] * nextB
            var out = pixel ushr 24
            for (c in 0..2) {
                val i = at + c
                val near = mix(mix(rgb[i], rgb[i + 3], fr), mix(rgb[i + nextG], rgb[i + nextG + 3], fr), fg)
                val j = i + nextB
                val far = mix(mix(rgb[j], rgb[j + 3], fr), mix(rgb[j + nextG], rgb[j + nextG + 3], fr), fg)
                out = (out shl 8) or (mix(near, far, fb).coerceIn(0f, 1f) * 255f + 0.5f).toInt()
            }
            pixels[n] = out
        }
    }

    private fun mix(a: Float, b: Float, part: Float) = a + (b - a) * part

    companion object {
        const val MIN_SIZE = 2
        const val MAX_SIZE = 65
        private val SPACES = Regex("\\s+")

        fun parse(input: InputStream): CubeLut = input.bufferedReader().use(::parse)

        private fun parse(reader: BufferedReader): CubeLut {
            var size = 0
            var rgb = FloatArray(0)
            var filled = 0
            val min = floatArrayOf(0f, 0f, 0f)
            val max = floatArrayOf(1f, 1f, 1f)

            while (true) {
                val line = (reader.readLine() ?: break).trim().trimStart('\uFEFF')
                if (line.isEmpty() || line[0] == '#') continue
                val first = line[0]
                if (first.isDigit() || first == '-' || first == '+' || first == '.') {
                    if (size == 0) throw LutException("It doesn't say how big it is, so it isn't a complete 3D LUT.")
                    if (filled == rgb.size) throw LutException("It has more colours than it should, so it may be damaged.")
                    // A 65 point LUT has over 800,000 numbers, so this path avoids regexes.
                    val parts = StringTokenizer(line)
                    if (parts.countTokens() < 3) throw damaged()
                    repeat(3) { rgb[filled++] = number(parts.nextToken()) }
                    continue
                }
                val parts = line.split(SPACES)
                when (parts[0].uppercase()) {
                    "LUT_3D_SIZE" -> {
                        size = parts.getOrNull(1)?.toIntOrNull() ?: throw damaged()
                        if (size !in MIN_SIZE..MAX_SIZE)
                            throw LutException("It's a $size point LUT. This app works with sizes up to $MAX_SIZE points, like 17, 33 and 65.")
                        rgb = FloatArray(size * size * size * 3)
                    }
                    "LUT_1D_SIZE" -> throw LutException("It's a 1D LUT, which can't change colours the way this app needs. Look for a 3D version.")
                    "DOMAIN_MIN" -> for (i in 0..2) min[i] = number(parts.getOrNull(i + 1))
                    "DOMAIN_MAX" -> for (i in 0..2) max[i] = number(parts.getOrNull(i + 1))
                    "LUT_3D_INPUT_RANGE" -> {
                        min.fill(number(parts.getOrNull(1)))
                        max.fill(number(parts.getOrNull(2)))
                    }
                    // TITLE and anything else we don't know is safe to skip.
                }
            }
            if (size == 0) throw LutException("It isn't a .cube LUT. LUT files usually end in .cube.")
            if (filled < rgb.size) throw LutException("Part of it is missing. Try downloading it again.")
            if ((0..2).any { max[it] <= min[it] }) throw damaged()
            return CubeLut(size, rgb, min, max)
        }

        private fun number(text: String?): Float {
            val value = try {
                java.lang.Float.parseFloat(text ?: throw damaged())
            } catch (_: NumberFormatException) {
                throw damaged()
            }
            return if (value.isFinite()) value else throw damaged()
        }

        private fun damaged() = LutException("Some of the numbers inside can't be read, so it may be damaged.")
    }
}
