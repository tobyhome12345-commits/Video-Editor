package com.skygrade.app.engine

import com.skygrade.app.formatFps
import org.bytedeco.ffmpeg.global.avcodec
import org.bytedeco.ffmpeg.global.avutil

enum class Transfer(val label: String?) { Sdr(null), Hlg("HLG"), Pq("HDR10") }

/** How much red and blue count towards brightness, which sets how a video turns into RGB. */
enum class ColorMatrix(red: Float, blue: Float) {
    Bt709(0.2126f, 0.0722f), Bt601(0.299f, 0.114f), Bt2020(0.2627f, 0.0593f);
    val weights = red to blue
}

/** What's in a video file. Sizes are as stored, before [turn]. */
data class VideoInfo(
    val width: Int, val height: Int,
    /** How far to turn the picture to show it upright, in degrees clockwise. */
    val turn: Int,
    /** Shape of a pixel. Nearly always 1. */
    val pixelAspect: Float,
    val fps: Float,
    val codec: Int, val codecName: String,
    val bits: Int,
    val transfer: Transfer, val matrix: ColorMatrix, val fullRange: Boolean,
    val durationMs: Long,
    val hasAudio: Boolean,
) {
    val hdr get() = transfer != Transfer.Sdr
    val tenBit get() = bits >= 10
    private val sideways get() = turn % 180 != 0
    val shownWidth get() = if (sideways) height else width
    val shownHeight get() = if (sideways) width else height
    val aspect: Float get() = (width * pixelAspect / height).let { if (sideways) 1 / it else it }

    /** The same line that the phone shows under a clip's name. */
    fun summary() = listOfNotNull("$width × $height", formatFps(fps), codecName, "$bits-bit", transfer.label).joinToString("  ·  ")

    companion object {
        fun codecName(id: Int): String = when (id) {
            avcodec.AV_CODEC_ID_HEVC -> "HEVC"
            avcodec.AV_CODEC_ID_H264 -> "H.264"
            avcodec.AV_CODEC_ID_AV1 -> "AV1"
            avcodec.AV_CODEC_ID_VP9 -> "VP9"
            avcodec.AV_CODEC_ID_PRORES -> "ProRes"
            else -> avcodec.avcodec_get_name(id)?.string?.uppercase() ?: "Unknown codec"
        }
    }
}

/** Where the numbers for brightness and colour sit in a decoded frame. */
data class PixelLayout(
    val bytes: Int, val depth: Int, val shift: Int,
    /** Both colours take turns in one plane, like graphics cards do it. */
    val paired: Boolean,
    /** How often the colour planes are halved. */
    val chromaX: Int, val chromaY: Int,
    val fullRange: Boolean,
) {
    val planes get() = if (paired) 2 else 3

    companion object {
        /** Null for formats the [Painter] can't take as they are. */
        fun of(format: Int): PixelLayout? {
            val d = avutil.av_pix_fmt_desc_get(format) ?: return null
            val odd = (avutil.AV_PIX_FMT_FLAG_BE or avutil.AV_PIX_FMT_FLAG_RGB or avutil.AV_PIX_FMT_FLAG_PAL or
                avutil.AV_PIX_FMT_FLAG_HWACCEL or avutil.AV_PIX_FMT_FLAG_FLOAT or avutil.AV_PIX_FMT_FLAG_BITSTREAM).toLong()
            if (d.flags() and odd != 0L || d.nb_components() < 3) return null
            val (y, u, v) = List(3) { d.comp(it) }
            val bytes = if (y.depth() + y.shift() > 8) 2 else 1
            if (y.step() != bytes || y.plane() != 0 || u.depth() != y.depth()) return null
            val paired = u.plane() == 1 && v.plane() == 1 && u.step() == 2 * bytes && u.offset() == 0
            val planar = u.plane() == 1 && v.plane() == 2 && u.step() == bytes
            if (!paired && !planar) return null
            return PixelLayout(bytes, y.depth(), y.shift(), paired, d.log2_chroma_w().toInt(), d.log2_chroma_h().toInt(),
                format in listOf(avutil.AV_PIX_FMT_YUVJ420P, avutil.AV_PIX_FMT_YUVJ422P, avutil.AV_PIX_FMT_YUVJ444P))
        }
    }
}
