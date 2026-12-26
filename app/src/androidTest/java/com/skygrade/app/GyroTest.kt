package com.skygrade.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.skygrade.app.gyro.GyroInfo
import com.skygrade.app.gyro.GyroReader
import com.skygrade.app.gyro.LensLook
import com.skygrade.app.gyro.StabStyle
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class GyroTest : DeviceTest() {

    /** gopro_hero6.mp4 is a real camera clip that GoPro publishes for testing gyro readers (github.com/gopro/gpmf-parser). */
    @Test fun readsRealGyroData_andSaysWhenThereIsNone() {
        val real = addToGallery("gopro_hero6.mp4")
        val before = hash(real)
        val info = GyroReader(context).read(real, "gopro_hero6.mp4", chartPoints = 600)
        Log.i("SkyGradeTest", "GYRO camera=${info.camera} readings=${info.readings} spanMs=${info.spanMs} lens=${info.lensInClip} " +
            "first=${info.chart.take(3).joinToString { it.joinToString(prefix = "[", postfix = "]") { v -> "%.3f".format(v) } }}")
        save("20_gyro_chart", chart(info))
        assertTrue(info.toString(), info.found)
        assertTrue("${info.camera}", info.camera!!.contains("GoPro"))
        assertTrue("${info.readings} readings", info.readings > 100)
        info.stabiliser!!.close()
        assertTrue("The camera never moved", info.chart.maxOf { abs(it[1]) } > 0.1)

        openAndWait(real)
        openTab("Steady")
        find(By.text("Gyro data found"))
        shot("21_gyro_found")
        assertEquals("The original changed", before, hash(real))

        openAndWait(addToGallery("flight_4k_8bit.mp4"))
        find(By.text("No gyro data"))
        find(By.text("Why?")).click()
        find(By.text("Why can't I stabilise this?"))
        shot("22_no_gyro")
        find(By.text("OK")).click()

        find(By.desc("Close clip")).click()
        find(By.text("Credits and licences")).click()
        find(By.text("Gyroflow"))
        shot("23_credits")
        find(By.text("Show all licences")).click()
        // They start under the list of credits.
        device.swipe(device.displayWidth / 2, device.displayHeight * 3 / 4, device.displayWidth / 2, device.displayHeight / 4, 30)
        find(By.textContains("GNU GENERAL PUBLIC LICENSE"))
    }

    private fun waitForPath() = waitUntil("camera path is ready", 60_000) {
        vm { it.stab.value.let { s -> s.on && !s.busy && s.result?.shader?.isNotEmpty() == true } }
    }

    private fun holdAt(ms: Long) {
        vm { it.scrubTo(ms); it.endScrub() }
        waitUntil("holding still") { vm { it.player.playbackState == androidx.media3.common.Player.STATE_READY } }
        Thread.sleep(2500)
    }

    /** The part of a saved frame that [picture] shows of the preview. */
    private fun sameCrop(frame: Bitmap, like: Bitmap): Bitmap {
        val whole = Bitmap.createScaledBitmap(frame, like.width, like.width * frame.height / frame.width, true)
        return Bitmap.createBitmap(whole, 0, (whole.height - like.height) / 2, like.width, like.height)
    }

    @Test fun oneTapStabilises_andTheExportMatchesThePreview() {
        val source = addToGallery("gopro_hero6.mp4")
        val original = hash(source)
        openAndWait(source)
        holdAt(3500)
        val shaky = picture()
        shot("24_before_stabilise")

        // This camera isn't one that says which lens it used, so the app has to ask, once.
        openTab("Steady")
        find(By.text("Stabilise")).click()
        find(By.text("Which lens was this filmed with?"))
        val lens = By.textContains("HERO6 Black 1080p")
        find(lens, 60_000)
        shot("25_lens")
        find(lens).click()
        waitForPath()
        // This old camera's gyro runs 35 ms off its video, which made the picture shakier, so the app points to the fix.
        find(By.textContains("gyro timing"))
        vm { it.setStab(it.stab.value.settings.copy(gyroDelayMs = -35)) }
        waitForPath()
        // Another style and another look for the lens, so the export below shows that it gets those too.
        find(By.text("Cinematic")).click()
        vm { it.setStab(it.stab.value.settings.copy(lensLook = LensLook.Curvy)) }
        waitForPath()
        assertEquals("the style", listOf(0.8f, 50, -35), vm { it.stab.value.settings }.let { listOf(it.smoothness, it.zoomLimit, it.gyroDelayMs) })
        assertEquals(StabStyle.Cinematic, StabStyle.of(vm { it.stab.value.settings }.copy(lensLook = LensLook.Straight)))
        // The first steadied frame needs a new shader, which can take an emulator without a graphics card many seconds.
        waitForPicture("steadied picture") { difference(shaky, it) > 2 }
        Thread.sleep(3000)
        // Again, as the picture also moves up when there's a line of text below it.
        waitForPicture("still steadied") { difference(shaky, it) > 2 }
        val steady = picture()
        shot("26_stabilised")
        val moved = difference(shaky, steady)
        assertTrue("Stabilise did nothing: $moved", moved > 2)

        find(By.desc("Advanced")).click()
        find(By.text("Keep the horizon level"))
        shot("27_advanced")
        device.pressBack()
        device.setOrientationLeft()
        find(By.desc("Smoothness slider"))
        shot("28_landscape")
        find(By.desc("Advanced")).click()
        find(By.text("Keep the horizon level"))
        shot("28b_landscape_advanced")
        device.pressBack()
        device.setOrientationNatural()

        // A trimmed export starts counting from zero, and still has to use the right moment of the gyro data.
        val export = { vm { it.trimTo(3000, 10_000, true); it.trimTo(3000, 5000, false); it.startExport() }
            waitUntil("export finished", 300_000) { vm { it.export.value !is ExportState.Running } }
            val done = vm { it.export.value } as ExportState.Done
            added += done.video
            vm { it.dismissExport() }
            done.video }
        val saved = export()
        val frame = android.media.MediaMetadataRetriever().use {
            it.setDataSource(context, saved)
            it.getFrameAtTime(500_000, android.media.MediaMetadataRetriever.OPTION_CLOSEST)!!
        }
        val same = sameCrop(frame, steady)
        val toSteady = difference(same, steady)
        val toShaky = difference(same, shaky)
        Log.i("SkyGradeTest", "STAB moved=$moved export vs steady preview=$toSteady, vs shaky=$toShaky ${vm { it.stab.value }.let { it.settings to it.result?.copy(shader = "") }}")
        save("29_exported_frame", frame)
        context.contentResolver.openInputStream(saved)!!.use { input ->
            java.io.File(context.getExternalFilesDir(null), "shots/stabilised.mp4").outputStream().use { input.copyTo(it) }
        }
        assertTrue("The export is $toSteady from the preview, and $toShaky from the shaky one", toSteady < toShaky / 2)
        assertEquals("The original changed", original, hash(source))

        // Together with other clips, each one uses its own gyro data. This copy isn't the clip that's open.
        val copy = addToGallery("gopro_hero6.mp4")
        vm { it.resetTrim(); it.openBatch(); it.removeFromBatch((it.export.value as ExportState.Ready).clips[0])
            it.addToBatch(listOf(copy, addToGallery("wide_gamut_tag.mp4"))) }
        waitUntil("clips read") { vm { (it.export.value as ExportState.Ready).clips }.run { size == 2 && all { it.ready } } }
        vm { it.startBatch() }
        waitUntil("both exported", 400_000) { vm { it.export.value !is ExportState.Running } }
        val both = (vm { it.export.value } as ExportState.AllDone).clips.map { it.state as BatchClip.State.Saved }
        for (one in both) added.add(one.video)
        assertEquals("the one without gyro data can't be steadied", listOf(false, true), both.map { it.shaky })
        find(By.textContains("One of them couldn't be stabilised"))
        val other = sameCrop(android.media.MediaMetadataRetriever().use {
            it.setDataSource(context, both[0].video)
            it.getFrameAtTime(3_500_000, android.media.MediaMetadataRetriever.OPTION_CLOSEST)!!
        }, steady)
        assertTrue("in a batch it's ${difference(other, steady)} from the preview, and ${difference(other, shaky)} from the shaky one",
            difference(other, steady) < difference(other, shaky) / 2)
        vm { it.dismissExport() }

        // Straightening shows right away, and belongs to this clip only.
        vm { it.setStab(it.stab.value.settings.copy(straighten = 10f)) }
        waitForPath()
        waitForPicture("straightened") { difference(steady, it) > 2 }
        shot("29b_straightened")

        // Opening a clip again brings back the button, the style, the slider and the lens.
        find(By.text("Locked level")).click()
        vm { it.setStab(it.stab.value.settings.copy(smoothness = 0.8f)) }
        waitForPath()
        vm { it.close() }
        openAndWait(source)
        waitForPath()
        assertEquals(0.8f, vm { it.stab.value.settings.smoothness }, 0.001f)
        assertEquals("kept the last clip's straightening", 0f, vm { it.stab.value.settings.straighten }, 0f)
        openTab("Steady")
        find(By.text("Locked level"))
        assertEquals(StabStyle.Level, StabStyle.of(vm { it.stab.value.settings }))
        find(By.text("80%"))
    }

    private fun chart(info: GyroInfo): Bitmap {
        val w = 1600; val h = 900; val left = 90f; val top = 170f; val bottom = h - 90f
        val picture = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(picture).apply { drawColor(Color.rgb(12, 14, 18)) }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 46f }
        canvas.drawText("${info.camera}: ${info.readings} gyro readings over %.1f s".format(info.spanMs / 1000), left, 75f, paint)
        paint.textSize = 30f
        val rows = info.chart
        if (rows.isEmpty()) return picture
        val top0 = rows.maxOf { r -> (1..3).maxOf { abs(r[it]) } }
        val names = listOf("X", "Y", "Z"); val colours = listOf(Color.rgb(255, 184, 77), Color.rgb(90, 200, 250), Color.rgb(190, 140, 255))
        paint.color = Color.GRAY
        canvas.drawLine(left, (top + bottom) / 2, w - 40f, (top + bottom) / 2, paint)
        canvas.drawText("0 s", left, h - 35f, paint)
        canvas.drawText("%.1f s".format(info.spanMs / 1000), w - 130f, h - 35f, paint)
        canvas.drawText("Up to %.0f degrees per second".format(top0), w - 560f, 130f, paint)
        for (axis in 0..2) {
            paint.color = colours[axis]; paint.strokeWidth = 3f
            canvas.drawText(names[axis], left + axis * 130f, 130f, paint)
            fun x(i: Int) = left + (w - 40f - left) * i / (rows.size - 1)
            fun y(i: Int) = ((top + bottom) / 2 - rows[i][axis + 1] / top0 * (bottom - top) / 2).toFloat()
            for (i in 1 until rows.size) canvas.drawLine(x(i - 1), y(i - 1), x(i), y(i), paint)
        }
        return picture
    }
}
