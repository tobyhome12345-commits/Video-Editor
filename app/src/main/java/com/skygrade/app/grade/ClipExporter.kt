package com.skygrade.app.grade

import android.content.ContentValues
import android.content.Context
import android.media.MediaCodecInfo.CodecProfileLevel
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.metrics.LogSessionId
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.SpeedProvider
import androidx.media3.common.util.Clock
import androidx.media3.effect.FrameDropEffect
import androidx.media3.transformer.Codec
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultAssetLoaderFactory
import androidx.media3.transformer.DefaultDecoderFactory
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.EncoderUtil
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** The part of the clip to keep, in milliseconds. */
data class Trim(val start: Long, val end: Long) {
    val length get() = end - start
}

class NotEnoughSpaceException(val neededBytes: Long) : IOException("Not enough space")

/** A finished export. [tenBit] says what's really in the file. */
data class SavedVideo(val uri: Uri, val tenBit: Boolean)

/** Whether a clip has 10 bits per colour, like D-Log M recordings. */
fun Format.isTenBit(): Boolean = (colorInfo?.lumaBitdepth ?: 0) >= 10 ||
    sampleMimeType == MimeTypes.VIDEO_H265 && codecs?.split('.')?.getOrNull(1)?.trimStart('A', 'B', 'C') == "2"

/**
 * Saves a graded copy of a clip to the gallery. The original is only ever read.
 *
 * It runs the same [GradeEffect] through the same frame processor as the preview, so they match.
 */
class ClipExporter(private val context: Context) {

    /** Call from the main thread. Cancelling the coroutine stops the export and removes the unfinished file. */
    suspend fun export(
        source: Uri, name: String, format: Format, durationMs: Long, trim: Trim?, look: GradeSettings, onProgress: (Float) -> Unit,
    ): SavedVideo {
        val length = trim?.length ?: durationMs
        val speed = look.mini?.speed ?: 1
        val bitrate = bitrate(source, format, durationMs)
        withContext(Dispatchers.IO) {
            val needed = copySize(bitrate, length / speed) + SPARE_BYTES
            if (Environment.getExternalStorageDirectory().usableSpace < needed) throw NotEnoughSpaceException(needed)
        }
        // Kept outside the block that makes it, which gives nothing back if the user cancels at that very moment.
        var made: Uri? = null
        try {
            val target = withContext(Dispatchers.IO) { createHidden(name) { made = it } }
            // Android lets an app write straight to its own gallery files, so a big clip never needs space for two copies.
            val path = withContext(Dispatchers.IO) { pathOf(target) }
            look.strict = true
            look.startUs = (trim?.start ?: 0) * 1000
            look.kept = look.startUs..look.startUs + length * 1000
            look.setPaper(format.colorInfo)
            val tenBitLevel = withContext(Dispatchers.IO) { tenBitLevel(format, look) }
            val result = try {
                transform(source, trim, look, bitrate, tenBitLevel, path, onProgress)
            } catch (e: ExportException) {
                if (tenBitLevel == null) throw e
                // The phone said it could save 10 bits, but then couldn't. A video in 8 bits beats no video.
                Log.w("SkyGrade", "10-bit export failed, trying 8-bit", e)
                transform(source, trim, look, bitrate, null, path, onProgress)
            }
            Log.i("SkyGrade", "Exported ${result.width}x${result.height}, ${result.videoFrameCount} frames, " +
                "${result.averageVideoBitrate} bps with ${result.videoEncoderName}")
            withContext(Dispatchers.IO) { show(target) }
            return SavedVideo(target, withContext(Dispatchers.IO) { savedInTenBit(target) })
        } catch (e: Throwable) {
            withContext(NonCancellable + Dispatchers.IO) { made?.let { runCatching { context.contentResolver.delete(it, null, null) } } }
            throw e
        }
    }

    /** About how big the copy of a clip will be. */
    suspend fun size(source: Uri, facts: ClipFacts, length: Long): Long = copySize(bitrate(source, facts.format, facts.durationMs), length)

