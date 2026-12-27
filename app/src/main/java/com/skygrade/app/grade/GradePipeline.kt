package com.skygrade.app.grade

import android.annotation.SuppressLint
import android.content.Context
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES30
import android.os.Handler
import androidx.media3.common.ColorInfo
import androidx.media3.common.DebugViewProvider
import androidx.media3.common.Effect
import androidx.media3.common.Format
import androidx.media3.common.GlObjectsProvider
import androidx.media3.common.GlTextureInfo
import androidx.media3.common.VideoFrameProcessingException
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
 *
 * With [tenBitOutput] the finished frames go to the video encoder in 10 bits too.
 */
class TenBitGlObjectsProvider(
    private val tenBitOutput: Boolean = false, private val base: DefaultGlObjectsProvider = DefaultGlObjectsProvider(),
) : GlObjectsProvider by base {

    private var useTenBit = false

    override fun createEglContext(eglDisplay: EGLDisplay, openGlVersion: Int, configAttributes: IntArray): EGLContext {
        val wanted = if (tenBitOutput && openGlVersion >= 3) GlUtil.EGL_CONFIG_ATTRIBUTES_RGBA_1010102 else configAttributes
        val context = base.createEglContext(eglDisplay, openGlVersion, wanted)
        // HDR frames already use 16-bit textures, so leave those alone.
        useTenBit = openGlVersion >= 3 && !configAttributes.contentEquals(GlUtil.EGL_CONFIG_ATTRIBUTES_RGBA_1010102)
        return context
    }

    override fun createEglSurface(display: EGLDisplay, surface: Any, colorTransfer: Int, isEncoderInputSurface: Boolean): EGLSurface {
        if (!tenBitOutput || !useTenBit || !isEncoderInputSurface) return base.createEglSurface(display, surface, colorTransfer, isEncoderInputSurface)
        // Media3 only asks for 10 bits when the video is HDR, and log footage isn't.
        val config = checkNotNull(tenBitConfig(display)) { "No 10-bit surfaces" }
        val made = EGL14.eglCreateWindowSurface(display, config, surface, intArrayOf(EGL14.EGL_NONE), 0)
        GlUtil.checkEglException("Couldn't make a 10-bit surface")
        return made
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

private fun tenBitConfig(display: EGLDisplay): EGLConfig? {
    val found = arrayOfNulls<EGLConfig>(1)
    EGL14.eglChooseConfig(display, GlUtil.EGL_CONFIG_ATTRIBUTES_RGBA_1010102, 0, found, 0, 1, IntArray(1), 0)
    return found[0]
}

/** Whether the GPU can hand 10-bit frames to a video encoder. */
fun gpuGivesTenBit(): Boolean = runCatching { tenBitConfig(GlUtil.getDefaultEglDisplay()) != null }.getOrDefault(false)

/** Builds Media3's frame processor with 10-bit textures, for preview and export. */
class GradeFrameProcessorFactory(
    private val settings: GradeSettings, private val canRedraw: Boolean, private val tenBitOutput: Boolean = false,
) : VideoFrameProcessor.Factory {
    override fun create(
        context: Context, debugViewProvider: DebugViewProvider, outputColorInfo: ColorInfo,
        renderFramesAutomatically: Boolean, listenerExecutor: Executor, listener: VideoFrameProcessor.Listener,
    ): VideoFrameProcessor {
        val gate = RedrawGate { settings.drawn }
        val processor = DefaultVideoFrameProcessor.Factory.Builder()
            .setGlObjectsProvider(TenBitGlObjectsProvider(tenBitOutput))
            .setEnableReplayableCache(canRedraw)
            .build()
            .create(context, debugViewProvider, withoutHdr(outputColorInfo) ?: outputColorInfo, renderFramesAutomatically, listenerExecutor,
                if (canRedraw) Watched(listener, gate) else listener)
        // Media3 would turn a clip that's labelled HDR into light first. Samsung Log has to come through as it was filmed.
        return object : VideoFrameProcessor by processor {
            override fun registerInputStream(inputType: Int, format: Format, effects: List<Effect>, offsetToAddUs: Long) =
                processor.registerInputStream(inputType, withoutHdr(format.colorInfo)?.let { format.buildUpon().setColorInfo(it).build() } ?: format,
                    effects, offsetToAddUs)

            override fun redraw() {
                gate.settle()
                gate.started()
                processor.redraw()
            }

            override fun flush() {
                gate.settle()
                processor.flush()
                gate.jumped()
            }
        }
    }

    /** Tells [gate] when a redraw is done. Kotlin's "by" skips Java's default methods, so they're all here. Check them whenever Media3 is updated. */
    private class Watched(private val to: VideoFrameProcessor.Listener, private val gate: RedrawGate) : VideoFrameProcessor.Listener {
        override fun onInputStreamRegistered(inputType: Int, format: Format, effects: List<Effect>) = to.onInputStreamRegistered(inputType, format, effects)
        override fun onOutputSizeChanged(width: Int, height: Int) = to.onOutputSizeChanged(width, height)
        override fun onOutputFrameRateChanged(frameRate: Float) = to.onOutputFrameRateChanged(frameRate)
        override fun onOutputFrameAvailableForRendering(presentationTimeUs: Long, isRedrawnFrame: Boolean) {
            to.onOutputFrameAvailableForRendering(presentationTimeUs, isRedrawnFrame)
            if (isRedrawnFrame) gate.finished()
        }
        override fun onError(exception: VideoFrameProcessingException) {
            to.onError(exception)
            gate.finished()
        }
        override fun onEnded() = to.onEnded()
    }

    /** The label to use instead, or null if the clip's own is fine. */
    private fun withoutHdr(label: ColorInfo?) =
        if (ColorInfo.isTransferHdr(label) && !settings.isHdr(label)) ColorInfo.SDR_BT709_LIMITED else null
}

/** Plays video through [GradeFrameProcessorFactory], and lets a paused frame be redrawn when the look changes. */
class GradeRenderersFactory(context: Context, private val settings: GradeSettings) : DefaultRenderersFactory(context) {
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
                    .setVideoGraphFactory(SingleInputVideoGraph.Factory(GradeFrameProcessorFactory(settings, canRedraw = true)))
                    .setEnablePlaylistMode(true)
                    .setClock(clock)
                    .build()
        }
    }
}
