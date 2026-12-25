package com.skygrade.app

import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.skygrade.app.grade.CubeLut
import com.skygrade.app.grade.Hue
import com.skygrade.app.grade.HuePart
import com.skygrade.app.grade.Tool
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The sliders, moved with a finger on a paused clip and checked against the maths.
 * The clip is small, as this says nothing about size and 4K takes an emulator minutes.
 */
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

    /** One colour changes, and the others stay as they were. */
    @Test fun singleColours_changeOnTheirOwn() {
        openAndWait(addToGallery("wide_gamut_tag.mp4"))
        setSplit(0f)
        val plain = picture()
        vm { v -> v.selectLut(v.luts.value.library.first { it.name == "Vibrant" }) }
        waitUntil("LUT on") { vm { it.luts.value.active != null } }
        openTab("One colour")
        waitForPicture("the LUT shows") { difference(plain, it, 0.02f, 0.98f) > 3 }
        Thread.sleep(2000) // it fades in
        val start = picture()
        shot("24_one_colour")
        fun drag(hue: Hue, part: HuePart, to: Float) {
            find(By.desc(hue.label)).click()
            Thread.sleep(500)
            find(By.text(part.label)).click()
            val bar = find(By.desc("${hue.label} ${part.label.lowercase()} slider")).visibleBounds
            Thread.sleep(500)
            fun x(value: Float) = (bar.left + bar.width() * (0.04f + 0.46f * (value + 1))).toInt()
            device.drag(x(0f), bar.centerY(), x(to), bar.centerY(), 40)
            Thread.sleep(1200)
            assertEquals("$hue $part", to, vm { it.adjust.value.mix[hue, part] }, 0.16f)
        }
        drag(Hue.Orange, HuePart.Richness, 0.8f)
        drag(Hue.Green, HuePart.Shade, -0.5f)
        drag(Hue.Green, HuePart.Richness, 0.8f)
        drag(Hue.Purple, HuePart.Brightness, -0.6f)
        shot("25_one_colour_changed")
        val look = vm { it.adjust.value }
        waitForPicture("the right colours") { now ->
            difference(start, now, 0.02f, 0.98f) { grade(colour(it), null, look.copy(strength = 1f), film = 0, lutOn = 1.0) } < 3.0
        }
        assertTrue("nothing changed", difference(start, picture(), 0.02f, 0.98f) > 1)

        scenario.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
        waitUntil("landscape") { device.displayWidth > device.displayHeight }
        setSplit(0.5f)
        find(By.desc("Purple brightness slider"))
        shot("26_one_colour_landscape")
        openTab("LUTs")
        find(By.text("LUT library"))
        shot("27_luts_landscape")
        openTab("One colour")
        find(By.desc("Reset purple brightness")).click()
        waitUntil("reset") { vm { it.adjust.value.mix[Hue.Purple, HuePart.Brightness] } == 0f }
        assertTrue("only that one", vm { it.adjust.value.mix.changed(Hue.Green) })
    }

    @Test fun slidersChangeThePictureExactly() {
        openAndWait(addToGallery("wide_gamut_tag.mp4"))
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

        // The sun in this clip spills its light over the sky around it.
        fun light(p: Bitmap): Float {
            var sum = 0f; var n = 0
            for (y in p.height * 30 / 100 until p.height * 55 / 100 step 6) for (x in p.width * 55 / 100 until p.width * 78 / 100 step 6) { sum += colour(p.getPixel(x, y))[1]; n++ }
            return sum / n * 255
        }
        val dull = light(picture())
        drag(Tool.Glow, 0.8f)
        val glowing = light(picture())
        android.util.Log.i("SkyGradeTest", "GLOW from $dull to $glowing of 255")
        shot("27_glow")
        assertTrue("no glow: from $dull to $glowing of 255", glowing > dull + 4)

        // The vignette takes the light from the edges, and leaves the middle.
        val bright = picture()
        drag(Tool.Vignette, 0.75f)
        val bird = picture()
        assertTrue("the edge stayed bright", difference(bright, bird, 0f, 0.06f) > 25)
        assertTrue("the middle changed", difference(bright, bird, 0.46f, 0.54f) < 6)
        shot("28_vignette")
        val withVignette = vm { it.adjust.value }

        // Turning the phone keeps everything.
        scenario.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
        waitUntil("landscape") { device.displayWidth > device.displayHeight }
        setSplit(0.5f)
        find(By.desc("Vignette slider"))
        shot("23_landscape_sliders")
        scenario.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
        waitUntil("portrait") { device.displayWidth < device.displayHeight }
        assertEquals(withVignette, vm { it.adjust.value })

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
