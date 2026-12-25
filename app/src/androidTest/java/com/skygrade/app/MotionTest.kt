package com.skygrade.app

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import android.util.Size
import android.view.InputDevice
import android.view.MotionEvent
import androidx.media3.common.Player
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.skygrade.app.grade.Tool
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Slows animations down to catch them halfway, and checks that they never get in the way. */
@RunWith(AndroidJUnit4::class)
class MotionTest : DeviceTest() {

    private fun shell(command: String) =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use { it.readBytes() }

    /** The same switch as Android's "Remove animations" (0) and the animation speed in developer options. */
    private fun animationScale(scale: Int) {
        shell("settings put global animator_duration_scale $scale")
        waitUntil("animation scale $scale") { Motion.scale(context) == scale.toFloat() }
        Thread.sleep(500)
    }

    @After fun normalSpeed() { shell("settings put global animator_duration_scale 1") }

    /** Screenshots as fast as they'll come. */
    private fun burst(name: String, count: Int, gap: Long = 0) = keep(name, List(count) { screen().also { Thread.sleep(gap) } })

    /** Saving takes a slow emulator seconds. */
    private fun keep(name: String, all: List<Bitmap>) {
        all.forEachIndexed { i, it ->
            save("${name}_$i", Bitmap.createScaledBitmap(it.copy(Bitmap.Config.ARGB_8888, false), it.width / 3, it.height / 3, true))
        }
    }

    private fun touch(action: Int, x: Float, y: Float, down: Long, at: Long = SystemClock.uptimeMillis()) {
        val event = MotionEvent.obtain(down, at, action, x, y, 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN }
        instrumentation.uiAutomation.injectInputEvent(event, true)
        event.recycle()
    }

    /** Drags a finger from one place to another, and does [then] before letting go. */
    private fun holding(fromX: Float, toX: Float, y: Float, then: () -> Unit) {
        val down = SystemClock.uptimeMillis()
        touch(MotionEvent.ACTION_DOWN, fromX, y, down)
        for (i in 1..12) { touch(MotionEvent.ACTION_MOVE, fromX + (toX - fromX) * i / 12, y, down); Thread.sleep(16) }
        then()
        touch(MotionEvent.ACTION_UP, toX, y, down)
    }

    /** Two quick taps. Each touch waits for the app, so on a slow emulator the clock can't be used for when the finger landed. */
    private fun doubleTap(x: Float, y: Float) {
        val first = SystemClock.uptimeMillis()
        for (down in listOf(first, first + 100)) {
            Thread.sleep(maxOf(0, down + 20 - SystemClock.uptimeMillis()))
            touch(MotionEvent.ACTION_DOWN, x, y, down, down)
            touch(MotionEvent.ACTION_UP, x, y, down, down + 20)
        }
    }

    private fun starter() = Uri.fromFile(File(context.cacheDir, "Starter.cube").apply {
        writeBytes(instrumentation.context.assets.open("SkyGrade-Starter.cube").readBytes())
    })

    private fun forgetSweep() { context.getSharedPreferences("seen", Context.MODE_PRIVATE).edit().clear().commit() }

    @Test fun halfwayFrames_andTapsStillWork() {
        val clip = addToGallery("gopro_hero6.mp4")
        // The gallery has already made this by the time someone picks a clip in it.
        context.contentResolver.loadThumbnail(clip, Size(512, 512), null)
        forgetSweep()
        animationScale(8)
        find(By.text("Credits and licences")).click()
        burst("40_page", 3)
        find(By.desc("Back")).click()
        find(By.text("Choose from gallery"))
        Thread.sleep(3000)

        // Reads the view model directly from here on: vm { } waits for a still screen, so it would miss every animation.
        val model = vm { it }
        vm { it.open(clip) }
        waitUntil("thumbnail") { model.poster.value != null || !model.state.value.loading }
        assertNotNull("the video was there before its thumbnail", model.poster.value)
        burst("41_open", 7)
        waitUntil("thumbnail gone") { model.poster.value == null }
        waitUntil("playing") { vm { it.player.isPlaying } }

        find(By.desc("Pause")).click()
        burst("42_pause", 5)
        assertFalse(vm { it.player.playWhenReady })
        vm { it.scrubTo(3000); it.endScrub() }
        waitUntil("holding still") { vm { it.player.playbackState == Player.STATE_READY } }
        Thread.sleep(2000)

        // The first LUT fades in, and then the line sweeps across once.
        val seen = java.util.Collections.synchronizedList(mutableListOf<Float>())
        val before = picture()
        vm { it.importLuts(listOf(starter())) }
        waitUntil("LUT on") { model.luts.value.active != null }
        // Notes where the line is all the time, as the sweep can be over before a slow emulator has taken its pictures.
        val watcher = Thread {
            val end = SystemClock.uptimeMillis() + 60_000
            while (SystemClock.uptimeMillis() < end && !Thread.interrupted()) {
                seen += model.split.value
                try { Thread.sleep(10) } catch (_: InterruptedException) { break }
            }
        }.apply { start() }
        val fading = List(5) { screen() }
        waitUntil("swept to one side") { synchronized(seen) { seen.any { it > 0.7f } } }
        waitUntil("swept to the other side") { synchronized(seen) { seen.any { it < 0.1f } } }
        // A tap in the middle of it just works.
        find(By.desc("Play")).click()
        waitUntil("plays during the sweep", 3000) { vm { it.player.playWhenReady } }
        vm { it.pause() }
        waitUntil("line is back") { model.split.value == 0.5f }
        watcher.interrupt()
        keep("43_lut", fading)
        assertTrue(difference(before, picture()) > 3)

        // Never again after that, and grabbing the line wins from the sweep.
        val starter = vm { it.luts.value.active }
        vm { it.selectLut(null) }
        burst("45_no_lut", 4)
        vm { it.selectLut(starter) }
        Thread.sleep(3000)
        assertEquals(0.5f, model.split.value)
        val handle = find(By.desc("Before and after slider")).visibleCenter
        holding(handle.x.toFloat(), device.displayWidth * 0.3f, handle.y.toFloat()) {
            Thread.sleep(2500)
            burst("46_handle", 1)
        }
        assertEquals(0.3f, model.split.value, 0.05f)

        // The number pops up, and a double tap glides back to zero.
        openTab("Light")
        Thread.sleep(2000)
        val bar = find(By.desc("Exposure slider")).visibleBounds
        holding(bar.exactCenterX(), bar.left + bar.width() * 0.72f, bar.exactCenterY()) {
            Thread.sleep(2500)
            burst("47_number", 1)
        }
        assertTrue(model.adjust.value.exposure > 0.8f)
        doubleTap(bar.left + bar.width() * 0.85f, bar.exactCenterY())
        val way = List(12) { Thread.sleep(80); model.adjust.value.exposure }
        waitUntil("reset") { model.adjust.value.exposure == 0f }
        assertTrue("jumped instead of gliding: $way", way.any { it > 0.05f && it < 1.9f })

        openTab("LUTs")
        find(By.text("LUT library")).click()
        burst("48_sheet", 4)
        find(By.text("Import LUTs"))
        device.pressBack()
        waitUntil("sheet closed") { device.findObject(By.text("Import LUTs")) == null }

        openTab("Steady")
        find(By.text("Stabilise")).click()
        val lens = By.textContains("HERO6 Black 1080p")
        find(lens, 60_000)
        Thread.sleep(3000)
        find(lens).click()
        waitUntil("stabilising") { model.stab.value.on }
        burst("49_steady", 8, 150)
        assertNull(vm { it.state.value.error })
    }

