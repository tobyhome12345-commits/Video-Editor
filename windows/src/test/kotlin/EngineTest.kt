import com.skygrade.app.AppFolders
import com.skygrade.app.engine.*
import com.skygrade.app.grade.*
import com.skygrade.app.gyro.GyroReader
import com.skygrade.app.gyro.StabSettings
import com.skygrade.app.testLut
import com.skygrade.app.toCubeFile
import org.bytedeco.ffmpeg.avutil.AVFrame
import org.bytedeco.ffmpeg.global.avutil.*
import org.bytedeco.javacpp.ShortPointer
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlin.test.*

/** Checks the engine with the real FFmpeg, the real graphics and the Android app's test clips. */
class EngineTest {
    private val clips = File("../app/src/androidTest/assets")
    private fun clip(name: String) = File(clips, name)
    private val out = File("build/test-out").also { it.mkdirs() }
    private fun hash(file: File) = MessageDigest.getInstance("SHA-256").digest(file.readBytes()).toList()

    private fun info(width: Int, height: Int) = VideoInfo(width, height, 0, 1f, 30f, 173, "HEVC", 10, Transfer.Sdr, ColorMatrix.Bt709, false, 1000, false)
    private fun IntArray.channels(i: Int) = IntArray(3) { this[i] shr (10 * it) and 1023 }

    /** Squares of one colour each, so blending between pixels can't get in the way. */
    private val across = 40; private val down = 25; private val square = 8
    private val random = Random(7)
    private val colours = List(across * down) { FloatArray(3) { 0.03f + 0.94f * random.nextFloat() } }

    private fun patches(): AVFrame {
        val frame = av_frame_alloc().format(AV_PIX_FMT_YUV444P10LE).width(across * square).height(down * square)
        av_frame_get_buffer(frame, 0)
        val rows = List(3) { ShortPointer(frame.data(it)) }
        for (y in 0 until down * square) for (x in 0 until across * square) {
            val yuv = yuv(colours[y / square * across + x / square])
            for (n in 0..2) rows[n].put(y.toLong() * frame.linesize(n) / 2 + x, yuv[n].toShort())
        }
        return frame
    }

    private fun yuv(c: FloatArray): IntArray {
        val y = 0.2126f * c[0] + 0.7152f * c[1] + 0.0722f * c[2]
        return intArrayOf((64 + 876 * y).roundToInt(), (512 + 896 * (c[2] - y) / 1.8556f).roundToInt(), (512 + 896 * (c[0] - y) / 1.5748f).roundToInt())
    }

    /** The colour after it's been rounded to a video's own steps. */
    private fun rounded(c: FloatArray): FloatArray {
        val v = yuv(c)
        val y = (v[0] - 64) / 876f; val b = y + (v[1] - 512) / 896f * 1.8556f; val r = y + (v[2] - 512) / 896f * 1.5748f
        return floatArrayOf(r, (y - 0.2126f * r - 0.0722f * b) / 0.7152f, b).also { for (i in 0..2) it[i] = it[i].coerceIn(0f, 1f) }
    }

    @Test fun every_colour_is_the_same_as_on_the_phone() {
        val looks = listOf(
            null to Adjustments(), testLut(33) to Adjustments(), testLut(17) to Adjustments(strength = 0.4f), testLut(65) to Adjustments(exposure = 1.2f),
            testLut(33) to Adjustments(exposure = -1f, contrast = 0.3f), null to Adjustments(exposure = 2.5f, contrast = -0.5f, saturation = 0.8f),
            testLut(33) to Adjustments(0.7f, 0.4f, 0.5f, -0.6f),
        )
        GpuContext().use { gpu -> Painter(info(across * square, down * square)).use { painter ->
            println("Graphics: ${gpu.name}")
            val frame = patches()
            painter.load(frame)
            for ((lut, adjust) in looks) {
                painter.grade(GradeSettings().also { it.lut = lut; it.adjustments = adjust }, 0)
                val got = painter.peek()
                var worst = 0f; var sum = 0f
                for ((i, colour) in colours.withIndex()) {
                    val want = com.skygrade.app.grade(rounded(colour), lut, adjust)
                    // OpenGL counts rows from the bottom.
                    val have = got.channels(((down - 1 - i / across) * square + square / 2) * across * square + i % across * square + square / 2)
                    for (n in 0..2) abs(have[n] - want[n] * 1023).let { sum += it; worst = maxOf(worst, it) }
                }
                val average = sum / colours.size / 3
                println("LUT ${lut?.size}, $adjust: average $average, worst $worst of 1023")
                assertTrue(average < 0.8f, "Off by $average on average")
                assertTrue(worst < 4f, "Off by $worst")
            }
            ClipReader.free(frame)
        } }
    }

    /** What the preview shows for a file at a moment, in 10 bits. */
    private fun frames(file: File, look: GradeSettings, times: List<Long>): List<IntArray> = ClipReader.open(file, true).use { reader ->
        GpuContext().use { Painter(reader.info).use { painter ->
            times.map { us ->
                reader.seek(us)
                var frame: AVFrame? = null
                while (frame == null) frame = reader.next { it >= us - 1000 } ?: error("No frame at $us")
                painter.load(frame)
                painter.grade(look, frame.pts())
                ClipReader.free(frame)
                painter.peek()
            }
        } }
    }

