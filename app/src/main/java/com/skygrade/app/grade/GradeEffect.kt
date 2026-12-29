package com.skygrade.app.grade

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Typeface
import android.opengl.GLES30
import android.util.Half
import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.Size
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import com.skygrade.app.gyro.Stabiliser
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/** Steadies frames with the path that [stabiliser] worked out. [shader] is for the clip's lens. */
class Steady(val stabiliser: Stabiliser, val shader: String)

/** The LUT in use, and the one it's taking over from while [amount] goes from 0 to 1. */
class LutFade(val to: CubeLut?, val from: CubeLut? = null, val amount: Float = 1f)

/** Everything that decides how a frame looks. The UI replaces values and the GPU thread reads them for each frame. */
class GradeSettings {
    /** Only the preview fades. Export gets settings of its own, so it always starts with the finished look. */
    @Volatile var fade: LutFade = LutFade(null)

    var lut: CubeLut?
        get() = fade.to
        set(value) { fade = LutFade(value) }

    @Volatile var adjustments: Adjustments = Adjustments()

    @Volatile var bars: BarMove = BarMove(FilmBars())

    @Volatile var border: BorderMove = BorderMove(Border())

    @Volatile var title: Title = Title()

    /** Where the title is: 0 is the top and 1 is the bottom. It glides from one to the other. */
    @Volatile var titleAt: Float = title.place.at

    /** Shows the title no matter when it's due, for while the user is working on it. */
    @Volatile var holdTitle: Boolean = false

    /** The part of the clip that's kept, in microseconds. Titles at the start or the end go by this. */
    @Volatile var kept: LongRange = 0L..0L

    /** How bright white paper is in an HDR clip, as light. White itself would be blinding. */
    @Volatile var paper: Float = PQ_PAPER

    fun setPaper(clip: ColorInfo?) { paper = if (clip?.colorTransfer == C.COLOR_TRANSFER_HLG) HLG_PAPER else PQ_PAPER }

    /** Whether [BarStyle.Crop] makes the frame smaller. The preview's frame can't change size, so there it's black. */
    var crop: Boolean = false

    /** What the sliders are tuned for. */
    @Volatile var film: Film = Film.DLog

    /** Null for everything but [Film.TiltShift]. */
    @Volatile var mini: Miniature? = null

    /**
     * Whether to treat a clip as HDR. Not Samsung Log, whatever its label says: phones may label it like the HDR
     * videos they make, but its LUTs need the camera's own code values.
     */
    fun isHdr(clip: ColorInfo?) = ColorInfo.isTransferHdr(clip) && film != Film.SamsungLog

    /** True for HDR clips. LUTs and sliders aren't made for them, even when the phone has to convert them to SDR to show them. */
    @Volatile var bypass: Boolean = false

    /** Where "before" ends and "after" starts, from 0 (all after) to 1 (all before). Export keeps this at 0. */
    @Volatile var split: Float = 0f

    /** Null leaves the camera's movement alone. */
    @Volatile var steady: Steady? = null

    /** How far the clip is turned to show it upright, in degrees clockwise. */
    @Volatile var turn: Int = 0

    /** Where in the clip the first frame comes from. Exports of a trimmed clip count from zero again. */
    var startUs: Long = 0

    /** Fail instead of showing a shaky frame. For exports, where nobody is watching. */
    var strict: Boolean = false

    /** Counts drawn frames, so an animation on a paused clip never asks for more than the phone can draw. */
    @Volatile var drawn: Int = 0

    private companion object {
        /** Both are 203 nits, which is what white is meant to be in HDR. HLG goes up to 1000 and PQ to 10000. */
        const val HLG_PAPER = 0.265f
        const val PQ_PAPER = 0.0203f
    }
}

/**
 * The one effect that colours a frame. Preview and export both use it, so they match.
 *
 * LUTs for D-Log expect the camera's own code values. That's what Media3 passes to effects for
 * SDR clips (log footage counts as SDR), so there's no colour conversion before the lookup.
 *
 * Steadying the picture comes first, in the same pass, so it's only ever resampled once.
 * Then the order is less exposure, warmth, highlights and shadows, LUT, LUT strength, more exposure, contrast, saturation,
 * single colours, the glow, and the vignette.
 * Tilt-shift is for videos that are finished already, so it does its work before any of that.
 * Film bars go on top of all that, then the border around what's between them, and the title.
 */
class GradeEffect(private val settings: GradeSettings) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): BaseGlShaderProgram =
        GradeShaderProgram(settings, useHdr) { context.resources.getFont(it.file) }
}

