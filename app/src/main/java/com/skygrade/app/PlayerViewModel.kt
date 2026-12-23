package com.skygrade.app

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.mediacodec.MediaCodecDecoderException
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.CopyOnWriteArraySet

data class PlayerState(
    val uri: Uri? = null,
    val name: String = "",
    val details: String = "",
    val aspect: Float = 16f / 9f,
    val durationMs: Long = 0,
    val loading: Boolean = false,
    val playing: Boolean = false,
    val ended: Boolean = false,
    val error: ClipError? = null,
)

/** Owns the player, so rotating the phone never interrupts the clip. The source file is only ever read. */
class PlayerViewModel(app: Application, private val saved: SavedStateHandle) : AndroidViewModel(app) {

    private val _state = MutableStateFlow(PlayerState())
    val state = _state.asStateFlow()

    private val _position = MutableStateFlow(0L)
    val position = _position.asStateFlow()

    private var ticker: Job? = null
    private var videoFormat: Format? = null
    private var formatSupported = true
    private var recoveries = 0

    /** Decoders that accepted the current clip but then couldn't play it. */
    private val failedDecoders = CopyOnWriteArraySet<String>()

    private val decoders = MediaCodecSelector { mime, secure, tunneling ->
        val all = MediaCodecSelector.DEFAULT.getDecoderInfos(mime, secure, tunneling)
        all.filter { it.name !in failedDecoders }.ifEmpty { all }
    }

    val player: ExoPlayer = ExoPlayer.Builder(app)
        .setRenderersFactory(DefaultRenderersFactory(app).setEnableDecoderFallback(true).setMediaCodecSelector(decoders))
        .setAudioAttributes(
            AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
            /* handleAudioFocus = */ true,
        )
        .setHandleAudioBecomingNoisy(true)
        .build()

    init {
        // Route frames through Media3's GPU effect pipeline from day one. The LUT and the
        // sliders slot in here later, and export uses the same effects.
        player.setVideoEffects(emptyList())
        player.addListener(Events())
        saved.get<Uri>(KEY_URI)?.let { open(it, saved[KEY_POSITION] ?: 0L, play = false) }
    }