    private fun difference(a: IntArray, b: IntArray): Float {
        assertEquals(a.size, b.size)
        var sum = 0L
        for (i in a.indices) for (n in 0..2) sum += abs((a[i] shr 10 * n and 1023) - (b[i] shr 10 * n and 1023))
        return sum / 3f / a.size
    }

    private fun export(clip: File, trim: Trim?, look: GradeSettings): Pair<SavedVideo, VideoInfo> {
        val info = ClipReader(clip, false).use { it.info }
        val before = hash(clip)
        val copy = GradeSettings().also { it.lut = look.lut; it.adjustments = look.adjustments; it.steady = look.steady }
        var last = 0f
        val saved = ClipExporter(clip, info, trim, copy).export(File(out, clip.nameWithoutExtension), "Test.mp4") { assertTrue(it >= last); last = it }
        assertEquals(1f, last)
        assertEquals(before, hash(clip), "The original changed!")
        assertTrue(File(out, clip.nameWithoutExtension).listFiles()!!.none { it.name.endsWith(".part") })
        println("${saved.encoder}: ${saved.file.length() / 1000} KB")
        return saved to ClipReader(saved.file, false).use { it.info }
    }

    @Test fun a_4k_10_bit_export_looks_like_the_preview() {
        val look = GradeSettings().also { it.lut = testLut(33); it.adjustments = Adjustments(0.8f, 0.4f, 0.1f, 0.1f) }
        val clip = clip("flight_dlog_4k.mp4")
        val (saved, info) = export(clip, Trim(1000, 1400), look)
        println(info)
        assertEquals(3840 to 2160, info.width to info.height)
        assertTrue(saved.tenBit && info.bits == 10 && info.codecName == "HEVC")
        assertTrue(info.hasAudio)
        assertEquals(400f, info.durationMs.toFloat(), 60f)
        val shift = 1_001_000L // the first frame at or after one second
        val (a, b) = frames(clip, look, listOf(shift, shift + 200_200))
        val (x, y) = frames(saved.file, GradeSettings(), listOf(0, 200_200))
        for ((p, q) in listOf(a to x, b to y)) difference(p, q).let { println("Preview and export differ by $it of 1023"); assertTrue(it < 6f, "Off by $it") }
        // Something that's one frame off, or not graded, would be much further away.
        assertTrue(difference(a, frames(clip, GradeSettings(), listOf(shift))[0]) > 30f)
    }

    @Test fun an_upright_video_stays_upright() {
        val look = GradeSettings().also { it.lut = testLut(17) }
        val (saved, info) = export(clip("portrait.mp4"), Trim(0, 500), look)
        assertEquals(1080 to 1920, info.shownWidth to info.shownHeight)
        assertEquals("H.264", info.codecName)
        difference(frames(clip("portrait.mp4"), look, listOf(0))[0], frames(saved.file, GradeSettings(), listOf(0))[0]).let { println("Differs by $it"); assertTrue(it < 8f) }
    }

    @Test fun stabilising_is_the_same_in_the_export() {
        val clip = clip("gopro_hero6.mp4")
        if (!clip.exists()) return println("SKIPPED: no gyro clip. Run tools/get_gyro_clip.sh")
        val gyro = GyroReader.read(clip)
        assertTrue(gyro.found, "No gyro data: ${gyro.problem}")
        assertEquals("GoPro HERO6 Black", gyro.camera)
        val stabiliser = gyro.stabiliser!!
        val lens = stabiliser.lenses("HERO6 Black 16:9 Wide NO-EIS").first()
        val result = stabiliser.configure(StabSettings(), lens.id)
        println("${lens.name}: zoom ${result.zoom}, ${result.problem}")
        assertNull(result.problem); assertFalse(result.needsLens)
        val steady = GradeSettings().also { it.steady = Steady(stabiliser, result.shader); it.strict = true }
        val (saved, info) = export(clip, Trim(2000, 3000), steady)
        assertTrue(info.hasAudio)
        val at = 2_002_000L
        val (a, b) = frames(clip, steady, listOf(at, at + 500_500))
        val (x, y) = frames(saved.file, GradeSettings(), listOf(0, 500_500))
        // Saving detailed footage always loses a little. Steadying mustn't make that any worse.
        val (plain, _) = export(clip, Trim(2000, 3000), GradeSettings())
        val (c, d) = frames(clip, GradeSettings(), listOf(at, at + 500_500))
        val (v, w) = frames(plain.file, GradeSettings(), listOf(0, 500_500))
        println("Differs by ${difference(a, x)} and ${difference(b, y)}, and without steadying by ${difference(c, v)} and ${difference(d, w)}")
        assertTrue(difference(a, x) < difference(c, v) + 2f && difference(b, y) < difference(d, w) + 2f)
        assertTrue(difference(a, frames(clip, GradeSettings(), listOf(at))[0]) > 40f, "It didn't do anything")
        stabiliser.close()
    }

