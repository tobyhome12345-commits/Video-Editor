package com.skygrade.app.engine

import com.skygrade.app.grade.Adjustments
import com.skygrade.app.grade.CubeLut
import com.skygrade.app.grade.GradeSettings
import com.skygrade.app.grade.GradeShader
import com.skygrade.app.grade.LutFade
import com.skygrade.app.grade.StabShader
import com.skygrade.app.grade.Steady
import com.skygrade.app.gyro.Stabiliser
import org.bytedeco.ffmpeg.avutil.AVFrame
import org.lwjgl.opengles.GLES30.*
import org.lwjgl.system.MemoryUtil
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.ceil
import kotlin.math.pow

/**
 * Turns a video frame into a finished picture, in the same steps as on the phone: from the video's own colours to
 * RGB with 10 bits, then the Android app's shader for steadying and colour. Preview and export share these steps, and
 * only differ in where the finished picture goes: [show] for the screen or [pack] for the encoder.
 *
 * Belongs to the thread with the [GpuContext].
 */
class Painter(private val info: VideoInfo) : AutoCloseable {

    private class Program(val id: Int) {
        private val places = HashMap<String, Int>()
        fun at(name: String) = places.getOrPut(name) { glGetUniformLocation(id, name) }
    }

    /** A texture that can be drawn into. */
    private inner class Canvas(private val format: Int, private val type: Int) {
        var texture = 0; var frameBuffer = 0; var width = 0; var height = 0
        fun size(w: Int, h: Int) {
            if (w == width && h == height) return
            if (texture == 0) { texture = glGenTextures(); frameBuffer = glGenFramebuffers() }
            glActiveTexture(GL_TEXTURE0)
            glBindTexture(GL_TEXTURE_2D, texture)
            glTexImage2D(GL_TEXTURE_2D, 0, format, w, h, 0, GL_RGBA, type, 0L)
            for ((k, v) in listOf(GL_TEXTURE_MIN_FILTER to GL_LINEAR, GL_TEXTURE_MAG_FILTER to GL_LINEAR,
                GL_TEXTURE_WRAP_S to GL_CLAMP_TO_EDGE, GL_TEXTURE_WRAP_T to GL_CLAMP_TO_EDGE)) glTexParameteri(GL_TEXTURE_2D, k, v)
            glBindFramebuffer(GL_FRAMEBUFFER, frameBuffer)
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, texture, 0)
            if (glCheckFramebufferStatus(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE) throw GpuException("Can't draw at $w x $h")
            width = w; height = h
        }
        fun begin() { glBindFramebuffer(GL_FRAMEBUFFER, frameBuffer); glViewport(0, 0, width, height) }
        fun close() { if (texture != 0) { glDeleteTextures(texture); glDeleteFramebuffers(frameBuffer) } }
    }

    // 10 bits per colour between steps, like on the phone. A LUT stretches log footage a lot, so 8 would leave bands in skies.
    private val rgb = Canvas(GL_RGB10_A2, GL_UNSIGNED_INT_2_10_10_10_REV)
    private val graded = Canvas(GL_RGB10_A2, GL_UNSIGNED_INT_2_10_10_10_REV)
    private val screen = Canvas(GL_RGBA8, GL_UNSIGNED_BYTE)
    private val packed = Canvas(GL_RGBA8, GL_UNSIGNED_BYTE)

    private class LutTexture(var id: Int = 0, var lut: CubeLut? = null)
    private val lutTextures = listOf(LutTexture(), LutTexture())
    private var rowTexture = 0
    private var rowSpace = 0
    private val rowData: ByteBuffer by lazy {
        ByteBuffer.allocateDirect((Stabiliser.HEADER + MAX_ROWS * 16) * Float.SIZE_BYTES).order(ByteOrder.nativeOrder())
    }

    private val empty = glGenVertexArrays()
    private val converter by lazy { Program(link(CONVERT)) }
    private val shower by lazy { Program(link(SHOW)) }
    private val packer by lazy { Program(link(PACK)) }
    /** One for plain frames, and one for each lens that needed steadying. */
    private val graders = HashMap<String?, Program>()

    private val planes = IntArray(3)
    private var layout: PixelLayout? = null
    private var stored = 0 to 0
    private var convertedAt = 0

