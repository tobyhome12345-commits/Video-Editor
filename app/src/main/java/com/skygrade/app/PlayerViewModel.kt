package com.skygrade.app

import android.app.Application
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import android.provider.OpenableColumns
import android.util.Log
import android.util.Size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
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
import androidx.media3.common.VideoFrameProcessor
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.mediacodec.MediaCodecDecoderException
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import com.skygrade.app.grade.Adjustments
import com.skygrade.app.grade.BarMove
import com.skygrade.app.grade.BarSize
import com.skygrade.app.grade.BarStyle
import com.skygrade.app.grade.Border
import com.skygrade.app.grade.BorderMove
import com.skygrade.app.grade.BorderSize
import com.skygrade.app.grade.BorderStyle
import com.skygrade.app.grade.ClipExporter
import com.skygrade.app.grade.ClipFacts
import com.skygrade.app.grade.ColourMix
import com.skygrade.app.grade.CubeLut
import com.skygrade.app.grade.Film
import com.skygrade.app.grade.FilmBars
import com.skygrade.app.grade.Hue
import com.skygrade.app.grade.HuePart
import com.skygrade.app.grade.GradeEffect
import com.skygrade.app.grade.GradeRenderersFactory
import com.skygrade.app.grade.GradeSettings
import com.skygrade.app.grade.LutEntry
import com.skygrade.app.grade.LutException
import com.skygrade.app.grade.LutFade
import com.skygrade.app.grade.LutLibrary
import com.skygrade.app.grade.LutPreviews
import com.skygrade.app.grade.MiniTool
import com.skygrade.app.grade.Miniature
import com.skygrade.app.grade.Steady
import com.skygrade.app.grade.Steps
import com.skygrade.app.grade.Title
import com.skygrade.app.grade.TitleFont
import com.skygrade.app.grade.TitlePlace
import com.skygrade.app.grade.TitleSize
import com.skygrade.app.grade.TitleTime
import com.skygrade.app.grade.Tool
import com.skygrade.app.grade.Trim
import com.skygrade.app.grade.bytes
import com.skygrade.app.grade.isTenBit
import com.skygrade.app.grade.readFacts
import com.skygrade.app.gyro.GyroInfo
import com.skygrade.app.gyro.GyroReader
import com.skygrade.app.gyro.Lens
import com.skygrade.app.gyro.StabResult
import com.skygrade.app.gyro.StabSettings
import com.skygrade.app.gyro.StabStore
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArraySet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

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
    /** HDR clips play normally, but LUTs and sliders aren't made for them. */
    val hdr: Boolean = false,
    val film: Film = Film.DLog,
    /** Null while the clip is still being checked. */
    val gyro: GyroInfo? = null,
)

/** A clip that was just picked, waiting for the user to say what it was filmed with. */
data class PickedClip(val uri: Uri, val name: String = "", val still: Bitmap? = null)

data class LutState(
    val library: List<LutEntry> = emptyList(),
    /** The LUT on screen, or null for the original look. */
    val active: LutEntry? = null,
    val busy: Boolean = false,
    /** Something went wrong, in words for the user. */
    val problem: String? = null,
)

/** The Stabilise button and what's under Advanced. */
data class StabState(
    val on: Boolean = false,
    val settings: StabSettings = StabSettings(),
    /** Working out the camera path. */
    val busy: Boolean = false,
    /** How the clip is being steadied, or null if that hasn't been worked out. */
    val result: StabResult? = null,
    /** Waiting for the user to say which lens the clip was filmed with. */
    val choosingLens: Boolean = false,
    /** Lenses that match the search, or null while looking. */
    val lenses: List<Lens>? = null,
    /** Something went wrong, in words for the user. */
    val problem: String? = null,
)

/** Owns the player, so rotating the phone never interrupts the clip. The source file is only ever read. */
class PlayerViewModel(app: Application, private val saved: SavedStateHandle) : AndroidViewModel(app) {

    private val _state = MutableStateFlow(PlayerState())
    val state = _state.asStateFlow()

    private val _position = MutableStateFlow(0L)
    val position = _position.asStateFlow()

    /** The LUTs for one kind of log, and what they look like. */
    private class Looks(app: Application, film: Film) {
        val library = LutLibrary(File(app.filesDir, checkNotNull(film.luts)), app.assets, film.builtIn)
        val previews = LutPreviews(app, library, film)
    }
    private val looks = Film.entries.filter { it.luts != null }.associateWith { Looks(app, it) }

    /** What the clip was filmed with. It has a LUT library and slider positions of its own. */
    private var film = Film.entries.find { it.name == saved.get<String>(KEY_FILM) } ?: Film.DLog

    /** A film without LUTs never shows these, so it doesn't matter which it gets. */
    private val library get() = (looks[film] ?: looks.getValue(Film.DLog)).library
    val previews get() = (looks[film] ?: looks.getValue(Film.DLog)).previews
    private val grade = GradeSettings()

    /** How the user left the other films: the LUT, and the sliders. */
    private val left = HashMap<Film, Pair<String?, Adjustments>>()

    private val _picked = MutableStateFlow(saved.get<Uri>(KEY_PICKED)?.let { PickedClip(it) })
    val picked = _picked.asStateFlow()
    private var pickedJob: Job? = null
    private val gyroReader = GyroReader(app)
    private val _luts = MutableStateFlow(LutState())
    val luts = _luts.asStateFlow()

    /** Where the before/after line sits across the picture, from 0 to 1. */
    private val _split = MutableStateFlow(saved[KEY_SPLIT] ?: 0.5f)
    val split = _split.asStateFlow()

    private val _adjust = MutableStateFlow(
        saved.get<FloatArray>(KEY_ADJUST)
            ?.foldIndexed(Adjustments()) { i, all, value -> all.with(Tool.entries[i], value) }.let { it ?: Adjustments() }
            .copy(mix = ColourMix.of(saved[KEY_MIX])))
    val adjust = _adjust.asStateFlow()

