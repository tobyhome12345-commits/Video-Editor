package com.skygrade.app

import android.content.pm.ActivityInfo
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.skygrade.app.grade.CubeLut
import com.skygrade.app.grade.Tool
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** The sliders, moved with a finger on a paused 4K clip and checked against the maths. */
@RunWith(AndroidJUnit4::class)
class AdjustTest : DeviceTest() {

    private fun drag(tool: Tool, to: Float) {
        pickTool(tool)
        val bar = find(By.desc("${tool.label} slider")).visibleBounds
        fun x(value: Float) = (bar.left + bar.width() * (0.04f + 0.92f * (value - tool.min) / (tool.max - tool.min))).toInt()
        device.drag(x(vm { it.adjust.value[tool] }), bar.centerY(), x(to), bar.centerY(), 40)
        Thread.sleep(1200)
        assertEquals(tool.label, to, vm { it.adjust.value[tool] }, (tool.max - tool.min) * 0.08f)
    }

    @Test fun slidersChangeThePictureExactly() {
        openAndWait(addToGallery("flight_4k_8bit.mp4"))
        val original = picture()

        // Works without a LUT, and only the "after" side changes.
        drag(Tool.Exposure, 1f)
        shot("20_exposure_no_lut")
        val half = picture()
        assertTrue("before side stays original", difference(original, half, 0.02f, 0.46f) < 1.5)
        assertTrue("after side is brighter", difference(original, half, 0.54f, 0.98f) > 10)
        pickTool(Tool.Strength)
        find(By.textContains("Pick a LUT first"))

        val file = instrumentation.context.assets.open("SkyGrade-Starter.cube").readBytes()
        vm { it.importLuts(listOf(Uri.fromFile(File(context.cacheDir, "SkyGrade-Starter.cube").apply { writeBytes(file) }))) }
        waitUntil("LUT on") { vm { !it.luts.value.busy && it.luts.value.active != null } }
        drag(Tool.Strength, 0.8f)
        drag(Tool.Contrast, 0.4f)
        drag(Tool.Saturation, 0.3f)
        drag(Tool.Warmth, 0.4f)
        drag(Tool.Highlights, -0.6f)
        drag(Tool.Shadows, 0.5f)
        shot("21_all_sliders")

        setSplit(0f)
        val lut = CubeLut.parse(file.inputStream())
        val look = vm { it.adjust.value }
        val error = difference(original, picture(), 0.02f, 0.98f) { grade(colour(it), lut, look) }
        assertTrue("on-screen colours are off by $error of 255", error < 3.0)
        shot("22_all_after")

        // Turning the phone keeps everything.
        scenario.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
        waitUntil("landscape") { device.displayWidth > device.displayHeight }
        setSplit(0.5f)
        find(By.desc("Shadows slider"))
        shot("23_landscape_sliders")
        scenario.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
        waitUntil("portrait") { device.displayWidth < device.displayHeight }
        assertEquals(look, vm { it.adjust.value })

        // Undo each one, and the picture is back to the original.
        for (tool in Tool.entries.filter { it != Tool.Strength }) {
            pickTool(tool)
            find(By.desc("Reset ${tool.label.lowercase()}")).click()
            waitUntil("${tool.label} reset") { vm { it.adjust.value[tool] } == tool.default }
        }
        vm { it.selectLut(null) }
        Thread.sleep(1500)
        assertTrue("back to the original", difference(original, picture(), 0.02f, 0.98f) < 1.5)
    }
}
