package com.skygrade.app.grade

import android.annotation.SuppressLint
import android.content.Context
import android.opengl.GLES30
import android.util.Half
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.Size
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Everything that decides how a frame looks. The UI replaces values and the GPU thread reads them for each frame. */
class GradeSettings {
    @Volatile var lut: CubeLut? = null

    /** True for HDR clips. LUTs aren't made for them, even when the phone has to convert them to SDR to show them. */
    @Volatile var bypass: Boolean = false

    /** Where "before" ends and "after" starts, from 0 (all after) to 1 (all before). Export keeps this at 0. */
    @Volatile var split: Float = 0f
}

/**
 * The one effect that colours a frame. Preview uses it and export will use the same one, so they match.
 *
 * LUTs for D-Log expect the camera's own code values. That's what Media3 passes to effects for
 * SDR clips (log footage counts as SDR), so there's no colour conversion before the lookup.
 */
class GradeEffect(private val settings: GradeSettings) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): BaseGlShaderProgram =
        GradeShaderProgram(settings, useHdr)
}

class GradeShaderProgram(private val settings: GradeSettings, private val hdr: Boolean) :
    BaseGlShaderProgram(/* useHighPrecisionColorComponents= */ hdr, /* texturePoolCapacity= */ 1) {

    private val program = link()
    private val uniforms = listOf("uFrame", "uLut", "uLutSize", "uDomainMin", "uDomainMax", "uSplit")
        .associateWith { GLES30.glGetUniformLocation(program, it) }
    private var lutTexture = 0
    private var uploaded: CubeLut? = null

    override fun configure(inputWidth: Int, inputHeight: Int) = Size(inputWidth, inputHeight)

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        val lut = settings.lut.takeUnless { hdr || settings.bypass }
        if (lut != null && lut !== uploaded) upload(lut)

        GLES30.glUseProgram(program)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, lutTexture)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, inputTexId)
        GLES30.glUniform1i(uniforms.getValue("uFrame"), 0)
        GLES30.glUniform1i(uniforms.getValue("uLut"), 1)
        GLES30.glUniform1f(uniforms.getValue("uLutSize"), lut?.size?.toFloat() ?: 0f)
        if (lut != null) {
            GLES30.glUniform3fv(uniforms.getValue("uDomainMin"), 1, lut.domainMin, 0)
            GLES30.glUniform3fv(uniforms.getValue("uDomainMax"), 1, lut.domainMax, 0)
        }
        GLES30.glUniform1f(uniforms.getValue("uSplit"), settings.split)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
        check("draw")
    }

    @SuppressLint("HalfFloat") // The buffer really does hold half floats.
    private fun upload(lut: CubeLut) {
        if (lutTexture == 0) {
            val ids = IntArray(1)
            GLES30.glGenTextures(1, ids, 0)
            lutTexture = ids[0]
        }
        // Half floats keep LUT values exact enough for 10-bit video. Converting here instead of letting
        // the driver do it from full floats matters: some drivers get that wrong and draw black.
        val data = ByteBuffer.allocateDirect(lut.size * lut.size * lut.size * 4 * Short.SIZE_BYTES)
            .order(ByteOrder.nativeOrder()).asShortBuffer()
        val one = Half.toHalf(1f)
        for (i in lut.rgb.indices) {
            data.put(Half.toHalf(lut.rgb[i]))
            if (i % 3 == 2) data.put(one)
        }
        data.rewind()

        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, lutTexture)
        for (axis in listOf(GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_TEXTURE_WRAP_R))
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, axis, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexImage3D(GLES30.GL_TEXTURE_3D, 0, GLES30.GL_RGBA16F, lut.size, lut.size, lut.size, 0,
            GLES30.GL_RGBA, GLES30.GL_HALF_FLOAT, data)
        check("LUT upload")
        uploaded = lut
    }

    override fun release() {
        super.release()
        GLES30.glDeleteProgram(program)
        if (lutTexture != 0) GLES30.glDeleteTextures(1, intArrayOf(lutTexture), 0)
    }

    private fun check(step: String) {
        val error = GLES30.glGetError()
        if (error != GLES30.GL_NO_ERROR) throw VideoFrameProcessingException("Grade $step failed: GL error 0x${error.toString(16)}")
    }

    private fun link(): Int {
        fun compile(type: Int, source: String): Int {
            val shader = GLES30.glCreateShader(type)
            GLES30.glShaderSource(shader, source)
            GLES30.glCompileShader(shader)
            val ok = IntArray(1)
            GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, ok, 0)
            if (ok[0] == 0) throw VideoFrameProcessingException("Grade shader: " + GLES30.glGetShaderInfoLog(shader))
            return shader
        }
        val vertex = compile(GLES30.GL_VERTEX_SHADER, VERTEX)
        val fragment = compile(GLES30.GL_FRAGMENT_SHADER, FRAGMENT)
        val id = GLES30.glCreateProgram()
        GLES30.glAttachShader(id, vertex)
        GLES30.glAttachShader(id, fragment)
        GLES30.glLinkProgram(id)
        GLES30.glDeleteShader(vertex)
        GLES30.glDeleteShader(fragment)
        val ok = IntArray(1)
        GLES30.glGetProgramiv(id, GLES30.GL_LINK_STATUS, ok, 0)
        if (ok[0] == 0) throw VideoFrameProcessingException("Grade shader: " + GLES30.glGetProgramInfoLog(id))
        return id
    }

    private companion object {
        /** One triangle big enough to cover the whole frame. */
        const val VERTEX = """#version 300 es
            out highp vec2 vPosition;
            void main() {
                vPosition = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);
                gl_Position = vec4(vPosition * 2.0 - 1.0, 0.0, 1.0);
            }"""

        const val FRAGMENT = """#version 300 es
            precision highp float;
            precision highp sampler3D;
            uniform highp sampler2D uFrame;
            uniform sampler3D uLut;
            uniform float uLutSize; // 0 when there's no LUT
            uniform vec3 uDomainMin;
            uniform vec3 uDomainMax;
            uniform float uSplit;
            in vec2 vPosition;
            out vec4 outColor;

            void main() {
                vec4 frame = texture(uFrame, vPosition);
                vec3 color = frame.rgb;
                if (uLutSize > 0.0 && vPosition.x >= uSplit) {
                    vec3 p = clamp((color - uDomainMin) / (uDomainMax - uDomainMin), 0.0, 1.0);
                    // The first and last LUT points sit in the middle of their texels, not at the edge.
                    color = clamp(texture(uLut, (p * (uLutSize - 1.0) + 0.5) / uLutSize).rgb, 0.0, 1.0);
                }
                outColor = vec4(color, frame.a);
            }"""
    }
}
