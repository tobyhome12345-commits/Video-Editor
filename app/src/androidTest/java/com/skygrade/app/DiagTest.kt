package com.skygrade.app

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import androidx.media3.common.Player
import androidx.media3.common.VideoFrameProcessor
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Temporary: finds out why a paused clip is black after the player restarts. */
@RunWith(AndroidJUnit4::class)
class DiagTest : DeviceTest() {
    private fun surfaces(v: View): List<SurfaceView> =
        if (v is SurfaceView) listOf(v) else if (v is ViewGroup) (0 until v.childCount).flatMap { surfaces(v.getChildAt(it)) } else emptyList()

    private fun mean(b: Bitmap): Int {
        var sum = 0L; var n = 0
        for (y in 0 until b.height step 16) for (x in 0 until b.width step 16) { sum += b.getPixel(x, y) shr 8 and 255; n++ }
        return (sum / n).toInt()
    }

    private fun report(step: String) {
        var views = emptyList<SurfaceView>()
        scenario.onActivity { views = surfaces(it.window.decorView) }
        val inside = views.map { v ->
            if (!v.holder.surface.isValid) return@map "no surface"
            val b = Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888)
            val done = CountDownLatch(1); var result = -1
            PixelCopy.request(v, b, { result = it; done.countDown() }, Handler(Looper.getMainLooper()))
            done.await(5, TimeUnit.SECONDS)
            "copy=$result mean=${mean(b)} ${v.width}x${v.height} shown=${v.isShown}"
        }
        val p = vm { "state=${it.player.playbackState} pos=${it.player.currentPosition} size=${it.player.surfaceSize} frames=${it.player.videoDecoderCounters?.renderedOutputBufferCount} loading=${it.state.value.loading}" }
        Log.i("SkyGradeTest", "DIAG $step: screen=${mean(picture())} surfaces=$inside $p")
    }

    private fun glitch() {
        val broken = vm { it.player }
        vm { it.player.createMessage { _, _ -> throw IllegalStateException("Test glitch") }.send() }
        waitUntil("restarts") { vm { it.player !== broken && it.player.playbackState == Player.STATE_READY } }
        report("just restarted"); Thread.sleep(4000); report("4s later")
    }

    @Test fun find() {
        openAndWait(addToGallery("flight_4k_8bit.mp4"))
        report("start")
        glitch()
        scenario.onActivity { a -> surfaces(a.window.decorView).forEach { it.invalidate(); it.requestLayout() }; a.window.decorView.invalidate() }
        Thread.sleep(2000); report("after view redraw")
        vm { it.player.setVideoEffects(VideoFrameProcessor.REDRAW) }
        Thread.sleep(3000); report("after REDRAW")
        vm { it.player.seekTo(2_500) }
        Thread.sleep(4000); report("after seek")
        Log.i("SkyGradeTest", "DIAG second")
        glitch()
        vm { it.player.seekTo(3_000) }
        Thread.sleep(4000); report("after seek alone")
        val dump = device.executeShellCommand("dumpsys SurfaceFlinger")
        dump.lines().filter { "skygrade" in it }.take(40).forEach { Log.i("SkyGradeTest", "DIAG SF $it") }
        fail("diagnosis only")
    }
}