    private val _bars = MutableStateFlow(
        saved.get<IntArray>(KEY_BARS)?.let { FilmBars(BarStyle.entries[it[0]], BarSize.entries[it[1]]) } ?: FilmBars())
    val bars = _bars.asStateFlow()
    private var barsJob: Job? = null

    private val _border = MutableStateFlow(
        saved.get<IntArray>(KEY_BORDER)?.let { Border(BorderStyle.entries[it[0]], BorderSize.entries[it[1]], saved[KEY_BORDER_TEXT] ?: "") } ?: Border())
    val border = _border.asStateFlow()
    private var borderJob: Job? = null

    private val _title = MutableStateFlow(saved.get<IntArray>(KEY_TITLE)?.let {
        Title(saved[KEY_TITLE_TEXT] ?: "", TitleFont.entries[it[0]], TitleSize.entries[it[1]], TitlePlace.entries[it[2]], TitleTime.entries[it[3]])
    } ?: Title())
    val title = _title.asStateFlow()
    private var titleJob: Job? = null

    /** How tilt-shift is set. It's only used for clips that were opened for that. */
    private val _mini = MutableStateFlow(saved.get<FloatArray>(KEY_MINI)?.let { v ->
        MiniTool.entries.foldIndexed(Miniature()) { i, all, tool -> all.with(tool, v[i]) }.copy(steps = Steps.entries[v[MiniTool.entries.size].toInt()], speed = v.last().toInt())
    } ?: Miniature())
    val mini = _mini.asStateFlow()

    /** The part of the clip to keep, or null for all of it. */
    private val _trim = MutableStateFlow(saved.get<LongArray>(KEY_TRIM)?.let { Trim(it[0], it[1]) })
    val trim = _trim.asStateFlow()

    private val stabStore = StabStore(app)
    private val _stab = MutableStateFlow(StabState(settings = stabStore.settings))
    val stab = _stab.asStateFlow()
    private var stabJob: Job? = null
    private var lensJob: Job? = null

    /** One at a time and in order, so the last change always wins. */
    private val stabLock = Mutex()

    /** A still of the clip that's opening, to look at until the video is there. */
    private val _poster = MutableStateFlow<Bitmap?>(null)
    val poster = _poster.asStateFlow()
    private var posterJob: Job? = null

    private var fadeJob: Job? = null
    private var sweepJob: Job? = null
    /** Where the line goes back to after the sweep. */
    private var sweepHome = 0f
    private val seen = app.getSharedPreferences("seen", Context.MODE_PRIVATE)

    /** Null when nothing is being exported. */
    private val _export = MutableStateFlow<ExportState?>(null)
    val export = _export.asStateFlow()
    private var exportJob: Job? = null

    private var lutJob: Job? = null
    private var ticker: Job? = null
    private var videoFormat: Format? = null
    private var formatSupported = true
    private var recoveries = 0
    private var restarts = 0
    /** Finished, although the player itself could go on: at the end of the trim, or while showing the last frame again. */
    private var stoppedAtEnd = false

    /** What the user last asked for. A player that breaks can forget a tap on Play it hadn't got to yet. */
    private var wantsToPlay = false
    private var pictureMissing = false
    private var released = false

    /** Decoders that accepted the current clip but then couldn't play it. */
    private val failedDecoders = CopyOnWriteArraySet<String>()

    private val decoders = MediaCodecSelector { mime, secure, tunneling ->
        val all = MediaCodecSelector.DEFAULT.getDecoderInfos(mime, secure, tunneling)
        all.filter { it.name !in failedDecoders }.ifEmpty { all }
    }

    /** Replaced by a fresh one if it breaks, so always read it from here. */
    var player: ExoPlayer by mutableStateOf(newPlayer())
        private set

    /** How fast the clip plays, so the preview goes like the exported video will. */
    private val speed get() = (grade.mini?.speed ?: 1).toFloat()

    private fun newPlayer(): ExoPlayer = ExoPlayer.Builder(getApplication<Application>())
        .setRenderersFactory(GradeRenderersFactory(getApplication(), grade).setEnableDecoderFallback(true).setMediaCodecSelector(decoders))
        .setAudioAttributes(
            AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
            /* handleAudioFocus = */ true,
        )
        .setHandleAudioBecomingNoisy(true)
        .build()
        .apply {
            setVideoEffects(listOf(GradeEffect(grade)))
            setPlaybackSpeed(speed)
            addListener(Events())
        }

    init {
        grade.split = _split.value
        grade.adjustments = _adjust.value
        grade.bars = BarMove(_bars.value)
        grade.border = BorderMove(_border.value)
        grade.title = _title.value
        grade.titleAt = _title.value.place.at
        grade.film = film
        grade.mini = _mini.value.takeIf { film == Film.TiltShift }
        player.setPlaybackSpeed(speed)
        viewModelScope.launch {
            combine(_state, _trim) { state, trim -> (trim?.start ?: 0) * 1000..(trim?.end ?: state.durationMs) * 1000 }.collect { grade.kept = it }
        }
        loadLuts(saved[KEY_LUT])
        saved.get<Uri>(KEY_URI)?.let { open(it, saved[KEY_POSITION] ?: 0L, play = false) }
        _picked.value?.let { pick(it.uri) }
    }

    /** Fills the library for the current film, and picks the LUT that was on. */
    private fun loadLuts(active: String?) {
        val of = film
        if (of.luts == null) return
        viewModelScope.launch {
            val entries = withContext(Dispatchers.IO) { library.list() }
            if (film != of) return@launch
            _luts.update { it.copy(library = entries) }
            entries.find { it.id == active }?.let(::selectLut)
        }
    }

