package com.skygrade.app

import android.content.pm.ActivityInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.skygrade.app.grade.CubeLut
import com.skygrade.app.grade.Film
import com.skygrade.app.grade.MiniTool
import com.skygrade.app.grade.Miniature
import com.skygrade.app.grade.Steps
import com.skygrade.app.grade.Tool
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Saying what a clip was filmed with, and the tools that go with each answer. */
@RunWith(AndroidJUnit4::class)
class FilmTest : DeviceTest() {

    private fun gone(text: String) {
        instrumentation.uiAutomation.clearCache()
        assertNull("$text shouldn't be here", device.findObject(By.text(text)))
    }

    /** Picks a clip and taps an answer, then holds still on one frame. */
    private fun choose(uri: Uri, film: Film) {
        vm { it.pick(uri) }
        find(By.text(film.label)).click()
        waitUntil("opening") { vm { it.state.value.uri != null } }
        val player = vm { it.player }
        waitUntil("first frame") { vm { !it.state.value.loading } }
        assertSame("something broke and it had to start again", player, vm { it.player })
        assertNull(vm { it.state.value.error })
        assertEquals(film, vm { it.state.value.film })
        vm { it.pause(); it.scrubTo(500); it.endScrub() }
        Thread.sleep(3000)
    }

    private fun warmAndEven() = vm { it.setAdjust(Tool.Warmth, 0.5f); it.setAdjust(Tool.Highlights, -0.6f); it.setAdjust(Tool.Shadows, 0.5f) }

    private fun builtIn(name: String) = CubeLut.parse(context.assets.open("luts-s24/$name.cube"))

    private fun assertLook(what: String, original: android.graphics.Bitmap, lut: CubeLut?, film: Film) {
        val look = vm { it.adjust.value }
        var error = 255.0
        // A LUT takes a moment to load on a slow emulator.
        val end = System.currentTimeMillis() + 20_000
        while (error >= 3.0 && System.currentTimeMillis() < end) {
            Thread.sleep(1000)
            error = difference(original, picture(), 0.02f, 0.98f) { grade(colour(it), lut, look, film.curve) }
        }
        assertTrue("$what: on-screen colours are off by $error of 255", error < 3.0)
    }

