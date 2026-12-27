package com.skygrade.app.grade

import android.opengl.GLES30
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * Draws a [Miniature]. It comes before everything else that [GradeEffect] does, and hands over a picture that's ready
 * for the sliders.
 *
 * The blur is a round one, like a lens makes, and not a soft smudge. It's worked out at half the size, which nobody can
 * see in something blurry, and then only used where the picture isn't sharp. Nothing is made until it's needed.
 */
internal class TiltShift(private val link: (vertex: String, fragment: String) -> Int, private val hdr: Boolean) {

    private class Canvas(val texture: Int, val frame: Int, val width: Int, val height: Int)

    private var copy = 0
    private var blur = 0
    private var finish = 0
    private var size = 0 to 0
    private var half: Canvas? = null
    private var soft: Canvas? = null
    private var done: Canvas? = null

    /** The picture that stop motion is holding on to, and which one it is. */
    private var held: Canvas? = null
    private var step: Long? = null

    /** Whatever comes next isn't what came before, so don't hold on to that. */
    fun forgetStep() { step = null }

    /**
     * Returns a texture with the finished picture, which is [frame] itself if there's nothing to do. Left of [split] it
     * stays as it was. Leaves the frame that was being drawn into bound again.
     */
    fun draw(frame: Int, width: Int, height: Int, look: Miniature, split: Float, timeUs: Long, plainColour: Boolean): Int {
        val steps = look.steps != Steps.Smooth
        if (!steps) step = null
        val paint = if (plainColour) 0f else look.paint
        if (!steps && !look.blurs && paint == 0f) return frame
        val target = IntArray(1)
        val view = IntArray(4)
        GLES30.glGetIntegerv(GLES30.GL_FRAMEBUFFER_BINDING, target, 0)
        GLES30.glGetIntegerv(GLES30.GL_VIEWPORT, view, 0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        if (size != width to height) {
            forget()
            size = width to height
        }

        var picture = frame
        if (steps) {
            val now = look.step(timeUs)
            val into = held ?: canvas(width, height, exact = false).also { held = it }
            if (step != now) {
                if (copy == 0) copy = link(VERTEX, COPY)
                pass(copy, frame, into) { set("uLight", 1f); set("uSame", 1f) }
                step = now
            }
            picture = into.texture
        }
        if (look.blurs || paint > 0f) {
            if (finish == 0) finish = link(VERTEX, FINISH)
            // HDR frames are light already. Others hold it the way screens like it.
            val light = if (hdr) 1f else 2.2f
            // As a part of the short side, so every clip gets the same look. The first bit of the slider is gentle.
            val radius = if (look.blurs) look.blur.pow(1.3f) * MOST * min(width, height) else 0f
            fun zone(program: Int) = with(program) {
                val sharp = (1f - look.top - look.bottom) / 2
                val angle = Math.toRadians(look.angle.toDouble())
                // However it leans, the band crosses the middle of the picture at the same two heights.
                GLES30.glUniform4f(at("uZone"), look.bottom + sharp, sharp * cos(angle).toFloat(), 0.06f + 0.6f * look.fade, width / height.toFloat())
                GLES30.glUniform2f(at("uLean"), cos(angle).toFloat(), sin(angle).toFloat())
            }
            var blurry = 0
            if (look.blurs) {
                if (copy == 0) copy = link(VERTEX, COPY)
                if (blur == 0) blur = link(VERTEX, BLUR)
                val small = half ?: canvas((width + 1) / 2, (height + 1) / 2, exact = true).also { half = it }
                val out = soft ?: canvas(small.width, small.height, exact = true).also { soft = it }
                pass(copy, picture, small) { set("uLight", light); set("uSame", 0f) }
                // Smaller sizes of it, so a few samples are enough for a big blur, and nothing flickers.
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, small.texture)
                GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
                pass(blur, small.texture, out) { zone(this); set("uRadius", radius / 2) }
                blurry = out.texture
            }
            val into = done ?: canvas(width, height, exact = false).also { done = it }
            GLES30.glActiveTexture(SOFT)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, blurry)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            pass(finish, picture, into) {
                zone(this)
                GLES30.glUniform1i(at("uSoft"), SOFT - GLES30.GL_TEXTURE0)
                set("uRadius", radius)
                set("uLight", light)
                set("uPaint", paint)
                set("uSplit", split)
            }
            picture = into.texture
        }
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, target[0])
        GLES30.glViewport(view[0], view[1], view[2], view[3])
        return picture
    }

    private fun Int.at(name: String) = GLES30.glGetUniformLocation(this, name)
    private fun Int.set(name: String, value: Float) = GLES30.glUniform1f(at(name), value)

    private fun pass(program: Int, from: Int, into: Canvas, values: Int.() -> Unit) {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, into.frame)
        GLES30.glViewport(0, 0, into.width, into.height)
        GLES30.glUseProgram(program)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, from)
        GLES30.glUniform1i(program.at("uFrom"), 0)
        program.values()
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
    }

    /** [exact] is for light, which needs finer steps in the dark than a picture does. HDR always does. */
    private fun canvas(width: Int, height: Int, exact: Boolean): Canvas {
        val ids = IntArray(2)
        GLES30.glGenTextures(1, ids, 0)
        GLES30.glGenFramebuffers(1, ids, 1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, ids[0])
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, if (exact) GLES30.GL_LINEAR_MIPMAP_LINEAR else GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        if (exact || hdr) GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA16F, width, height, 0, GLES30.GL_RGBA, GLES30.GL_HALF_FLOAT, null)
        else GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGB10_A2, width, height, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_INT_2_10_10_10_REV, null)
        if (exact) GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, ids[1])
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, ids[0], 0)
        return Canvas(ids[0], ids[1], width, height)
    }

    private fun forget() {
        for (canvas in listOfNotNull(half, soft, done, held)) {
            GLES30.glDeleteTextures(1, intArrayOf(canvas.texture), 0)
            GLES30.glDeleteFramebuffers(1, intArrayOf(canvas.frame), 0)
        }
        half = null
        soft = null
        done = null
        held = null
        step = null
    }

    fun release() {
        forget()
        for (program in listOf(copy, blur, finish)) if (program != 0) GLES30.glDeleteProgram(program)
    }

    private companion object {
        /** Only while the last pass runs. The grade sets its own textures after this. */
        const val SOFT = GLES30.GL_TEXTURE4

        /** The biggest blur, as a part of the short side of the picture. */
        const val MOST = 0.034f

        const val VERTEX = """#version 300 es
            out highp vec2 vPosition;
            void main() {
                vPosition = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);
                gl_Position = vec4(vPosition * 2.0 - 1.0, 0.0, 1.0);
            }"""

        const val COPY = """#version 300 es
            precision highp float;
            uniform highp sampler2D uFrom;
            uniform float uLight; // turns a picture into light
            uniform float uSame; // 1 for a copy of the same size, which gets exactly the same pixels
            in vec2 vPosition;
            out vec4 outColor;
            void main() {
                vec4 c = uSame == 1.0 ? texelFetch(uFrom, ivec2(gl_FragCoord.xy), 0) : texture(uFrom, vPosition);
                outColor = vec4(uLight == 1.0 ? c.rgb : pow(c.rgb, vec3(uLight)), c.a);
            }"""

        /** How blurry it is at a place, from 0 to 1. */
        const val ZONE = """
            uniform vec4 uZone; // the middle of the sharp band, half its height, how far it takes to get blurry, and the frame's shape
            uniform vec2 uLean;
            float blurry(vec2 p) {
                vec2 d = vec2((p.x - 0.5) * uZone.w, p.y - uZone.x);
                float t = clamp((abs(d.y * uLean.x - d.x * uLean.y) - uZone.y) / uZone.z, 0.0, 1.0);
                return t * t * (3.0 - 2.0 * t);
            }"""

        const val BLUR = """#version 300 es
            precision highp float;
            uniform highp sampler2D uFrom;
            uniform float uRadius; // in pixels of this size
            in vec2 vPosition;
            out vec4 outColor;
            $ZONE
            const float COUNT = 56.0;
            void main() {
                float radius = uRadius * blurry(vPosition);
                if (radius < 0.3) { outColor = texture(uFrom, vPosition); return; }
                vec2 one = 1.0 / vec2(textureSize(uFrom, 0));
                // Each sample stands for the space between it and its neighbours.
                float level = max(log2(radius * 1.7725 / sqrt(COUNT)), 0.0);
                const mat2 turn = mat2(-0.7373688, 0.6754903, -0.6754903, -0.7373688); // the angle between seeds in a sunflower
                vec2 way = vec2(1.0, 0.0);
                vec4 sum = vec4(0.0);
                for (float i = 0.5; i < COUNT; i += 1.0) {
                    vec3 light = textureLod(uFrom, vPosition + way * sqrt(i / COUNT) * radius * one, level).rgb;
                    // Lamps and glints are far brighter than a video can hold, so they turn into little discs.
                    float weight = 1.0 + 4.0 * smoothstep(0.6, 1.0, max(light.r, max(light.g, light.b)));
                    sum += vec4(light, 1.0) * weight;
                    way = turn * way;
                }
                outColor = vec4(sum.rgb / sum.a, 1.0);
            }"""

        const val FINISH = """#version 300 es
            precision highp float;
            uniform highp sampler2D uFrom;
            uniform highp sampler2D uSoft; // the blurry one, as light
            uniform float uRadius;
            uniform float uLight;
            uniform float uPaint;
            uniform float uSplit;
            in vec2 vPosition;
            out vec4 outColor;
            $ZONE

            // Makes everything look painted. Things with a colour of their own, like roofs, cars, grass and the sea, get a lot more
            // of it. Roads, walls and clouds stay grey, because on a model they are, and that's what makes the rest stand out.
            // It's also a bit brighter and crisper, like a small thing under a lamp.
            vec3 paint(vec3 c, float amount) {
                // Red, green and blue change by the same amount, so this doesn't touch the colours.
                float top = max(c.r, max(c.g, c.b));
                float bright = pow(top, 1.0 - 0.16 * amount);
                float power = exp2(0.4 * amount);
                bright = bright < 0.45 ? 0.45 * pow(bright / 0.45, power) : 1.0 - 0.55 * pow((1.0 - bright) / 0.55, power);
                c *= bright / max(top, 1e-4);
                float grey = dot(c, vec3(0.2126, 0.7152, 0.0722));
                vec3 away = c - grey;
                float strong = max(c.r, max(c.g, c.b)) - min(c.r, min(c.g, c.b));
                float more = amount * mix(0.35, 1.0, smoothstep(0.04, 0.16, strong)) * mix(1.9, 0.8, smoothstep(0.15, 0.7, strong));
                // Not for haze and shade, which are only a little blue. A bright sky and a blue car are really blue.
                float blue = smoothstep(0.1, 0.45, (c.b - max(c.r, c.g)) / max(strong, 1e-4));
                more *= 1.0 - blue * (1.0 - max(smoothstep(0.5, 0.75, grey), smoothstep(0.45, 0.65, strong)));
                // Eases off before a colour gets as strong as a screen can show it, or it would go flat.
                vec3 room = mix(vec3(grey), vec3(1.0 - grey), step(0.0, away)) / max(abs(away), 1e-4) - 1.0;
                float most = max(min(room.r, min(room.g, room.b)), 1e-4);
                return clamp(grey + away * (1.0 + most * (1.0 - exp(-more / most))), 0.0, 1.0);
            }

            void main() {
                vec4 frame = texelFetch(uFrom, ivec2(gl_FragCoord.xy), 0); // it's as big as this, so what's sharp stays exactly as it was
                vec3 c = frame.rgb;
                if (vPosition.x >= uSplit) {
                    float radius = uRadius * blurry(vPosition);
                    float on = smoothstep(0.7, 3.0, radius);
                    if (on > 0.0) {
                        vec3 light = texture(uSoft, vPosition).rgb;
                        c = mix(c, uLight == 1.0 ? light : pow(light, vec3(1.0 / uLight)), on);
                    }
                    if (uPaint > 0.0) c = paint(clamp(c, 0.0, 1.0), uPaint);
                    // A touch of noise, far too little to see. The blur takes away the video's own, and a smooth sky would get rings.
                    if (uLight != 1.0) c += (fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715)))) - 0.5) / 255.0 * on;
                }
                outColor = vec4(c, frame.a);
            }"""
    }
}
