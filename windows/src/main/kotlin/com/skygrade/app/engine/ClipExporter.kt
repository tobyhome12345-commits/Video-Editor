package com.skygrade.app.engine

import com.skygrade.app.Log
import com.skygrade.app.grade.GradeSettings
import com.skygrade.app.grade.Trim
import org.bytedeco.ffmpeg.avcodec.AVCodec
import org.bytedeco.ffmpeg.avcodec.AVCodecContext
import org.bytedeco.ffmpeg.avcodec.AVPacket
import org.bytedeco.ffmpeg.avformat.AVFormatContext
import org.bytedeco.ffmpeg.avformat.AVIOContext
import org.bytedeco.ffmpeg.avformat.AVStream
import org.bytedeco.ffmpeg.avutil.AVDictionary
import org.bytedeco.ffmpeg.avutil.AVFrame
import org.bytedeco.ffmpeg.global.avcodec.*
import org.bytedeco.ffmpeg.global.avformat.*
import org.bytedeco.ffmpeg.global.avutil.*
import org.bytedeco.ffmpeg.global.swscale.*
import org.bytedeco.ffmpeg.swscale.SwsContext
import org.bytedeco.javacpp.BytePointer
import org.bytedeco.javacpp.DoublePointer
import java.io.File
import java.io.IOException
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CancellationException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

class NotEnoughSpaceException(val neededBytes: Long) : IOException("Not enough space")

/** A finished export. [tenBit] says what's really in the file, and [encoder] what made it. */
data class SavedVideo(val file: File, val tenBit: Boolean, val encoder: String)

/**
 * Saves a graded copy of a clip. The original is only ever read.
 *
 * It runs the same [Painter] as the preview, so they match. Decoding, grading and encoding each have their own thread.
 */
class ClipExporter(private val source: File, private val info: VideoInfo, private val trim: Trim?, private val look: GradeSettings) {
    @Volatile private var stopped = false
    private val failure = AtomicReference<Throwable>()
    private val halted get() = stopped || failure.get() != null

    fun cancel() { stopped = true }

    private class Work(val frame: AVFrame?, val us: Long)

    /** Takes as long as it takes. [name] gets a number if there's a video called that already. */
    fun export(folder: File, name: String, onProgress: (Float) -> Unit): SavedVideo {
        val startUs = (trim?.start ?: 0) * 1000
        val endUs = trim?.let { it.end * 1000 } ?: Long.MAX_VALUE
        val lengthMs = trim?.length ?: info.durationMs
        val bitrate = bitrate()
        folder.mkdirs()
        val needed = (bitrate + AUDIO_BITRATE) / 8 * lengthMs / 1000 * 11 / 10 + SPARE_BYTES
        if (folder.usableSpace < needed) throw NotEnoughSpaceException(needed)

        val target = freeName(folder, name)
        // Has this name until it's finished, so a half-done video never looks like a real one.
        val part = File(folder, ".${target.nameWithoutExtension}.part")
        look.strict = true
        look.split = 0f
        try {
            val encoder = try {
                run(part, startUs, endUs, lengthMs, bitrate, onProgress, onCard = true)
            } catch (e: Exception) {
                if (e !is MediaException && e !is GpuException) throw e
                // Drivers can give up halfway. The processor is slower, but it always gets there.
                if (stopped) throw e
                Log.w("Trying again on the processor", e)
                part.delete()
                failure.set(null)
                run(part, startUs, endUs, lengthMs, bitrate, onProgress, onCard = false)
            }
            if (stopped) throw CancellationException()
            if (!part.renameTo(target)) throw IOException("Couldn't name the finished video")
            val saved = ClipReader(target, false).use { it.info }
            Log.i("Exported ${saved.summary()} with $encoder")
            return SavedVideo(target, saved.tenBit, encoder)
        } catch (e: Throwable) {
            part.delete()
            throw e
        }
    }