    /** The user chose this clip. Next is saying what it was filmed with. */
    fun pick(uri: Uri) {
        val app = getApplication<Application>()
        // Remember access, so the clip can be restored if Android closes the app in the background.
        runCatching { app.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        saved[KEY_PICKED] = uri
        _picked.value = PickedClip(uri)
        pickedJob?.cancel()
        pickedJob = viewModelScope.launch {
            val name = withContext(Dispatchers.IO) { displayName(uri) }
            _picked.update { it?.copy(name = name) }
            val still = withContext(Dispatchers.IO) { thumbnail(uri) }
            _picked.update { it?.copy(still = still) }
        }
    }

    fun forgetPicked() {
        pickedJob?.cancel()
        saved.remove<Uri>(KEY_PICKED)
        _picked.value = null
    }

    private fun thumbnail(uri: Uri): Bitmap? =
        runCatching { getApplication<Application>().contentResolver.loadThumbnail(uri, Size(512, 512), null) }.getOrNull()

    /** Swaps the LUTs and the sliders for the ones that go with [new], the way the user left them. */
    private fun switchTo(new: Film) {
        if (new == film) return
        left[film] = _luts.value.active?.id to _adjust.value
        lutJob?.cancel()
        film = new
        saved[KEY_FILM] = new.name
        grade.film = new
        grade.mini = _mini.value.takeIf { new == Film.TiltShift }
        player.setPlaybackSpeed(speed)
        grade.lut = null
        val (lut, sliders) = left[new] ?: (null to Adjustments())
        saved[KEY_LUT] = lut
        _luts.value = LutState()
        changeAdjust(sliders)
        loadLuts(lut)
    }

    fun open(uri: Uri, film: Film = Film.DLog) {
        val picked = _picked.value
        forgetPicked()
        settle()
        switchTo(film)
        changeTrim(null)
        // The words were about the last clip. How they look can stay.
        setTitle(_title.value.copy(text = ""))
        open(uri, 0L, play = true)
        if (Motion.scale(getApplication()) > 0) posterJob = viewModelScope.launch {
            // The gallery already made this one, so the player never has to wait for it.
            val still = picked?.takeIf { it.uri == uri }?.still ?: withContext(Dispatchers.IO) { thumbnail(uri) } ?: return@launch
            if (!_state.value.loading || _state.value.error != null) return@launch
            // The real shape comes with the video track.
            if (videoFormat == null) _state.update { it.copy(aspect = still.width.toFloat() / still.height) }
            _poster.value = still
        }
    }

    fun clearPoster() { _poster.value = null }

    private fun open(uri: Uri, startMs: Long, play: Boolean) {
        val film = film
        forgetGyro()
        settle()
        saved[KEY_URI] = uri
        // Media3 sets up its colours for the first clip and keeps them. After a clip with wide or HDR colours,
        // a normal or log one would come out wrong, so that one gets a new player.
        if (videoFormat?.colorInfo?.colorSpace == C.COLOR_SPACE_BT2020) {
            trackPosition(false)
            player.release()
            player = newPlayer()
        }
        videoFormat = null
        recoveries = 0
        restarts = 0
        stoppedAtEnd = false
        failedDecoders.clear()
        _position.value = startMs
        _state.value = PlayerState(uri = uri, loading = true, film = film)
        viewModelScope.launch {
            val name = withContext(Dispatchers.IO) { displayName(uri) }
            _state.update { if (it.uri == uri) it.copy(name = name) else it }
            if (!film.gyro) return@launch
            val gyro = withContext(Dispatchers.IO) { gyroReader.read(uri, fileName(uri) ?: "clip.mp4") }
            if (released || _state.value.uri != uri || _state.value.gyro != null) {
                gyro.stabiliser?.close()
                return@launch
            }
            _state.update { it.copy(gyro = gyro) }
            // On again for this clip if that's how the user left it, but without asking for a lens out of the blue.
            if (gyro.found && stabStore.on) stabilise(ask = false)
        }
        player.setMediaItem(MediaItem.fromUri(uri), startMs)
        setPlaying(play)
        player.prepare()
    }

    private fun setPlaying(play: Boolean) {
        wantsToPlay = play
        player.playWhenReady = play
    }

    fun close() {
        forgetGyro()
        settle()
        player.stop()
        player.clearMediaItems()
        saved.remove<Uri>(KEY_URI)
        _state.value = PlayerState()
        _position.value = 0
    }

    fun retry() {
        failedDecoders.clear()
        restarts = 0
        _state.update { it.copy(error = null, loading = true) }
        restart()
    }

    /** Media3's video pipeline can't be used again after it breaks, so carry on from the same spot with a new player. */
    private fun restart() {
        val uri = _state.value.uri ?: return
        val position = clipPosition()
        trackPosition(false)
        player.release()
        player = newPlayer()
        player.setMediaItem(MediaItem.fromUri(uri), position)
        player.playWhenReady = wantsToPlay
        player.prepare()
    }

    /** The player's clock can run past the end while a slow phone catches up on its last frames. */
    private fun clipPosition(): Long {
        val duration = _state.value.durationMs
        return if (duration > 0) player.currentPosition.coerceIn(0, duration) else player.currentPosition
    }

    fun togglePlay() {
        val trim = _trim.value
        val now = player.currentPosition
        val start = trim?.start ?: 0
        val outside = trim != null && (now < start - 50 || now >= trim.end - 50)
        val ended = player.playbackState == Player.STATE_ENDED || stoppedAtEnd
        if (ended || (outside && !player.playWhenReady)) {
            stoppedAtEnd = false
            player.seekTo(start)
            setPlaying(true)
        } else {
            setPlaying(!player.playWhenReady)
        }
    }

    fun pause() {
        setPlaying(false)
        saved[KEY_POSITION] = player.currentPosition
    }

    /** Scrubbing mode holds playback and drops stale seeks, so 4K keeps up with a moving finger. */
    fun scrubTo(ms: Long) {
        stoppedAtEnd = false
        if (!player.isScrubbingModeEnabled) player.isScrubbingModeEnabled = true
        player.seekTo(ms.coerceIn(0, _state.value.durationMs))
        _position.value = player.currentPosition
    }

    fun endScrub() {
        player.isScrubbingModeEnabled = false
    }

    /** Moves one end of the trim and shows that exact frame. Call [endScrub] when the finger lifts. */
    fun trimTo(start: Long, end: Long, showStart: Boolean) {
        val duration = _state.value.durationMs
        if (duration <= 0) return
        setPlaying(false)
        val shortest = minOf(MIN_TRIM_MS, duration)
        val new = if (showStart) Trim(start.coerceIn(0, end - shortest), end) else Trim(start, end.coerceIn(start + shortest, duration))
        changeTrim(new.takeUnless { it.start == 0L && it.end == duration })
        scrubTo(if (showStart) new.start else new.end)
    }

    fun resetTrim() = changeTrim(null)

    private fun changeTrim(trim: Trim?) {
        _trim.value = trim
        saved[KEY_TRIM] = trim?.let { longArrayOf(it.start, it.end) }
    }

    /** Lets go of the last clip's gyro data. */
    private fun forgetGyro() {
        stabJob?.cancel()
        lensJob?.cancel()
        grade.steady = null
        _state.value.gyro?.stabiliser?.close()
        _stab.value = StabState(settings = stabStore.settings)
    }

    fun toggleStabilise() {
        if (_stab.value.on) {
            stabJob?.cancel()
            grade.steady = null
            stabStore.on = false
            _stab.update { it.copy(on = false, busy = false) }
            redraw()
        } else {
            stabStore.on = true
            stabilise(ask = true)
        }
    }

    fun setStab(settings: StabSettings) {
        stabStore.settings = settings
        _stab.update { it.copy(settings = settings) }
        if (_stab.value.on) stabilise(ask = false)
    }

    /** Works out the camera path in the background, and switches to it when it's ready. */
    private fun stabilise(ask: Boolean) {
        val gyro = _state.value.gyro
        val stabiliser = gyro?.stabiliser ?: return
        stabJob?.cancel()
        _stab.update { it.copy(on = true, busy = true, problem = null) }
        stabJob = viewModelScope.launch {
            // A moving slider asks many times a second. Only the last one counts.
            delay(40)
            val result = stabLock.withLock {
                ensureActive()
                val settings = _stab.value.settings
                withContext(Dispatchers.Default) { stabiliser.configure(settings, stabStore.lens(gyro.camera)) }
            }
            when {
                result.needsLens -> {
                    _stab.update { it.copy(on = false, busy = false, result = result) }
                    if (ask) chooseLens()
                }
                result.problem != null -> {
                    Log.e("SkyGrade", "Couldn't stabilise: ${result.problem}")
                    grade.steady = null
                    _stab.update { it.copy(on = false, busy = false, problem = result.problem) }
                }
                else -> {
                    grade.steady = Steady(stabiliser, result.shader)
                    _stab.update { it.copy(busy = false, result = result) }
                }
            }
            redraw()
        }
    }

    fun chooseLens() {
        _stab.update { it.copy(choosingLens = true) }
        // Start with this camera's lenses.
        searchLenses(_state.value.gyro?.camera.orEmpty())
    }

    fun searchLenses(text: String) {
        val stabiliser = _state.value.gyro?.stabiliser ?: return
        lensJob?.cancel()
        _stab.update { it.copy(lenses = null) }
        lensJob = viewModelScope.launch {
            delay(150)
            val found = withContext(Dispatchers.Default) { stabiliser.lenses(text) }
            _stab.update { it.copy(lenses = found) }
        }
    }

    /** Null closes the list without a choice. */
    fun pickLens(lens: Lens?) {
        lensJob?.cancel()
        _stab.update { it.copy(choosingLens = false, lenses = null) }
        if (lens == null) return
        stabStore.setLens(_state.value.gyro?.camera, lens.id)
        stabStore.on = true
        stabilise(ask = false)
    }

    fun dismissStabProblem() = _stab.update { it.copy(problem = null) }

    fun startExport() {
        val state = _state.value
        val format = videoFormat
        if (state.uri == null || format == null || state.durationMs <= 0 || exportJob?.isActive == true) return
        exporting("Exporting your video") {
            try {
                val cropped = _bars.value.crops(state.aspect)
                val saved = ClipExporter(getApplication()).export(state.uri, exportName(state.name), format, state.durationMs, _trim.value, lookNow()) {
                    _export.value = ExportState.Running(it)
                }
                _export.value = ExportState.Done(saved.uri, when {
                    grade.bypass || !format.isTenBit() -> null
                    saved.tenBit -> "It kept its full 10-bit colour."
                    else -> "This phone saved it with 8-bit colour."
                }, cropped = cropped)
            } catch (e: CancellationException) {
                _export.value = null
                throw e
            } catch (e: Exception) {
                Log.e("SkyGrade", "Export failed", e)
                _export.value = ExportState.Failed(describeExportError(e, format))
            }
        }
    }

    /** A copy, so nothing can change the look halfway. The before side stays out of it. */
    private fun lookNow() = GradeSettings().also {
        it.lut = grade.lut // without any fade
        it.adjustments = grade.adjustments
        it.bars = grade.bars
        it.border = grade.border
        it.title = grade.title
        it.titleAt = grade.titleAt
        it.crop = true
        it.bypass = grade.bypass
        it.film = grade.film
        it.mini = grade.mini
        it.steady = grade.steady
        it.turn = grade.turn
    }

    /** Runs [work] with everything an export needs, and gives it all back to the player afterwards. */
    private fun exporting(notice: String, first: ExportState.Running = ExportState.Running(0f), work: suspend () -> Unit) {
        pause()
        settle()
        _export.value = first
        exportJob = viewModelScope.launch {
            val app = getApplication<Application>()
            ExportService.start(app, notice)
            try {
                try {
                    lutJob?.join()
                    stabJob?.join()
                } catch (e: CancellationException) {
                    _export.value = null
                    throw e
                }
                // Phones have a limited number of 4K decoders, so lend the player's to the export.
                player.stop()
                work()
            } finally {
                ExportService.stop(app)
                if (!released) {
                    pictureMissing = true
                    player.prepare()
                }
            }
        }
    }

    fun cancelExport() { exportJob?.cancel() }

    fun dismissExport() {
        if (_export.value is ExportState.Running) return
        batchJob?.cancel()
        _export.value = null
    }

    private var batchJob: Job? = null

    /** Shows the list of clips to export together. The one that's open is the first. */
    fun openBatch() {
        val state = _state.value
        val format = videoFormat
        if (state.uri == null || format == null || state.durationMs <= 0 || _export.value != null) return
        pause()
        settle()
        val trim = _trim.value
        _export.value = ExportState.Ready(
            listOf(BatchClip(state.uri, state.name, lengthMs = trim?.length ?: state.durationMs)),
            steady = state.film.gyro && _stab.value.on, trimmed = trim != null, hdr = grade.bypass,
        )
        readBatch()
    }

    fun addToBatch(uris: List<Uri>) {
        updateBatch { ready ->
            val new = uris.distinct().filter { uri -> ready.clips.none { it.uri == uri } }
            ready.copy(clips = ready.clips + new.map { BatchClip(it, "") })
        }
        readBatch()
    }

    fun removeFromBatch(clip: BatchClip) = updateBatch { ready -> ready.copy(clips = ready.clips.filter { it.uri != clip.uri }) }

    private fun updateBatch(change: (ExportState.Ready) -> ExportState.Ready) = _export.update { if (it is ExportState.Ready) change(it) else it }

    /** Looks at the clips that were added, one by one. */
    private fun readBatch() {
        if (batchJob?.isActive == true) return
        batchJob = viewModelScope.launch {
            val app = getApplication<Application>()
            val exporter = ClipExporter(app)
            val free = withContext(Dispatchers.IO) { exporter.free() }
            updateBatch { it.copy(free = free) }
            while (true) {
                val clip = (_export.value as? ExportState.Ready)?.clips?.find { !it.ready } ?: break
                val open = clip.uri == _state.value.uri
                val read = withContext(Dispatchers.IO) {
                    val named = clip.copy(name = displayName(clip.uri), still = thumbnail(clip.uri))
                    try {
                        val facts = if (open) ClipFacts(checkNotNull(videoFormat), _state.value.durationMs, bytes(app, clip.uri)) else readFacts(app, clip.uri)
                        val length = if (open) clip.lengthMs else facts.durationMs
                        named.copy(facts = facts, lengthMs = length, space = exporter.size(clip.uri, facts, length / (grade.mini?.speed ?: 1)),
                            state = if (!grade.bypass && grade.isHdr(facts.format.colorInfo)) BatchClip.State.Failed(HdrInBatch) else BatchClip.State.Waiting)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w("SkyGrade", "Couldn't read a clip", e)
                        named.copy(state = BatchClip.State.Failed(describeReadError(e)))
                    }
                }
                updateBatch { ready ->
                    // The same video can come from two places, with two addresses. Once is enough.
                    val bytes = read.facts?.bytes ?: 0
                    val twice = bytes > 0 && ready.clips.any { it.uri != read.uri && it.facts?.bytes == bytes }
                    ready.copy(clips = if (twice) ready.clips.filter { it.uri != read.uri } else ready.clips.map { if (it.uri == read.uri) read else it })
                }
            }
        }
    }

    /** One after the other. A clip that can't be done never stops the rest. */
    fun startBatch() {
        val ready = _export.value as? ExportState.Ready ?: return
        if (ready.clips.any { !it.ready } || exportJob?.isActive == true) return
        var clips = ready.clips
        val todo = clips.filter { it.state == BatchClip.State.Waiting }
        if (todo.isEmpty()) return
        val whole = todo.sumOf { it.lengthMs }.coerceAtLeast(1).toFloat()
        exporting(if (todo.size == 1) "Exporting your video" else "Exporting ${todo.size} videos", ExportState.Running(0f, clips, 1, todo.size)) {
            var done = 0L
            var at = 0
            fun show(part: Float) { _export.value = ExportState.Running(part / whole, clips, at, todo.size) }
            fun mark(clip: BatchClip, state: BatchClip.State) {
                clips = clips.map { if (it.uri == clip.uri) it.copy(state = state) else it }
                show(done.toFloat())
            }
            try {
                for (clip in todo) {
                    at++
                    mark(clip, BatchClip.State.Working)
                    val result = try {
                        exportOne(clip, ready.steady) { show(done + it * clip.lengthMs) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.e("SkyGrade", "Export of one of several failed", e)
                        BatchClip.State.Failed(describeExportError(e, clip.facts?.format))
                    }
                    done += clip.lengthMs
                    mark(clip, result)
                }
                _export.value = ExportState.AllDone(clips)
            } catch (e: CancellationException) {
                // The finished ones are real videos in the gallery, so say so.
                _export.value = if (clips.none { it.state is BatchClip.State.Saved }) null
                    else ExportState.AllDone(clips.map { if (it.state == BatchClip.State.Working) it.copy(state = BatchClip.State.Waiting) else it })
                throw e
            }
        }
    }

    private suspend fun exportOne(clip: BatchClip, steady: Boolean, onProgress: (Float) -> Unit): BatchClip.State.Saved {
        val (format, duration) = checkNotNull(clip.facts)
        val look = lookNow()
        val open = clip.uri == _state.value.uri
        var gyro: GyroInfo? = null
        try {
            if (!open) {
                look.turn = format.rotationDegrees
                look.steady = null
                if (steady) {
                    // Every clip shook in its own way.
                    withContext(Dispatchers.IO) { gyro = gyroReader.read(clip.uri, fileName(clip.uri) ?: "clip.mp4") }
                    look.steady = gyro?.let { steadyFor(it) }
                }
            }
            val saved = ClipExporter(getApplication()).export(clip.uri, exportName(clip.name), format, duration, _trim.value.takeIf { open }, look, onProgress)
            return BatchClip.State.Saved(saved.uri, shaky = steady && look.steady == null, eightBit = !look.bypass && format.isTenBit() && !saved.tenBit)
        } finally {
            gyro?.stabiliser?.close()
        }
    }

    /** Null if there's nothing to steady it with. */
    private suspend fun steadyFor(gyro: GyroInfo): Steady? {
        val stabiliser = gyro.stabiliser ?: return null
        val result = stabLock.withLock {
            // Straightening was for the clip that's open. The others may not be crooked.
            withContext(Dispatchers.Default) { stabiliser.configure(_stab.value.settings.copy(straighten = 0f), stabStore.lens(gyro.camera)) }
        }
        return if (result.needsLens || result.problem != null) null else Steady(stabiliser, result.shader)
    }

    private fun exportName(clip: String): String {
        val base = clip.substringBeforeLast('.').takeIf { clip.contains('.') && it.isNotBlank() }
            ?: SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(Date())
        // One that was made by this app doesn't need its name twice.
        return if (film == Film.TiltShift) "${base.removeSuffix("_SkyGrade")}_TiltShift.mp4" else "${base}_SkyGrade.mp4"
    }

    fun selectLut(entry: LutEntry?) {
        lutJob?.cancel()
        saved[KEY_LUT] = entry?.id
        _luts.update { it.copy(active = entry) }
        if (entry == null) {
            fadeTo(null)
            return
        }
        val library = library
        lutJob = viewModelScope.launch {
            val lut = withContext(Dispatchers.IO) { runCatching { library.load(entry.id) } }
            lut.onSuccess {
                fadeTo(it)
                sweepOnce()
            }.onFailure {
                selectLut(null)
                _luts.update { it.copy(problem = "\u201c${entry.name}\u201d couldn't be opened. Try importing it again.") }
            }
        }
    }

    fun importLuts(uris: List<Uri>) {
        if (uris.isEmpty()) return
        _luts.update { it.copy(busy = true) }
        val library = library
        val of = film
        viewModelScope.launch {
            var added: LutEntry? = null
            val problems = mutableListOf<String>()
            for (uri in uris) {
                val name = withContext(Dispatchers.IO) { fileName(uri) } ?: "This file"
                withContext(Dispatchers.IO) {
                    runCatching {
                        library.import(name, checkNotNull(getApplication<Application>().contentResolver.openInputStream(uri)))
                    }
                }.onSuccess { added = it }.onFailure {
                    val reason = (it as? LutException)?.message ?: "It couldn't be opened. Make sure it's saved on the phone."
                    problems += "$name: $reason"
                }
            }
            val entries = withContext(Dispatchers.IO) { library.list() }
            // Another kind of clip was opened in the meantime. These will be there next time.
            if (film != of) return@launch
            _luts.update { it.copy(library = entries, busy = false, problem = problems.joinToString("\n\n").ifEmpty { null }) }
            added?.let(::selectLut)
        }
    }

    fun deleteLut(entry: LutEntry) {
        if (_luts.value.active?.id == entry.id) selectLut(null)
        val library = library
        val previews = previews
        val of = film
        viewModelScope.launch {
            val entries = withContext(Dispatchers.IO) { library.delete(entry.id); previews.delete(entry); library.list() }
            if (film == of) _luts.update { it.copy(library = entries) }
        }
    }

    fun dismissLutProblem() = _luts.update { it.copy(problem = null) }

    /** The new look fades in over the old one. The GPU mixes them in the same pass as the rest of the grade. */
    private fun fadeTo(lut: CubeLut?) {
        fadeJob?.cancel()
        val now = grade.fade
        val old = if (now.amount >= 0.5f) now.to else now.from
        if (!canAnimateVideo()) {
            grade.lut = lut
            redraw()
            return
        }
        fadeJob = viewModelScope.launch { animateVideo(Motion.MEDIUM) { grade.fade = LutFade(lut, old, it) } }
    }

    /** With the very first LUT, the line sweeps across the picture once to show what it does. Touching it stops it. */
    private fun sweepOnce() {
        if (!canAnimateVideo() || seen.getBoolean("sweep", false)) return
        seen.edit { putBoolean("sweep", true) }
        val home = _split.value
        sweepHome = home
        sweepJob = viewModelScope.launch {
            fadeJob?.join()
            fun go(from: Float, to: Float): (Float) -> Unit = { showSplit(from + (to - from) * it) }
            animateVideo(Motion.MEDIUM, go(home, 1f))
            animateVideo(Motion.LONG, go(1f, 0f))
            animateVideo(Motion.MEDIUM, go(0f, home))
        }
    }

    private fun canAnimateVideo() = _state.value.run { uri != null && !loading && error == null && !hdr } &&
        _export.value == null && Motion.scale(getApplication()) > 0

    /** Finishes everything that's still moving on the video, before something else takes over. */
    private fun settle() {
        posterJob?.cancel()
        _poster.value = null
        fadeJob?.cancel()
        grade.lut = grade.fade.to
        barsJob?.cancel()
        grade.bars = BarMove(_bars.value)
        borderJob?.cancel()
        grade.border = BorderMove(_border.value)
        titleJob?.cancel()
        grade.titleAt = _title.value.place.at
        if (sweepJob?.isActive == true) {
            sweepJob?.cancel()
            showSplit(sweepHome)
        }
    }

    /** Runs [step] with 0 to 1. A playing clip shows each change with its next frame, so this never adds work to playback. */
    private suspend fun animateVideo(ms: Int, step: (Float) -> Unit) {
        val length = ms * Motion.scale(getApplication())
        val start = SystemClock.uptimeMillis()
        var drawn = grade.drawn - 1
        var asked = 0L
        while (true) {
            val now = SystemClock.uptimeMillis()
            val part = if (length > 0) ((now - start) / length).coerceAtMost(1f) else 1f
            step(Motion.ease(part))
            // On a paused clip, wait for one redraw before asking for the next, or a slow phone would fall behind.
            if (part >= 1f || grade.drawn != drawn || now - asked > 250) {
                drawn = grade.drawn
                asked = now
                redraw()
            }
            if (part >= 1f) return
            delay(8)
        }
    }

    private fun showSplit(value: Float) {
        _split.value = value
        grade.split = value
    }

    fun setSplit(value: Float) {
        sweepJob?.cancel()
        val split = value.coerceIn(0f, 1f)
        saved[KEY_SPLIT] = split
        showSplit(split)
        redraw()
    }

    fun setAdjust(tool: Tool, value: Float) {
        changeAdjust(_adjust.value.with(tool, value.coerceIn(tool.min, tool.max)))
        redraw()
    }

    /** The bars slide in, out, or to their new size. */
    fun setBars(new: FilmBars) {
        if (new == _bars.value) return
        _bars.value = new
        saved[KEY_BARS] = intArrayOf(new.style.ordinal, new.size.ordinal)
        barsJob?.cancel()
        val now = grade.bars
        val from = if (now.part >= 0.5f) now.to else now.from
        val to = new.size.takeIf { new.on }
        if (from == to || !canAnimateVideo()) {
            grade.bars = BarMove(new)
            redraw()
            return
        }
        // Bars on their way out keep their look.
        val style = if (new.on) new.style else now.style
        barsJob = viewModelScope.launch {
            animateVideo(Motion.LONG) { grade.bars = BarMove(style, to, from, it) }
            grade.bars = BarMove(new)
        }
    }

    /** A border slides in from outside, and the picture shrinks to make room for it. */
    fun setBorder(new: Border) {
        val old = _border.value
        if (new == old) return
        _border.value = new
        saved[KEY_BORDER] = intArrayOf(new.style.ordinal, new.size.ordinal)
        saved[KEY_BORDER_TEXT] = new.text
        borderJob?.cancel()
        val same = new.style == old.style && new.size == old.size
        if (same || !canAnimateVideo()) {
            grade.border = BorderMove(new)
            redraw()
            return
        }
        val now = grade.border
        val from = if (now.part >= 0.5f) now.to else now.from
        suspend fun slide(from: Border, to: Border) = animateVideo(Motion.LONG) { grade.border = BorderMove(to, from, it, drawn = if (to.on) to else from) }
        borderJob = viewModelScope.launch {
            // A border that's drawn on the picture can't cover its edges while it grows back.
            if (from.style.fit && new.on && !new.style.fit) {
                slide(from, Border())
                slide(Border(), new)
            } else slide(from, new)
            grade.border = BorderMove(new)
        }
    }

    fun setTitle(new: Title) {
        val old = _title.value
        if (new == old) return
        _title.value = new
        saved[KEY_TITLE] = intArrayOf(new.font.ordinal, new.size.ordinal, new.place.ordinal, new.time.ordinal)
        saved[KEY_TITLE_TEXT] = new.text
        grade.title = new
        if (new.place != old.place) {
            titleJob?.cancel()
            val from = grade.titleAt
            if (new.on && canAnimateVideo()) {
                titleJob = viewModelScope.launch { animateVideo(Motion.MEDIUM) { grade.titleAt = from + (new.place.at - from) * it } }
                return
            }
            grade.titleAt = new.place.at
        }
        redraw()
    }

    /** While you're working on a title you always see it, except when the clip plays. */
    fun editTitle(editing: Boolean) {
        editingTitle = editing
        holdTitle()
    }

    private var editingTitle = false

    private fun holdTitle() {
        val hold = editingTitle && !player.isPlaying
        if (grade.holdTitle == hold) return
        grade.holdTitle = hold
        if (_title.value.on) redraw()
    }

    fun setMini(new: Miniature) {
        if (new == _mini.value) return
        _mini.value = new
        saved[KEY_MINI] = MiniTool.entries.map { new[it] }.toFloatArray() + new.steps.ordinal.toFloat() + new.speed.toFloat()
        if (film == Film.TiltShift) grade.mini = new
        player.setPlaybackSpeed(speed)
        redraw()
    }

    fun setMix(hue: Hue, part: HuePart, value: Float) {
        val now = _adjust.value
        changeAdjust(now.copy(mix = now.mix.with(hue, part, value.coerceIn(-1f, 1f))))
        redraw()
    }

    private fun changeAdjust(new: Adjustments) {
        _adjust.value = new
        saved[KEY_ADJUST] = FloatArray(Tool.entries.size) { new[Tool.entries[it]] }
        saved[KEY_MIX] = new.mix.values.toFloatArray()
        grade.adjustments = new
    }

    private var redrawJob: Job? = null
    private var redrawAgain = false

    /**
     * While playing, the next frame picks up changes by itself. A paused frame needs a nudge.
     *
     * Only one at a time: when Media3 1.10 is asked again while it's still drawing, it shows the older picture and
     * holds on to the newer one, so the last change wouldn't be seen.
     */
    private fun redraw() {
        redrawAgain = true
        if (redrawJob?.isActive == true) return
        redrawJob = viewModelScope.launch {
            while (redrawAgain && !player.isPlaying) {
                redrawAgain = false
                val drawn = grade.drawn
                player.setVideoEffects(VideoFrameProcessor.REDRAW)
                // The very first frame with a new shader can take seconds. Nothing is drawn when there's no frame yet.
                withTimeoutOrNull(10_000) { while (grade.drawn == drawn && !player.isPlaying) delay(4) }
                delay(4)
            }
        }
    }

    private fun fail(error: ClipError) {
        player.stop()
        _state.update { it.copy(error = error, loading = false) }
    }

    private fun fileName(uri: Uri): String? = runCatching {
        getApplication<Application>().contentResolver
            .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull() ?: uri.lastPathSegment?.takeIf { uri.scheme == "file" }

    private fun displayName(uri: Uri): String = fileName(uri)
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
            showPicture()
        }

        override fun onSurfaceSizeChanged(width: Int, height: Int) {
            pictureMissing = width > 0 && height > 0
            showPicture()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) = holdTitle()

        /** Other apps' sound and unplugged headphones pause the clip too. */
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS ||
                reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY) wantsToPlay = playWhenReady
        }