    @Test fun eachAnswer_getsItsOwnTools() {
        val clip = addToGallery("flight_4k_8bit.mp4")
        vm { it.pick(clip) }
        for (film in Film.entries) find(By.text(film.label))
        waitUntil("picture of the clip") { vm { it.picked.value?.still } != null }
        shot("60_choose")
        scenario.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
        waitUntil("landscape") { device.displayWidth > device.displayHeight }
        find(By.text("What kind of video is it?"))
        shot("61_choose_landscape")
        scenario.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
        waitUntil("portrait") { device.displayWidth < device.displayHeight }
        device.pressBack()
        find(By.text("Choose from gallery"))

        // Samsung Log: its own LUTs, ready to use, and nothing about gyro data.
        choose(clip, Film.SamsungLog)
        gone("Steady"); gone("Stabilise")
        waitUntil("built-in LUTs") { vm { v -> v.luts.value.library.map { it.name } } == listOf("S24 Natural", "S24 Vibrant", "S24 Soft", "S24 Golden") }
        setSplit(0f)
        val original = picture()
        find(By.text("S24 Natural")).click()
        waitUntil("LUT on") { vm { it.luts.value.active?.name } == "S24 Natural" }
        assertLook("LUT", original, builtIn("S24 Natural"), Film.SamsungLog)
        vm { it.setAdjust(Tool.Exposure, -0.7f); it.setAdjust(Tool.Contrast, 0.3f); it.setAdjust(Tool.Saturation, 0.4f) }
        assertLook("LUT and sliders", original, builtIn("S24 Natural"), Film.SamsungLog)
        warmAndEven()
        assertLook("warmth, highlights and shadows", original, builtIn("S24 Natural"), Film.SamsungLog)
        setSplit(0.5f)
        shot("62_s24")
        find(By.text("LUT library")).click()
        find(By.text("Made for S24 Ultra Log"))
        Thread.sleep(4000)
        shot("63_s24_library")
        assertNull("built-in LUTs can't be deleted", device.findObject(By.descStartsWith("Delete")))
        device.pressBack()
        waitUntil("sheet closed") { device.findObject(By.text("Import LUTs")) == null }
        val s24 = vm { it.adjust.value }
        find(By.desc("Close clip")).click()
        find(By.text("Choose from gallery"))

        // Normal video: only the sliders, starting fresh.
        choose(clip, Film.Normal)
        for (text in listOf("Steady", "LUTs", "LUT library", "No LUT", "Add my own")) gone(text)
        openTab("Colour")
        gone("Strength")
        assertFalse(vm { it.adjust.value.active })
        for (tool in Film.Normal.tools) { pickTool(tool); find(By.desc("${tool.label} slider")) }
        find(By.text("Trim"))
        setSplit(0f)
        vm { it.setAdjust(Tool.Exposure, 0.6f); it.setAdjust(Tool.Contrast, 0.3f); it.setAdjust(Tool.Saturation, 0.5f) }
        assertLook("sliders", original, null, Film.Normal)
        warmAndEven()
        assertLook("warmth, highlights and shadows", original, null, Film.Normal)
        setSplit(0.5f)
        shot("64_normal")
        find(By.desc("Close clip")).click()
        find(By.text("Choose from gallery"))

        // D-Log is how it always was, and Samsung Log is how it was left.
        choose(clip, Film.DLog)
        openTab("Steady"); find(By.text("No gyro data")); pickTool(Tool.Strength); openTab("LUTs")
        waitUntil("built-in LUTs") { vm { v -> v.luts.value.library.map { it.name } } == listOf("Vibrant", "Vibrant Soft", "Vibrant Golden") }
        setSplit(0f)
        find(By.text("Vibrant")).click()
        waitUntil("LUT on") { vm { it.luts.value.active?.name } == "Vibrant" }
        assertLook("drone LUT", original, CubeLut.parse(context.assets.open("luts-dlog/SkyGrade-Vibrant.cube")), Film.DLog)
        setSplit(0.5f)
        assertFalse(vm { it.adjust.value.active })
        shot("65_dlog")
        find(By.desc("Close clip")).click()
        choose(clip, Film.SamsungLog)
        waitUntil("same LUT as before") { vm { it.luts.value.active?.name } == "S24 Natural" }
        assertEquals(s24, vm { it.adjust.value })
    }

    /** Your own LUTs go next to the built-in ones, and stay with the kind of log you added them for. */
    @Test fun ownLuts_canStillBeAdded_forBothKinds() {
        val clip = addToGallery("portrait.mp4")
        for (film in listOf(Film.DLog, Film.SamsungLog)) {
            choose(clip, film)
            val built = if (film == Film.DLog) 3 else 4
            waitUntil("built-in LUTs") { vm { it.luts.value.library.size } == built }
            // The button is at the end of the row.
            val row = find(By.text("No LUT")).visibleBounds
            repeat(4) { device.swipe(device.displayWidth * 9 / 10, row.centerY(), device.displayWidth * 4 / 10, row.centerY(), 12); Thread.sleep(500) }
            find(By.text("Add my own"))
            shot("68_add_${film.name}")
            // One that was imported before it came with the app doesn't show up twice.
            val known = if (film == Film.DLog) "luts-dlog/SkyGrade-Vibrant-Soft.cube" else "luts-s24/S24 Soft.cube"
            val files = mapOf("My look ${film.name}.cube" to testLut(17).toCubeFile(), "Copy.cube" to context.assets.open(known).readBytes())
            vm { it.importLuts(files.map { (name, bytes) -> Uri.fromFile(java.io.File(context.cacheDir, name).apply { writeBytes(bytes) }) }) }
            waitUntil("imported") { vm { !it.luts.value.busy && it.luts.value.active != null } }
            assertNull(vm { it.luts.value.problem })
            assertEquals(listOf("My look ${film.name}"), vm { v -> v.luts.value.library.drop(built).map { it.name } })
            assertTrue(vm { it.luts.value.active!!.builtIn })
            find(By.desc("Close clip")).click()
            find(By.text("Choose from gallery"))
        }
    }