    private fun run(part: File, startUs: Long, endUs: Long, lengthMs: Long, bitrate: Long, onProgress: (Float) -> Unit, onCard: Boolean): String {
        val decoded = ArrayBlockingQueue<Work>(3)
        val graded = ArrayBlockingQueue<Work>(3)
        val writer = Writer(part, startUs, endUs, bitrate, onCard)
        fun guarded(name: String, work: () -> Unit) = thread(name = "SkyGrade export $name", isDaemon = true) {
            try { work() } catch (e: Throwable) { failure.compareAndSet(null, e) }
        }
        val decoding = guarded("decoder") {
            ClipReader.open(source, hardware = onCard).use { reader ->
                reader.seek(startUs)
                while (!halted) {
                    val frame = reader.next { it >= startUs - 1000 }
                    if (frame == null || frame.pts() >= endUs - 500) { ClipReader.free(frame); break }
                    if (!put(decoded, Work(frame, frame.pts()))) ClipReader.free(frame)
                }
                put(decoded, Work(null, 0))
            }
        }
        val grading = guarded("graphics") {
            GpuContext(preferSoftware = !onCard).use {
                Painter(info).use { painter ->
                    while (true) {
                        val work = take(decoded) ?: break
                        val frame = work.frame ?: break
                        try {
                            painter.load(frame)
                            painter.grade(look, work.us)
                            val out = av_frame_alloc().format(if (writer.tenBit) AV_PIX_FMT_P010LE else AV_PIX_FMT_NV12)
                                .width(painter.evenWidth).height(painter.evenHeight)
                            val stride = painter.packedStride(writer.tenBit)
                            // One block with both planes, exactly as the painter writes them.
                            val room = av_buffer_alloc(stride.toLong() * painter.evenHeight * 3 / 2 + 64)
                            out.buf(0, room)
                            out.data(0, room.data())
                            out.data(1, BytePointer(room.data()).position(stride.toLong() * painter.evenHeight))
                            out.linesize(0, stride); out.linesize(1, stride)
                            painter.pack(writer.tenBit, room.data().address())
                            if (!put(graded, Work(out, work.us))) ClipReader.free(out)
                        } finally {
                            ClipReader.free(frame)
                        }
                    }
                    put(graded, Work(null, 0))
                }
            }
        }
        val encoding = guarded("encoder") {
            var frames = 0
            while (true) {
                val work = take(graded) ?: break
                val frame = work.frame ?: break
                try { writer.write(frame, work.us - startUs) } finally { ClipReader.free(frame) }
                frames++
                onProgress(((work.us - startUs) / 1000f / lengthMs.coerceAtLeast(1)).coerceIn(0f, 0.99f))
            }
            if (!halted) {
                if (frames == 0) throw MediaException(MediaException.Kind.Broken, "NO_FRAMES")
                writer.finish()
                onProgress(1f)
            }
        }
        listOf(decoding, grading, encoding).forEach { it.join() }
        for (queue in listOf(decoded, graded)) queue.forEach { ClipReader.free(it.frame) }
        writer.close()
        failure.get()?.let { throw it }
        return writer.encoder
    }

    private fun put(queue: ArrayBlockingQueue<Work>, work: Work): Boolean {
        while (!halted) if (queue.offer(work, 50, TimeUnit.MILLISECONDS)) return true
        return false
    }

    private fun take(queue: ArrayBlockingQueue<Work>): Work? {
        while (!halted) queue.poll(50, TimeUnit.MILLISECONDS)?.let { return it }
        return null
    }

    /** At least as much data per second as the original, so the copy doesn't lose detail. The same sum as on the phone. */
    private fun bitrate(): Long {
        val original = if (info.durationMs > 0) source.length() * 8000 / info.durationMs else 0
        val good = (info.width.toLong() * info.height * info.fps * 0.14f).toLong()
        return maxOf(original, good).coerceIn(4_000_000, 200_000_000)
    }

    private fun freeName(folder: File, name: String): File {
        val base = name.substringBeforeLast('.')
        return (1..Int.MAX_VALUE).asSequence().map { File(folder, if (it == 1) "$base.mp4" else "$base ($it).mp4") }.first { !it.exists() }
    }

    /** A way to make video: which encoder, how it likes its pixels, and its own settings. */
    private class Choice(val name: String, val tenBit: Boolean, val pixels: Int, vararg val settings: Pair<String, String>)

