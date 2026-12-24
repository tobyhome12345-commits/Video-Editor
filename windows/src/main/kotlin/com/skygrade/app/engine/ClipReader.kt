package com.skygrade.app.engine

import com.skygrade.app.Log
import org.bytedeco.ffmpeg.avcodec.AVCodecContext
import org.bytedeco.ffmpeg.avcodec.AVPacket
import org.bytedeco.ffmpeg.avformat.AVFormatContext
import org.bytedeco.ffmpeg.avformat.AVStream
import org.bytedeco.ffmpeg.avutil.AVBufferRef
import org.bytedeco.ffmpeg.avutil.AVDictionary
import org.bytedeco.ffmpeg.avutil.AVFrame
import org.bytedeco.ffmpeg.avutil.AVRational
import org.bytedeco.ffmpeg.global.avcodec.*
import org.bytedeco.ffmpeg.global.avformat.*
import org.bytedeco.ffmpeg.global.avutil.*
import org.bytedeco.ffmpeg.global.swscale.*
import org.bytedeco.ffmpeg.swscale.SwsContext
import org.bytedeco.javacpp.DoublePointer
import org.bytedeco.javacpp.IntPointer
import org.bytedeco.javacpp.PointerPointer
import org.bytedeco.javacpp.Pointer
import java.io.File
import kotlin.math.roundToInt

/** [kind] decides which words the user gets to read. */
class MediaException(val kind: Kind, val code: String, cause: Throwable? = null) : Exception(code, cause) {
    enum class Kind { Missing, NotAVideo, NoVideoTrack, Unsupported, Broken, Encoder }
}

internal fun ffmpegText(error: Int): String {
    val text = ByteArray(128)
    av_strerror(error, text, text.size.toLong())
    return String(text).substringBefore('\u0000')
}

internal val MICROS: AVRational = AVRational().num(1).den(1_000_000)
internal val NO_TIME = Long.MIN_VALUE

/** An open file. It's only ever opened for reading. */
class MediaFile(val file: File) : AutoCloseable {
    val format = AVFormatContext(null)
    /** Where the clip's clock starts. */
    val start: Long

    init {
        prepareFfmpeg()
        if (!file.isFile) throw MediaException(MediaException.Kind.Missing, "FILE_NOT_FOUND")
        val opened = avformat_open_input(format, file.path, null, null as AVDictionary?)
        if (opened < 0) throw MediaException(MediaException.Kind.NotAVideo, ffmpegText(opened))
        avformat_find_stream_info(format, null as AVDictionary?)
        start = format.start_time().takeIf { it != NO_TIME } ?: 0
    }

    /** The number of the best track of this [type], or null. */
    fun track(type: Int): Int? = av_find_best_stream(format, type, -1, -1, null as PointerPointer<*>?, 0).takeIf { it >= 0 }
        // Cover art counts as video for FFmpeg.
        ?.takeIf { format.streams(it).disposition() and AV_DISPOSITION_ATTACHED_PIC == 0 }

    override fun close() { if (!format.isNull) avformat_close_input(format) }

    companion object {
        private val prepare by lazy { av_log_set_level(AV_LOG_FATAL) }
        internal fun prepareFfmpeg() { prepare }
    }
}

/** Reads and decodes one clip's pictures. Everything happens on the thread that calls it. */
class ClipReader(file: File, hardware: Boolean) : AutoCloseable {
    private val media = MediaFile(file)
    private val stream: AVStream
    private val codec: AVCodecContext
    private val device: AVBufferRef?
    private val packet: AVPacket = av_packet_alloc()
    private val decoded: AVFrame = av_frame_alloc()
    private var flushing = false
    private var scaler: SwsContext? = null
    // Kept here, because FFmpeg calls it later on.
    private var chooser: AVCodecContext.Get_format_AVCodecContext_IntPointer? = null

    val info: VideoInfo
    /** How long one frame is shown, in microseconds. */
    val frameUs: Long
    /** Whether the graphics card does the decoding. */
    var onGraphicsCard = false
        private set

