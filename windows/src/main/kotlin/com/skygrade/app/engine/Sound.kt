package com.skygrade.app.engine

import com.skygrade.app.Log
import org.bytedeco.ffmpeg.avcodec.AVCodecContext
import org.bytedeco.ffmpeg.avutil.AVChannelLayout
import org.bytedeco.ffmpeg.avutil.AVDictionary
import org.bytedeco.ffmpeg.avutil.AVFrame
import org.bytedeco.ffmpeg.global.avcodec.*
import org.bytedeco.ffmpeg.global.avformat.*
import org.bytedeco.ffmpeg.global.avutil.*
import org.bytedeco.ffmpeg.global.swresample.*
import org.bytedeco.ffmpeg.swresample.SwrContext
import org.bytedeco.javacpp.BytePointer
import org.bytedeco.javacpp.PointerPointer
import java.io.File
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.SourceDataLine

/** Decodes a clip's sound into stereo with 16 bits at 48 kHz. */
class SoundReader(file: File) : AutoCloseable {
    private val media = MediaFile(file)
    private val track = media.track(AVMEDIA_TYPE_AUDIO) ?: run { media.close(); throw MediaException(MediaException.Kind.Unsupported, "NO_SOUND") }
    private val stream = media.format.streams(track)
    private val codec: AVCodecContext
    private val packet = av_packet_alloc()
    private val frame: AVFrame = av_frame_alloc()
    private val converter = SwrContext(null)
    private val stereo = AVChannelLayout().also { av_channel_layout_default(it, 2) }
    private var out = BytePointer(64 * 1024L)

    init {
        for (i in 0 until media.format.nb_streams()) if (i != track) media.format.streams(i).discard(AVDISCARD_ALL)
        val decoder = avcodec_find_decoder(stream.codecpar().codec_id())
        codec = avcodec_alloc_context3(decoder)
        avcodec_parameters_to_context(codec, stream.codecpar())
        codec.pkt_timebase(stream.time_base())
        val opened = avcodec_open2(codec, decoder, null as AVDictionary?)
        if (opened < 0) { close(); throw MediaException(MediaException.Kind.Unsupported, ffmpegText(opened)) }
    }

    fun seek(us: Long) {
        val to = av_rescale_q(us + media.start, MICROS, stream.time_base())
        avformat_seek_file(media.format, track, Long.MIN_VALUE, to, to, 0)
        avcodec_flush_buffers(codec)
        if (!converter.isNull) swr_free(converter)
    }

    /** When the sound starts, and the sound itself. Null at the end. */
    fun next(): Pair<Long, ByteArray>? {
        while (true) {
            val got = avcodec_receive_frame(codec, frame)
            if (got == 0) {
                val us = av_rescale_q(frame.best_effort_timestamp(), stream.time_base(), MICROS) - media.start
                return us to convert()
            }
            if (got == AVERROR_EOF) return null
            if (av_read_frame(media.format, packet) < 0) { avcodec_send_packet(codec, null as org.bytedeco.ffmpeg.avcodec.AVPacket?); continue }
            if (packet.stream_index() == track) avcodec_send_packet(codec, packet)
            av_packet_unref(packet)
        }
    }

    private fun convert(): ByteArray {
        if (converter.isNull) {
            swr_alloc_set_opts2(converter, stereo, AV_SAMPLE_FMT_S16, RATE, frame.ch_layout(), frame.format(), frame.sample_rate(), 0, null)
            swr_init(converter)
        }
        val room = (swr_get_delay(converter, RATE.toLong()) + frame.nb_samples().toLong() * RATE / frame.sample_rate() + 64).toInt()
        if (out.capacity() < room * 4L) { out.close(); out = BytePointer(room * 4L) }
        PointerPointer<BytePointer>(1L).use { to ->
            to.put(0, out)
            val n = swr_convert(converter, to, room, frame.extended_data(), frame.nb_samples()).coerceAtLeast(0)
            return ByteArray(n * 4).also { out.position(0).get(it) }
        }
    }

    override fun close() {
        if (!converter.isNull) swr_free(converter)
        out.close(); stereo.close()
        av_frame_free(frame); av_packet_free(packet)
        avcodec_free_context(codec)
        media.close()
    }

    companion object { const val RATE = 48_000 }
}

/** Plays a clip's sound, and knows exactly which moment is coming out of the speakers. */
class Sound(private val file: File) : AutoCloseable {
    @Volatile private var line: SourceDataLine? = null
    @Volatile private var turn = 0
    @Volatile private var startUs = NO_TIME

    /** The moment that can be heard now, or null if nothing is playing. */
    val nowUs: Long?
        get() {
            val line = line ?: return null
            val start = startUs
            val played = line.longFramePosition
            return if (start == NO_TIME || played <= 0 || !line.isActive) null else start + played * 1_000_000 / SoundReader.RATE
        }

    fun play(fromUs: Long) {
        stop()
        val mine = ++turn
        Thread({ run(mine, fromUs) }, "SkyGrade sound").apply { isDaemon = true; start() }
    }

    fun stop() {
        turn++
        startUs = NO_TIME
        // Closing also wakes up the thread if it's waiting to hand over more sound.
        line?.let { runCatching { it.stop(); it.close() } }
        line = null
    }

    private fun run(mine: Int, fromUs: Long) {
        try {
            SoundReader(file).use { reader ->
                reader.seek(fromUs)
                val format = AudioFormat(SoundReader.RATE.toFloat(), 16, 2, true, false)
                AudioSystem.getSourceDataLine(format).use { out ->
                    out.open(format, SoundReader.RATE * 4 / 5) // a fifth of a second
                    if (turn != mine) return
                    line = out
                    var first = true
                    while (turn == mine) {
                        val (us, data) = reader.next() ?: break
                        // The sound before the wanted moment isn't played.
                        val skip = ((fromUs - us) * SoundReader.RATE / 1_000_000 * 4).coerceIn(0, data.size.toLong()).toInt()
                        if (skip == data.size) continue
                        if (first) { startUs = us + skip / 4 * 1_000_000L / SoundReader.RATE; out.start(); first = false }
                        var at = skip
                        while (at < data.size && turn == mine) at += out.write(data, at, minOf(data.size - at, 4096))
                    }
                    if (turn == mine) out.drain()
                    if (line === out) line = null
                }
            }
        } catch (e: Exception) {
            // A clip without sound is better than no clip.
            if (turn == mine) { Log.w("No sound", e); line = null }
        }
    }

    override fun close() = stop()
}
