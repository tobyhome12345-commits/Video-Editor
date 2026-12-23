package com.skygrade.app.grade

import android.annotation.SuppressLint
import android.content.Context
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.GLES30
import android.os.Handler
import androidx.media3.common.ColorInfo
import androidx.media3.common.DebugViewProvider
import androidx.media3.common.GlObjectsProvider
import androidx.media3.common.GlTextureInfo
import androidx.media3.common.VideoFrameProcessor
import androidx.media3.common.util.GlUtil
import androidx.media3.effect.DefaultGlObjectsProvider
import androidx.media3.effect.DefaultVideoFrameProcessor
import androidx.media3.effect.SingleInputVideoGraph
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer
import androidx.media3.exoplayer.video.PlaybackVideoGraphWrapper
import androidx.media3.exoplayer.video.VideoFrameReleaseControl
import androidx.media3.exoplayer.video.VideoRendererEventListener
import java.util.concurrent.Executor

/**
 * Keeps 10 bits per colour between processing steps.
 *
 * Media3 stores SDR frames, which includes D-Log, in 8-bit textures. A LUT stretches log footage a
 * lot, so rounding to 8 bits first would leave visible bands in skies. RGB10_A2 takes the same memory.
 */
class TenBitGlObjectsProvider(private val base: DefaultGlObjectsProvider = DefaultGlObjectsProvider()) :
    GlObjectsProvider by base {

    private var useTenBit = false

    override fun createEglContext(eglDisplay: EGLDisplay, openGlVersion: Int, configAttributes: IntArray): EGLContext {
        val context = base.createEglContext(eglDisplay, openGlVersion, configAttributes)
        // HDR frames already use 16-bit textures, so leave those alone.
        useTenBit = openGlVersion >= 3 && !configAttributes.contentEquals(GlUtil.EGL_CONFIG_ATTRIBUTES_RGBA_1010102)
        return context
    }

    override fun createBuffersForTexture(texId: Int, width: Int, height: Int): GlTextureInfo {
        if (useTenBit) {
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texId)
            GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGB10_A2, width, height, 0,
                GLES30.GL_RGBA, GLES30.GL_UNSIGNED_INT_2_10_10_10_REV, null)
            GlUtil.checkGlError()
        }
        return base.createBuffersForTexture(texId, width, height)
    }
}

/** Builds Media3's frame processor with 10-bit textures. Export will go through this too. */
class GradeFrameProcessorFactory(private val canRedraw: Boolean) : VideoFrameProcessor.Factory {
    override fun create(
        context: Context, debugViewProvider: DebugViewProvider, outputColorInfo: ColorInfo,
        renderFramesAutomatically: Boolean, listenerExecutor: Executor, listener: VideoFrameProcessor.Listener,
    ): VideoFrameProcessor = DefaultVideoFrameProcessor.Factory.Builder()
        .setGlObjectsProvider(TenBitGlObjectsProvider())
        .setEnableReplayableCache(canRedraw)
        .build()
        .create(context, debugViewProvider, outputColorInfo, renderFramesAutomatically, listenerExecutor, listener)
}

/** Plays video through [GradeFrameProcessorFactory], and lets a paused frame be redrawn when the look changes. */
class GradeRenderersFactory(context: Context) : DefaultRenderersFactory(context) {
    override fun buildVideoRenderers(
        context: Context, extensionRendererMode: Int, mediaCodecSelector: MediaCodecSelector, enableDecoderFallback: Boolean,
        eventHandler: Handler, eventListener: VideoRendererEventListener, allowedVideoJoiningTimeMs: Long, out: ArrayList<Renderer>,
    ) {
        val builder = MediaCodecVideoRenderer.Builder(context)
            .setCodecAdapterFactory(codecAdapterFactory)
            .setMediaCodecSelector(mediaCodecSelector)
            .setAllowedJoiningTimeMs(allowedVideoJoiningTimeMs)
            .setEnableDecoderFallback(enableDecoderFallback)
            .setEventHandler(eventHandler)
            .setEventListener(eventListener)
            .setMaxDroppedFramesToNotify(MAX_DROPPED_VIDEO_FRAME_COUNT_TO_NOTIFY)
        out += object : MediaCodecVideoRenderer(builder) {
            // Media3 has no public way yet to redraw a paused frame or to pick the frame processor, so this
            // uses one of its internal builders. Check this class again whenever Media3 is updated.
            @SuppressLint("RestrictedApi")
            override fun createPlaybackVideoGraphWrapper(context: Context, control: VideoFrameReleaseControl) =
                PlaybackVideoGraphWrapper.Builder(context, control)
                    .setVideoGraphFactory(SingleInputVideoGraph.Factory(GradeFrameProcessorFactory(canRedraw = true)))
                    .setEnablePlaylistMode(true)
                    .setClock(clock)
                    .build()
        }
    }
}