    /** How much there's room for. */
    fun free(): Long = (Environment.getExternalStorageDirectory().usableSpace - SPARE_BYTES).coerceAtLeast(0)

    private fun copySize(bitrate: Int, length: Long) = (bitrate + AUDIO_BITRATE) / 8 * length / 1000 * 11 / 10

    private suspend fun transform(
        source: Uri, trim: Trim?, look: GradeSettings, bitrate: Int, tenBitLevel: Int?, path: String, onProgress: (Float) -> Unit,
    ): ExportResult = coroutineScope {
        val item = MediaItem.Builder().setUri(source).apply {
            if (trim != null) setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder().setStartPositionMs(trim.start).setEndPositionMs(trim.end).build())
        }.build()
        val speed = look.mini?.speed ?: 1
        // Twice as fast would be twice as many frames per second. Leave out the extra ones, before any work goes into them.
        val drop = if (speed > 1) listOf(FrameDropEffect.createSimpleFrameDropEffect(speed.toFloat(), 1f)) else emptyList()
        val edited = EditedMediaItem.Builder(item).setEffects(Effects(emptyList(), drop + GradeEffect(look))).apply {
            // The sound goes along.
            if (speed > 1) setSpeed(object : SpeedProvider {
                override fun getSpeed(timeUs: Long) = speed.toFloat()
                override fun getNextSpeedChangeTimeUs(timeUs: Long) = C.TIME_UNSET
            })
        }.build()
        val decoders = DefaultDecoderFactory.Builder(context).setEnableDecoderFallback(true).build()
        val transformer = Transformer.Builder(context)
            .setVideoFrameProcessorFactory(GradeFrameProcessorFactory(look, canRedraw = false, tenBitOutput = tenBitLevel != null))
            .setAssetLoaderFactory(DefaultAssetLoaderFactory(context, decoders, Clock.DEFAULT, /* logSessionId= */ null))
            .setEncoderFactory(SameSizeEncoderFactory(context, look, bitrate, tenBitLevel))
            .build()
        val progress = launch {
            val holder = ProgressHolder()
            while (isActive) {
                if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) onProgress(holder.progress / 100f)
                delay(200)
            }
        }
        try {
            suspendCancellableCoroutine { waiting ->
                transformer.addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) = waiting.resume(exportResult)
                    override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) =
                        waiting.resumeWithException(exportException)
                })
                transformer.start(edited, path)
            }
        } finally {
            progress.cancel()
            // Does nothing if it already finished.
            transformer.cancel()
        }
    }

    /** The best 10-bit HEVC level for saving [format], or null if the clip or the phone only does 8 bits. */
    private fun tenBitLevel(format: Format, look: GradeSettings): Int? {
        if (!format.isTenBit() || look.isHdr(format.colorInfo) || !gpuGivesTenBit()) return null
        return EncoderUtil.getSupportedEncoders(MimeTypes.VIDEO_H265)
            .filter { EncoderUtil.isSizeSupported(it, MimeTypes.VIDEO_H265, format.width, format.height) }
            .map { EncoderUtil.findHighestSupportedEncodingLevel(it, MimeTypes.VIDEO_H265, CodecProfileLevel.HEVCProfileMain10) }
            .filter { it != EncoderUtil.LEVEL_UNSET }.maxOrNull()
    }

    /** Looks inside the finished file, rather than trusting that the encoder did as it was told. */
    private fun savedInTenBit(video: Uri): Boolean = runCatching {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, video, null)
            (0 until extractor.trackCount).map(extractor::getTrackFormat).any {
                it.getString(MediaFormat.KEY_MIME) == MimeTypes.VIDEO_H265 &&
                    it.getInteger(MediaFormat.KEY_PROFILE, 0) == CodecProfileLevel.HEVCProfileMain10
            }
        } finally {
            extractor.release()
        }
    }.getOrDefault(false)

    /** At least as much data per second as the original, so the copy doesn't lose detail. */
    private suspend fun bitrate(source: Uri, format: Format, durationMs: Long): Int {
        val bytes = withContext(Dispatchers.IO) { bytes(context, source) }
        val original = if (bytes > 0 && durationMs > 0) bytes * 8000 / durationMs else 0
        val fps = if (format.frameRate > 0) format.frameRate else 30f
        val good = (format.width.toLong() * format.height * fps * 0.14f).toLong()
        return maxOf(original, good).coerceIn(4_000_000, 200_000_000).toInt()
    }

    /** Makes a gallery entry that stays hidden until the video is finished. [onMade] gets it before anything else can fail. */
    private fun createHidden(name: String, onMade: (Uri) -> Unit): Uri {
        val resolver = context.contentResolver
        val target = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, name)
            put(MediaStore.Video.Media.MIME_TYPE, MimeTypes.VIDEO_MP4)
            put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/SkyGrade")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }) ?: throw IOException("The gallery refused a new video")
        onMade(target)
        resolver.openFileDescriptor(target, "w")?.close() // creates the empty file and its folder
        return target
    }

    private fun pathOf(target: Uri): String =
        context.contentResolver.query(target, arrayOf(MediaStore.Video.Media.DATA), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: throw IOException("The new video has no path")

    private fun show(target: Uri) {
        context.contentResolver.update(target, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
    }

    private companion object {
        const val AUDIO_BITRATE = 320_000L
        const val SPARE_BYTES = 100_000_000L
    }
}

/**
 * Media3 can quietly shrink a video that the phone's encoder finds too big. This tries the other codec
 * instead, and fails if neither can keep the original size.
 */
private class SameSizeEncoderFactory(
    context: Context, private val look: GradeSettings, bitrate: Int, private val tenBitLevel: Int?,
) : Codec.EncoderFactory {
    private val base = DefaultEncoderFactory.Builder(context)
        .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(bitrate).apply {
            if (tenBitLevel != null) setEncodingProfileLevel(CodecProfileLevel.HEVCProfileMain10, tenBitLevel)
        }.build())
        .build()

    override fun createForAudioEncoding(format: Format, logSessionId: LogSessionId?): Codec =
        base.createForAudioEncoding(format, logSessionId)

    override fun createForVideoEncoding(format: Format, logSessionId: LogSessionId?): Codec {
        val hdr = look.isHdr(format.colorInfo)
        val codecs = when {
            hdr || tenBitLevel != null -> listOf(MimeTypes.VIDEO_H265)
            format.sampleMimeType == MimeTypes.VIDEO_H264 -> listOf(MimeTypes.VIDEO_H264, MimeTypes.VIDEO_H265)
            else -> listOf(MimeTypes.VIDEO_H265, MimeTypes.VIDEO_H264)
        }
        var problem: Exception? = null
        for (mime in codecs) {
            val wanted = format.buildUpon().setSampleMimeType(mime).apply {
                if (!hdr) {
                    // The graded picture is normal Rec.709 colour, whatever the camera's label says. The old
                    // codec details describe the original stream, so let the encoder pick its own.
                    setCodecs(null)
                    setColorInfo(ColorInfo.SDR_BT709_LIMITED)
                }
            }.build()
            val codec = try {
                base.createForVideoEncoding(wanted, logSessionId)
            } catch (e: ExportException) {
                problem = e
                continue
            }
            val actual = codec.configurationFormat
            if (actual.width == format.width && actual.height == format.height) return codec
            codec.release()
        }
        throw ExportException.createForCodec(
            problem ?: IllegalStateException("No encoder for ${format.width}x${format.height}"),
            ExportException.ERROR_CODE_ENCODING_FORMAT_UNSUPPORTED,
            ExportException.CodecInfo(format.toString(), /* isVideo= */ true, /* isDecoder= */ false, /* name= */ null),
        )
    }
}
