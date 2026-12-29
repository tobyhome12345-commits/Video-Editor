package com.skygrade.app

import android.opengl.EGL14
import android.opengl.GLES30
import androidx.media3.common.GlTextureInfo
import androidx.media3.common.util.GlUtil
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.skygrade.app.grade.Adjustments
import com.skygrade.app.grade.BarMove
import com.skygrade.app.grade.BarSize
import com.skygrade.app.grade.BarStyle
import com.skygrade.app.grade.Border
import com.skygrade.app.grade.BorderMove
import com.skygrade.app.grade.BorderSize
import com.skygrade.app.grade.BorderStyle
import com.skygrade.app.grade.ColourMix
import com.skygrade.app.grade.CubeLut
import com.skygrade.app.grade.Film
import com.skygrade.app.grade.FilmBars
import com.skygrade.app.grade.Hue
import com.skygrade.app.grade.HuePart
import com.skygrade.app.grade.GradeSettings
import com.skygrade.app.grade.GradeShaderProgram
import com.skygrade.app.grade.LutFade
import com.skygrade.app.grade.Miniature
import com.skygrade.app.grade.Steps
import com.skygrade.app.grade.TenBitGlObjectsProvider
import com.skygrade.app.grade.Title
import com.skygrade.app.grade.TitlePlace
import com.skygrade.app.grade.TitleTime
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/** Checks the exact colours the GPU produces, with 10 bits in and 10 bits out. */
@RunWith(AndroidJUnit4::class)
class GradeEffectTest {
    private val gl = TenBitGlObjectsProvider()
    private val display = GlUtil.getDefaultEglDisplay()
    private val settings = GradeSettings()
    private lateinit var shader: GradeShaderProgram
    private lateinit var output: GlTextureInfo
    private val width = 1024
    private val height = 4

    @Before fun setUp() {
        val context = gl.createEglContext(display, 3, GlUtil.EGL_CONFIG_ATTRIBUTES_RGBA_8888)
        gl.createFocusedPlaceholderEglSurface(context, display)
        shader = GradeShaderProgram(settings, hdr = false)
        output = gl.createBuffersForTexture(GlUtil.createTexture(width, height, false), width, height)
    }

    @After fun tearDown() {
        shader.release()
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        gl.release(display)
    }

    /** Every 10-bit level on x, with the channels running in different directions. */
    private fun input(x: Int, y: Int) = scene?.invoke(x, y) ?: intArrayOf(x, (x * 7 + y * rowStep) % 1024, 1023 - x)

    /** Something else to draw, if a test needs it. */
    private var scene: ((Int, Int) -> IntArray)? = null

    private var timeUs = 0L

    /** How different one row is from the next. */
    private var rowStep = 300

    /** A frame of another size, which may come out smaller. */
    private fun draw(width: Int, height: Int, outHeight: Int): Array<IntArray> {
        assertEquals(outHeight, shader.configure(width, height).height)
        val smaller = gl.createBuffersForTexture(GlUtil.createTexture(width, outHeight, false), width, outHeight)
        return draw(width, height, smaller, outHeight)
    }

    private fun draw() = draw(width, height, output, height)