    /** Graphics cards first, because they're many times faster. The last one always works, on any processor. */
    private fun choices(onCard: Boolean): List<Choice> {
        val p010 = AV_PIX_FMT_P010LE; val nv12 = AV_PIX_FMT_NV12
        val nvidia = arrayOf("preset" to "p5", "tune" to "hq", "rc" to "vbr")
        val hevc10 = listOf(
            Choice("hevc_nvenc", true, p010, *nvidia, "profile" to "main10"),
            Choice("hevc_qsv", true, p010, "preset" to "medium", "profile" to "main10"),
            Choice("hevc_mf", true, p010, "hw_encoding" to "1", "rate_control" to "pc_vbr"),
            Choice("libx265", true, AV_PIX_FMT_YUV420P10LE, "preset" to "fast", "x265-params" to "log-level=none"),
        )
        val hevc8 = listOf(
            Choice("hevc_nvenc", false, nv12, *nvidia),
            Choice("hevc_qsv", false, nv12, "preset" to "medium"),
            Choice("hevc_mf", false, nv12, "hw_encoding" to "1", "rate_control" to "pc_vbr"),
            Choice("libx265", false, AV_PIX_FMT_YUV420P, "preset" to "fast", "x265-params" to "log-level=none"),
        )
        val h264 = listOf(
            Choice("h264_nvenc", false, nv12, *nvidia),
            Choice("h264_qsv", false, nv12, "preset" to "medium"),
            Choice("h264_mf", false, nv12, "hw_encoding" to "1", "rate_control" to "pc_vbr"),
            Choice("libx264", false, nv12, "preset" to "fast"),
        )
        // The same codec as the clip where that makes sense, like on the phone.
        val all = if (info.tenBit || info.hdr) hevc10 else if (info.codec == AV_CODEC_ID_H264) h264 + hevc8 else hevc8 + h264
        return if (!onCard || System.getProperty("skygrade.software") == "true") all.filter { it.name.startsWith("lib") } else all
    }

