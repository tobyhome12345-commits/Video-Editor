package com.skygrade.app

import android.content.ContentValues
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.skygrade.app.grade.CubeLut
import androidx.media3.common.Player
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** The LUT library, the live preview and the before/after slider, on real frames on the real screen. */
@RunWith(AndroidJUnit4::class)
class LutTest : DeviceTest() {

    private fun lutFile(size: Int, name: String) =
        Uri.fromFile(File(context.cacheDir, name).apply { writeBytes(testLut(size).toCubeFile()) })

    private fun importAll(vararg files: Uri) {
        vm { it.importLuts(files.toList()) }
        waitUntil("LUTs imported") { vm { !it.luts.value.busy } }
    }

    private fun lutError(before: Bitmap, after: Bitmap, lut: CubeLut) =
        difference(before, after, 0.02f, 0.98f) { p -> colour(p).let { lut.lookUp(it[0], it[1], it[2]) } }

    private fun assertLutIsExactOnScreen(before: Bitmap, after: Bitmap, lut: CubeLut) {
        val error = lutError(before, after, lut)
        if (error >= 3.0) {
            save("FAILED_original", before)
            save("FAILED_graded", after)
        }
        assertTrue("on-screen colours are off by $error of 255", error < 3.0)
    }

    @Test fun importFromFiles_compareByFinger_andSwitchLooks() {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, "SkyGrade-Starter.cube")
            put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
        }
        val download = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)!!
        added += download
        val bytes = instrumentation.context.assets.open("SkyGrade-Starter.cube").readBytes()
        context.contentResolver.openOutputStream(download)!!.use { it.write(bytes) }

        openAndWait(addToGallery("flight_4k_8bit.mp4"))
        find(By.text("LUT library")).click()
        find(By.text("Import LUTs")).click()
        find(By.textContains("SkyGrade-Starter")).click()
        device.wait(Until.findObject(By.text("Select")), 3_000)?.click()
        waitUntil("starter LUT active") { vm { it.luts.value.active?.name } == "SkyGrade-Starter" }
        device.pressBack()
        waitUntil("sheet closed") { device.findObject(By.text("Import LUTs")) == null }
        find(By.text("SkyGrade-Starter"))
        find(By.desc("Before and after slider"))
        shot("10_before_after")

        // The clip is paused, so this also proves a still frame updates live.
        val half = picture()
        setSplit(1f)
        val original = picture()
        setSplit(0.5f)
        assertTrue("left side stays original", difference(original, half, 0.02f, 0.46f) < 1.5)
        assertTrue("right side is graded", difference(original, half, 0.54f, 0.98f) > 15)

        // Drag the line with a finger, a long way to the right.
        val handle = find(By.desc("Before and after slider")).visibleCenter
        device.drag(handle.x, handle.y, (device.displayWidth * 0.85f).toInt(), handle.y, 40)
        Thread.sleep(1200)
        assertEquals(0.85f, vm { it.split.value }, 0.04f)
        val dragged = picture()
        assertTrue("dragging uncovers the original", difference(original, dragged, 0.02f, 0.8f) < 1.5)
        shot("11_dragged")

        setSplit(0f)
        val starter = CubeLut.parse(bytes.inputStream())
        assertLutIsExactOnScreen(original, picture(), starter)
        shot("12_all_after")

        vm { it.selectLut(null) }
        Thread.sleep(1200)
        assertTrue("back to the original", difference(original, picture(), 0.02f, 0.98f) < 1.5)
    }

    @Test fun previews_showEachLook_beforePickingIt() {
        importAll(*instrumentation.context.assets.list("")!!.filter { it.endsWith(".cube") }.map { name ->
            Uri.fromFile(File(context.cacheDir, name).apply { writeBytes(instrumentation.context.assets.open(name).readBytes()) })
        }.toTypedArray(), lutFile(17, "Odd 17.cube"))
        openAndWait(addToGallery("flight_4k_8bit.mp4"))
        vm { it.selectLut(null) }
        val previews = vm { it.previews }
        val odd = vm { v -> v.luts.value.library.first { it.size == 17 } }
        // Freshly made, as another test may have left a slightly compressed copy of this one.
        previews.delete(odd)
        val (plain, looked) = kotlinx.coroutines.runBlocking { previews.load(null)!! to previews.load(odd)!! }
        var off = 0f
        for (x in 5 until plain.width step 53) for (y in 5 until plain.height step 31) {
            val want = colour(plain.getPixel(x, y)).let { testLut(17).lookUp(it[0], it[1], it[2]) }
            val got = colour(looked.getPixel(x, y))
            for (c in 0..2) off = maxOf(off, kotlin.math.abs(want[c] - got[c]))
        }
        assertTrue("preview is off by $off", off < 0.01f)
        waitUntil("preview on screen") { vm { v -> previews.readyNow(v.luts.value.library.first()) } != null }
        Thread.sleep(1000)
        shot("16_preview_cards")
        assertNull("only looking so far", vm { it.luts.value.active })
        find(By.text("LUT library")).click()
        find(By.text("Straight from the camera"))
        // The rest are further down, and only made once they're scrolled to.
        waitUntil("previews in the library") { vm { v -> v.luts.value.library.take(3).all { previews.readyNow(it) != null } } }
        Thread.sleep(1000)
        shot("17_preview_library")
        find(By.text("Vibrant")).click()
        waitUntil("picked") { vm { it.luts.value.active?.name } == "Vibrant" }
        device.pressBack()
        waitUntil("sheet closed") { device.findObject(By.text("Import LUTs")) == null }
        Thread.sleep(2500)
        shot("18_preview_picked")
    }

    @Test fun allThreeSizes_areExactOnScreen_andSavedForNextTime() {
        importAll(lutFile(17, "Sunset 17.cube"), lutFile(33, "Forest 33.cube"), lutFile(65, "Ocean 65.cube"))
        openAndWait(addToGallery("flight_4k_8bit.mp4"))
        setSplit(1f)
        val original = picture()
        setSplit(0f)
        for (size in listOf(17, 33, 65)) {
            vm { v -> v.selectLut(v.luts.value.library.first { !it.builtIn && it.size == size }) }
            // Big LUTs take a moment to load on a slow emulator.
            val lut = testLut(size)
            val end = System.currentTimeMillis() + 15_000
            while (lutError(original, picture(), lut) >= 3.0 && System.currentTimeMillis() < end) Thread.sleep(300)
            assertLutIsExactOnScreen(original, picture(), lut)
        }

        find(By.text("LUT library")).click()
        find(By.text("Import LUTs"))
        shot("13_library")
        find(By.desc("Delete Forest 33")).click()
        find(By.text("Delete")).click()
        waitUntil("deleted") { vm { v -> v.luts.value.library.count { !it.builtIn } } == 2 }

        // A fresh start finds the same library.
        scenario.close()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        waitUntil("library reloaded") { vm { v -> v.luts.value.library.filter { !it.builtIn }.map { it.name } } == listOf("Ocean 65", "Sunset 17") }
    }

    @Test fun lutStaysOn_whilePlaying_scrubbing_andInLandscape() {
        importAll(Uri.fromFile(File(context.cacheDir, "Starter.cube").apply {
            writeBytes(instrumentation.context.assets.open("SkyGrade-Starter.cube").readBytes())
        }))
        openAndWait(addToGallery("flight_4k_8bit.mp4"))
        setSplit(0.5f)
        vm { it.player.play() }
        waitUntil("plays with a LUT") { vm { it.player.currentPosition } > 1_500 }
        vm { it.setSplit(0.4f) }
        waitUntil("reaches the end") { vm { it.state.value.ended } }
        assertNull(vm { it.state.value.error })

        // The last frame can still be changed.
        setSplit(1f)
        val original = picture()
        setSplit(0f)
        val last = picture()
        assertTrue(difference(original, last, 0.02f, 0.98f) > 15)

        // If the video pipeline breaks, the app quietly starts again from the same spot with the same look.
        vm { it.pause(); it.scrubTo(2_000); it.endScrub() }
        Thread.sleep(1500)
        // Wait for the new frame itself, as the last one stays on a slow emulator's screen for a while.
        waitForPicture("graded frame at 2 seconds") { difference(original, it, 0.02f, 0.98f) > 15 && difference(last, it) > 1.5 }
        Thread.sleep(500)
        val whole = picture()
        val broken = vm { it.player }
        vm { it.player.createMessage { _, _ -> throw IllegalStateException("Test glitch") }.send() }
        waitUntil("restarts itself") { vm { it.player !== broken && it.player.playbackState == Player.STATE_READY && !it.state.value.loading } }
        assertNull(vm { it.state.value.error })
        // Showing the picture again nudges the clock by a millisecond.
        assertTrue(vm { it.player.currentPosition } in 2_000L..2_001L)
        waitForPicture("same picture after the restart") { difference(whole, it, 0.02f, 0.98f) < 1.5 }

        // A tap on Play isn't forgotten, even if the player breaks at that very moment.
        vm {
            it.player.createMessage { _, _ -> throw IllegalStateException("Test glitch") }.send()
            it.togglePlay()
        }
        waitUntil("plays after a restart") { vm { it.player.isPlaying && it.player.currentPosition > 2_200 } }
        vm { it.pause() }

        vm { it.scrubTo(1_000); it.scrubTo(3_000); it.endScrub(); it.setSplit(0.5f) }
        scenario.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
        waitUntil("landscape") { device.displayWidth > device.displayHeight }
        find(By.desc("Before and after slider"))
        Thread.sleep(1500)
        shot("14_landscape_lut")
        assertNull(vm { it.state.value.error })
    }

    @Test fun badLuts_areExplained() {
        openAndWait(addToGallery("portrait.mp4"))
        importAll(Uri.fromFile(File(context.cacheDir, "holiday.txt").apply { writeText("not a lut") }))
        find(By.text("Couldn't add that LUT"))
        find(By.textContains("It isn't a .cube LUT"))
        shot("15_bad_lut")
        find(By.text("OK")).click()
        assertTrue(vm { v -> v.luts.value.library.all { it.builtIn } })
    }

    /** Some drones label D-Log clips as wide colour (BT.2020). They must still play and take a LUT. */
    @Test fun wideGamutLabel_stillWorks() {
        importAll(lutFile(17, "Test.cube"))
        openAndWait(addToGallery("wide_gamut_tag.mp4"))
        setSplit(1f)
        val original = picture()
        setSplit(0f)
        assertNull(vm { it.state.value.error })
        assertTrue(difference(original, picture(), 0.02f, 0.98f) > 10)
    }
}
