package com.skygrade.app

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.ParserException
import androidx.media3.common.PlaybackException
import androidx.media3.transformer.ExportException
import com.skygrade.app.grade.NoVideoException
import com.skygrade.app.grade.NotEnoughSpaceException
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** Something the user can read and act on, plus a short code that helps with bug reports. */
data class ClipError(val title: String, val detail: String, val code: String, val canRetry: Boolean = false)

fun formatTime(ms: Long): String {
    val s = ms.coerceAtLeast(0) / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(Locale.ROOT, s / 3600, s / 60 % 60, s % 60)
    else "%d:%02d".format(Locale.ROOT, s / 60, s % 60)
}

/** With tenths, for finding the exact spot to trim. */
fun formatTimeExact(ms: Long): String = "${formatTime(ms)}.${ms.coerceAtLeast(0) / 100 % 10}"

/** Measured frame rates wobble a little, so snap to the real camera rate when one is close. */
fun formatFps(fps: Float): String? {
    if (fps <= 0) return null
    val rates = listOf("23.98" to 23.976f, "24" to 24f, "25" to 25f, "29.97" to 29.97f, "30" to 30f, "47.95" to 47.952f,
        "48" to 48f, "50" to 50f, "59.94" to 59.94f, "60" to 60f, "119.88" to 119.88f, "120" to 120f)
    val (name, rate) = rates.minBy { abs(it.second - fps) }
    return "${if (abs(rate - fps) < rate * 0.004f) name else fps.roundToInt().toString()} fps"
}

fun Format.bitDepth(): Int? = colorInfo?.lumaBitdepth?.takeIf { it > 0 }
    ?: when {
        sampleMimeType != MimeTypes.VIDEO_H265 -> null
        codecs?.contains(Regex("^h(vc|ev)1\\.2\\.")) == true -> 10
        codecs?.contains(Regex("^h(vc|ev)1\\.1\\.")) == true -> 8
        else -> null
    }

/** The shape of the picture as shown, after any rotation the camera asked for. */
fun Format.displayAspect(): Float? {
    if (width <= 0 || height <= 0) return null
    val stored = width * pixelWidthHeightRatio / height
    return if (rotationDegrees % 180 == 0) stored else 1 / stored
}

fun Format.codecName(): String = when (sampleMimeType) {
    MimeTypes.VIDEO_H265 -> "HEVC"
    MimeTypes.VIDEO_H264 -> "H.264"
    MimeTypes.VIDEO_AV1 -> "AV1"
    MimeTypes.VIDEO_VP9 -> "VP9"
    MimeTypes.VIDEO_DOLBY_VISION -> "Dolby Vision"
    else -> sampleMimeType?.substringAfter('/')?.uppercase(Locale.ROOT) ?: "Unknown codec"
}

fun Format.summary(): String = listOfNotNull(
    if (width > 0 && height > 0) "$width × $height" else null,
    formatFps(frameRate),
    codecName(),
    bitDepth()?.let { "$it-bit" },
    when (colorInfo?.colorTransfer) {
        C.COLOR_TRANSFER_HLG -> "HLG"
        C.COLOR_TRANSFER_ST2084 -> "HDR10"
        else -> null
    },
).joinToString("  ·  ")

fun describePlaybackError(code: Int, format: Format?): ClipError {
    val name = PlaybackException.getErrorCodeName(code).removePrefix("ERROR_CODE_")
    val clip = format?.summary()?.let { " ($it)" } ?: ""
    return when (code) {
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
        PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES -> ClipError(
            "This phone can't decode this clip",
            "The video format$clip isn't supported by the phone's video decoder. Try a clip in H.264 or standard 8-bit HEVC.",
            name, canRetry = true)

        PlaybackException.ERROR_CODE_DECODING_FAILED,
        PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED -> ClipError(
            "Playback was interrupted",
            "The video decoder stopped$clip. Another app may be using it, or the clip may be damaged. Close other video apps and try again.",
            name, canRetry = true)

        PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSOR_INIT_FAILED,
        PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED -> ClipError(
            "The GPU couldn't process this clip",
            "The colour engine failed on this format$clip. Try again, or try a different clip.",
            name, canRetry = true)

        in 2000..2999 -> ClipError(
            "Couldn't open this file",
            "It may have been moved or deleted, or it's only in the cloud. Download it to the phone first, then pick it again.",
            name, canRetry = true)

        in 3000..3999 -> ClipError(
            "This file can't be read as a video",
            "It's either damaged or in a file type this app doesn't support. MP4 and MOV clips in H.264 or HEVC work best.",
            name)

        else -> ClipError("Something went wrong with this clip", "Try again, or pick a different clip.", name, canRetry = true)
    }
}

/** Why a clip couldn't even be looked at. */
fun describeReadError(error: Throwable): ClipError = when (error) {
    is NoVideoException -> ClipError("There's no video in it", "This file has no video that the app can read.", "NO_VIDEO_TRACK")
    is ParserException -> describePlaybackError(PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED, null)
    else -> describePlaybackError(PlaybackException.ERROR_CODE_IO_UNSPECIFIED, null)
}

/** For a clip that can't get the look of the one that's open. */
val HdrInBatch = ClipError("It's an HDR clip", "LUTs and sliders aren't made for HDR, so it can't get this look.", "HDR")

fun describeExportError(error: Throwable, format: Format?): ClipError {
    val clip = format?.summary()?.let { " ($it)" } ?: ""
    if (error is NotEnoughSpaceException) return ClipError(
        "Not enough space",
        "This video needs about ${"%.1f".format(Locale.ROOT, error.neededBytes / 1e9)} GB free. Delete a few things, or trim the clip shorter.",
        "NOT_ENOUGH_SPACE", canRetry = true)
    val code = (error as? ExportException)?.errorCode
    val name = (error as? ExportException)?.errorCodeName?.removePrefix("ERROR_CODE_") ?: error.javaClass.simpleName
    return when (code) {
        ExportException.ERROR_CODE_ENCODER_INIT_FAILED, ExportException.ERROR_CODE_ENCODING_FORMAT_UNSUPPORTED -> ClipError(
            "This phone can't save this size",
            "The phone's video encoder can't keep this clip's full size$clip. Nothing was saved, because it would have lost quality.",
            name, canRetry = true)

        ExportException.ERROR_CODE_DECODER_INIT_FAILED, ExportException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED -> ClipError(
            "This phone can't process this clip",
            "The video format$clip isn't supported by the phone's video decoder.",
            name, canRetry = true)

        ExportException.ERROR_CODE_IO_FILE_NOT_FOUND, ExportException.ERROR_CODE_IO_NO_PERMISSION -> ClipError(
            "The original video has gone", "It may have been moved or deleted. Pick the clip again.", name)

        else -> ClipError(
            "The export didn't finish",
            "Your original video is safe, and no broken copy was left behind. Close other video apps and try again.",
            name, canRetry = true)
    }
}