    private fun draw(width: Int, height: Int, output: GlTextureInfo, outHeight: Int): Array<IntArray> {
        val pixels = ByteBuffer.allocateDirect(width * height * 4).order(ByteOrder.nativeOrder())
        for (y in 0 until height) for (x in 0 until width) {
            val (r, g, b) = input(x, y)
            pixels.putInt(r or (g shl 10) or (b shl 20) or (3 shl 30))
        }
        pixels.rewind()
        val frame = GlUtil.createTexture(width, height, false)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, frame)
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGB10_A2, width, height, 0,
            GLES30.GL_RGBA, GLES30.GL_UNSIGNED_INT_2_10_10_10_REV, pixels)

        GlUtil.focusFramebufferUsingCurrentContext(output.fboId, width, outHeight)
        shader.drawFrame(frame, timeUs)
        val read = ByteBuffer.allocateDirect(width * outHeight * 4).order(ByteOrder.nativeOrder())
        GLES30.glReadPixels(0, 0, width, outHeight, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_INT_2_10_10_10_REV, read)
        GlUtil.checkGlError()
        return Array(width * outHeight) { val v = read.getInt(it * 4); intArrayOf(v and 1023, v shr 10 and 1023, v shr 20 and 1023) }
    }

    @Test fun withoutALut_every10BitLevelSurvives() {
        val out = draw()
        for (i in out.indices) assertArrayEquals("pixel $i", input(i % width, i / width), out[i])
    }

    @Test fun lutColoursMatchTheMaths_17_33_65() {
        for (size in listOf(17, 33, 65)) {
            val lut = testLut(size)
            settings.lut = lut
            val out = draw()
            var worst = 0f
            for (i in out.indices) {
                val (r, g, b) = input(i % width, i / width)
                val expected = lut.lookUp(r / 1023f, g / 1023f, b / 1023f)
                for (c in 0..2) worst = maxOf(worst, abs(out[i][c] - expected[c] * 1023))
            }
            // Under one 8-bit step (4 of 1023), so no one could see it.
            assertTrue("$size point LUT is off by $worst of 1023", worst < 4f)
        }
    }

    @Test fun slidersMatchTheMaths() {
        val looks = listOf(
            Adjustments(exposure = 1f), Adjustments(exposure = -2f), Adjustments(strength = 0.4f), Adjustments(contrast = 0.7f),
            Adjustments(contrast = -0.6f), Adjustments(saturation = 0.8f), Adjustments(saturation = -1f),
            Adjustments(strength = 0.75f, exposure = 0.5f, contrast = 0.3f, saturation = 0.2f),
            Adjustments(warmth = 1f), Adjustments(warmth = -1f), Adjustments(highlights = -1f), Adjustments(highlights = 0.8f),
            Adjustments(shadows = 1f), Adjustments(shadows = -0.9f), Adjustments(highlights = -1f, shadows = 1f),
            Adjustments(0.8f, -0.6f, 0.2f, 0.3f, 0.4f, -0.5f, 0.6f),
            *listOf(1f, -1f, 0.4f).map { v -> Adjustments(mix = ColourMix(List(21) { i -> if (i % 2 == 0) v else -v })) }.toTypedArray(),
            Adjustments(contrast = 0.2f, mix = ColourMix().with(Hue.Green, HuePart.Richness, 0.7f).with(Hue.Blue, HuePart.Brightness, -0.8f)),
        )
        for (film in Film.entries) for (lut in listOf(null, testLut(33))) for (look in looks) {
            settings.film = film
            settings.lut = lut
            settings.adjustments = look
            val out = draw()
            var worst = 0f
            var all = 0f
            for (i in out.indices) {
                val color = input(i % width, i / width).map { it / 1023f }.toFloatArray()
                val expected = grade(color, lut, look, film.curve)
                for (c in 0..2) abs(out[i][c] - expected[c] * 1023).let { worst = maxOf(worst, it); all += it }
            }
            // Every step before them rounds a little. Single colours can push red, green or blue to almost nothing, where
            // that rounding looks big as a number, though never to the eye.
            val most = if (look.mix.active) 40f else 4f
            val mean = all / out.size / 3
            assertTrue("$film: $look with LUT ${lut != null} is off by $worst of 1023, and $mean on average", worst < most && mean < 1f)
        }
    }

    /** Highlights and shadows never swap two levels or cut one off, and greys stay grey unless you warm them up. */
    @Test fun tonesKeepTheOrderOfEveryLevel() {
        for (film in Film.entries) for (high in listOf(-1f, 1f)) for (low in listOf(-1f, 1f)) {
            val levels = (0..1000).map { step -> FloatArray(3) { step / 1000f }.let { grade(it, null, Adjustments(highlights = high, shadows = low), film.curve) } }
            for (i in 1..1000) assertTrue("$film, highlights $high, shadows $low, level $i", levels[i][0] > levels[i - 1][0])
            for (c in levels) assertEquals(c[0], c[2], 1e-4f)
            assertEquals(0f, levels.first()[1], 1e-3f)
            assertEquals(1f, levels.last()[1], 1e-3f)
        }
    }

    @Test fun splitKeepsTheLeftSideOriginal() {
        settings.lut = testLut(17)
        settings.adjustments = Adjustments(exposure = 1f, contrast = 0.5f)
        val after = draw()
        settings.split = 0.25f
        val both = draw()
        for (x in 0 until width) {
            if (x < 256) assertArrayEquals("before, x=$x", input(x, 0), both[x])
            else assertArrayEquals("after, x=$x", after[x], both[x])
        }
    }

    @Test fun fadingBetweenLuts_mixesTheTwoLooks() {
        val old = testLut(17)
        val new = CubeLut.parse(androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().context.assets.open("SkyGrade-Starter.cube"))
        settings.adjustments = Adjustments(strength = 0.8f)
        fun look(lut: CubeLut?): Array<IntArray> { settings.lut = lut; return draw() }
        val looks = mapOf(null to look(null), old to look(old), new to look(new))
        for ((from, to) in listOf(null to old, old to new, new to null)) for (amount in listOf(0f, 0.3f, 0.75f, 1f)) {
            settings.fade = LutFade(to, from, amount)
            val out = draw()
            var worst = 0f
            for (i in out.indices) for (c in 0..2)
                worst = maxOf(worst, abs(out[i][c] - (looks.getValue(from)[i][c] * (1 - amount) + looks.getValue(to)[i][c] * amount)))
            assertTrue("fade at $amount is off by $worst of 1023", worst < 2.5f)
        }
        // A new clip or an export never starts halfway.
        assertEquals(1f, GradeSettings().fade.amount)
    }

    @Test fun filmBarsCoverTheRightRows_andACropCutsThemOff() {
        val w = 64
        val h = 360
        val rows = BarSize.Cinema.rows(w, h)
        val bar = (h - rows) / 2
        // The GPU reads a touch beside the middle of a pixel, so on a tall frame big steps would leak into the next row.
        rowStep = 1
        assertEquals(264, rows)
        fun check(what: String, out: Array<IntArray>, y: Int, expected: (Int) -> Float) {
            for (x in 0 until w) for (c in 0..2) assertEquals("$what, x=$x, y=$y", expected(input(x, y)[c]), out[y * w + x][c].toFloat(), 1.5f)
        }
        // The bars are on the "before" side too.
        settings.split = 0.5f
        for (style in BarStyle.entries) {
            settings.bars = BarMove(FilmBars(style, BarSize.Cinema))
            val out = draw(w, h, h)
            for (y in 0 until h) {
                val inBar = y < bar || y >= h - bar
                if (style == BarStyle.Off || !inBar && style != BarStyle.Soft) check("$style", out, y) { it.toFloat() }
                else if (style == BarStyle.White) check("$style", out, y) { 1023f }
                else if (style == BarStyle.Glass) check("$style", out, y) { it * 0.25f }
                else if (style == BarStyle.Crop) check("$style", out, y) { 0f }
            }
            if (style == BarStyle.Soft) {
                check("$style", out, 0) { 0f }
                check("$style", out, h - 1) { 0f }
                check("$style", out, h / 2) { it.toFloat() }
                check("$style", out, bar + bar) { it.toFloat() }
            }
        }
        settings.crop = true
        settings.split = 0f
        settings.bars = BarMove(FilmBars(BarStyle.Crop, BarSize.Cinema))
        val out = draw(w, h, rows)
        for (y in 0 until rows) for (x in 0 until w) assertArrayEquals("crop, x=$x, y=$y", input(x, y + bar), out[y * w + x])
    }

    @Test fun vignetteDarkensTheCorners_andFitsWhatACropKeeps() {
        rowStep = 1
        settings.split = 0f
        // Wide, and upright like a phone.
        for ((w, h) in listOf(320 to 180, 90 to 160)) for (amount in listOf(0.3f, 0.75f, 1f)) {
            settings.adjustments = Adjustments(vignette = amount)
            val out = draw(w, h, h)
            for (y in 0 until h) for (x in 0 until w) for (c in 0..2)
                assertEquals("$w x $h, $amount, x=$x, y=$y", input(x, y)[c] * vignetteAt(x, y, w, h, amount), out[y * w + x][c].toFloat(), 4f)
            assertArrayEquals("the middle stays as it was", input(w / 2, h / 2), out[h / 2 * w + w / 2])
            if (amount == 1f) for (corner in listOf(0, w - 1, (h - 1) * w, h * w - 1)) assertArrayEquals(intArrayOf(0, 0, 0), out[corner])
        }
        // The preview shows a crop with black bars, and the export cuts them off. The vignette has to be the same in both.
        val w = 320
        val h = 360
        val rows = BarSize.Cinema.rows(w, h)
        settings.adjustments = Adjustments(vignette = 0.75f)
        settings.bars = BarMove(FilmBars(BarStyle.Crop, BarSize.Cinema))
        val preview = draw(w, h, h)
        settings.crop = true
        val export = draw(w, h, rows)
        for (y in 0 until rows) for (x in 0 until w) for (c in 0..2)
            assertEquals("crop, x=$x, y=$y", preview[(y + (h - rows) / 2) * w + x][c].toFloat(), export[y * w + x][c].toFloat(), 5f)
    }

    /** An orange lamp in the dark. */
    @Test fun glowSpreadsLight_andOnlyFromWhatsBright() {
        val w = 640
        val h = 360
        val lamp = intArrayOf(1023, 700, 300)
        settings.split = 0f
        scene = { x, y -> if (x in 300 until 340 && y in 160 until 200) lamp else intArrayOf(120, 120, 120) }
        var before = 0
        for (amount in listOf(0f, 0.2f, 0.5f, 1f)) {
            settings.adjustments = Adjustments(glow = amount)
            val out = draw(w, h, h)
            fun at(x: Int, y: Int) = out[y * w + x]
            val near = at(290, 180)
            if (amount == 0f) assertArrayEquals(scene!!(290, 180), near)
            else assertTrue("$amount: ${java.util.Arrays.toString(near)} next to the lamp, after $before", near[0] > before + 15)
            before = near[0]
            if (amount == 0.2f) assertTrue("a bit of the slider is already ${java.util.Arrays.toString(near)}", near[0] < 330)
            if (amount > 0f) {
                assertTrue("orange light: ${java.util.Arrays.toString(near)}", near[0] > near[1] && near[1] > near[2])
                assertTrue("it fades out", near[0] > at(270, 180)[0] && at(270, 180)[0] > at(200, 180)[0])
                for (c in 0..2) {
                    assertEquals("the same all around", near[c].toFloat(), at(349, 180)[c].toFloat(), 8f)
                    assertEquals("the same up and down", at(320, 150)[c].toFloat(), at(320, 209)[c].toFloat(), 8f)
                }
                assertTrue("the lamp is still a lamp: ${java.util.Arrays.toString(at(320, 180))}", at(320, 180)[0] >= 1015 && at(320, 180)[2] < 700)
            }
        }
        // The left side of the before/after line stays as it was filmed.
        settings.split = 0.5f
        assertArrayEquals(scene!!(290, 180), draw(w, h, h)[180 * w + 290])
        settings.split = 0f

        // A crop in the saved video glows just like the preview's.
        settings.bars = BarMove(FilmBars(BarStyle.Crop, BarSize.Cinema))
        val rows = BarSize.Cinema.rows(w, h)
        val preview = draw(w, h, h)
        settings.crop = true
        val export = draw(w, h, rows)
        for (y in 4 until rows - 4 step 3) for (x in 0 until w step 3) for (c in 0..2)
            assertEquals("crop, x=$x, y=$y", preview[(y + (h - rows) / 2) * w + x][c].toFloat(), export[y * w + x][c].toFloat(), 8f)
        settings.crop = false
        settings.bars = BarMove(FilmBars())

        // Nothing here is bright, so nothing changes at all.
        scene = { x, _ -> intArrayOf(100 + x / 2, 400, 300) }
        for (film in Film.entries) {
            settings.film = film
            val out = draw(w, h, h)
            for (x in 0 until w step 5) for (c in 0..2) assertEquals("$film, x=$x", scene!!(x, 0)[c].toFloat(), out[100 * w + x][c].toFloat(), 2f)
        }
    }

    /** Everything goes between the film bars, and a crop in the saved video looks just like the preview. */
    @Test fun bordersGoInsideTheFilmBars_andThePictureShrinksToFit() {
        val w = 640
        val h = 360
        val rows = BarSize.Cinema.rows(w, h)
        val bar = (h - rows) / 2
        scene = { x, y -> intArrayOf(100 + x, 100 + y * 2, 500) }
        settings.split = 0f
        settings.border = BorderMove(Border(BorderStyle.White, BorderSize.Thick))
        for (bars in listOf(BarStyle.Off, BarStyle.White, BarStyle.Crop, BarStyle.Soft)) {
            settings.bars = BarMove(FilmBars(bars, BarSize.Cinema))
            val out = draw(w, h, h)
            val off = if (bars == BarStyle.Off) 0 else bar
            val t = (Border(size = BorderSize.Thick).step(w.toFloat(), (h - off * 2).toFloat()))
            val size = (w - 2 * t) / w
            for (y in 0 until h) for (x in 0 until w step 3) {
                val from = maxOf(t - x - 1, x - (w - t), t - (y - off) - 1, (y - off) - (h - off * 2 - t))
                val here = out[y * w + x]
                if (y < off || y >= h - off) assertArrayEquals("$bars, x=$x, y=$y is a bar", IntArray(3) { if (bars == BarStyle.White) 1023 else 0 }, here)
                else if (from > 1f) assertArrayEquals("$bars, x=$x, y=$y is the border", intArrayOf(1023, 1023, 1023), here)
                else if (from < -1f && bars != BarStyle.Soft) {
                    assertEquals("$bars, x=$x, y=$y", 100 + w / 2f + (x - w / 2f) / size, here[0].toFloat(), 4f)
                    assertEquals("$bars, x=$x, y=$y", 100 + 2 * (h / 2f + (y - h / 2f) / size), here[1].toFloat(), 6f)
                }
            }
        }
        for (style in BorderStyle.entries) {
            settings.border = BorderMove(Border(style, text = "Belfast"))
            settings.title = Title("Hello", place = TitlePlace.Middle)
            settings.titleAt = 0.5f
            settings.crop = false
            val preview = draw(w, h, h)
            settings.crop = true
            val export = draw(w, h, rows)
            var off = 0f
            for (y in 0 until rows) for (x in 0 until w step 3) for (c in 0..2) off += abs(preview[(y + bar) * w + x][c] - export[y * w + x][c])
            off /= rows * (w / 3) * 3
            assertTrue("$style in a crop is off by $off of 1023", off < 2f)
        }
    }

    @Test fun titlesAreWhereAndWhenTheyShouldBe() {
        val w = 640
        val h = 360
        scene = { _, _ -> intArrayOf(300, 300, 300) }
        settings.split = 0f
        settings.kept = 0L..20_000_000L
        /** The rows that have white letters. The GPU's first row is at the bottom. */
        fun rows() = draw(w, h, h).let { out -> (0 until h).filter { y -> (0 until w).any { x -> out[y * w + x][0] > 1000 } } }
        for (place in TitlePlace.entries) {
            settings.title = Title("Belfast", place = place)
            settings.titleAt = place.at
            val at = rows()
            assertTrue("$place has letters", at.size in 15..60)
            val middle = 1f - (at.first() + at.last()) / 2f / h
            assertTrue("$place is at $middle", when (place) { TitlePlace.Top -> middle < 0.25f; TitlePlace.Middle -> abs(middle - 0.5f) < 0.06f; TitlePlace.Bottom -> middle > 0.75f })
        }
        settings.title = Title("Belfast", time = TitleTime.Start)
        timeUs = 2_000_000
        assertTrue("shown at the start", rows().isNotEmpty())
        timeUs = 9_000_000
        assertTrue("gone after that", rows().isEmpty())
        settings.holdTitle = true
        assertTrue("but not while you're working on it", rows().isNotEmpty())
    }

    @Test fun hdrClipsAreLeftAlone() {
        settings.lut = testLut(17)
        settings.adjustments = Adjustments(exposure = 1f, saturation = 1f)
        settings.bypass = true
        assertArrayEquals(input(500, 0), draw()[500])
    }

    @Test fun tiltShift_blursOnlyWhereItShould() {
        val w = 640
        val h = 360
        // Thin stripes, which any blur turns grey.
        val stripes = { x: Int, y: Int -> if ((x / 2 + y / 2) % 2 == 0) intArrayOf(800, 700, 600) else intArrayOf(200, 300, 400) }
        scene = stripes
        settings.film = Film.TiltShift
        settings.mini = Miniature(blur = 1f, top = 0.4f, bottom = 0.2f, fade = 0f, paint = 0f)
        fun off(out: Array<IntArray>, x: Int, y: Int) = (0..2).maxOf { abs(out[y * w + x][it] - stripes(x, y)[it]) }
        var out = draw(w, h, h)
        // Rows count from the bottom. No GPU hits the middle of a pixel exactly, which shows a little with stripes like these.
        for (y in 0 until h) for (x in 0 until w step 7) {
            val fromTop = 1f - (y + 0.5f) / h
            if (fromTop in 0.41f..0.79f) assertTrue("x=$x, y=$y should be sharp, but it's off by ${off(out, x, y)}", off(out, x, y) <= 12)
            else if (fromTop < 0.33f || fromTop > 0.87f) assertTrue("x=$x, y=$y should be blurry", off(out, x, y) > 120)
        }
        // It blurs light, so two halves come out brighter than halfway between their numbers.
        val even = out[5 * w + w / 2]
        assertTrue("blurry stripes came out as ${even.contentToString()}", even[0] in 580..625 && even[2] in 505..530)

        // Nothing at the top when that's off, and nothing on the "before" side.
        settings.mini = Miniature(blur = 1f, top = 0f, bottom = 0.2f, fade = 0f, paint = 0.6f)
        settings.split = 0.5f
        out = draw(w, h, h)
        for (y in 0 until h step 3) for (x in 0 until w / 2 - 1 step 7) assertTrue("before, x=$x, y=$y", off(out, x, y) <= 12)
        settings.split = 0f
        settings.mini = Miniature(blur = 1f, top = 0f, bottom = 0.2f, fade = 0f, paint = 0f)
        out = draw(w, h, h)
        for (x in 0 until w step 7) assertTrue("the top at $x", off(out, x, h - 2) <= 12)
    }

    @Test fun toyColours_leaveGreysAlone_andNeverGoFlat() {
        settings.film = Film.TiltShift
        settings.mini = Miniature(blur = 0f, paint = 1f)
        scene = { x, y -> if (y < 2) intArrayOf(x, x, x) else intArrayOf(x, x / 2, x / 4) }
        val out = draw(width, height, height)
        var last = -1
        var lastGreen = -1
        for (x in 0 until width) {
            val grey = out[x]
            assertTrue("grey $x became ${grey.contentToString()}", maxOf(grey[0], grey[1], grey[2]) - minOf(grey[0], grey[1], grey[2]) <= 2)
            assertTrue("grey $x is darker than the one before", grey[0] >= last - 1)
            last = grey[0]
            val (r, g, b) = out[3 * width + x]
            if (x in 200..900) assertTrue("colour $x became $r, $g, $b", r - b > x * 0.75f + 20 && g >= lastGreen - 1)
            if (x in 200..800) assertTrue("colour $x has nowhere left to go", r < 1023)
            lastGreen = g
        }
        assertEquals(0, out[0][0])
        assertEquals(1023, out[width - 1][0])
    }

    @Test fun stopMotion_holdsEachPicture() {
        settings.film = Film.TiltShift
        settings.mini = Miniature(blur = 0f, paint = 0f, steps = Steps.StopMotion)
        val shown = (0 until 30).map { frame ->
            scene = { _, _ -> intArrayOf(frame * 30, 500, 500) }
            timeUs = frame * 1_000_000L / 30
            draw(width, height, height)[0][0] / 30
        }
        assertEquals((0 until 30).map { it / 3 * 3 }, shown)
        // At twice the speed, each one stays for as long in the finished video, so for twice as much of the clip.
        settings.mini = Miniature(blur = 0f, paint = 0f, steps = Steps.StopMotion, speed = 2)
        shader.flush()
        assertEquals((0 until 30).map { it / 6 * 6 }, (0 until 30).map { frame ->
            scene = { _, _ -> intArrayOf(frame * 30, 500, 500) }
            timeUs = frame * 1_000_000L / 30
            draw(width, height, height)[0][0] / 30
        })
        // Going to another place in the clip never shows the old picture.
        shader.flush()
        scene = { _, _ -> intArrayOf(77, 500, 500) }
        assertEquals(77, draw(width, height, height)[0][0])
        timeUs = 0L
    }
}
