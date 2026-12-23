package com.skygrade.app

import android.content.ContentValues
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.media.MediaCodecInfo.CodecProfileLevel
import android.media.MediaCodecList
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.media3.common.MimeTypes
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest
import kotlin.math.abs

/** Drives the real app on a device by touch, and saves the screenshots people look at. */
@RunWith(AndroidJUnit4::class)
class PlaybackTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)
    private lateinit var scenario: ActivityScenario<MainActivity>
    private val added = mutableListOf<Uri>()

    @Before fun launch() {
        Configurator.getInstance().waitForIdleTimeout = 0
        device.setOrientationNatural()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        find(By.text("Choose from gallery"))
    }

    @After fun cleanUp() {
        scenario.close()
        added.forEach { runCatching { context.contentResolver.delete(it, null, null) } }
    }

    private fun find(by: BySelector, timeout: Long = 30_000): UiObject2 {
        val end = System.currentTimeMillis() + timeout
        while (System.currentTimeMillis() < end) {
            // Without this, UiAutomator can keep reading an old copy of the screen.
            instrumentation.uiAutomation.clearCache()
            device.findObject(by)?.let { return it }
            Thread.sleep(150)
        }
        shot("FAILED_${System.nanoTime()}")
        throw AssertionError("Not on screen: $by")
    }

    private fun shot(name: String) {
        Thread.sleep(600) // let fades finish
        val dir = File(context.getExternalFilesDir(null), "shots").apply { mkdirs() }
        device.takeScreenshot(File(dir, "$name.png"))
    }

    private fun <T> vm(block: (PlayerViewModel) -> T): T {
        var out: T? = null
        scenario.onActivity { out = block(it.viewModel) }
        @Suppress("UNCHECKED_CAST") return out as T
    }

    private fun waitUntil(what: String, timeout: Long = 30_000, check: () -> Boolean) {
        val end = System.currentTimeMillis() + timeout
        while (!check()) {
            if (System.currentTimeMillis() > end) { shot("FAILED_${System.nanoTime()}"); fail("Timed out: $what; ${vm { it.state.value }}") }
            Thread.sleep(100)
        }
    }

    /** Puts a test clip in the phone's gallery, like a real recording. */
    private fun addToGallery(asset: String): Uri {
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, asset)
            put(MediaStore.Video.Media.MIME_TYPE, if (asset.endsWith("mov")) "video/quicktime" else "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES)
        }
        val uri = context.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)!!
        added += uri
        context.contentResolver.openOutputStream(uri)!!.use { out -> instrumentation.context.assets.open(asset).use { it.copyTo(out) } }
        return uri
    }

    /** For files that aren't really videos: Android's gallery notices and removes those by itself. */
    private fun copyToApp(asset: String): Uri {
        val file = File(context.cacheDir, asset)
        file.outputStream().use { out -> instrumentation.context.assets.open(asset).use { it.copyTo(out) } }
        return Uri.fromFile(file)
    }

    private fun hash(uri: Uri) = context.contentResolver.openInputStream(uri)!!.use {
        MessageDigest.getInstance("SHA-256").digest(it.readBytes()).toList()
    }

    private fun openAndWait(uri: Uri) {
        vm { it.open(uri) }
        waitUntil("first frame") { vm { !it.state.value.loading } }
        assertNull(vm { it.state.value.error })
        vm { it.player.pause() }
    }

    /** The middle of the screen, where the picture is. */
    private fun picture(): Bitmap {
        val full = instrumentation.uiAutomation.takeScreenshot()
        val h = full.width / 4
        return Bitmap.createBitmap(full, 0, full.height / 2 - h, full.width, h * 2).copy(Bitmap.Config.ARGB_8888, false)
    }

    private fun difference(a: Bitmap, b: Bitmap): Double {
        var sum = 0L; var n = 0
        for (y in 0 until a.height step 8) for (x in 0 until a.width step 8) {
            sum += abs((a.getPixel(x, y) shr 8 and 255) - (b.getPixel(x, y) shr 8 and 255)); n++
        }
        return sum.toDouble() / n
    }

    @Test fun galleryImport_play_pause_scrub_replay_andOriginalUntouched() {
        val uri = addToGallery("flight_4k_8bit.mp4")
        val before = hash(uri)
        shot("1_home")

        find(By.text("Choose from gallery")).click()
        // The system photo picker labels each thumbnail "Video taken on ...".
        find(By.descStartsWith("Video taken")).click()
        device.wait(Until.findObject(By.text("Add")), 3_000)?.click()

        waitUntil("clip playing") { vm { it.state.value.run { playing && !loading && error == null } && it.player.currentPosition > 300 } }
        find(By.textContains("3840 × 2160"))
        find(By.textContains("29.97 fps"))
        shot("2_playing_4k")

        find(By.desc("Pause")).click()
        find(By.desc("Play"))
        val paused = vm { it.player.currentPosition }
        Thread.sleep(700)
        assertEquals("paused clip must hold still", paused, vm { it.player.currentPosition })

        // Drag the scrub bar with a finger.
        val bar = find(By.desc("Scrub bar")).visibleBounds
        val at = { f: Float -> (bar.left + bar.width() * f).toInt() }
        device.click(at(0.08f), bar.centerY())
        Thread.sleep(1500)
        val early = picture()
        device.drag(at(0.08f), bar.centerY(), at(0.75f), bar.centerY(), 60)
        Thread.sleep(1500)
        val position = vm { it.player.currentPosition }
        assertTrue("dragged to 75% of 6s but landed on $position", position in 4_000..5_000)
        assertFalse(vm { it.player.isScrubbingModeEnabled })
        val late = picture()
        assertTrue("picture must change when scrubbing: ${difference(early, late)}", difference(early, late) > 1.5)
        shot("3_scrubbed")

        // Plays on from there to the end, then replays.
        find(By.desc("Play")).click()
        find(By.desc("Replay")).click()
        find(By.desc("Pause"))
        waitUntil("replay from the start") { vm { it.player.currentPosition } in 1..3_000 }

        assertEquals("the original file must never change", before, hash(uri))
    }

    /** Plays wherever the device can decode 10-bit HEVC. Emulators often can't, and must then say so clearly. */
    @Test fun tenBitHevc_playsOrExplains() {
        val canDecode = MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos.any { codec ->
            !codec.isEncoder && MimeTypes.VIDEO_H265 in codec.supportedTypes &&
                codec.getCapabilitiesForType(MimeTypes.VIDEO_H265).profileLevels.any { it.profile == CodecProfileLevel.HEVCProfileMain10 }
        }
        Log.i("SkyGradeTest", "10-bit HEVC decoder available: $canDecode")
        vm { it.open(addToGallery("flight_dlog_4k.mp4")) }
        waitUntil("clip settled") { vm { !it.state.value.loading } }
        find(By.textContains("10-bit"))
        shot(if (canDecode) "8_10bit_playing" else "8_10bit_unsupported_here")
        if (canDecode) assertNull(vm { it.state.value.error })
        else find(By.text("This phone can't decode this clip"))
    }

    @Test fun filesImport_opensClip() {
        addToGallery("portrait.mp4")
        find(By.text("Browse files")).click()
        find(By.textContains("portrait")).click()
        // On a slow emulator the tap can count as a long press, which asks for a confirmation.
        device.wait(Until.findObject(By.text("Select")), 3_000)?.click()
        waitUntil("clip open") { vm { it.state.value.run { uri != null && !loading && error == null } } }
        find(By.textContains("portrait"))
    }

    @Test fun rotatedClip_showsUpright() {
        openAndWait(addToGallery("portrait.mp4"))
        waitUntil("portrait shape") { vm { it.state.value.aspect } < 1f }
        find(By.desc("Play"))
        shot("4_portrait_clip")
    }

    @Test fun rotatingThePhone_keepsPlaying_andHidesControls() {
        openAndWait(addToGallery("flight_4k_8bit.mp4"))
        vm { it.player.seekTo(2_000) }
        scenario.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
        waitUntil("landscape") { device.displayWidth > device.displayHeight }
        find(By.desc("Play"))
        assertEquals(2_000L, vm { it.player.currentPosition })
        Thread.sleep(1500)
        shot("5_landscape")
        find(By.desc("Play")).click()
        assertTrue("controls should fade while playing", device.wait(Until.gone(By.desc("Scrub bar")), 10_000))
        shot("6_landscape_clean")
        device.click(device.displayWidth / 2, device.displayHeight / 2)
        find(By.desc("Scrub bar"))
    }

    @Test fun leavingTheApp_pauses_andComesBack() {
        openAndWait(addToGallery("flight_4k_8bit.mp4"))
        vm { it.player.play() }
        device.pressHome()
        Thread.sleep(1500)
        assertFalse(vm { it.player.playWhenReady })
        context.startActivity(context.packageManager.getLaunchIntentForPackage(context.packageName)!!)
        val play = find(By.desc("Play"))
        shot("9_back_in_app")
        play.click()
        find(By.desc("Pause"))
        val from = vm { it.player.currentPosition }
        waitUntil("playing again") { vm { it.player.currentPosition } > from }
        assertNull(vm { it.state.value.error })
    }

    @Test fun badFiles_showClearErrors() {
        val cases = listOf("broken.mp4" to "This file can't be read as a video", "sound_only.mp4" to "No video found in this file")
        for ((asset, title) in cases) {
            vm { it.open(copyToApp(asset)) }
            find(By.text(title))
            shot("7_error_${asset.substringBefore('.')}")
            find(By.text("Choose another clip")).click()
            find(By.text("Choose from gallery"))
        }
        // ProRes: the wording depends on how far Android gets, but there must be an error, never a black screen.
        vm { it.open(copyToApp("prores.mov")) }
        find(By.text("Choose another clip"))
        shot("7_error_prores")
        find(By.text("Choose another clip")).click()

        val gone = addToGallery("portrait.mp4")
        context.contentResolver.delete(gone, null, null)
        vm { it.open(gone) }
        find(By.text("Couldn't open this file"))
    }
}