    init {
        try {
            val track = media.track(AVMEDIA_TYPE_VIDEO) ?: throw MediaException(MediaException.Kind.NoVideoTrack, "NO_VIDEO_TRACK")
            stream = media.format.streams(track)
            for (i in 0 until media.format.nb_streams()) if (i != track) media.format.streams(i).discard(AVDISCARD_ALL)
            info = describe(track)
            frameUs = (1_000_000 / info.fps.coerceAtLeast(1f)).toLong()
            val decoder = avcodec_find_decoder(info.codec) ?: throw MediaException(MediaException.Kind.Unsupported, "NO_DECODER")
            codec = avcodec_alloc_context3(decoder)
            avcodec_parameters_to_context(codec, stream.codecpar())
            codec.pkt_timebase(stream.time_base())
            codec.thread_count(0)
            device = if (hardware) graphicsCard() else null
            if (device != null) {
                codec.hw_device_ctx(av_buffer_ref(device))
                chooser = object : AVCodecContext.Get_format_AVCodecContext_IntPointer() {
                    override fun call(context: AVCodecContext?, formats: IntPointer): Int {
                        var i = 0L
                        while (formats[i] != AV_PIX_FMT_NONE) { if (formats[i] == HARDWARE_FORMAT) return HARDWARE_FORMAT; i++ }
                        return avcodec_default_get_format(context, formats)
                    }
                }
                codec.get_format(chooser)
            }
            val opened = avcodec_open2(codec, decoder, null as AVDictionary?)
            if (opened < 0) throw MediaException(MediaException.Kind.Unsupported, ffmpegText(opened))
        } catch (e: Throwable) {
            media.close()
            throw e
        }
    }

    private fun graphicsCard(): AVBufferRef? {
        val made = AVBufferRef(null)
        return made.takeIf { av_hwdevice_ctx_create(it, HARDWARE_DEVICE, null as String?, null, 0) >= 0 }
    }

    private fun describe(track: Int): VideoInfo {
        val p = stream.codecpar()
        if (p.width() <= 0 || p.height() <= 0) throw MediaException(MediaException.Kind.NotAVideo, "NO_SIZE")
        val rate = stream.avg_frame_rate().let { if (it.num() > 0 && it.den() > 0) it else stream.r_frame_rate() }
        val matrixSide = av_packet_side_data_get(p.coded_side_data(), p.nb_coded_side_data(), AV_PKT_DATA_DISPLAYMATRIX)
        val turn = if (matrixSide == null || matrixSide.isNull) 0 else {
            // FFmpeg counts the other way round.
            val degrees = -av_display_rotation_get(IntPointer(matrixSide.data()))
            if (degrees.isNaN()) 0 else Math.floorMod((degrees / 90).roundToInt() * 90, 360)
        }
        val shape = p.sample_aspect_ratio()
        val described = av_pix_fmt_desc_get(p.format())
        val lengthUs = stream.duration().takeIf { it != NO_TIME && it > 0 }?.let { av_rescale_q(it, stream.time_base(), MICROS) } ?: 0
        val wholeUs = media.format.duration().takeIf { it != NO_TIME } ?: 0
        return VideoInfo(
            width = p.width(), height = p.height(), turn = turn,
            pixelAspect = if (shape.num() > 0 && shape.den() > 0) shape.num().toFloat() / shape.den() else 1f,
            fps = if (rate.den() > 0 && rate.num() > 0) rate.num().toFloat() / rate.den() else 30f,
            codec = p.codec_id(), codecName = VideoInfo.codecName(p.codec_id()),
            bits = described?.comp(0)?.depth() ?: 8,
            transfer = when (p.color_trc()) { AVCOL_TRC_ARIB_STD_B67 -> Transfer.Hlg; AVCOL_TRC_SMPTE2084 -> Transfer.Pq; else -> Transfer.Sdr },
            matrix = when (p.color_space()) {
                AVCOL_SPC_BT709 -> ColorMatrix.Bt709
                AVCOL_SPC_BT470BG, AVCOL_SPC_SMPTE170M, AVCOL_SPC_FCC -> ColorMatrix.Bt601
                AVCOL_SPC_BT2020_NCL, AVCOL_SPC_BT2020_CL -> ColorMatrix.Bt2020
                // Small videos without a label are nearly always the old standard.
                else -> if (p.height() >= 720 || p.width() >= 1280) ColorMatrix.Bt709 else ColorMatrix.Bt601
            },
            fullRange = p.color_range() == AVCOL_RANGE_JPEG,
            durationMs = (if (lengthUs > 0) lengthUs else wholeUs) / 1000,
            hasAudio = media.track(AVMEDIA_TYPE_AUDIO) != null,
        )
    }

    /** Goes to the last full picture at or before [us], from where [next] continues. */
    fun seek(us: Long) {
        val to = av_rescale_q(us + media.start, MICROS, stream.time_base())
        if (avformat_seek_file(media.format, stream.index(), Long.MIN_VALUE, to, to, 0) < 0)
            av_seek_frame(media.format, stream.index(), to, AVSEEK_FLAG_BACKWARD)
        avcodec_flush_buffers(codec)
        flushing = false
    }