    @Test fun every_test_clip_opens_or_says_why() {
        for (name in listOf("flight_dlog_4k.mp4", "flight_4k_8bit.mp4", "portrait.mp4", "prores.mov", "wide_gamut_tag.mp4")) ClipReader.open(clip(name), true).use { reader ->
            val frame = assertNotNull(reader.next())
            println("$name: ${reader.info.summary()}, graphics card: ${reader.onGraphicsCard}")
            ClipReader.free(frame)
        }
        fun kind(name: String) = assertFailsWith<MediaException> { ClipReader.open(clip(name), true).close() }.kind
        assertEquals(MediaException.Kind.NotAVideo, kind("broken.mp4"))
        assertEquals(MediaException.Kind.NoVideoTrack, kind("sound_only.mp4"))
        assertEquals(MediaException.Kind.Missing, kind("nope.mp4"))
    }

    @Test fun the_player_lands_on_exact_frames() {
        val seen = LinkedBlockingQueue<Long>()
        val errors = LinkedBlockingQueue<Exception>()
        val player = ClipPlayer(clip("flight_4k_8bit.mp4"), GradeSettings(), object : ClipPlayer.Events {
            override fun onInfo(player: ClipPlayer, info: VideoInfo, graphics: String) {}
            override fun onPicture(player: ClipPlayer, picture: Picture) { seen += player.shownUs }
            override fun onChange(player: ClipPlayer) {}
            override fun onError(player: ClipPlayer, error: Exception) { errors += error }
        }, 0, play = false)
        player.setView(640, 360)
        fun arrives(us: Long) {
            val until = System.nanoTime() + 15_000_000_000
            while (System.nanoTime() < until) if (abs((seen.poll(1, TimeUnit.SECONDS) ?: continue) - us) < 1500) return
            fail("Never got to $us, but to ${player.shownUs}. ${errors.peek()}")
        }
        val frame = ClipReader(clip("flight_4k_8bit.mp4"), false).use { it.frameUs }
        arrives(0)
        player.seekTo(frame * 40); arrives(frame * 40)
        player.step(true); arrives(frame * 41)
        player.step(false); arrives(frame * 40)
        player.step(false); player.step(false); arrives(frame * 38)
        player.close()
        assertTrue(errors.isEmpty())
    }

    @Test fun luts_are_kept_and_bad_ones_are_explained() {
        val folder = File(out, "luts").also { it.deleteRecursively() }
        val library = LutLibrary(folder)
        val lut = library.import("My look.cube", testLut(17).toCubeFile().inputStream())
        assertEquals(listOf("My look"), LutLibrary(folder).list().map { it.name })
        assertEquals(17, library.load(lut.id).size)
        assertFailsWith<LutException> { library.import("Holiday.mp4", clip("broken.mp4").inputStream()) }
        library.delete(lut.id)
        assertTrue(library.list().isEmpty())
        assertTrue(AppFolders.videos.path.isNotEmpty())
    }

    /** How long the sound is, and how often it swings from low to high in a second. Faint ringing at the cut doesn't count. */
    private fun sound(file: File, from: Long = 0): Pair<Float, Float> = SoundReader(file).use { reader ->
        reader.seek(from)
        var samples = 0; var crossings = 0; var last = 0
        while (true) {
            val (_, data) = reader.next() ?: break
            for (i in data.indices step 4) {
                val value = (data[i].toInt() and 255) or (data[i + 1].toInt() shl 8)
                if (value > 500 && last < 0) crossings++
                if (abs(value) > 500) last = value
                samples++
            }
        }
        samples / 48000f to crossings / (samples / 48000f)
    }

    @Test fun sound_survives_an_export() {
        val clip = File("src/test/resources/pcm.mov")
        assertEquals(440f, sound(clip).second, 5f)
        // This kind of sound can't go into an MP4 as it is.
        val (saved, info) = export(clip, Trim(500, 1500), GradeSettings())
        assertTrue(info.hasAudio)
        val (length, tone) = sound(saved.file)
        println("$length seconds at $tone Hz")
        assertEquals(1f, length, 0.08f); assertEquals(440f, tone, 8f)
        // And this kind is copied.
        val (copied, _) = export(File("src/test/resources/hlg.mp4"), Trim(500, 1500), GradeSettings())
        assertEquals(1f, sound(copied.file).first, 0.08f)
    }

    @Test fun hdr_stays_hdr_and_untouched() {
        val clip = File("src/test/resources/hlg.mp4")
        val look = GradeSettings().also { it.lut = testLut(17); it.adjustments = Adjustments(exposure = 2f) }
        val (saved, info) = export(clip, null, look)
        println(info)
        assertEquals(Transfer.Hlg, info.transfer); assertEquals(ColorMatrix.Bt2020, info.matrix); assertTrue(saved.tenBit)
        val plain = frames(clip, GradeSettings(), listOf(0))[0]
        assertEquals(0f, difference(plain, frames(clip, look, listOf(0))[0]))
        difference(plain, frames(saved.file, GradeSettings(), listOf(0))[0]).let { println("Differs by $it"); assertTrue(it < 12f) }
    }
}
