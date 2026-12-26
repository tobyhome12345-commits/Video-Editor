package com.skygrade.app

import android.content.ContentResolver
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.content.pm.ActivityInfo
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.skygrade.app.grade.BarSize
import com.skygrade.app.grade.BarStyle
import com.skygrade.app.grade.Border
import com.skygrade.app.grade.BorderStyle
import com.skygrade.app.grade.CubeLut
import com.skygrade.app.grade.FilmBars
import com.skygrade.app.grade.Hue
import com.skygrade.app.grade.HuePart
import com.skygrade.app.grade.TitleFont
import com.skygrade.app.grade.TitlePlace
import com.skygrade.app.grade.Tool
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

/** Trims with a finger, exports, then opens the saved file and checks what's really in it. */
@RunWith(AndroidJUnit4::class)
class ExportTest : DeviceTest() {

    private class Track(val format: MediaFormat, val samples: Int)

    private fun tracks(uri: Uri): Map<String, Track> {
        val extractor = MediaExtractor().apply { setDataSource(context, uri, null) }
        val found = (0 until extractor.trackCount).associate { i ->
            val format = extractor.getTrackFormat(i)
            extractor.selectTrack(i)
            extractor.seekTo(0, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
            var n = 0
            while (extractor.sampleTrackIndex >= 0) { n++; extractor.advance() }
            extractor.unselectTrack(i)
            format.getString(MediaFormat.KEY_MIME)!!.substringBefore('/') to Track(format, n)
        }
        extractor.release()
        return found
    }

    private fun frame(uri: Uri, ms: Long) = MediaMetadataRetriever().use {
        it.setDataSource(context, uri)
        it.getFrameAtTime(ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST)!!
    }

    private fun duration(uri: Uri) = MediaMetadataRetriever().use {
        it.setDataSource(context, uri)
        it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
    }

    private fun waitForExport(): ExportState {
        waitUntil("export finished", 300_000) { vm { it.export.value !is ExportState.Running } }
        return vm { it.export.value }!!.also {
            if (it is ExportState.Done) added += it.video
            if (it is ExportState.AllDone) for (clip in it.clips) (clip.state as? BatchClip.State.Saved)?.let { one -> added.add(one.video) }
        }
    }

    /** Every video of ours in the album, finished or not. */
    private fun albumSize() = context.contentResolver.query(
        MediaStore.Video.Media.EXTERNAL_CONTENT_URI, arrayOf("_id"), Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION, "relative_path LIKE 'Movies/SkyGrade/%'")
            putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
        }, null)!!.use { it.count }

    @Test fun trimAndExport_keepsSizeRateAndSound_andMatchesTheLook() {
        val source = addToGallery("portrait.mp4")
        val before = hash(source)
        openAndWait(source)
        val file = instrumentation.context.assets.open("SkyGrade-Starter.cube").readBytes()
        vm { it.importLuts(listOf(Uri.fromFile(File(context.cacheDir, "SkyGrade-Starter.cube").apply { writeBytes(file) }))) }
        waitUntil("LUT on") { vm { !it.luts.value.busy && it.luts.value.active != null } }
        vm { it.setAdjust(Tool.Exposure, 0.5f); it.setAdjust(Tool.Contrast, 0.3f); it.setAdjust(Tool.Saturation, 0.2f)
            it.setMix(Hue.Green, HuePart.Richness, 0.6f); it.setMix(Hue.Blue, HuePart.Brightness, -0.4f) }

        find(By.text("Trim")).click()
        val bar = find(By.desc("Trim slider")).visibleBounds
        fun x(f: Float) = (bar.left + bar.width() * (0.03f + 0.94f * f)).toInt()
        device.drag(x(0f), bar.centerY(), x(0.3f), bar.centerY(), 40)
        device.drag(x(1f), bar.centerY(), x(0.8f), bar.centerY(), 40)
        Thread.sleep(1500)
        val trim = vm { it.trim.value }!!
        val whole = vm { it.state.value.durationMs }
        assertTrue("$trim of $whole", abs(trim.start - whole * 0.3) < 300 && abs(trim.end - whole * 0.8) < 300)
        shot("30_trim")

        // The preview starts and stops where the export will.
        find(By.desc("Play")).click()
        find(By.desc("Replay"), 60_000)
        val stopped = vm { it.player.currentPosition }
        assertTrue("stopped at $stopped, not ${trim.end}", stopped in trim.end..trim.end + 500)

        waitUntilNotBlack()
        find(By.text("Export")).click()
        find(By.text("Exporting your video"))
        waitUntil("some progress", 120_000) { vm { (it.export.value as? ExportState.Running)?.progress ?: 1f } > 0.05f }
        shot("31_exporting")
        val saved = (waitForExport() as ExportState.Done).video
        find(By.text("Saved to your gallery"))
        shot("32_saved")

        val old = tracks(source)
        val new = tracks(saved)
        val video = new.getValue("video")
        assertEquals(setOf(1080, 1920), setOf(video.format.getInteger(MediaFormat.KEY_WIDTH), video.format.getInteger(MediaFormat.KEY_HEIGHT)))
        val expectedFrames = trim.length * 29.97 / 1000
        // This clip stores some frames after later ones they depend on (B-frames), and Media3 stops reading at the first
        // frame past the end, so up to 2 can be missing there. One more for where the trim falls between two frames.
        assertTrue("${video.samples} frames, expected $expectedFrames", expectedFrames - video.samples in -1.0..3.0)
        assertTrue("length ${duration(saved)}, expected ${trim.length}", abs(duration(saved) - trim.length) < 120)
        assertEquals(old.getValue("audio").format.getString(MediaFormat.KEY_MIME), new.getValue("audio").format.getString(MediaFormat.KEY_MIME))
        for (key in listOf(MediaFormat.KEY_SAMPLE_RATE, MediaFormat.KEY_CHANNEL_COUNT))
            assertEquals(old.getValue("audio").format.getInteger(key), new.getValue("audio").format.getInteger(key))

        // Same frame from both files: the saved one must be the original plus the look on screen.
        val lut = CubeLut.parse(file.inputStream())
        val look = vm { it.adjust.value }
        val was = frame(source, trim.start + 500)
        val now = frame(saved, 500)
        assertEquals(was.width to was.height, now.width to now.height)
        val error = difference(was, now, 0f, 1f) { grade(colour(it), lut, look) }
        android.util.Log.i("SkyGradeTest", "export colour error $error, frames ${video.samples}, $trim")
        save("33_exported_frame", now)
        assertTrue("exported colours are off by $error of 255", error < 6.0)
        assertEquals("the original file must never change", before, hash(source))

        // Editing carries on afterwards, and cancelling leaves nothing behind.
        find(By.text("Keep editing")).click()
        waitUntilNotBlack()
        shot("35_back_to_editing")
        val album = albumSize()
        find(By.text("Export")).click()
        find(By.text("Cancel")).click()
        waitUntil("cancelled") { vm { it.export.value == null } }
        waitUntil("unfinished file removed") { albumSize() == album }

        // Also when it's cancelled while the file is only just being made.
        for (wait in listOf(0L, 5L, 20L, 60L)) {
            vm { it.startExport() }
            Thread.sleep(wait)
            vm { it.cancelExport() }
            waitUntil("cancelled after $wait ms") { vm { it.export.value == null } }
            waitUntil("nothing left after $wait ms") { albumSize() == album }
        }
    }

    /** Two good clips, one that's HDR, one that's broken, and one that was picked twice. */
    @Test fun severalClips_getTheSameLook_andABadOneDoesntStopTheRest() {
        val first = addToGallery("portrait.mp4")
        val second = addToGallery("wide_gamut_tag.mp4")
        val before = hash(first) to hash(second)
        openAndWait(first)
        vm { it.setAdjust(Tool.Exposure, 0.4f); it.setAdjust(Tool.Saturation, 0.3f); it.trimTo(500, 1500, true); it.trimTo(500, 1500, false) }
        find(By.desc("Export lots of clips")).click()
        find(By.text("Choose more clips"))
        shot("39_batch_start")
        vm { it.addToBatch(listOf(second, addToGallery("hdr_label.mp4"), copyToApp("broken.mp4"), copyToApp("portrait.mp4"))) }
        fun ready() = vm { it.export.value } as ExportState.Ready
        waitUntil("clips read") { ready().clips.run { size == 4 && all { it.ready } } }
        assertEquals("HDR", (ready().clips[2].state as BatchClip.State.Failed).error.code)
        assertTrue("${ready().clips[3]}", ready().clips[3].state is BatchClip.State.Failed)
        assertTrue("room for ${ready()}", ready().free > ready().clips.sumOf { it.space } && ready().clips[1].space > 0)
        shot("40_batch_ready")

        find(By.text("Export 2 clips")).click()
        find(By.text("Exporting clip 1 of 2"), 5_000)
        shot("41_batch_exporting")
        val clips = (waitForExport() as ExportState.AllDone).clips
        find(By.text("2 of 4 videos saved"))
        shot("42_batch_saved")
        val saved = clips.take(2).map { (it.state as BatchClip.State.Saved).video }
        assertTrue("trimmed to ${duration(saved[0])}", abs(duration(saved[0]) - 1000) < 120)
        assertTrue("not trimmed: ${duration(saved[1])}", abs(duration(saved[1]) - duration(second)) < 120)
        val look = vm { it.adjust.value }
        listOf(first, second).forEachIndexed { i, source ->
            val was = frame(source, if (i == 0) 1000 else 500)
            val now = frame(saved[i], 500)
            assertEquals(was.width to was.height, now.width to now.height)
            val error = difference(was, now, 0f, 1f) { grade(colour(it), null, look) }
            assertTrue("colours of clip ${i + 1} are off by $error of 255", error < 6.0)
        }
        assertEquals("the original files must never change", before, hash(first) to hash(second))

        // Stopping halfway keeps what's finished.
        find(By.text("Keep editing")).click()
        waitUntilNotBlack()
        val album = albumSize()
        vm { it.openBatch(); it.addToBatch(listOf(second)) }
        waitUntil("clips read again") { ready().clips.all { it.ready } }
        vm { it.startBatch() }
        waitUntil("on to the second", 120_000) { vm { (it.export.value as? ExportState.Running)?.at } == 2 }
        vm { it.cancelExport() }
        waitForExport()
        find(By.text("1 of 2 videos saved"))
        waitUntil("only the finished one is there") { albumSize() == album + 1 }
    }

    @Test fun filmBars_lookRight_andACropMakesTheVideoWider() {
        openAndWait(addToGallery("flight_4k_8bit.mp4"))
        val original = picture()
        openTab("Frame")
        // Only the top 8% of what picture() sees is a bar, on both sides of the before/after line.
        fun bar() = picture().let { p -> listOf(0.25f, 0.75f).map { colour(p.getPixel((p.width * it).toInt(), p.height * 3 / 100))[1] } }
        find(By.text("Cinema")).click()
        waitUntil("a size turns the bars on") { vm { it.bars.value } == FilmBars(BarStyle.Crop, BarSize.Cinema) }
        for (style in BarStyle.entries) if (style != BarStyle.Off) {
            find(By.text(style.label)).click()
            waitForPicture("$style bars") { if (style == BarStyle.White) bar().min() > 0.95f else bar().max() < 0.2f }
            shot("36_bars_${style.name}")
            // Soft ones reach a bit into it, on purpose.
            if (style != BarStyle.Soft) assertTrue("$style changed the picture", difference(original, picture(), 0.02f, 0.98f) < 1.5)
        }
        find(By.text("Ultra")).click()
        waitUntil("Ultra") { vm { it.bars.value } == FilmBars(BarStyle.Glass, BarSize.Ultra) }
        scenario.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
        waitUntil("landscape") { device.displayWidth > device.displayHeight }
        find(By.text("White")).click()
        waitUntil("White") { vm { it.bars.value.style } == BarStyle.White }
        Thread.sleep(1500)
        shot("37_bars_landscape")
        scenario.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
        waitUntil("portrait") { device.displayWidth < device.displayHeight }
        find(By.text("Off")).click()
        waitForPicture("bars gone") { bar().min() > 0.2f }

        // An upright clip gets bars that are as big a part of it.
        val source = addToGallery("portrait.mp4")
        openAndWait(source)
        openTab("Frame")
        find(By.text("Crop")).click()
        find(By.text("Cinema")).click()
        vm { it.trimTo(500, 2000, true); it.startExport() }
        val saved = (waitForExport() as ExportState.Done).video
        find(By.textContains("The top and bottom are cropped off."))
        val was = frame(source, 1000)
        val now = frame(saved, 500)
        assertEquals(1080 to 1432, now.width to now.height)
        save("38_cropped", now)
        val same = android.graphics.Bitmap.createBitmap(was, 0, (1920 - 1432) / 2, 1080, 1432)
        val error = difference(same, now, 0f, 1f)
        assertTrue("the cropped picture is off by $error of 255", error < 6.0)
    }

    /** With real key presses, because the keyboard has to be ready as soon as the sheet with [something] on it opens. */
    private fun type(something: String, words: String) {
        find(By.text(something))
        Thread.sleep(2500)
        device.executeShellCommand("input text $words")
    }

    @Test fun bordersAndTitles_areTheSameInTheSavedVideo() {
        val source = addToGallery("gopro_hero6.mp4")
        openAndWait(source)
        val original = picture()
        openTab("Frame")
        find(By.text("Cinema")).click()
        find(By.text("White")).click()
        find(By.text("Border")).click()
        find(By.desc("Photo print")).click()
        find(By.text("Add words")).click()
        type("Words on the border", "best%sday%sever")
        waitUntil("typed") { vm { it.border.value.text } == "best day ever" }
        shot("39_writing_on_a_border")
        find(By.text("Done")).click()
        waitUntil("words on the border") { vm { it.border.value } == Border(BorderStyle.Print, text = "best day ever") }
        waitUntil("the sheet is gone") { !device.hasObject(By.text("Done")) }
        find(By.text("Title")).click()
        find(By.text("Add a title")).click()
        type("Classic", "Belfast")
        device.pressEnter()
        device.executeShellCommand("input text from%sabove")
        waitUntil("typed") { vm { it.title.value.text } == "Belfast\nfrom above" }
        find(By.text("Classic")).click()
        shot("39_writing_a_title")
        find(By.text("Done")).click()
        waitUntil("the sheet is gone") { !device.hasObject(By.text("Done")) }
        find(By.text("Top")).click()
        waitUntil("at the top") { vm { it.title.value.place } == TitlePlace.Top }
        find(By.text("Bottom")).click()
        find(By.text("Start")).click()
        waitUntil("the title") { vm { it.title.value.run { text == "Belfast\nfrom above" && font == TitleFont.Classic && place == TitlePlace.Bottom } } }
        find(By.text("First 4 seconds"))
        vm { it.pause(); it.setSplit(0f); it.scrubTo(1500); it.endScrub() }
        waitForPicture("something new") { difference(original, it, 0f, 1f) > 10 }
        Thread.sleep(2000)
        shot("39_border_and_title")
        val preview = picture()
        vm { it.startExport() }
        val now = frame((waitForExport() as ExportState.Done).video, 1500)
        save("40_border_and_title_saved", now)
        // The same part of it that picture() gives.
        val part = android.graphics.Bitmap.createBitmap(now, 0, (now.height - now.width / 2) / 2, now.width, now.width / 2)
        val error = difference(android.graphics.Bitmap.createScaledBitmap(part, preview.width, preview.height, true), preview, 0f, 1f)
        assertTrue("the saved picture is off by $error of 255", error < 8.0)
    }

    @Test fun otherClips_exportAtFullSize_orSayWhyNot() {
        openAndWait(addToGallery("wide_gamut_tag.mp4"))
        vm { it.startExport() }
        val small = tracks((waitForExport() as ExportState.Done).video).getValue("video").format
        assertEquals(1280 to 720, small.getInteger(MediaFormat.KEY_WIDTH) to small.getInteger(MediaFormat.KEY_HEIGHT))
        vm { it.dismissExport() }

        // Emulators can't save 4K. The app must then refuse, never shrink the video.
        openAndWait(addToGallery("flight_4k_8bit.mp4"))
        vm { it.startExport() }
        when (val result = waitForExport()) {
            is ExportState.Done -> assertEquals(3840, tracks(result.video).getValue("video").format.getInteger(MediaFormat.KEY_WIDTH))
            else -> find(By.text("This phone can't save this size"))
        }
        shot("34_4k_result")
    }
}