    /** Phones may label log clips like the HDR videos they make. The LUTs still need what's really in the file. */
    @Test fun samsungLogWithAnHdrLabel_isLeftAsItWasFilmed() {
        choose(addToGallery("wide_gamut_tag.mp4"), Film.SamsungLog)
        setSplit(0f)
        val plain = picture()
        find(By.desc("Close clip")).click()
        val clip = addToGallery("hdr_label.mp4")
        choose(clip, Film.SamsungLog)
        assertFalse(vm { it.state.value.hdr })
        val labelled = picture()
        val error = difference(plain, labelled, 0.02f, 0.98f)
        assertTrue("the label changed the colours by $error of 255", error < 2.0)
        vm { v -> v.selectLut(v.luts.value.library.first { it.name == "S24 Vibrant" }) }
        waitUntil("LUT on") { vm { it.luts.value.active != null } }
        assertLook("LUT", labelled, builtIn("S24 Vibrant"), Film.SamsungLog)

        vm { it.startExport() }
        waitUntil("export finished", 200_000) { vm { it.export.value !is ExportState.Running } }
        val saved = (vm { it.export.value } as ExportState.Done).video
        added += saved
        val extractor = MediaExtractor().apply { setDataSource(context, saved, null) }
        val format = (0 until extractor.trackCount).map(extractor::getTrackFormat).first { it.getString(MediaFormat.KEY_MIME)!!.startsWith("video") }
        extractor.release()
        val label = format.getInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
        assertEquals("the graded video is a normal one", MediaFormat.COLOR_TRANSFER_SDR_VIDEO, label)
        val frame = MediaMetadataRetriever().use { it.setDataSource(context, saved); it.getFrameAtTime(500_000, MediaMetadataRetriever.OPTION_CLOSEST)!! }
        save("66_exported_s24", frame)
        vm { it.dismissExport() }
        waitUntilNotBlack()
        shot("67_same_on_screen")
        find(By.desc("Close clip")).click()

        // The label doesn't rub off on the next clip.
        choose(addToGallery("flight_4k_8bit.mp4"), Film.DLog)
        val next = picture()
        vm { v -> v.selectLut(v.luts.value.library.first { it.name == "Vibrant" }) }
        waitUntil("LUT on") { vm { it.luts.value.active != null } }
        assertLook("LUT on the next clip", next, CubeLut.parse(context.assets.open("luts-dlog/SkyGrade-Vibrant.cube")), Film.DLog)
        find(By.desc("Close clip")).click()

        // As any other clip, the label counts. Emulators can't show HDR, so this is as far as it goes.
        vm { it.pick(clip) }
        find(By.text(Film.Normal.label)).click()
        waitUntil("noticed that it's HDR") { vm { it.state.value.hdr } }
    }

