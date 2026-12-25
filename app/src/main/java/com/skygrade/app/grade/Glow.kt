package com.skygrade.app.grade

import android.opengl.GLES30
import kotlin.math.min

/**
 * Blurs the bright parts of a picture into a soft halo, for [GradeEffect] to lay over it.
 *
 * It halves the picture again and again and then adds the sizes back together, which gives a wide and smooth blur for
 * very little work. Nothing is made until the slider is used.
 */
internal class Glow(private val link: (vertex: String, fragment: String) -> Int) {

    private class Level(val texture: Int, val frame: Int, val width: Int, val height: Int)

    private var levels = emptyList<Level>()
    private var size = 0 to 0
    private var shrink = 0
    private var grow = 0

    /**
     * [shine] has to draw the light that glows, into whatever is bound when it's called. Returns a texture with the halo
     * of the whole picture, and leaves the frame that was being drawn into bound again.
     */
    fun halo(width: Int, height: Int, shine: () -> Unit): Int {
        val target = IntArray(1)
        val view = IntArray(4)
        GLES30.glGetIntegerv(GLES30.GL_FRAMEBUFFER_BINDING, target, 0)
        GLES30.glGetIntegerv(GLES30.GL_VIEWPORT, view, 0)
        GLES30.glActiveTexture(UNIT)
        if (size != width to height) make(width, height)

        into(levels[0])
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0) // never the one that's being drawn into
        shine()

        GLES30.glActiveTexture(UNIT)
        GLES30.glUseProgram(shrink)
        for (i in 1 until levels.size) pass(shrink, levels[i - 1], levels[i])

        // Each size lands on top of the next bigger one. The biggest only has to be fine enough to look smooth.
        val finest = levels.indexOfFirst { min(it.width, it.height) <= FINEST }.coerceIn(0, levels.size - 1)
        GLES30.glUseProgram(grow)
        GLES30.glEnable(GLES30.GL_BLEND)
        // Not with a constant alpha: older drivers turn half floats into garbage with that.
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        for (i in levels.size - 1 downTo finest + 1) pass(grow, levels[i], levels[i - 1])
        GLES30.glDisable(GLES30.GL_BLEND)

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, target[0])
        GLES30.glViewport(view[0], view[1], view[2], view[3])
        return levels[finest].texture
    }

    private fun into(level: Level) {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, level.frame)
        GLES30.glViewport(0, 0, level.width, level.height)
    }

    private fun pass(program: Int, from: Level, to: Level) {
        into(to)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, from.texture)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(program, "uFrom"), UNIT - GLES30.GL_TEXTURE0)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
    }

    private fun make(width: Int, height: Int) {
        forget()
        if (shrink == 0) {
            shrink = link(VERTEX, SHRINK)
            grow = link(VERTEX, GROW)
        }
        val sizes = generateSequence((width + 1) / 2 to (height + 1) / 2) { (w, h) -> (w + 1) / 2 to (h + 1) / 2 }
            .take(MOST).toList().let { all -> all.take(all.indexOfFirst { (w, h) -> min(w, h) <= COARSEST }.let { if (it < 0) all.size else it + 1 }) }
        levels = sizes.map { (w, h) -> level(w, h) }
        size = width to height
    }

    private fun level(width: Int, height: Int): Level {
        val ids = IntArray(2)
        GLES30.glGenTextures(1, ids, 0)
        GLES30.glGenFramebuffers(1, ids, 1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, ids[0])
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, ids[1])
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, ids[0], 0)
        // Half floats, because a faint halo needs far finer steps than a picture does. Every recent GPU can draw into them.
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA16F, width, height, 0, GLES30.GL_RGBA, GLES30.GL_HALF_FLOAT, null)
        if (GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) != GLES30.GL_FRAMEBUFFER_COMPLETE)
            GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGB10_A2, width, height, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_INT_2_10_10_10_REV, null)
        return Level(ids[0], ids[1], width, height)
    }

    private fun forget() {
        GLES30.glDeleteTextures(levels.size, levels.map { it.texture }.toIntArray(), 0)
        GLES30.glDeleteFramebuffers(levels.size, levels.map { it.frame }.toIntArray(), 0)
        levels = emptyList()
    }

    fun release() {
        forget()
        if (shrink != 0) GLES30.glDeleteProgram(shrink)
        if (grow != 0) GLES30.glDeleteProgram(grow)
    }

    companion object {
        /** Where the halo goes. The grade uses the ones before it. */
        const val UNIT = GLES30.GL_TEXTURE4

        /** The short side of the biggest and the smallest size to add up, so every clip gets about the same halo. */
        private const val FINEST = 600
        private const val COARSEST = 20
        private const val MOST = 10

        private const val VERTEX = """#version 300 es
            out highp vec2 vPosition;
            void main() {
                vPosition = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);
                gl_Position = vec4(vPosition * 2.0 - 1.0, 0.0, 1.0);
            }"""

        private const val SHRINK = """#version 300 es
            precision highp float;
            uniform highp sampler2D uFrom;
            in vec2 vPosition;
            out vec4 outColor;
            void main() {
                vec2 one = 1.0 / vec2(textureSize(uFrom, 0));
                outColor = texture(uFrom, vPosition) * 0.5 + 0.125 * (
                    texture(uFrom, vPosition - one) + texture(uFrom, vPosition + one)
                    + texture(uFrom, vPosition + vec2(one.x, -one.y)) + texture(uFrom, vPosition + vec2(-one.x, one.y)));
            }"""

        private const val GROW = """#version 300 es
            precision highp float;
            uniform highp sampler2D uFrom;
            in vec2 vPosition;
            out vec4 outColor;
            void main() {
                vec2 one = 1.0 / vec2(textureSize(uFrom, 0));
                vec3 light = texture(uFrom, vPosition).rgb * 0.25
                    + 0.125 * (texture(uFrom, vPosition + vec2(one.x, 0.0)).rgb + texture(uFrom, vPosition - vec2(one.x, 0.0)).rgb
                        + texture(uFrom, vPosition + vec2(0.0, one.y)).rgb + texture(uFrom, vPosition - vec2(0.0, one.y)).rgb)
                    + 0.0625 * (texture(uFrom, vPosition + one).rgb + texture(uFrom, vPosition - one).rgb
                        + texture(uFrom, vPosition + vec2(one.x, -one.y)).rgb + texture(uFrom, vPosition + vec2(-one.x, one.y)).rgb);
                // How much this size counts next to the finer one it lands on. More is a wider halo.
                outColor = vec4(light, 0.68);
            }"""
    }
}
