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
import kotlin.math.abs

/** The LUT library, the live preview and the before/after slider, on real frames on the real screen. */
@RunWith(AndroidJUnit4::class)
class LutTest : DeviceTest() {

    private fun lutFile(size: Int, name: String) =
        Uri.fromFile(File(context.cacheDir, name).apply { writeBytes(testLut(size).toCubeFile()) })

    private fun importAll(vararg files: Uri) {
        vm { it.importLuts(files.toList()) }
        waitUntil("LUTs imported") { vm { !it.luts.value.busy } }
    }

    private fun setSplit(value: Float) {
        vm { it.setSplit(value) }
        Thread.sleep(1200)
    }

    /** How far apart two pictures are on average, from 0 to 255, over part of the width. Skips the line and its handle. */
    private fun difference(a: Bitmap, b: Bitmap, from: Float, to: Float, look: (Int) -> FloatArray = ::colour): Double {
        var sum = 0.0; var n = 0
        // Rows of the 16:9 video that sit clear of the handle and its labels.
        for (y in a.height * 60 / 100 until a.height * 90 / 100 step 6)
            for (x in (a.width * from).toInt() until (a.width * to).toInt() step 6) {
                val p = look(a.getPixel(x, y)); val q = colour(b.getPixel(x, y))
                for (c in 0..2) sum += abs(p[c] - q[c]) * 255
                n += 3
            }
        return sum / n
    }

    private fun colour(pixel: Int) = floatArrayOf((pixel shr 16 and 255) / 255f, (pixel shr 8 and 255) / 255f, (pixel and 255) / 255f)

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
        find(By.text("Import a LUT")).click()
        find(By.textContains("SkyGrade-Starter")).click()
        device.wait(Until.findObject(By.text("Select")), 3_000)?.click()
        find(By.text("SkyGrade-Starter"))
        waitUntil("starter LUT active") { vm { it.luts.value.active?.size } == 33 }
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

        find(By.text("Original")).click()
        Thread.sleep(1200)
        assertTrue("back to the original", difference(original, picture(), 0.02f, 0.98f) < 1.5)
    }

    @Test fun zProbe() {
        importAll(lutFile(17, "Sunset 17.cube"), lutFile(65, "Ocean 65.cube"))
        val uri = addToGallery("flight_4k_8bit.mp4")
        val bad = mutableListOf<String>()
        repeat(7) { n ->
            scenario.close()
            scenario = ActivityScenario.launch(MainActivity::class.java)
            waitUntil("library") { vm { it.luts.value.library.size } == 2 }
            vm { v -> v.selectLut(v.luts.value.library.first { it.size == 65 }) }
            openAndWait(uri)
            setSplit(1f)
            val original = picture()
            setSplit(0f)
            vm { v -> v.selectLut(v.luts.value.library.first { it.size == 17 }) }
            Thread.sleep(3000)
            val after = picture()
            val error = lutError(original, after, testLut(17))
            setSplit(1f)
            val again = picture()
            val text = "rep $n error=$error originalMoved=${difference(original, again, 0.02f, 0.98f)} againError=${lutError(again, after, testLut(17))} pos=${vm { it.player.currentPosition }}"
            android.util.Log.i("PROBE", text)
            if (error >= 3) { bad += text; save("FAILED_${n}_a", original); save("FAILED_${n}_b", after); save("FAILED_${n}_c", again) }
        }
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun allThreeSizes_areExactOnScreen_andSavedForNextTime() {
        importAll(lutFile(17, "Sunset 17.cube"), lutFile(33, "Forest 33.cube"), lutFile(65, "Ocean 65.cube"))
        openAndWait(addToGallery("flight_4k_8bit.mp4"))
        setSplit(1f)
        val original = picture()
        setSplit(0f)
        for (size in listOf(17, 33, 65)) {
            vm { v -> v.selectLut(v.luts.value.library.first { it.size == size }) }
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
        waitUntil("deleted") { vm { it.luts.value.library.size } == 2 }

        // A fresh start finds the same library.
        scenario.close()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        waitUntil("library reloaded") { vm { v -> v.luts.value.library.map { it.name } } == listOf("Ocean 65", "Sunset 17") }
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
        assertTrue(difference(original, picture(), 0.02f, 0.98f) > 15)

        // If the video pipeline breaks, the app quietly starts again from the same spot with the same look.
        vm { it.pause(); it.scrubTo(2_000); it.endScrub() }
        val broken = vm { it.player }
        vm { it.player.createMessage { _, _ -> throw IllegalStateException("Test glitch") }.send() }
        waitUntil("restarts itself") { vm { it.player !== broken && it.player.playbackState == Player.STATE_READY && !it.state.value.loading } }
        assertNull(vm { it.state.value.error })
        assertEquals(2_000L, vm { it.player.currentPosition })
        Thread.sleep(1200)
        assertTrue("still graded", difference(original, picture(), 0.02f, 0.98f) > 15)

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
        assertTrue(vm { it.luts.value.library.isEmpty() })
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