    @Test fun tiltShift_looksTheSameInTheSavedVideo() {
        val clip = addToGallery("gopro_hero6.mp4")
        choose(clip, Film.TiltShift)
        assertEquals("it starts out as a miniature", Miniature(), vm { it.mini.value })
        for (text in listOf("Steady", "LUTs")) gone(text)
        shot("71_tilt_shift")
        val both = picture()
        vm { it.setSplit(1f) }
        waitForPicture("before on both sides") { difference(both, it, 0.55f, 0.98f) > 3 }
        val original = picture()
        vm { it.setSplit(0f) }
        waitForPicture("after on both sides") { difference(original, it, 0.02f, 0.45f) > 3 }

        // Drag a line with a finger, in both directions.
        for ((line, tool) in listOf("Top" to MiniTool.Top, "Bottom" to MiniTool.Bottom)) {
            val was = vm { it.mini.value[tool] }
            val grip = find(By.desc("$line blur line")).visibleCenter
            device.swipe(grip.x, grip.y, grip.x, grip.y + 60, 20)
            waitUntil("$line moved") { vm { it.mini.value[tool] } != was }
            val now = vm { it.mini.value[tool] }
            assertTrue("$line went from $was to $now", if (line == "Top") now > was else now < was)
        }
        assertTrue("dragging a line hid the controls", device.hasObject(By.text("Export")))
        for (tool in MiniTool.entries) {
            find(By.text(tool.label)).click()
            find(By.desc(if (tool == MiniTool.Paint) "Toy colour" + " slider" else "Tilt-shift ${tool.label.lowercase()} slider"))
        }
        find(By.text("Stop motion")).click()
        waitUntil("stop motion") { vm { it.mini.value.steps } == Steps.StopMotion }
        find(By.text("2×")).click()
        waitUntil("twice as fast") { vm { it.mini.value.speed == 2 && it.player.playbackParameters.speed == 2f } }
        // A jump right after a change has to show the new place. It used to get stuck on the old picture.
        for ((i, ms) in listOf(3000L, 1000L, 5000L, 2000L).withIndex()) {
            val before = picture()
            vm { it.setMini(it.mini.value.copy(blur = 0.5f + i % 2 * 0.05f)); it.setMini(it.mini.value.copy(paint = 0.5f + i % 2 * 0.05f)); it.scrubTo(ms); it.endScrub() }
            waitForPicture("the picture at $ms ms") { difference(before, it, 0.1f, 0.9f) > 12 }
        }
        // The start of one of stop motion's pictures, so the preview is on the same one as the saved video.
        vm { it.setMini(it.mini.value.copy(blur = 0.9f, angle = 8f, paint = 0.8f)); it.scrubTo(834); it.endScrub() }
        Thread.sleep(4000)
        shot("72_tilt_shift_after")
        val preview = picture()
        vm { it.trimTo(500, 2000, true); it.endScrub(); it.startExport() }
        waitUntil("export finished", 300_000) { vm { it.export.value !is ExportState.Running } }
        val saved = (vm { it.export.value } as ExportState.Done).video
        added += saved
        fun length(video: Uri) = MediaExtractor().run {
            setDataSource(context, video, null)
            selectTrack((0 until trackCount).first { getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("video/") })
            val times = ArrayList<Long>()
            while (sampleTime >= 0) { times.add(sampleTime); advance() }
            release()
            times.maxOf { it } to times.size
        }
        val (us, frames) = length(saved)
        val (allUs, allFrames) = length(clip)
        val rate = (allFrames - 1) * 1e6 / allUs
        assertEquals("1.5 seconds at twice the speed", 750_000.0, us + 1e6 / rate, 80_000.0)
        assertEquals("as many frames each second as before", rate, (frames - 1) * 1e6 / us, rate * 0.05)
        val (name, now) = MediaMetadataRetriever().use {
            it.setDataSource(context, saved)
            context.contentResolver.query(saved, arrayOf("_display_name"), null, null, null)!!.use { c -> c.moveToFirst(); c.getString(0) } to
                it.getFrameAtTime(200_000, MediaMetadataRetriever.OPTION_CLOSEST)!!
        }
        assertTrue(name, name.endsWith("_TiltShift.mp4"))
        save("73_tilt_shift_saved", now)
        // The same part of it that picture() gives.
        val part = android.graphics.Bitmap.createBitmap(now, 0, (now.height - now.width / 2) / 2, now.width, now.width / 2)
        val error = difference(android.graphics.Bitmap.createScaledBitmap(part, preview.width, preview.height, true), preview, 0f, 1f)
        assertTrue("the saved picture is off by $error of 255", error < 8.0)
    }
}