class GradeShaderProgram(private val settings: GradeSettings, private val hdr: Boolean, fontOf: (TitleFont) -> Typeface = { Typeface.DEFAULT }) :
    BaseGlShaderProgram(/* useHighPrecisionColorComponents= */ hdr, /* texturePoolCapacity= */ 1) {

    private class Program(val id: Int) {
        private val places = HashMap<String, Int>()
        fun at(name: String) = places.getOrPut(name) { GLES30.glGetUniformLocation(id, name) }
    }

    /** One for plain frames, and one for each lens that needed steadying. */
    private val programs = HashMap<String?, Program>()

    /** A LUT on the GPU. There are two, so one look can fade into the next. */
    private class LutTexture(var id: Int = 0, var lut: CubeLut? = null)
    private val lutTextures = listOf(LutTexture(), LutTexture())
    private var rowTexture = 0
    private var rowSpace = 0
    private var rowData: ByteBuffer = ByteBuffer.allocateDirect(0)
    private val glow = Glow(::link)
    private val tilt = TiltShift(::link, hdr)
    private val lettering = Lettering(fontOf)
    private val borderOverlay = Overlay(GLES30.GL_TEXTURE5)
    private val titleOverlay = Overlay(GLES30.GL_TEXTURE6)

    init { program(null) }

    private fun program(lens: String?) = programs.getOrPut(lens) {
        Program(link(VERTEX, HEAD + (if (lens == null) StabShader.OFF else StabShader.VALUES + lens + StabShader.ON) + MAIN))
    }

    /** The size of the frames that come in. */
    private var width = 0
    private var height = 0

    private fun crops(bars: BarMove) = settings.crop && bars.style == BarStyle.Crop

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        width = inputWidth
        height = inputHeight
        val size = settings.bars.takeIf(::crops)?.to ?: return Size(inputWidth, inputHeight)
        return Size(inputWidth, size.rows(inputWidth, inputHeight))
    }

    override fun flush() {
        tilt.forgetStep()
        super.flush()
    }

    override fun signalEndOfCurrentInputStream() {
        tilt.forgetStep()
        super.signalEndOfCurrentInputStream()
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        val bypass = hdr || settings.bypass
        // An export hands over frames that are already sped up. The preview's player does that by itself, later.
        val speed = settings.mini?.speed ?: 1
        val timeUs = settings.startUs + presentationTimeUs * (if (settings.strict) speed else 1)
        val bars = settings.bars
        val cut = bars.cut(width, height)
        val input = settings.mini?.let {
            tilt.draw(inputTexId, width, height, it, splitIn(fit(bars, space(bars, cut))), timeUs / speed, plainColour = bypass)
        } ?: inputTexId
        check("tilt-shift")
        val fade = if (bypass) LutFade(null) else settings.fade
        val from = fade.from.takeIf { fade.amount < 1f }
        val adjust = if (bypass) Adjustments() else settings.adjustments
        val to = onGpu(fade.to, from)
        val old = onGpu(from, fade.to)

        val steady = settings.steady
        val rows = if (steady == null) 0 else rows(steady, timeUs)
        if (steady != null && rows == 0 && settings.strict) throw VideoFrameProcessingException("Couldn't steady the frame at $presentationTimeUs")
        val program = program(if (rows > 0) steady?.shader else null)
        GLES30.glUseProgram(program.id)
        if (rows > 0) steady(program, rows)
        lut(program, "uLut", GLES30.GL_TEXTURE1, fade.to, to)
        lut(program, "uOldLut", GLES30.GL_TEXTURE3, from, old)
        GLES30.glUniform1f(program.at("uFade"), fade.amount)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, input)
        GLES30.glUniform1i(program.at("uFrame"), 0)
        GLES30.glUniform1i(program.at("uFilm"), settings.film.curve)
        GLES30.glUniform4f(program.at("uAdjust"), adjust.strength, 2f.pow(adjust.exposure), adjust.contrast, adjust.saturation)
        GLES30.glUniform3f(program.at("uTone"), adjust.warmth, adjust.highlights, adjust.shadows)
        GLES30.glUniform1f(program.at("uMixing"), if (adjust.mix.active) 1f else 0f)
        if (adjust.mix.active) GLES30.glUniform3fv(program.at("uMix"), Hue.entries.size, adjust.mix.forShader(), 0)
        GLES30.glUniform1f(program.at("uVignette"), adjust.vignette)

        // The light that glows comes from the finished picture, so it's this same program once more, at half the size.
        GLES30.glUniform1f(program.at("uSplit"), 0f)
        GLES30.glUniform1f(program.at("uCut"), 0f)
        GLES30.glUniform3f(program.at("uFit"), 0f, 0f, 0f)
        GLES30.glUniform1f(program.at("uGlow"), 0f)
        GLES30.glUniform1i(program.at("uHalo"), Glow.UNIT - GLES30.GL_TEXTURE0)
        if (adjust.glow > 0f) {
            val halo = glow.halo(width, height) {
                GLES30.glUniform1i(program.at("uShine"), 1)
                GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
                GLES30.glUniform1i(program.at("uShine"), 0)
            }
            GLES30.glUseProgram(program.id)
            GLES30.glActiveTexture(Glow.UNIT)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, halo)
            GLES30.glUniform1f(program.at("uGlow"), adjust.glow)
            check("glow")
        }

        GLES30.glUniform1f(program.at("uCut"), if (crops(bars)) cut else 0f)
        GLES30.glUniform2f(program.at("uBars"), if (crops(bars)) 0f else cut, bars.style.ordinal.toFloat())
        around(program, bars, cut, timeUs, speed)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
        check("draw")
        settings.drawn++
    }

    /** How tall the part between the film bars ends up. */
    private fun tall(bars: BarMove) = (bars.to?.rows(width, height) ?: height).toFloat()

    /** The part of the frame that's left for the picture, between the film bars and inside the border. */
    private fun space(bars: BarMove, cut: Float) = between(settings.border.picture(width.toFloat(), tall(bars)), cut)

    private fun between(e: Edges, cut: Float) = Edges(e.left, cut / 2 + e.top * (1 - cut), e.right, cut / 2 + e.bottom * (1 - cut))

    private fun fit(bars: BarMove, space: Edges): Fit {
        // Glass shows the picture through it, so it needs all of it.
        val covered = bars.to == null && bars.from == null || bars.style != BarStyle.Glass
        return if (covered && space.width < 1f) Fit.into(space) else Fit(1f, 0.5f, 0.5f)
    }

    /** Where the before/after line is in the picture itself. A shrunken picture goes past its own edges under the border, so all or nothing has to go further than that. */
    private fun splitIn(fit: Fit): Float {
        val split = settings.split
        return if (split <= 0f) -9f else if (split >= 1f) 9f else 0.5f + (split - fit.x) / fit.size
    }

    /** The border and the title. They go around and on the part between the film bars, which cover [cut] of the height. */
    private fun around(program: Program, bars: BarMove, cut: Float, timeUs: Long, speed: Int) {
        // The border is drawn once, for where the bars end up, and stretches along while they're moving.
        val wide = width.toFloat()
        val tall = tall(bars)
        // The preview is never shown bigger than this. An export gets every pixel.
        val scale = if (settings.strict) 1f else min(1f, PREVIEW / maxOf(wide, tall))
        val border = settings.border

        fun inFrame(e: Edges) = between(e, cut)
        val space = space(bars, cut)
        val fit = fit(bars, space)
        fun x(at: Float) = 0.5f + (at - fit.x) / fit.size
        fun y(at: Float) = 0.5f + (at - fit.y) / fit.size // both of them from the top, and the GPU counts from the bottom
        GLES30.glUniform3f(program.at("uFit"), 1f / fit.size - 1f, (0.5f - fit.x) / fit.size, (fit.y - 0.5f) / fit.size)
        GLES30.glUniform1f(program.at("uSplit"), splitIn(fit))
        GLES30.glUniform4f(program.at("uHidden"), x((space.left + space.right) / 2) - 0.5f, 0.5f - y((space.top + space.bottom) / 2),
            1f - space.width / fit.size, 1f - space.height / fit.size)
        GLES30.glUniform1f(program.at("uPaper"), if (hdr) settings.paper else 0f)

        val inside = border.inside(wide, tall)
        val drawn = border.drawn
        GLES30.glUniform1i(program.at("uBorder"), 5)
        if (drawn.on) {
            val w = (wide * scale).roundToInt()
            val h = (tall * scale).roundToInt()
            borderOverlay.show(listOf(drawn, w, h)) { lettering.border(drawn, w, h) }
            // Slides in from outside: the drawing gets bigger until its inside is as big as the inside should be now.
            val own = drawn.inside(wide, tall).over(wide, tall)
            val growX = inside.width / own.width
            val growY = inside.height / own.height
            val left = inside.left - own.left * growX
            val top = inside.top - own.top * growY
            place(program, "uBorderAt", inFrame(Edges(left, top, left + growX, top + growY)))
        }
        // On its way in or out it also fades, or its inner line would be left at the edge.
        val going = if (border.to.on && border.from.on) 1f else if (border.to.on) border.part else 1f - border.part
        GLES30.glUniform1f(program.at("uBorderOn"), if (drawn.on) min(1f, going * 4f) else 0f)
        fun covers(border: Border) = if (border.on && border.style.fit) 1f else 0f
        GLES30.glUniform1f(program.at("uClosed"), min(1f, (covers(border.from) + (covers(border.to) - covers(border.from)) * border.part) * 4f))

        val title = settings.title
        val on = if (!title.on) 0f else if (settings.holdTitle) 1f else settings.kept.let { title.shown(timeUs / speed, it.first / speed, it.last / speed) }
        GLES30.glUniform1i(program.at("uTitle"), 6)
        GLES30.glUniform1f(program.at("uTitleOn"), on)
        if (on > 0f) {
            val space2 = border.to.inside(wide, tall)
            val short = min(width, height)
            val margin = short * 0.045f
            val most = listOf(space2.width - margin * 2, space2.height - margin * 2).map { it.coerceAtLeast(1f) * scale }
            titleOverlay.show(listOf(title.text, title.font, title.size, short * scale, most)) { lettering.title(title, short * scale, most[0], most[1]) }
            val w = titleOverlay.width / scale / wide
            val h = titleOverlay.height / scale / tall
            val left = (inside.left + inside.right - w) / 2
            val top = inside.top + margin / tall + (inside.height - margin / tall * 2 - h) * settings.titleAt
            place(program, "uTitleAt", inFrame(Edges(left, top, left + w, top + h)), snap = true)
        }
        check("border and title")
    }

    /** Tells the shader where a drawing goes. [snap] puts it on whole pixels, which keeps small letters sharp. */
    private fun place(program: Program, name: String, at: Edges, snap: Boolean = false) {
        val left = if (snap) (at.left * width).roundToInt() / width.toFloat() else at.left
        val bottom = (1f - at.bottom).let { if (snap) (it * height).roundToInt() / height.toFloat() else it }
        GLES30.glUniform4f(program.at(name), left, bottom, 1f / at.width, 1f / at.height)
    }

    /** Points the shader at a LUT. */
    private fun lut(program: Program, name: String, unit: Int, lut: CubeLut?, texture: Int) {
        GLES30.glActiveTexture(unit)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, texture)
        GLES30.glUniform1i(program.at(name), unit - GLES30.GL_TEXTURE0)
        GLES30.glUniform1f(program.at("${name}Size"), lut?.size?.toFloat() ?: 0f)
        if (lut != null) {
            GLES30.glUniform3fv(program.at("${name}Min"), 1, lut.domainMin, 0)
            GLES30.glUniform3fv(program.at("${name}Max"), 1, lut.domainMax, 0)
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

    /** Asks the stabiliser where the camera pointed during this frame. Returns the number of rows in [rowData]. */
    private fun rows(steady: Steady, timeUs: Long): Int {
        if (rowData.capacity() == 0) rowData = ByteBuffer.allocateDirect((Stabiliser.HEADER + MAX_ROWS * 16) * Float.SIZE_BYTES).order(ByteOrder.nativeOrder())
        return steady.stabiliser.frame(timeUs, rowData)
    }

    /** Hands the shader what [rows] got. The order of the numbers is set in native/src/clip.rs. */
    private fun steady(program: Program, rows: Int) {
        val v = rowData.asFloatBuffer()
        fun ints(vararg names: String, from: Int) = names.forEachIndexed { i, n -> GLES30.glUniform1i(program.at("params.$n"), v[from + i].toInt()) }
        fun pair(name: String, from: Int) = GLES30.glUniform2f(program.at("params.$name"), v[from], v[from + 1])
        ints("width", "height", "output_width", "output_height", from = 0)
        pair("f", 4)
        pair("c", 6)
        listOf("fov", "field_limit", "input_horizontal_stretch", "input_vertical_stretch")
            .forEachIndexed { i, n -> GLES30.glUniform1f(program.at("params.$n"), v[8 + i]) }
        pair("translation2d", 12)
        ints("output_projection", "flags", "rows", from = 14)
        for (i in 0 until 6) GLES30.glUniform4f(program.at("params.k${i + 1}"), v[20 + i * 4], v[21 + i * 4], v[22 + i * 4], v[23 + i * 4])
        GLES30.glUniform4fv(program.at("params.digital_lens_params"), 4, FloatArray(16) { v[44 + it] }, 0)
        GLES30.glUniform1i(program.at("uTurn"), Math.floorMod(settings.turn / 90, 4))
        GLES30.glUniform1i(program.at("uRows"), 2)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE2)
        if (rowTexture == 0) {
            val ids = IntArray(1)
            GLES30.glGenTextures(1, ids, 0)
            rowTexture = ids[0]
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, rowTexture)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_NEAREST)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_NEAREST)
        }
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, rowTexture)
        rowData.position(Stabiliser.HEADER * Float.SIZE_BYTES)
        if (rowSpace != rows) GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA32F, 4, rows, 0, GLES30.GL_RGBA, GLES30.GL_FLOAT, rowData)
        else GLES30.glTexSubImage2D(GLES30.GL_TEXTURE_2D, 0, 0, 0, 4, rows, GLES30.GL_RGBA, GLES30.GL_FLOAT, rowData)
        rowData.position(0)
        rowSpace = rows
        check("steadying")
    }

    @SuppressLint("HalfFloat") // The buffer really does hold half floats.
    private fun upload(lut: CubeLut, texture: LutTexture) {
        if (texture.id == 0) {
            val ids = IntArray(1)
            GLES30.glGenTextures(1, ids, 0)
            texture.id = ids[0]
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
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, texture.id)
        for (axis in listOf(GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_TEXTURE_WRAP_R))
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, axis, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexImage3D(GLES30.GL_TEXTURE_3D, 0, GLES30.GL_RGBA16F, lut.size, lut.size, lut.size, 0,
            GLES30.GL_RGBA, GLES30.GL_HALF_FLOAT, data)
        check("LUT upload")
        texture.lut = lut
    }

    override fun release() {
        super.release()
        glow.release()
        tilt.release()
        borderOverlay.release()
        titleOverlay.release()
        programs.values.forEach { GLES30.glDeleteProgram(it.id) }
        for (texture in lutTextures.map { it.id } + rowTexture) if (texture != 0) GLES30.glDeleteTextures(1, intArrayOf(texture), 0)
    }

    private fun check(step: String) {
        val error = GLES30.glGetError()
        if (error != GLES30.GL_NO_ERROR) throw VideoFrameProcessingException("Grade $step failed: GL error 0x${error.toString(16)}")
    }

    private fun link(vertexSource: String, fragmentSource: String): Int {
        fun compile(type: Int, source: String): Int {
            val shader = GLES30.glCreateShader(type)
            GLES30.glShaderSource(shader, source)
            GLES30.glCompileShader(shader)
            val ok = IntArray(1)
            GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, ok, 0)
            if (ok[0] == 0) throw VideoFrameProcessingException("Grade shader: " + GLES30.glGetShaderInfoLog(shader))
            return shader
        }
        val vertex = compile(GLES30.GL_VERTEX_SHADER, vertexSource)
        val fragment = compile(GLES30.GL_FRAGMENT_SHADER, fragmentSource)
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
        /** One triangle big enough to cover the whole frame. A cropped one only shows the middle of the picture. */
        const val VERTEX = """#version 300 es
            uniform highp float uCut; // how much of the height is gone
            uniform highp vec3 uFit; // how much smaller the picture is, to fit inside a border, and how far it moves
            out highp vec2 vPosition; // in the picture
            out highp vec2 vFrame; // in the frame that's drawn
            void main() {
                vPosition = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);
                gl_Position = vec4(vPosition * 2.0 - 1.0, 0.0, 1.0);
                vPosition.y = 0.5 + (vPosition.y - 0.5) * (1.0 - uCut);
                vFrame = vPosition;
                vPosition += (vPosition - 0.5) * uFit.x + uFit.yz;
            }"""

        /** The long side of a border in the preview, which is what fills the phone's screen. */
        const val PREVIEW = 2560f

        /** Enough for the long side of an 8K frame, for cameras that read frames sideways. */
        const val MAX_ROWS = 8192

        const val HEAD = """#version 300 es
            precision highp float;
            precision highp int;
            precision highp sampler2D;
            precision highp sampler3D;
            uniform highp sampler2D uFrame;
            uniform sampler3D uLut;
            uniform float uLutSize; // 0 when there's no LUT
            uniform vec3 uLutMin;
            uniform vec3 uLutMax;
            uniform sampler3D uOldLut; // the look it fades from
            uniform float uOldLutSize;
            uniform vec3 uOldLutMin;
            uniform vec3 uOldLutMax;
            uniform float uFade; // 1 when only the new look shows
            uniform float uSplit;
            uniform int uFilm; // 0 D-Log M, 1 Samsung Log, 2 normal video
            uniform vec4 uAdjust; // LUT strength, exposure gain, contrast, saturation
            uniform vec3 uTone; // warmth, highlights, shadows
            uniform float uMixing; // 1 when any single colour changes
            uniform vec3 uMix[7]; // for each one: how many degrees it turns, richness, brightness
            uniform bool uShine; // draw nothing but the light that glows
            uniform float uGlow; // 0 is off
            uniform highp sampler2D uHalo; // that light, blurred
            uniform float uVignette; // 0 is off, 1 is a round view
            uniform vec2 uBars; // how much of the height the film bars cover, and their style
            uniform float uClosed; // 1 when a border covers the edges, so no picture shows behind it
            uniform highp vec4 uHidden; // how far the middle of what you see is from the middle of the picture, and how much you don't see
            uniform highp sampler2D uBorder;
            uniform highp vec4 uBorderAt; // its bottom left corner, and how many of it fit in the frame
            uniform float uBorderOn; // 0 is off
            uniform highp sampler2D uTitle;
            uniform highp vec4 uTitleAt;
            uniform float uTitleOn;
            uniform highp float uPaper; // how much light white gives in HDR, or 0 for a normal video
            in vec2 vPosition;
            in vec2 vFrame;
            out vec4 outColor;
            """

        // Comes after a function that finds the colour of the frame at a place: vec4 frameAt(vec2).
        const val MAIN = """
            // D-Log M, as filmed by the DJI Avata 2. DJI keeps that curve to itself, so this one is measured from
            // DJI's own Avata 2 "D-Log M to Rec.709" LUT, by tools/fit_dlog_m.py. 1 is the brightest light.
            vec3 toLight(vec3 code) { return (exp2(code * 8.43446) - 1.0) / 345.0; }
            vec3 toCode(vec3 light) { return log2(light * 345.0 + 1.0) / 8.43446; }

            // Samsung Log, with the numbers from Samsung's white paper. The dark end has a curve of its own.
            // 3.321928 turns log2 into log10.
            vec3 samsungToLight(vec3 code) {
                return mix(0.016904 - exp2((code + 0.24597) / -0.20942 * 3.321928),
                    exp2((code - 0.720504856) / 0.258984868 * 3.321928) - 0.0003645, step(0.206561909, code));
            }
            vec3 samsungToCode(vec3 light) {
                return mix(-0.20942 * log2(0.016904 - min(light, 0.01)) / 3.321928 - 0.24597,
                    0.258984868 * log2(max(light, 0.01) + 0.0003645) / 3.321928 + 0.720504856, step(0.01, light));
            }

            // Less exposure takes light away before the LUT, like the camera would. Black stays black.
            vec3 darken(vec3 code, float gain) {
                if (uFilm == 1) return samsungToCode(samsungToLight(code) * gain);
                if (uFilm == 2) return code * pow(gain, 1.0 / 2.2);
                return toCode(toLight(code) * gain);
            }

            // Any film to light, where 1 is the brightest it can hold, and back.
            vec3 toLinear(vec3 code) {
                return uFilm == 0 ? toLight(code) : uFilm == 1 ? samsungToLight(code) / 12.0 : pow(code, vec3(2.2));
            }
            vec3 fromLinear(vec3 light) {
                return uFilm == 0 ? toCode(light) : uFilm == 1 ? samsungToCode(light * 12.0) : pow(light, vec3(1.0 / 2.2));
            }

            // Changes the light itself, like the camera's white balance, so all of the picture warms up evenly. Grey stays
            // as bright, and white eases back to white, so clouds don't turn orange. The numbers are how many stops
            // red, green and blue get. Samsung Log's colours are further apart, so without the bit of green, blue skies turn pink.
            vec3 warm(vec3 code, float amount) {
                vec3 stops = uFilm == 0 ? vec3(0.40, 0.0, -0.52) : uFilm == 1 ? vec3(0.42, 0.06, -0.58) : vec3(0.46, 0.02, -0.62);
                vec3 gain = exp2(stops * amount * (amount < 0.0 ? 0.7 : 1.0)); // blue looks stronger than orange
                gain /= dot(gain, vec3(0.2126, 0.7152, 0.0722));
                vec3 light = toLinear(code);
                return fromLinear(light * gain / (1.0 + max(light, 0.0) * (gain - 1.0)));
            }

            // A smooth hill from 0 to 1 and back between two levels.
            float hill(float level, vec2 ends) {
                float t = clamp((level - ends.x) / (ends.y - ends.x), 0.0, 1.0);
                return 16.0 * t * t * (1.0 - t) * (1.0 - t);
            }

            // Moves the bright and the dark part of the picture on their own. Black, white and the middle stay in place, and
            // no level ever overtakes another. It's before the LUT, where log still has the detail that a LUT turns white.
            // For each film: where that part starts and ends, and how far it moves down and up.
            vec3 tones(vec3 code, float highlights, float shadows) {
                vec4 high = uFilm == 0 ? vec4(0.45, 1.0, 0.105, 0.075) : uFilm == 1 ? vec4(0.52, 1.0, 0.095, 0.07) : vec4(0.46, 1.0, 0.105, 0.08);
                vec4 low = uFilm == 0 ? vec4(0.10, 0.50, 0.058, 0.07) : uFilm == 1 ? vec4(0.14, 0.57, 0.062, 0.075) : vec4(0.0, 0.52, 0.08, 0.095);
                float top = max(code.r, max(code.g, code.b));
                float moved = top + hill(top, high.xy) * highlights * (highlights < 0.0 ? high.z : high.w)
                    + hill(top, low.xy) * shadows * (shadows < 0.0 ? low.z : low.w);
                if (abs(moved - top) < 1e-6) return code;
                // Red, green and blue change by the same amount of light, so the colours stay the same.
                vec3 light = toLinear(vec3(moved, top, 0.5));
                return fromLinear(toLinear(code) * light.x / light.y);
            }

            // How much of a LUT is on, which is what turns pale Samsung Log into a normal picture.
            float lutOn() {
                return uAdjust.x * mix(uOldLutSize == 0.0 ? 0.0 : 1.0, uLutSize == 0.0 ? 0.0 : 1.0, uFade);
            }

            // Middle grey, where contrast pivots. It's the same in D-Log M and in DJI's normal picture.
            float middle() { return uFilm == 0 ? 0.41 : uFilm == 1 ? mix(0.528, 0.455, lutOn()) : 0.46; }

            // How much more colour pale things (x) and strong things (y) get. D-Log M is pale, and so is Samsung Log
            // before its LUT. A normal video already has its colours, and too much would make skin look sunburnt.
            vec2 richer() {
                return uFilm == 0 ? vec2(1.5, 0.35) : uFilm == 1 ? mix(vec2(2.2, 0.5), vec2(1.1, 0.35), lutOn()) : vec2(0.9, 0.3);
            }

            // More exposure comes after the LUT. Before it, shadows turn milky and LUTs fade the colours towards white.
            // Red, green and blue grow by the same amount, so colours stay as rich, and white eases in without cutting off.
            vec3 brighten(vec3 c, float gain) {
                float top = max(max(c.r, max(c.g, c.b)), 1e-4);
                return c * (1.0 - pow(1.0 - top, pow(gain, 1.0 / 2.2))) / top;
            }

            // More contrast is an S-curve that keeps black and white in place, so nothing gets cut off.
            // Less contrast pulls everything towards the middle.
            vec3 contrast(vec3 c, float amount) {
                float mid = middle();
                if (amount < 0.0) return mid + (c - mid) * (1.0 + 0.7 * amount);
                float power = exp2(amount);
                return mix(mid * pow(c / mid, vec3(power)),
                    1.0 - (1.0 - mid) * pow((1.0 - c) / (1.0 - mid), vec3(power)), step(mid, c));
            }

            // Pale colours like grass and hazy sky gain the most. Strong ones gain little, and each
            // eases off before it hits the edge of what a screen can show, which would turn a blue sky flat cyan.
            vec3 saturate(vec3 c, float amount) {
                float grey = dot(c, vec3(0.2126, 0.7152, 0.0722));
                vec3 away = c - grey;
                if (amount < 0.0) return grey + away * (1.0 + amount);
                float strong = max(c.r, max(c.g, c.b)) - min(c.r, min(c.g, c.b));
                vec2 gain = richer();
                float more = amount * mix(gain.x, gain.y, smoothstep(0.1, 0.7, strong));
                vec3 room = mix(vec3(grey), vec3(1.0 - grey), step(0.0, away)) / max(abs(away), 1e-4) - 1.0;
                float most = max(min(room.r, min(room.g, room.b)), 1e-4);
                return grey + away * (1.0 + most * (1.0 - exp(-more / most)));
            }

            // How much a hue takes from the change to a colour that sits at [middle], this far from the ones around it.
            // The places are the same as in ColourMix.kt. As an array, they made the whole picture black on some old drivers.
            vec3 near(float hue, float middle, float before, float after, vec3 change) {
                float away = mod(hue - middle + 180.0, 360.0) - 180.0;
                return change * smoothstep(0.0, 1.0, 1.0 - abs(away) / (away > 0.0 ? after : before));
            }

            // Changes some colours and leaves the others alone. It works in Oklab, where a colour that gets richer or
            // brighter still looks like the same colour. Each one blends smoothly into the next, and greys never change.
            vec3 mixColours(vec3 c) {
                const mat3 toCones = mat3(0.4122214708, 0.2119034982, 0.0883024619, 0.5363325363, 0.6806995451, 0.2817188376,
                    0.0514459929, 0.1073969566, 0.6299787005);
                const mat3 toLab = mat3(0.2104542553, 1.9779984951, 0.0259040371, 0.7936177850, -2.4285922050, 0.7827717662,
                    -0.0040720468, 0.4505937099, -0.8086757660);
                const mat3 fromLab = mat3(1.0, 1.0, 1.0, 0.3963377774, -0.1055613458, -0.0894841775,
                    0.2158037573, -0.0638541728, -1.2914855480);
                const mat3 fromCones = mat3(4.0767416621, -1.2684380046, -0.0041960863, -3.3077115913, 2.6097574011, -0.7034186147,
                    0.2309699292, -0.3413193965, 1.7076147010);
                vec3 lab = toLab * pow(toCones * pow(c, vec3(2.2)), vec3(1.0 / 3.0));
                float strong = length(lab.yz);
                if (strong < 1e-5) return c;
                float hue = degrees(atan(lab.z, lab.y));
                vec3 change = near(hue, 25.0, 67.0, 33.0, uMix[0]) + near(hue, 58.0, 33.0, 37.0, uMix[1])
                    + near(hue, 95.0, 37.0, 43.0, uMix[2]) + near(hue, 138.0, 43.0, 62.0, uMix[3])
                    + near(hue, 200.0, 62.0, 55.0, uMix[4]) + near(hue, 255.0, 55.0, 63.0, uMix[5])
                    + near(hue, 318.0, 63.0, 67.0, uMix[6]);
                // Pale log needs less colour before it counts as one.
                float coloured = smoothstep(0.0, uFilm == 2 ? 0.07 : mix(0.035, 0.07, lutOn()), strong);
                float light = lab.x * (1.0 + change.z * coloured * (change.z > 0.0 ? 0.9 * (1.0 - lab.x) : 0.35));
                // Pale colours gain the most, so a faint sunset lights up. Dark ones would only show their noise.
                float rich = change.y < 0.0 ? 1.0 + change.y
                    : 1.0 + change.y / (1.0 + strong * strong / 0.0064) * clamp(lab.x / 0.35, 0.0, 1.0);
                float turn = radians(change.x);
                vec2 ab = mat2(cos(turn), sin(turn), -sin(turn), cos(turn)) * lab.yz * rich * light / max(lab.x, 1e-4);
                vec3 cones = fromLab * vec3(light, ab);
                vec3 rgb = fromCones * (cones * cones * cones);
                // Colours that a screen can't show get paler, instead of turning into another one.
                float grey = clamp(dot(rgb, vec3(0.2126, 0.7152, 0.0722)), 0.0, 1.0);
                vec3 off = rgb - grey;
                vec3 room = mix(vec3(grey), vec3(1.0 - grey), step(0.0, off)) / max(abs(off), 1e-6);
                return pow(max(grey + off * min(1.0, min(room.r, min(room.g, room.b))), 0.0), vec3(1.0 / 2.2));
            }

            vec3 look(sampler3D lut, float size, vec3 low, vec3 high, vec3 color) {
                if (size == 0.0) return color;
                vec3 p = clamp((color - low) / (high - low), 0.0, 1.0);
                // The first and last LUT points sit in the middle of their texels, not at the edge.
                return mix(color, texture(lut, (p * (size - 1.0) + 0.5) / size).rgb, uAdjust.x);
            }

            // How much light a colour gives off. Only the bright part of the picture glows. A pale log picture without its
            // LUT never gets really bright, so there it starts earlier, and a normal video is bright already.
            vec3 shine(vec3 c) {
                vec2 bright = uFilm == 0 ? mix(vec2(0.45, 0.85), vec2(0.56, 1.0), lutOn())
                    : uFilm == 1 ? mix(vec2(0.50, 0.85), vec2(0.62, 1.0), lutOn()) : vec2(0.68, 1.0);
                // The sun and lamps are far brighter than the white that a video stops at.
                float lamp = smoothstep(bright.y - 0.1, bright.y, dot(c, vec3(0.2126, 0.7152, 0.0722)));
                return pow(c, vec3(2.2)) * smoothstep(bright.x, bright.y, max(c.r, max(c.g, c.b))) * (1.0 + 2.0 * lamp);
            }

            // Light that spills out of the bright parts, like through a misty lens. It adds up the way light does, so
            // colours keep glowing in their own colour. What's bright already gets less, or clouds would turn flat white. It also
            // levels off, so a dark branch in front of the sun always stays darker than the sky.
            vec3 glow(vec3 c, float amount) {
                vec3 halo = texture(uHalo, vPosition).rgb * amount * (0.4 + 2.2 * amount);
                halo *= (1.0 - 0.75 * smoothstep(0.45, 0.95, dot(c, vec3(0.2126, 0.7152, 0.0722)))) / (1.0 + 2.0 * max(halo.r, max(halo.g, halo.b)));
                vec3 lit = pow(1.0 - (1.0 - pow(c, vec3(2.2))) * (1.0 - halo), vec3(1.0 / 2.2));
                float noise = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.00583715, 0.06711056)))) - 0.5;
                return clamp(lit + noise / 255.0 * min(dot(halo, vec3(16.0)), 1.0), 0.0, 1.0);
            }

            // Dark corners, like an old lens. The first half of the slider gets darker in the shape of the frame, and the
            // second half closes in to a circle with nothing around it, like looking through the eye of a bird.
            vec3 vignette(vec3 c, float amount) {
                // Only the part inside the film bars and the border counts, so the corners stay in sight.
                vec2 seen = max(1.0 - uHidden.zw, 0.01);
                vec2 at = (vPosition - 0.5 - uHidden.xy) * 2.0 / seen;
                vec2 size = vec2(textureSize(uFrame, 0)) * seen;
                float circle = smoothstep(0.5, 1.0, amount);
                float far = length(at * mix(vec2(1.0), size / min(size.x, size.y), circle));
                float keep = 1.0 - min(amount * 1.35, 1.0) * smoothstep(mix(0.55, 0.7, circle), mix(1.7, 1.02, circle), far);
                // A touch of noise, far too little to see, or a smooth sky would get rings.
                float noise = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715)))) - 0.5;
                return clamp(c * keep + noise / 255.0 * min(8.0 * keep * (1.0 - keep), 1.0), 0.0, 1.0);
            }

            // 1 a crop that's only shown, 2 white, 3 soft, 4 glass.
            vec3 filmBars(vec3 c) {
                float bar = uBars.x * 0.5;
                // How far into a bar this is. Below zero is the picture.
                float into = abs(vFrame.y - 0.5) - (0.5 - bar);
                float on = clamp(into * float(textureSize(uFrame, 0).y) + 0.5, 0.0, 1.0);
                if (uBars.y == 2.0) return mix(c, vec3(uPaper > 0.0 ? uPaper : 1.0), on);
                if (uBars.y == 3.0) return c * (1.0 - smoothstep(-0.6 * bar, 0.6 * bar, into)) * (1.0 - uClosed * on);
                if (uBars.y == 4.0) return c * (1.0 - 0.75 * on);
                return c * (1.0 - on);
            }

            // Lays a drawing over the picture. Its colours already count how see-through it is.
            vec3 lay(vec3 c, sampler2D drawing, vec4 at, float on) {
                vec2 p = (vFrame - at.xy) * at.zw;
                if (p.x < 0.0 || p.y < 0.0 || p.x > 1.0 || p.y > 1.0) return c;
                vec4 top = texture(drawing, vec2(p.x, 1.0 - p.y));
                if (uPaper > 0.0) top.rgb = pow(top.rgb / max(top.a, 1e-3), vec3(2.2)) * uPaper * top.a;
                return c * (1.0 - top.a * on) + top.rgb * on;
            }

            void main() {
                vec4 frame = frameAt(vPosition);
                vec3 color = frame.rgb;
                if (vPosition.x >= uSplit) {
                    if (uAdjust.y < 1.0) color = darken(color, uAdjust.y);
                    if (uTone.x != 0.0) color = warm(color, uTone.x);
                    if (uTone.y != 0.0 || uTone.z != 0.0) color = tones(color, uTone.y, uTone.z);
                    vec3 graded = look(uLut, uLutSize, uLutMin, uLutMax, color);
                    if (uFade < 1.0) graded = mix(look(uOldLut, uOldLutSize, uOldLutMin, uOldLutMax, color), graded, uFade);
                    color = graded;
                    color = clamp(color, 0.0, 1.0);
                    if (uAdjust.y > 1.0) color = brighten(color, uAdjust.y);
                    if (uAdjust.z != 0.0) color = contrast(color, uAdjust.z);
                    if (uAdjust.w != 0.0) color = clamp(saturate(color, uAdjust.w), 0.0, 1.0);
                    if (uMixing != 0.0) color = mixColours(clamp(color, 0.0, 1.0));
                    if (uShine) { outColor = vec4(shine(clamp(color, 0.0, 1.0)), 1.0); return; }
                    if (uGlow > 0.0) color = glow(clamp(color, 0.0, 1.0), uGlow);
                    if (uVignette > 0.0) color = vignette(color, uVignette);
                }
                if (uBars.x > 0.0) color = filmBars(color); // on the "before" side too
                if (uBorderOn > 0.0) color = lay(color, uBorder, uBorderAt, uBorderOn);
                if (uTitleOn > 0.0) color = lay(color, uTitle, uTitleAt, uTitleOn);
                outColor = vec4(color, frame.a);
            }"""
    }
}