        override fun onRenderedFirstFrame() {
            recoveries = 0
            _state.update { it.copy(loading = false) }
        }

        override fun onPlayerError(error: PlaybackException) {
            if (switchDecoder(error) || recoverFromTimeout(error)) player.prepare()
            else if (isGlitch(error) && restarts++ < 3) restart()
            else {
                // Failing on a format the phone never claimed to support isn't an interruption, so say what it really is.
                val code = if (error.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED && !formatSupported)
                    PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES else error.errorCode
                _state.update { it.copy(error = describePlaybackError(code, videoFormat), loading = false) }
            }
        }

        override fun onEvents(player: Player, events: Player.Events) {
            if (player !== this@PlayerViewModel.player) return
            _state.update {
                it.copy(
                    durationMs = player.duration.takeIf { d -> d != C.TIME_UNSET } ?: it.durationMs,
                    playing = player.playWhenReady && player.playbackState != Player.STATE_ENDED,
                    ended = player.playbackState == Player.STATE_ENDED || stoppedAtEnd,
                )
            }
            if (player.playbackState != Player.STATE_IDLE) _position.value = clipPosition()
            trackPosition(player.isPlaying)
        }
    }

    /** Leaving the app mid-frame can take too long and stop the player. The clip is fine, so quietly start it again. */
    private fun recoverFromTimeout(error: PlaybackException): Boolean =
        error.errorCode == PlaybackException.ERROR_CODE_TIMEOUT && recoveries++ < 3

    /** A new surface starts out black. While playing the next frame fills it, but a paused clip has to draw its frame again. */
    private fun showPicture() {
        val ended = player.playbackState == Player.STATE_ENDED
        if (!pictureMissing || !(ended || player.playbackState == Player.STATE_READY)) return
        pictureMissing = false
        if (player.playWhenReady && !ended) return
        val current = player
        // Posted, because Media3 tells listeners about a surface before it tells its own video renderer.
        viewModelScope.launch(Dispatchers.Main) {
            if (released || player !== current || (player.playWhenReady && !ended)) return@launch
            // Media3 ignores a seek to the millisecond it's already on, so move by one. Stay on a real frame at the end.
            val now = player.currentPosition
            val last = (player.duration - 100).coerceAtLeast(1)
            if (ended) {
                // Still counts as finished, so the button stays on Replay.
                stoppedAtEnd = true
                setPlaying(false)
            }
            player.seekTo(if (now < last) now + 1 else if (now > last) last else last - 1)
        }
    }

    /** Something broke inside the video pipeline, rather than with the clip. */
    private fun isGlitch(error: PlaybackException): Boolean =
        error.errorCode == PlaybackException.ERROR_CODE_UNSPECIFIED ||
            error.errorCode == PlaybackException.ERROR_CODE_FAILED_RUNTIME_CHECK ||
            error.errorCode == PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED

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
                grade.bypass = grade.isHdr(format.colorInfo)
                grade.setPaper(format.colorInfo)
                grade.turn = format.rotationDegrees
                // With GPU effects on, Media3 doesn't report the video size, so take the shape from the track.
                _state.update { it.copy(details = format.summary(), aspect = format.displayAspect() ?: it.aspect,
                    hdr = grade.bypass) }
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
                    _position.value = clipPosition()
                    val end = _trim.value?.end
                    if (end != null && player.currentPosition >= end && !player.isScrubbingModeEnabled) {
                        // The preview stops where the exported video will.
                        stoppedAtEnd = true
                        setPlaying(false)
                    }
                    delay((33 / speed).toLong())
                }
            }
        }
    }

    override fun onCleared() {
        released = true
        forgetGyro()
        looks.values.forEach { it.previews.close() }
        player.release()
    }

    private companion object {
        const val KEY_URI = "uri"
        const val KEY_PICKED = "picked"
        const val KEY_FILM = "film"
        const val KEY_POSITION = "position"
        const val KEY_LUT = "lut"
        const val KEY_SPLIT = "split"
        const val KEY_ADJUST = "adjust"
        const val KEY_MIX = "mix"
        const val KEY_MINI = "miniature"
        const val KEY_TRIM = "trim"
        const val KEY_BARS = "bars 2" // the first one had a style more
        const val KEY_BORDER = "border 2"
        const val KEY_BORDER_TEXT = "border text"
        const val KEY_TITLE = "title"
        const val KEY_TITLE_TEXT = "title text"
        const val MIN_TRIM_MS = 500L
    }
}