    /** The next frame in the computer's memory, or null at the end. Free it with [free]. [keep] can skip frames by their time. */
    fun next(keep: (us: Long) -> Boolean = { true }): AVFrame? {
        while (true) {
            val got = avcodec_receive_frame(codec, decoded)
            when {
                got == 0 -> {
                    val us = timeOf(decoded)
                    if (!keep(us)) { av_frame_unref(decoded); continue }
                    return finish(us)
                }
                got == AVERROR_EOF -> return null
                got != AVERROR_EAGAIN() -> throw MediaException(MediaException.Kind.Broken, ffmpegText(got))
            }
            if (flushing) return null
            val read = av_read_frame(media.format, packet)
            if (read < 0) {
                flushing = true
                avcodec_send_packet(codec, null as AVPacket?)
                continue
            }
            val sent = if (packet.stream_index() == stream.index()) avcodec_send_packet(codec, packet) else 0
            av_packet_unref(packet)
            // A damaged spot in a clip isn't a reason to stop, unless nothing ever comes out.
            if (sent < 0 && sent != AVERROR_EAGAIN() && ++damaged > 200) throw MediaException(MediaException.Kind.Broken, ffmpegText(sent))
        }
    }
    private var damaged = 0

    private fun timeOf(frame: AVFrame): Long {
        val pts = frame.best_effort_timestamp().takeIf { it != NO_TIME } ?: frame.pts()
        return if (pts == NO_TIME) 0 else av_rescale_q(pts, stream.time_base(), MICROS) - media.start
    }

    private fun finish(us: Long): AVFrame {
        damaged = 0
        var frame = av_frame_alloc()
        if (decoded.format() == HARDWARE_FORMAT) {
            onGraphicsCard = true
            val copied = av_hwframe_transfer_data(frame, decoded, 0)
            av_frame_unref(decoded)
            if (copied < 0) { av_frame_free(frame); throw MediaException(MediaException.Kind.Broken, ffmpegText(copied)) }
        } else av_frame_move_ref(frame, decoded)
        if (PixelLayout.of(frame.format()) == null) frame = simplify(frame)
        frame.pts(us)
        return frame
    }

    /** Rare kinds of pixels go through a common one with nothing lost that matters. */
    private fun simplify(from: AVFrame): AVFrame {
        val to = av_frame_alloc().format(AV_PIX_FMT_YUV444P10LE).width(from.width()).height(from.height())
        try {
            av_frame_get_buffer(to, 0)
            scaler = scaler ?: sws_getContext(from.width(), from.height(), from.format(), to.width(), to.height(), to.format(),
                SWS_BICUBIC, null, null, null as DoublePointer?)
            if (scaler == null || sws_scale_frame(scaler, to, from) < 0) throw MediaException(MediaException.Kind.Unsupported, "PIXEL_FORMAT")
            return to
        } catch (e: Throwable) {
            av_frame_free(to)
            throw e
        } finally {
            av_frame_free(from)
        }
    }

    override fun close() {
        scaler?.let(::sws_freeContext)
        av_frame_free(decoded)
        av_packet_free(packet)
        avcodec_free_context(codec)
        device?.let(::av_buffer_unref)
        chooser?.close()
        media.close()
    }

    companion object {
        /** Works with every brand of graphics card on Windows. */
        private const val HARDWARE_DEVICE = AV_HWDEVICE_TYPE_D3D11VA
        private const val HARDWARE_FORMAT = AV_PIX_FMT_D3D11

        fun free(frame: AVFrame?) { if (frame != null && !frame.isNull) av_frame_free(frame) }

        /** Opens a clip on the graphics card if that works for it, or else on the processor. */
        fun open(file: File, hardware: Boolean): ClipReader {
            if (hardware && !NO_HARDWARE) {
                val reader = runCatching { ClipReader(file, true) }.onFailure { if (it is MediaException && it.kind != MediaException.Kind.Unsupported) throw it }.getOrNull()
                if (reader != null) {
                    // Some cards only find out that they can't do it once they get the first frame.
                    val works = runCatching { reader.next()?.also(::free) != null && reader.onGraphicsCard }.getOrDefault(false)
                    if (works) { reader.seek(0); return reader }
                    reader.close()
                    Log.i("Decoding on the processor")
                }
            }
            return ClipReader(file, false)
        }

        private val NO_HARDWARE = System.getProperty("skygrade.software") == "true"
    }
}
