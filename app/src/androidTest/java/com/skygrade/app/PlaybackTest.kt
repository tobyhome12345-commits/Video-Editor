package com.skygrade.app

import android.content.pm.ActivityInfo
import android.media.MediaCodecInfo.CodecProfileLevel
import android.media.MediaCodecList
import android.util.Log
import androidx.media3.common.MimeTypes
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Importing, playing, scrubbing and errors. */
@RunWith(AndroidJUnit4::class)
class PlaybackTest : DeviceTest() {
    @Test fun galleryImport_play_pause_scrub_replay_andOriginalUntouched() {
        val uri = addToGallery("flight_4k_8bit.mp4")
        val before = hash(uri)
        shot("1_home")

        find(By.text("Choose from gallery")).click()
        // The system photo picker labels each thumbnail "Video taken on ...".
        find(By.descStartsWith("Video taken")).click()
        device.wait(Until.findObject(By.text("Add")), 3_000)?.click()
        find(By.text("D-Log drone footage")).click()

        // An emulator's gallery sometimes fails to hand over a file, and then the app has to be able to try again.
        var again = false
        waitUntil("clip playing", 90_000) {
            if (!again && vm { it.state.value.error?.code } == "IO_FILE_NOT_FOUND") { again = true; find(By.text("Try again")).click() }
            vm { it.state.value.run { playing && !loading && error == null } && it.player.currentPosition > 300 }
        }
        find(By.textContains("3840 × 2160"))
        find(By.textContains("29.97 fps"))
        shot("2_playing_4k")

        find(By.desc("Pause")).click()
        find(By.desc("Play"))
        Thread.sleep(500) // The player's clock corrects itself just after a pause, by quite a bit on a slow emulator.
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
        waitForPicture("picture changes when scrubbing") { difference(early, it) > 1.5 }
        shot("3_scrubbed")

        // Plays on from there to the end, then replays.
        find(By.desc("Play")).click()
        // An emulator can lose a frame, and then the app takes half a minute to notice and restart the player.
        find(By.desc("Replay"), 90_000).click()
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
        // Showing the picture again nudges the clock by a millisecond.
        assertTrue(vm { it.player.currentPosition } in 2_000L..2_001L)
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
        val leaveAndReturn = {
            device.pressHome()
            // The emulator's home screen can take several seconds to appear.
            waitUntil("left the app") { scenario.state == Lifecycle.State.CREATED }
            assertFalse(vm { it.player.playWhenReady })
            context.startActivity(context.packageManager.getLaunchIntentForPackage(context.packageName)!!)
        }
        leaveAndReturn()
        val play = find(By.desc("Play"))
        waitUntilNotBlack()
        shot("9_back_in_app")
        play.click()
        find(By.desc("Pause"))
        val from = vm { it.player.currentPosition }
        waitUntil("playing again") { vm { it.player.currentPosition } > from }

        // The same goes for a clip that has finished.
        waitUntil("reaches the end") { vm { it.state.value.ended } }
        leaveAndReturn()
        find(By.desc("Replay"))
        waitUntilNotBlack()
        find(By.desc("Replay")).click()
        waitUntil("replays from the start") { vm { it.player.isPlaying && it.player.currentPosition in 1..4_000 } }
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
