package com.skygrade.app.engine

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import org.bytedeco.ffmpeg.global.avutil.*
import org.bytedeco.ffmpeg.global.swscale.*
import org.bytedeco.javacpp.DoublePointer
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import java.io.File

/** A small picture of a clip's first frame, to look at while the player starts. Null for turned clips, which would lie on their side. */
fun firstFrame(file: File): ImageBitmap? = ClipReader(file, false).use { reader ->
    if (reader.info.turn != 0) return null
    val frame = reader.next() ?: return null
    val width = 512
    val height = (width / reader.info.aspect).toInt().coerceAtLeast(2)
    val small = av_frame_alloc().format(AV_PIX_FMT_RGBA).width(width).height(height)
    try {
        av_frame_get_buffer(small, 1)
        val scaler = sws_getContext(frame.width(), frame.height(), frame.format(), width, height, AV_PIX_FMT_RGBA, SWS_AREA, null, null, null as DoublePointer?)
        if (reader.info.matrix != ColorMatrix.Bt601)
            sws_setColorspaceDetails(scaler, sws_getCoefficients(SWS_CS_ITU709), 0, sws_getCoefficients(SWS_CS_ITU709), 0, 0, 1 shl 16, 1 shl 16)
        sws_scale_frame(scaler, small, frame)
        sws_freeContext(scaler)
        val pixels = ByteArray(small.linesize(0) * height)
        small.data(0).get(pixels)
        Image.makeRaster(ImageInfo(width, height, ColorType.RGBA_8888, ColorAlphaType.OPAQUE), pixels, small.linesize(0)).toComposeImageBitmap()
    } finally {
        av_frame_free(small)
        ClipReader.free(frame)
    }
}