    fun open(uri: Uri) {
        // Remember access, so the clip can be restored if Android closes the app in the background.
        runCatching {
            getApplication<Application>().contentResolver
                .takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        open(uri, 0L, play = true)
    }

    private fun open(uri: Uri, startMs: Long, play: Boolean) {
        saved[KEY_URI] = uri
        videoFormat = null
        recoveries = 0
        failedDecoders.clear()
        _position.value = startMs
        _state.value = PlayerState(uri = uri, loading = true)
        viewModelScope.launch {
            val name = withContext(Dispatchers.IO) { displayName(uri) }
            _state.update { if (it.uri == uri) it.copy(name = name) else it }
        }
        player.setMediaItem(MediaItem.fromUri(uri), startMs)
        player.playWhenReady = play
        player.prepare()
    }

    fun close() {
        player.stop()
        player.clearMediaItems()
        saved.remove<Uri>(KEY_URI)
        _state.value = PlayerState()
        _position.value = 0
    }

    fun retry() {
        failedDecoders.clear()
        _state.update { it.copy(error = null, loading = true) }
        player.prepare()
    }

    fun togglePlay() {
        if (player.playbackState == Player.STATE_ENDED) {
            player.seekTo(0)
            player.play()
        } else {
            player.playWhenReady = !player.playWhenReady
        }
    }

    fun pause() {
        player.pause()
        saved[KEY_POSITION] = player.currentPosition
    }

    /** Scrubbing mode holds playback and drops stale seeks, so 4K keeps up with a moving finger. */
    fun scrubTo(ms: Long) {
        if (!player.isScrubbingModeEnabled) player.isScrubbingModeEnabled = true
        player.seekTo(ms.coerceIn(0, _state.value.durationMs))
        _position.value = player.currentPosition
    }

    fun endScrub() {
        player.isScrubbingModeEnabled = false
    }

    private fun fail(error: ClipError) {
        player.stop()
        _state.update { it.copy(error = error, loading = false) }
    }

    private fun displayName(uri: Uri): String = runCatching {
        getApplication<Application>().contentResolver
            .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull()
        // The photo picker hides real file names and gives a bare number instead.
        ?.takeUnless { it.substringBeforeLast('.').all(Char::isDigit) }
        ?: "Your clip"

    private inner class Events : Player.Listener {
        override fun onTracksChanged(tracks: Tracks) {
            if (!tracks.isEmpty) checkVideoTrack(tracks)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY || playbackState == Player.STATE_ENDED) {
                if (player.currentTracks.isEmpty) checkVideoTrack(player.currentTracks)
            }
        }

        override fun onRenderedFirstFrame() {
            recoveries = 0
            _state.update { it.copy(loading = false) }
        }

        override fun onPlayerError(error: PlaybackException) {
            if (switchDecoder(error) || recoverFromTimeout(error)) player.prepare()
            else {
                // Failing on a format the phone never claimed to support isn't an interruption, so say what it really is.
                val code = if (error.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED && !formatSupported)
                    PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES else error.errorCode
                _state.update { it.copy(error = describePlaybackError(code, videoFormat), loading = false) }
            }
        }

        override fun onEvents(player: Player, events: Player.Events) {
            _state.update {
                it.copy(
                    durationMs = player.duration.takeIf { d -> d != C.TIME_UNSET } ?: it.durationMs,
                    playing = player.playWhenReady && player.playbackState != Player.STATE_ENDED,
                    ended = player.playbackState == Player.STATE_ENDED,
                )
            }
            if (player.playbackState != Player.STATE_IDLE) _position.value = player.currentPosition
            trackPosition(player.isPlaying)
        }
    }

    /** Leaving the app mid-frame can take too long and stop the player. The clip is fine, so quietly start it again. */
    private fun recoverFromTimeout(error: PlaybackException): Boolean =
        error.errorCode == PlaybackException.ERROR_CODE_TIMEOUT && recoveries++ < 3

    /** Some decoders claim to support a clip, then fail on its first frames. If so, move on to the next one. */
    private fun switchDecoder(error: PlaybackException): Boolean {
        val failed = (error.cause as? MediaCodecDecoderException)?.codecInfo?.name ?: return false
        val mime = videoFormat?.sampleMimeType ?: return false
        if (!_state.value.loading || !failedDecoders.add(failed)) return false
        return runCatching { MediaCodecSelector.DEFAULT.getDecoderInfos(mime, false, false) }
            .getOrDefault(emptyList()).any { it.name !in failedDecoders }
    }

    /** ExoPlayer quietly plays just the sound when it can't show the video, so check for that here. */
    private fun checkVideoTrack(tracks: Tracks) {
        val video = tracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }
        val chosen = video.firstOrNull { it.isSelected } ?: video.firstOrNull()
        when {
            chosen == null -> fail(ClipError(
                "No video found in this file",
                "This file has no video that the app can read. Try an MP4 or MOV clip in H.264 or HEVC.", "NO_VIDEO_TRACK"))

            !chosen.isSelected -> fail(describePlaybackError(
                PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED, chosen.getTrackFormat(0)).copy(canRetry = false))

            else -> {
                val i = (0 until chosen.length).first { chosen.isTrackSelected(it) }
                val format = chosen.getTrackFormat(i)
                videoFormat = format
                formatSupported = chosen.isTrackSupported(i)
                // With GPU effects on, Media3 doesn't report the video size, so take the shape from the track.
                _state.update { it.copy(details = format.summary(), aspect = format.displayAspect() ?: it.aspect) }
            }
        }
    }

    private fun trackPosition(run: Boolean) {
        if (!run) {
            ticker?.cancel()
            ticker = null
        } else if (ticker == null) {
            ticker = viewModelScope.launch {
                while (isActive) {
                    _position.value = player.currentPosition
                    delay(33)
                }
            }
        }
    }

    override fun onCleared() = player.release()

    private companion object {
        const val KEY_URI = "uri"
        const val KEY_POSITION = "position"
    }
}