    /** Encodes, and puts pictures and sound together in one file. */
    private inner class Writer(file: File, private val startUs: Long, private val endUs: Long, private val bitrate: Long, onCard: Boolean) : AutoCloseable {
        private val format = AVFormatContext(null)
        private val codec: AVCodecContext
        private val choice: Choice
        private val video: AVStream
        private val packet = av_packet_alloc()
        private var scaler: SwsContext? = null
        private var sound: SoundTrack? = null
        private val width = info.shownWidth and 1.inv()
        private val height = info.shownHeight and 1.inv()
        val tenBit get() = choice.tenBit
        val encoder get() = choice.name

        init {
            avformat_alloc_output_context2(format, null, "mp4", file.path)
            var opened: Pair<Choice, AVCodecContext>? = null
            for (choice in choices(onCard)) {
                val codec = avcodec_find_encoder_by_name(choice.name) ?: continue
                val context = open(codec, choice) ?: continue
                opened = choice to context
                break
            }
            choice = opened?.first ?: throw MediaException(MediaException.Kind.Encoder, "NO_ENCODER")
            codec = opened.second
            Log.i("Encoding with ${choice.name}, ${if (choice.tenBit) 10 else 8}-bit, ${bitrate / 1_000_000} Mbit/s")
            video = avformat_new_stream(format, null)
            avcodec_parameters_from_context(video.codecpar(), codec)
            // Without this label Apple devices don't play HEVC.
            if (codec.codec_id() == AV_CODEC_ID_HEVC) video.codecpar().codec_tag('h'.code or ('v'.code shl 8) or ('c'.code shl 16) or ('1'.code shl 24))
            video.time_base(codec.time_base())
            video.avg_frame_rate(codec.framerate())
            if (info.hasAudio) sound = runCatching { SoundTrack(format, startUs, endUs) }.onFailure { Log.w("No sound in the export", it) }.getOrNull()
            val io = AVIOContext(null)
            val made = avio_open(io, file.path, AVIO_FLAG_WRITE)
            if (made < 0) throw IOException(ffmpegText(made))
            format.pb(io)
            val options = AVDictionary(null)
            av_dict_set(options, "movflags", "+faststart", 0)
            val started = avformat_write_header(format, options)
            av_dict_free(options)
            if (started < 0) throw IOException(ffmpegText(started))
        }

        private fun open(encoder: AVCodec, choice: Choice): AVCodecContext? {
            val c = avcodec_alloc_context3(encoder)
            c.width(width).height(height).pix_fmt(choice.pixels)
            c.time_base(av_make_q(1, 90_000))
            c.framerate(av_d2q(info.fps.toDouble(), 100_000))
            c.sample_aspect_ratio(if (info.turn % 180 == 0) av_d2q(info.pixelAspect.toDouble(), 1000) else av_d2q(1.0 / info.pixelAspect, 1000))
            c.bit_rate(bitrate).rc_max_rate(bitrate * 3 / 2).rc_buffer_size((bitrate * 2).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            c.gop_size((info.fps * 2).toInt().coerceAtLeast(1))
            // The graded picture is normal Rec.709 colour, whatever the camera's label says.
            c.color_range(AVCOL_RANGE_MPEG)
            c.color_primaries(if (info.hdr) AVCOL_PRI_BT2020 else AVCOL_PRI_BT709)
            c.color_trc(when (info.transfer) { Transfer.Hlg -> AVCOL_TRC_ARIB_STD_B67; Transfer.Pq -> AVCOL_TRC_SMPTE2084; Transfer.Sdr -> AVCOL_TRC_BT709 })
            c.colorspace(if (info.hdr) AVCOL_SPC_BT2020_NCL else AVCOL_SPC_BT709)
            c.chroma_sample_location(AVCHROMA_LOC_LEFT)
            c.flags(c.flags() or AV_CODEC_FLAG_GLOBAL_HEADER)
            c.thread_count(0)
            for ((k, v) in choice.settings) av_opt_set(c.priv_data(), k, v, 0)
            if (avcodec_open2(c, encoder, null as AVDictionary?) < 0) { avcodec_free_context(c); return null }
            return c
        }

        fun write(frame: AVFrame, us: Long) {
            frame.pts(us * 9 / 100)
            frame.color_range(AVCOL_RANGE_MPEG)
            val ready = if (frame.format() == choice.pixels) frame else spread(frame)
            try { encode(ready) } finally { if (ready !== frame) av_frame_free(ready) }
            sound?.upTo(us)
        }

        /** The processor's encoder wants each colour in its own plane. The numbers stay the same. */
        private fun spread(from: AVFrame): AVFrame {
            val to = av_frame_alloc().format(choice.pixels).width(width).height(height)
            to.pts(from.pts()).color_range(from.color_range())
            av_frame_get_buffer(to, 0)
            scaler = scaler ?: sws_getContext(width, height, from.format(), width, height, choice.pixels, SWS_POINT, null, null, null as DoublePointer?)
            if (sws_scale_frame(scaler, to, from) < 0) throw MediaException(MediaException.Kind.Encoder, "PIXELS")
            return to
        }

        private fun encode(frame: AVFrame?) {
            val sent = avcodec_send_frame(codec, frame)
            if (sent < 0 && sent != AVERROR_EOF) throw MediaException(MediaException.Kind.Encoder, ffmpegText(sent))
            while (true) {
                val got = avcodec_receive_packet(codec, packet)
                if (got == AVERROR_EAGAIN() || got == AVERROR_EOF) return
                if (got < 0) throw MediaException(MediaException.Kind.Encoder, ffmpegText(got))
                if (packet.duration() <= 0) packet.duration((90_000 / info.fps).toLong())
                av_packet_rescale_ts(packet, codec.time_base(), video.time_base())
                packet.stream_index(video.index())
                val written = av_interleaved_write_frame(format, packet)
                if (written < 0) throw IOException(ffmpegText(written))
            }
        }

        fun finish() {
            encode(null)
            sound?.upTo(Long.MAX_VALUE)
            val done = av_write_trailer(format)
            if (done < 0) throw IOException(ffmpegText(done))
        }

        override fun close() {
            sound?.close()
            scaler?.let(::sws_freeContext)
            av_packet_free(packet)
            avcodec_free_context(codec)
            format.pb()?.takeUnless { it.isNull }?.let { avio_closep(it) }
            avformat_free_context(format)
        }
    }

    /** The clip's sound. Copied as it is if MP4 players know it, or else turned into AAC. */
    private inner class SoundTrack(private val format: AVFormatContext, private val startUs: Long, private val endUs: Long) : AutoCloseable {
        private val stream = avformat_new_stream(format, null)
        private val packet: AVPacket = av_packet_alloc()
        private var done = false
        private val copy: MediaFile?
        private var from: AVStream? = null
        private val reader: SoundReader?
        private var aac: AVCodecContext? = null
        private var waiting = ByteArray(0)
        private var written = 0L

        init {
            val media = MediaFile(source)
            val track = media.track(AVMEDIA_TYPE_AUDIO)!!
            val old = media.format.streams(track)
            if (old.codecpar().codec_id() in listOf(AV_CODEC_ID_AAC, AV_CODEC_ID_MP3, AV_CODEC_ID_AC3, AV_CODEC_ID_EAC3)) {
                copy = media; reader = null; from = old
                for (i in 0 until media.format.nb_streams()) if (i != track) media.format.streams(i).discard(AVDISCARD_ALL)
                avcodec_parameters_copy(stream.codecpar(), old.codecpar())
                stream.codecpar().codec_tag(0)
                stream.time_base(old.time_base())
                val to = av_rescale_q(startUs + media.start, MICROS, old.time_base())
                if (startUs > 0) avformat_seek_file(media.format, track, Long.MIN_VALUE, to, to, 0)
            } else {
                media.close()
                copy = null
                reader = SoundReader(source).also { it.seek(startUs) }
                val encoder = avcodec_find_encoder(AV_CODEC_ID_AAC)
                val c = avcodec_alloc_context3(encoder)
                c.sample_rate(SoundReader.RATE).sample_fmt(AV_SAMPLE_FMT_FLTP).bit_rate(256_000).time_base(av_make_q(1, SoundReader.RATE))
                av_channel_layout_default(c.ch_layout(), 2)
                c.flags(c.flags() or AV_CODEC_FLAG_GLOBAL_HEADER)
                if (avcodec_open2(c, encoder, null as AVDictionary?) < 0) throw MediaException(MediaException.Kind.Encoder, "AAC")
                avcodec_parameters_from_context(stream.codecpar(), c)
                stream.time_base(c.time_base())
                aac = c
            }
        }

        /** Writes the sound that belongs to the pictures up to [us]. */
        fun upTo(us: Long) {
            while (!done) if (copy != null) { if (copyOne() > us) return } else { if (written * 1_000_000 / SoundReader.RATE > us) return; encodeOne() }
        }

        private fun copyOne(): Long {
            val media = copy!!; val old = from!!
            if (av_read_frame(media.format, packet) < 0) { done = true; return Long.MAX_VALUE }
            if (packet.stream_index() != old.index()) { av_packet_unref(packet); return Long.MIN_VALUE }
            val us = av_rescale_q(packet.pts(), old.time_base(), MICROS) - media.start
            if (us >= endUs) { av_packet_unref(packet); done = true; return us }
            if (us < startUs) { av_packet_unref(packet); return Long.MIN_VALUE }
            val shift = av_rescale_q(startUs + media.start, MICROS, old.time_base())
            packet.pts(packet.pts() - shift).dts(packet.dts() - shift)
            av_packet_rescale_ts(packet, old.time_base(), stream.time_base())
            packet.stream_index(stream.index()).pos(-1)
            av_interleaved_write_frame(format, packet)
            return us - startUs
        }

        private fun encodeOne() {
            val c = aac!!
            val need = c.frame_size() * 4
            while (waiting.size < need) {
                val (us, data) = reader!!.next() ?: break
                val skip = ((startUs - us) * SoundReader.RATE / 1_000_000 * 4).coerceIn(0, data.size.toLong()).toInt()
                val keep = if (endUs == Long.MAX_VALUE) data.size else ((endUs - us) * SoundReader.RATE / 1_000_000 * 4).coerceIn(0, data.size.toLong()).toInt()
                if (keep > skip) waiting += data.copyOfRange(skip, keep)
                if (keep < data.size) break
            }
            val samples = minOf(waiting.size, need) / 4
            if (samples < c.frame_size()) done = true
            if (samples > 0) {
                val frame = av_frame_alloc().format(AV_SAMPLE_FMT_FLTP).nb_samples(samples).sample_rate(SoundReader.RATE)
                av_channel_layout_default(frame.ch_layout(), 2)
                av_frame_get_buffer(frame, 0)
                val sides = List(2) { org.bytedeco.javacpp.FloatPointer(frame.data(it)) }
                for (i in 0 until samples) for (side in 0..1) {
                    val at = i * 4 + side * 2
                    val value = (waiting[at].toInt() and 255) or (waiting[at + 1].toInt() shl 8)
                    sides[side].put(i.toLong(), value / 32768f)
                }
                waiting = waiting.copyOfRange(samples * 4, waiting.size)
                frame.pts(written)
                written += samples
                avcodec_send_frame(c, frame)
                av_frame_free(frame)
            }
            if (done) avcodec_send_frame(c, null)
            while (avcodec_receive_packet(c, packet) >= 0) {
                av_packet_rescale_ts(packet, c.time_base(), stream.time_base())
                packet.stream_index(stream.index())
                av_interleaved_write_frame(format, packet)
            }
        }

        override fun close() {
            av_packet_free(packet)
            copy?.close(); reader?.close()
            aac?.let { avcodec_free_context(it) }
        }
    }

    private companion object {
        const val AUDIO_BITRATE = 320_000L
        const val SPARE_BYTES = 100_000_000L
    }
}