    private fun grader(lens: String?) = graders.getOrPut(lens) {
        Program(link(GradeShader.HEAD + (if (lens == null) StabShader.OFF else StabShader.VALUES + lens + StabShader.ON) + GradeShader.MAIN))
    }

    /** Copies a decoded frame to the graphics card. */
    fun load(frame: AVFrame) {
        val shape = PixelLayout.of(frame.format()) ?: throw GpuException("Unknown pixels ${frame.format()}")
        layout = shape
        stored = frame.width() to frame.height()
        val wide = shape.bytes == 2
        glPixelStorei(GL_UNPACK_ALIGNMENT, 1)
        for (n in 0 until shape.planes) {
            if (planes[n] == 0) planes[n] = glGenTextures()
            glActiveTexture(GL_TEXTURE0)
            glBindTexture(GL_TEXTURE_2D, planes[n])
            val pairs = shape.paired && n == 1
            val w = if (n == 0) frame.width() else -(-frame.width() shr shape.chromaX)
            val h = if (n == 0) frame.height() else -(-frame.height() shr shape.chromaY)
            glPixelStorei(GL_UNPACK_ROW_LENGTH, frame.linesize(n) / shape.bytes / (if (pairs) 2 else 1))
            glTexImage2D(GL_TEXTURE_2D, 0, if (wide) (if (pairs) GL_RG16UI else GL_R16UI) else (if (pairs) GL_RG8UI else GL_R8UI), w, h, 0,
                if (pairs) GL_RG_INTEGER else GL_RED_INTEGER, if (wide) GL_UNSIGNED_SHORT else GL_UNSIGNED_BYTE, frame.data(n).address())
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST)
        }
        glPixelStorei(GL_UNPACK_ROW_LENGTH, 0)
        check("loading the frame")
        convertedAt = 0
    }

    /**
     * Grades the loaded frame. [shrink] is how many pixels in each direction become one: 1 keeps them all, and more
     * lets a PC without a graphics card keep up while playing.
     */
    fun grade(settings: GradeSettings, timeUs: Long, shrink: Int = 1) {
        if (convertedAt != shrink) { convert(shrink); convertedAt = shrink }
        val bypass = info.hdr || settings.bypass
        val fade = if (bypass) LutFade(null) else settings.fade
        val from = fade.from.takeIf { fade.amount < 1f }
        val adjust = if (bypass) Adjustments() else settings.adjustments
        val to = onGpu(fade.to, from)
        val old = onGpu(from, fade.to)

        val steady = settings.steady
        val rows = steady?.stabiliser?.frame(timeUs, rowData) ?: 0
        if (steady != null && rows == 0 && settings.strict) throw GpuException("Couldn't steady the frame at $timeUs")
        val program = grader(if (rows > 0) steady?.shader else null)
        graded.size(rgb.width, rgb.height)
        graded.begin()
        glUseProgram(program.id)
        if (rows > 0) steady(program, rows)
        lut(program, "uLut", GL_TEXTURE1, fade.to, to)
        lut(program, "uOldLut", GL_TEXTURE3, from, old)
        glUniform1f(program.at("uFade"), fade.amount)
        texture(program, "uFrame", 0, rgb.texture)
        glUniform1f(program.at("uSplit"), settings.split)
        glUniform4f(program.at("uAdjust"), adjust.strength, 2f.pow(adjust.exposure), adjust.contrast, adjust.saturation)
        triangle("grade")
    }

    /** Fits the graded picture to the screen and writes it to [pixels], 4 bytes each with red first, from the top down. */
    fun show(width: Int, height: Int, pixels: Long) {
        screen.size(width, height)
        screen.begin()
        glUseProgram(shower.id)
        texture(shower, "uPicture", 0, graded.texture)
        glUniform2f(shower.at("uPixel"), 1f / width, 1f / height)
        glUniform1i(shower.at("uTaps"), ceil(maxOf(graded.width / width.toFloat(), graded.height / height.toFloat()) / 2f - 0.01f).toInt().coerceIn(1, 8))
        glUniform1i(shower.at("uHdr"), info.transfer.ordinal)
        triangle("show")
        read(screen, pixels)
    }

    /** Bytes per row of what [pack] writes. */
    fun packedStride(tenBit: Boolean) = if (tenBit) evenWidth * 2 else (evenWidth + 3) / 4 * 4
    val evenWidth get() = info.shownWidth and 1.inv()
    val evenHeight get() = info.shownHeight and 1.inv()

    /** Writes the graded picture the way video encoders take it: P010, or NV12 for 8 bits. */
    fun pack(tenBit: Boolean, pixels: Long) {
        packed.size(packedStride(tenBit) / 4, evenHeight * 3 / 2)
        packed.begin()
        glUseProgram(packer.id)
        texture(packer, "uPicture", 0, graded.texture)
        glUniform1i(packer.at("uTenBit"), if (tenBit) 1 else 0)
        glUniform2i(packer.at("uSize"), evenWidth, evenHeight)
        val (kr, kb) = if (info.hdr) ColorMatrix.Bt2020.weights else ColorMatrix.Bt709.weights
        glUniform2f(packer.at("uWeights"), kr, kb)
        triangle("pack")
        read(packed, pixels)
    }

    /** The graded picture as it is, 10 bits per colour. For tests. */
    fun peek(): IntArray {
        graded.begin()
        val data = MemoryUtil.memAllocInt(graded.width * graded.height)
        glReadPixels(0, 0, graded.width, graded.height, GL_RGBA, GL_UNSIGNED_INT_2_10_10_10_REV, data)
        check("peek")
        return IntArray(data.capacity()).also { data.get(it); MemoryUtil.memFree(data) }
    }

    private fun read(from: Canvas, pixels: Long) {
        glPixelStorei(GL_PACK_ALIGNMENT, 1)
        nglReadPixels(0, 0, from.width, from.height, GL_RGBA, GL_UNSIGNED_BYTE, pixels)
        check("read")
    }

    private fun convert(shrink: Int) {
        val shape = layout ?: throw GpuException("No frame")
        rgb.size((info.shownWidth / shrink).coerceAtLeast(1), (info.shownHeight / shrink).coerceAtLeast(1))
        rgb.begin()
        val p = converter
        glUseProgram(p.id)
        texture(p, "uLuma", 0, planes[0])
        texture(p, "uChromaA", 1, planes[1])
        texture(p, "uChromaB", 2, planes[if (shape.paired) 1 else 2])
        glUniform1i(p.at("uPaired"), if (shape.paired) 1 else 0)
        glUniform1i(p.at("uShift"), shape.shift)
        glUniform1i(p.at("uTurn"), info.turn / 90)
        glUniform1i(p.at("uShrink"), shrink)
        glUniform2i(p.at("uStored"), stored.first, stored.second)
        glUniform2i(p.at("uChroma"), shape.chromaX, shape.chromaY)
        val most = ((1 shl shape.depth) - 1).toFloat()
        val unit = (1 shl (shape.depth - 8)).toFloat()
        val full = info.fullRange || shape.fullRange
        // From the numbers in the file to 0..1 for brightness and -0.5..0.5 for colour.
        if (full) glUniform4f(p.at("uRange"), 0f, 1f / most, 128f * unit, 1f / most)
        else glUniform4f(p.at("uRange"), 16f * unit, 1f / (219f * unit), 128f * unit, 1f / (224f * unit))
        val (kr, kb) = info.matrix.weights
        glUniform2f(p.at("uWeights"), kr, kb)
        triangle("convert")
    }

    private fun texture(program: Program, name: String, unit: Int, texture: Int) {
        glActiveTexture(GL_TEXTURE0 + unit)
        glBindTexture(GL_TEXTURE_2D, texture)
        glUniform1i(program.at(name), unit)
    }

    private fun triangle(step: String) {
        glDisable(GL_BLEND)
        glBindVertexArray(empty)
        glDrawArrays(GL_TRIANGLES, 0, 3)
        check(step)
    }

    // From here on it's the Android app's GradeEffect.kt with OpenGL calls that a PC has.

    private fun lut(program: Program, name: String, unit: Int, lut: CubeLut?, texture: Int) {
        glActiveTexture(unit)
        glBindTexture(GL_TEXTURE_3D, texture)
        glUniform1i(program.at(name), unit - GL_TEXTURE0)
        glUniform1f(program.at("${name}Size"), lut?.size?.toFloat() ?: 0f)
        if (lut != null) {
            glUniform3fv(program.at("${name}Min"), lut.domainMin)
            glUniform3fv(program.at("${name}Max"), lut.domainMax)
        }
    }

    /** The texture with this LUT, after uploading it if needed. Leaves the one with [keep] alone. */
    private fun onGpu(lut: CubeLut?, keep: CubeLut?): Int {
        if (lut == null) return 0
        lutTextures.find { it.lut === lut }?.let { return it.id }
        val texture = lutTextures.first { it.lut == null || it.lut !== keep }
        upload(lut, texture)
        return texture.id
    }

    /** Hands the shader what the stabiliser gave. The order of the numbers is set in native/src/clip.rs. */
    private fun steady(program: Program, rows: Int) {
        val v = rowData.asFloatBuffer()
        fun ints(vararg names: String, from: Int) = names.forEachIndexed { i, n -> glUniform1i(program.at("params.$n"), v[from + i].toInt()) }
        fun pair(name: String, from: Int) = glUniform2f(program.at("params.$name"), v[from], v[from + 1])
        ints("width", "height", "output_width", "output_height", from = 0)
        pair("f", 4)
        pair("c", 6)
        listOf("fov", "field_limit", "input_horizontal_stretch", "input_vertical_stretch")
            .forEachIndexed { i, n -> glUniform1f(program.at("params.$n"), v[8 + i]) }
        pair("translation2d", 12)
        ints("output_projection", "flags", "rows", from = 14)
        for (i in 0 until 6) glUniform4f(program.at("params.k${i + 1}"), v[20 + i * 4], v[21 + i * 4], v[22 + i * 4], v[23 + i * 4])
        glUniform4fv(program.at("params.digital_lens_params"), FloatArray(16) { v[44 + it] })
        glUniform1i(program.at("uTurn"), Math.floorMod(info.turn / 90, 4))
        glUniform1i(program.at("uRows"), 2)

        glActiveTexture(GL_TEXTURE2)
        if (rowTexture == 0) {
            rowTexture = glGenTextures()
            glBindTexture(GL_TEXTURE_2D, rowTexture)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST)
        }
        glBindTexture(GL_TEXTURE_2D, rowTexture)
        val pixels = MemoryUtil.memAddress0(rowData) + Stabiliser.HEADER * Float.SIZE_BYTES
        if (rowSpace != rows) nglTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA32F, 4, rows, 0, GL_RGBA, GL_FLOAT, pixels)
        else nglTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, 4, rows, GL_RGBA, GL_FLOAT, pixels)
        rowSpace = rows
        check("steadying")
    }

    private fun upload(lut: CubeLut, texture: LutTexture) {
        if (texture.id == 0) texture.id = glGenTextures()
        // Half floats keep LUT values exact enough for 10-bit video.
        val data = MemoryUtil.memAllocShort(lut.size * lut.size * lut.size * 4)
        val one = java.lang.Float.floatToFloat16(1f)
        for (i in lut.rgb.indices) {
            data.put(java.lang.Float.floatToFloat16(lut.rgb[i]))
            if (i % 3 == 2) data.put(one)
        }
        data.flip()
        glActiveTexture(GL_TEXTURE1)
        glBindTexture(GL_TEXTURE_3D, texture.id)
        for (axis in listOf(GL_TEXTURE_WRAP_S, GL_TEXTURE_WRAP_T, GL_TEXTURE_WRAP_R)) glTexParameteri(GL_TEXTURE_3D, axis, GL_CLAMP_TO_EDGE)
        glTexParameteri(GL_TEXTURE_3D, GL_TEXTURE_MIN_FILTER, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_3D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
        glPixelStorei(GL_UNPACK_ALIGNMENT, 1)
        glTexImage3D(GL_TEXTURE_3D, 0, GL_RGBA16F, lut.size, lut.size, lut.size, 0, GL_RGBA, GL_HALF_FLOAT, data)
        MemoryUtil.memFree(data)
        check("LUT upload")
        texture.lut = lut
    }

    override fun close() {
        listOf(rgb, graded, screen, packed).forEach { it.close() }
        for (texture in lutTextures.map { it.id } + rowTexture + planes.toList()) if (texture != 0) glDeleteTextures(texture)
        graders.values.forEach { glDeleteProgram(it.id) }
        glDeleteVertexArrays(empty)
    }

    private fun check(step: String) {
        val error = glGetError()
        if (error != GL_NO_ERROR) throw GpuException("$step failed: 0x${error.toString(16)}")
    }

    private fun link(fragmentSource: String): Int {
        fun compile(type: Int, source: String): Int {
            val shader = glCreateShader(type)
            glShaderSource(shader, source)
            glCompileShader(shader)
            if (glGetShaderi(shader, GL_COMPILE_STATUS) == 0) throw GpuException("Shader: " + glGetShaderInfoLog(shader))
            return shader
        }
        val vertex = compile(GL_VERTEX_SHADER, GradeShader.VERTEX)
        val fragment = compile(GL_FRAGMENT_SHADER, fragmentSource)
        val id = glCreateProgram()
        glAttachShader(id, vertex)
        glAttachShader(id, fragment)
        glLinkProgram(id)
        glDeleteShader(vertex)
        glDeleteShader(fragment)
        if (glGetProgrami(id, GL_LINK_STATUS) == 0) throw GpuException("Shader: " + glGetProgramInfoLog(id))
        return id
    }

    private companion object {
        /** Enough for the long side of an 8K frame, for cameras that read frames sideways. */
        const val MAX_ROWS = 8192

        const val START = """#version 300 es
            precision highp float;
            precision highp int;
            precision highp sampler2D;
            precision highp usampler2D;
            in vec2 vPosition;
            out vec4 outColor;
            """

        /** From the video's own numbers to upright RGB. */
        const val CONVERT = START + """
            uniform usampler2D uLuma, uChromaA, uChromaB;
            uniform int uPaired, uShift, uTurn, uShrink;
            uniform ivec2 uStored, uChroma;
            uniform vec4 uRange;
            uniform vec2 uWeights;

            vec2 chromaAt(ivec2 p) {
                p = clamp(p, ivec2(0), textureSize(uChromaA, 0) - 1);
                uvec2 c = uPaired == 1 ? texelFetch(uChromaA, p, 0).rg : uvec2(texelFetch(uChromaA, p, 0).r, texelFetch(uChromaB, p, 0).r);
                return vec2(c >> uShift);
            }

            vec3 colorAt(ivec2 p) {
                float y = (float(texelFetch(uLuma, p, 0).r >> uShift) - uRange.x) * uRange.y;
                // Cameras store colour at half size, lined up with every second pixel across and halfway between rows.
                vec2 at = vec2(uChroma.x == 0 ? float(p.x) : float(p.x) / float(1 << uChroma.x),
                    uChroma.y == 0 ? float(p.y) : (float(p.y) + 0.5) / float(1 << uChroma.y) - 0.5);
                ivec2 low = ivec2(floor(at));
                vec2 part = at - vec2(low);
                vec2 c = chromaAt(low);
                if (part.x > 0.0 || part.y > 0.0) c = mix(mix(c, chromaAt(low + ivec2(1, 0)), part.x),
                    mix(chromaAt(low + ivec2(0, 1)), chromaAt(low + 1), part.x), part.y);
                c = (c - uRange.z) * uRange.w;
                float r = y + c.y * 2.0 * (1.0 - uWeights.x);
                float b = y + c.x * 2.0 * (1.0 - uWeights.y);
                return clamp(vec3(r, (y - uWeights.x * r - uWeights.y * b) / (1.0 - uWeights.x - uWeights.y), b), 0.0, 1.0);
            }

            void main() {
                bool sideways = uTurn == 1 || uTurn == 3;
                ivec2 shown = sideways ? uStored.yx : uStored;
                ivec2 pixel = ivec2(gl_FragCoord.xy);
                pixel.y = shown.y / uShrink - 1 - pixel.y;
                vec3 sum = vec3(0.0);
                for (int j = 0; j < uShrink; j++) for (int i = 0; i < uShrink; i++) {
                    ivec2 p = pixel * uShrink + ivec2(i, j);
                    if (uTurn == 1) p = ivec2(p.y, uStored.y - 1 - p.x);
                    else if (uTurn == 2) p = uStored - 1 - p;
                    else if (uTurn == 3) p = ivec2(uStored.x - 1 - p.y, p.x);
                    sum += colorAt(clamp(p, ivec2(0), uStored - 1));
                }
                outColor = vec4(sum / float(uShrink * uShrink), 1.0);
            }"""

        /** Fits the picture to the screen by averaging everything that lands on one pixel. */
        const val SHOW = START + """
            uniform sampler2D uPicture;
            uniform vec2 uPixel;
            uniform int uTaps, uHdr;

            // Normal screens can't show HDR, so this makes a normal version of it to look at. Exports stay HDR.
            vec3 toScreen(vec3 c) {
                vec3 light; // 1 is as bright as white paper
                if (uHdr == 1) {
                    vec3 e = mix(c * c / 3.0, (exp((c - 0.55991073) / 0.17883277) + 0.28466892) / 12.0, step(0.5, c));
                    light = e * pow(max(dot(e, vec3(0.2627, 0.678, 0.0593)), 1e-5), 0.2) * 1000.0 / 203.0;
                } else {
                    vec3 p = pow(c, vec3(1.0 / 78.84375));
                    light = pow(max(p - 0.8359375, 0.0) / (18.8515625 - 18.6875 * p), vec3(1.0 / 0.1593017578125)) * 10000.0 / 203.0;
                }
                light = mat3(1.6605, -0.1246, -0.0182, -0.5876, 1.1329, -0.1006, -0.0728, -0.0083, 1.1187) * light;
                float top = max(max(light.r, max(light.g, light.b)), 1e-5);
                float most = 1000.0 / 203.0;
                return pow(clamp(light * (1.0 + top / (most * most)) / (1.0 + top) * 1.25, 0.0, 1.0), vec3(1.0 / 2.2));
            }

            void main() {
                vec2 at = vec2(vPosition.x, 1.0 - vPosition.y);
                vec3 sum = vec3(0.0);
                for (int j = 0; j < uTaps; j++) for (int i = 0; i < uTaps; i++)
                    sum += textureLod(uPicture, at + ((vec2(i, j) + 0.5) / float(uTaps) - 0.5) * uPixel, 0.0).rgb;
                sum /= float(uTaps * uTaps);
                outColor = vec4(uHdr == 0 ? sum : toScreen(sum), 1.0);
            }"""

        /** To the numbers an encoder wants, with every pixel of the target holding four bytes of them. */
        const val PACK = START + """
            uniform sampler2D uPicture;
            uniform int uTenBit;
            uniform ivec2 uSize;
            uniform vec2 uWeights;

            vec3 yuvAt(ivec2 p) {
                p = clamp(p, ivec2(0), uSize - 1);
                vec3 c = texelFetch(uPicture, ivec2(p.x, textureSize(uPicture, 0).y - 1 - p.y), 0).rgb;
                float y = dot(c, vec3(uWeights.x, 1.0 - uWeights.x - uWeights.y, uWeights.y));
                return vec3(y, (c.b - y) / (2.0 * (1.0 - uWeights.y)), (c.r - y) / (2.0 * (1.0 - uWeights.x)));
            }

            float unit() { return uTenBit == 1 ? 4.0 : 1.0; }
            float luma(ivec2 p) { return floor((16.0 + 219.0 * yuvAt(p).x) * unit() + 0.5); }

            // Lined up like the camera does it: on every second pixel across, and halfway between two rows.
            vec2 chroma(ivec2 p) {
                vec2 sum = vec2(0.0);
                for (int row = 0; row < 2; row++)
                    sum += yuvAt(p * 2 + ivec2(-1, row)).yz + 2.0 * yuvAt(p * 2 + ivec2(0, row)).yz + yuvAt(p * 2 + ivec2(1, row)).yz;
                return floor((128.0 + 224.0 * sum / 8.0) * unit() + 0.5);
            }

            vec4 bytes(vec2 two) {
                vec2 v = two * 64.0; // ten bits sit at the top of sixteen
                vec2 high = floor(v / 256.0);
                return vec4(v.x - high.x * 256.0, high.x, v.y - high.y * 256.0, high.y) / 255.0;
            }

            void main() {
                ivec2 at = ivec2(gl_FragCoord.xy);
                bool light = at.y < uSize.y;
                if (!light) at.y -= uSize.y;
                if (uTenBit == 1) {
                    outColor = bytes(light ? vec2(luma(ivec2(at.x * 2, at.y)), luma(ivec2(at.x * 2 + 1, at.y))) : chroma(at));
                } else {
                    outColor = (light ? vec4(luma(ivec2(at.x * 4, at.y)), luma(ivec2(at.x * 4 + 1, at.y)), luma(ivec2(at.x * 4 + 2, at.y)), luma(ivec2(at.x * 4 + 3, at.y)))
                        : vec4(chroma(ivec2(at.x * 2, at.y)), chroma(ivec2(at.x * 2 + 1, at.y)))) / 255.0;
                }
            }"""
    }
}