    @Test fun export_endsWithATick() {
        openAndWait(addToGallery("portrait.mp4"))
        vm { it.importLuts(listOf(starter())) }
        waitUntil("LUT on") { vm { it.luts.value.active != null } }
        animationScale(8)
        find(By.text("Export")).click()
        burst("50_export_start", 3)
        waitUntil("halfway", 120_000) { vm { (it.export.value as? ExportState.Running)?.progress ?: 1f } > 0.4f }
        burst("51_export", 1)
        waitUntil("export finished", 300_000) { vm { it.export.value !is ExportState.Running } }
        added += (vm { it.export.value } as ExportState.Done).video
        burst("52_tick", 8, 100)
        find(By.text("Keep editing")).click()
        waitUntil("back") { vm { it.export.value == null } }
        // Works straight away, while the card is still fading.
        find(By.desc("Play")).click()
        waitUntil("plays") { vm { it.player.playWhenReady } }
    }

    @Test fun removedAnimations_areReallyGone() {
        val clip = addToGallery("portrait.mp4")
        forgetSweep()
        animationScale(0)
        vm { it.open(clip) }
        waitUntil("first frame") { assertNull(vm { it.poster.value }); vm { !it.state.value.loading } }
        vm { it.pause(); it.importLuts(listOf(starter())) }
        waitUntil("LUT on") { assertEquals(0.5f, vm { it.split.value }); vm { it.luts.value.active != null && !it.luts.value.busy } }
        Thread.sleep(1500)
        assertEquals("the line must not sweep", 0.5f, vm { it.split.value })
        vm { it.setAdjust(Tool.Exposure, 2f) }
        openTab("Light")
        find(By.desc("Reset exposure")).click()
        waitUntil("reset") { vm { it.adjust.value.exposure } == 0f }
        openTab("LUTs")
        find(By.text("LUT library")).click()
        find(By.text("Import LUTs"))
        device.pressBack()
        find(By.desc("Play")).click()
        find(By.desc("Pause"))
        shot("53_no_animations")
    }

    /** Emulators are too slow to say much about a phone, but this shows whether animations cost playback anything. */
    @Test fun playback_withAndWithoutAnimations() {
        openAndWait(addToGallery("portrait.mp4"))
        vm { it.importLuts(listOf(starter())) }
        waitUntil("LUT on") { vm { it.luts.value.active != null } }
        Thread.sleep(2000)
        fun play(during: () -> Unit): String {
            vm { it.scrubTo(0); it.endScrub() }
            Thread.sleep(1500)
            fun counts() = vm { it.player.videoDecoderCounters!!.run { ensureUpdated(); renderedOutputBufferCount to droppedBufferCount } }
            val from = counts()
            vm { it.togglePlay() }
            val end = SystemClock.uptimeMillis() + 2500
            while (SystemClock.uptimeMillis() < end) { during(); Thread.sleep(300) }
            vm { it.pause() }
            Thread.sleep(500)
            val to = counts()
            return "${to.first - from.first} shown, ${to.second - from.second} dropped"
        }
        var on = true
        val still = play {}
        val moving = play { vm { v -> on = !on; v.selectLut(if (on) v.luts.value.library.first() else null); if (on) v.setAdjust(Tool.Contrast, 0.1f) } }
        Log.i("SkyGradeTest", "PLAYBACK without animations: $still; with: $moving; again without: ${play {}}")
        assertNull(vm { it.state.value.error })
    }
}
