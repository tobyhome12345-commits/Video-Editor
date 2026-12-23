package com.skygrade.app

import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import org.junit.Assert.*
import org.junit.Test

class ClipInfoTest {
    @Test fun time() {
        assertEquals("0:00", formatTime(-5))
        assertEquals("0:59", formatTime(59_999))
        assertEquals("12:05", formatTime(725_000))
        assertEquals("1:01:01", formatTime(3_661_000))
    }

    @Test fun frameRatesSnapToRealCameraRates() {
        assertEquals("29.97 fps", formatFps(29.968f))
        assertEquals("30 fps", formatFps(30.001f))
        assertEquals("23.98 fps", formatFps(23.97f))
        assertEquals("59.94 fps", formatFps(59.94f))
        assertEquals("15 fps", formatFps(15f))
        assertNull(formatFps(-1f))
    }

    private fun format(codecs: String) = Format.Builder().setSampleMimeType(MimeTypes.VIDEO_H265)
        .setCodecs(codecs).setWidth(3840).setHeight(2160).setFrameRate(29.97f).build()

    @Test fun tenBitHevcIsRecognised() {
        assertEquals("3840 × 2160  ·  29.97 fps  ·  HEVC  ·  10-bit", format("hvc1.2.4.L153.B0").summary())
        assertEquals(8, format("hvc1.1.6.L153.B0").bitDepth())
    }

    @Test fun rotatedClipsArePortrait() {
        val f = format("hvc1.2.4.L153.B0")
        assertEquals(16f / 9, f.displayAspect()!!, 0.001f)
        assertEquals(9f / 16, f.buildUpon().setRotationDegrees(90).build().displayAspect()!!, 0.001f)
    }

    @Test fun errorsNameTheFormatAndExplainWhatToDo() {
        val e = describePlaybackError(PlaybackException.ERROR_CODE_DECODER_INIT_FAILED, format("hvc1.2.4.L153.B0"))
        assertTrue(e.detail.contains("3840 × 2160"))
        assertEquals("Couldn't open this file",
            describePlaybackError(PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND, null).title)
        assertFalse(describePlaybackError(PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED, null).canRetry)
    }
}

class ExportErrorTest {
    @Test fun spaceErrorSaysHowMuch() {
        val error = describeExportError(com.skygrade.app.grade.NotEnoughSpaceException(2_340_000_000), null)
        assertTrue(error.detail, error.detail.contains("2.3 GB"))
        assertEquals("1:05.4", formatTimeExact(65_432))
    }
}
