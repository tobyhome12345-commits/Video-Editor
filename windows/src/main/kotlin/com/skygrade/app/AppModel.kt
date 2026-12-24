package com.skygrade.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import com.skygrade.app.engine.ClipExporter
import com.skygrade.app.engine.ClipPlayer
import com.skygrade.app.engine.GpuException
import com.skygrade.app.engine.Picture
import com.skygrade.app.engine.VideoInfo
import com.skygrade.app.engine.firstFrame
import com.skygrade.app.grade.Adjustments
import com.skygrade.app.grade.CubeLut
import com.skygrade.app.grade.GradeSettings
import com.skygrade.app.grade.LutEntry
import com.skygrade.app.grade.LutException
import com.skygrade.app.grade.LutFade
import com.skygrade.app.grade.LutLibrary
import com.skygrade.app.grade.LutPreviews
import com.skygrade.app.grade.Steady
import com.skygrade.app.grade.Tool
import com.skygrade.app.grade.Trim
import com.skygrade.app.gyro.GyroInfo
import com.skygrade.app.gyro.GyroReader
import com.skygrade.app.gyro.Lens
import com.skygrade.app.gyro.StabResult
import com.skygrade.app.gyro.StabSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.concurrent.thread
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class PlayerState(
    val file: File? = null,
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
    /** Null while the clip is still being checked. */
    val gyro: GyroInfo? = null,
)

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

/** Everything that Ctrl+Z can bring back. */
private data class Look(val lut: LutEntry?, val adjust: Adjustments, val trim: Trim?, val stabOn: Boolean, val stab: StabSettings)

/**
 * The PC's version of the Android app's PlayerViewModel, with the same behaviour. Call it from the UI thread.
 * The source file is only ever read.
 */
class AppModel(data: File = AppFolders.data) : ClipPlayer.Events {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private val _state = MutableStateFlow(PlayerState())
    val state = _state.asStateFlow()
    private val _position = MutableStateFlow(0L)
    val position = _position.asStateFlow()

    val saved = Saved(File(data, "settings.txt"))
    private val library = LutLibrary(File(data, "luts"))
    val previews = LutPreviews(File(data, "previews"), library)
    private val grade = GradeSettings()
    private val _luts = MutableStateFlow(LutState())
    val luts = _luts.asStateFlow()

    /** Where the before/after line sits across the picture, from 0 to 1. */
    private val _split = MutableStateFlow(0.5f)
    val split = _split.asStateFlow()
    private val _adjust = MutableStateFlow(Adjustments())
    val adjust = _adjust.asStateFlow()
    /** The part of the clip to keep, or null for all of it. */
    private val _trim = MutableStateFlow<Trim?>(null)
    val trim = _trim.asStateFlow()

    private val stabStore = StabStore(saved)
    private val _stab = MutableStateFlow(StabState(settings = stabStore.settings))
    val stab = _stab.asStateFlow()
    private var stabJob: Job? = null
    private var lensJob: Job? = null
    /** One at a time and in order, so the last change always wins. */
    private val stabLock = Mutex()

    /** How long one frame lasts. */
    val frameMs get() = 1000f / (info?.fps ?: 30f)

    /** A still of the clip that's opening, to look at until the video is there. */
    private val _poster = MutableStateFlow<ImageBitmap?>(null)
    val poster = _poster.asStateFlow()
    private var posterJob: Job? = null

    private var fadeJob: Job? = null
    private var sweepJob: Job? = null
    /** Where the line goes back to after the sweep. */
    private var sweepHome = 0f

    /** Null when nothing is being exported. */
    private val _export = MutableStateFlow<ExportState?>(null)
    val export = _export.asStateFlow()
    private var exportJob: Job? = null

    private var lutJob: Job? = null
    private var restarts = 0
    /** Set when the graphics card failed, so the processor takes over. */
    private var software = false
    /** The same for decoding, which can fail by itself. */
    private var decodeOnCard = true
    private var info: VideoInfo? = null
    private var scrubbing = false

    private var player: ClipPlayer? = null
    private var viewWidth = 0
    private var viewHeight = 0

    /** The newest finished picture. Read while drawing, so a new frame never builds the screen again. */
    var picture by mutableStateOf<Picture?>(null)
        private set
    private val oldPictures = ArrayDeque<Picture>()
    /** Which graphics are used, for the log and tests. */
    @Volatile var graphics = ""
        private set
    val stats get() = player?.let { "${it.shown} shown, ${it.dropped} dropped" }.orEmpty()

    private val undos = ArrayDeque<Look>()
    private val redos = ArrayDeque<Look>()
    private var lastChange = "" to 0L
    /** So the buttons and menus know what's possible. */
    private val _history = MutableStateFlow(false to false)
    val history = _history.asStateFlow()

    init {
        grade.split = _split.value
        scope.launch {
            val entries = withContext(Dispatchers.IO) { library.list() }
            _luts.update { it.copy(library = entries) }
        }
        scope.launch {
            while (isActive) {
                val now = player
                if (now != null && _state.value.playing) _position.value = clipPosition(now)
                delay(33)
            }
        }
    }

    private fun clipPosition(player: ClipPlayer): Long {
        val duration = _state.value.durationMs
        val ms = player.positionUs / 1000
        return if (duration > 0) ms.coerceIn(0, duration) else ms
    }

    fun open(file: File) {
        if (_export.value is ExportState.Running) return
        _export.value = null
        forgetGyro()
        settle()
        player?.let(::closeInBackground)
        player = null
        picture = null
        info = null
        restarts = 0
        grade.bypass = false
        _trim.value = null
        undos.clear(); redos.clear(); showHistory()
        _position.value = 0
        _state.value = PlayerState(file = file, name = file.name, loading = true)
        Log.i("Opening ${file.name}")
        start(file, 0, play = true)
        scope.launch {
            val gyro = withContext(Dispatchers.IO) { GyroReader.read(file) }
            if (_state.value.file !== file) {
                gyro.stabiliser?.close()
                return@launch
            }
            _state.update { it.copy(gyro = gyro) }
            // On again for this clip if that's how the user left it, but without asking for a lens out of the blue.
            if (gyro.found && stabStore.on) stabilise(ask = false)
        }
        if (Motion.scale > 0) posterJob = scope.launch {
            val still = withContext(Dispatchers.IO) { runCatching { firstFrame(file) }.getOrNull() } ?: return@launch
            if (!_state.value.loading || _state.value.error != null) return@launch
            if (info == null) _state.update { it.copy(aspect = still.width.toFloat() / still.height) }
            _poster.value = still
        }
    }

    fun clearPoster() { _poster.value = null }

    private fun start(file: File, us: Long, play: Boolean) {
        player = ClipPlayer(file, grade, this, us, play, software, decodeOnCard && !software).also {
            it.stopAtUs = stopAt()
            if (viewWidth > 0) it.setView(viewWidth, viewHeight)
        }
    }

    private fun closeInBackground(old: ClipPlayer) { thread(name = "SkyGrade closing", isDaemon = true) { old.close() } }

    fun close() {
        if (_export.value is ExportState.Running) return
        forgetGyro()
        settle()
        player?.let(::closeInBackground)
        player = null
        info = null
        _export.value = null
        _state.value = PlayerState()
        _position.value = 0
        picture = null
    }

    fun retry() {
        restarts = 0
        _state.update { it.copy(error = null, loading = true) }
        restart()
    }

    /** Carries on from the same spot with a new player. */
    private fun restart() {
        val file = _state.value.file ?: return
        val old = player
        val us = _position.value * 1000
        old?.let(::closeInBackground)
        start(file, us, old?.playing ?: true)
    }

    fun togglePlay() {
        val player = player ?: return
        if (_state.value.error != null) return
        val trim = _trim.value
        val now = clipPosition(player)
        val start = trim?.start ?: 0
        val outside = trim != null && (now < start - 50 || now >= trim.end - 50)
        if (player.ended || (outside && !player.playing)) {
            player.seekTo(start * 1000)
            player.play()
        } else if (player.playing) player.pause() else player.play()
    }

    fun pause() { player?.pause() }

    fun scrubTo(ms: Long) {
        val player = player ?: return
        scrubbing = true
        val to = ms.coerceIn(0, _state.value.durationMs)
        player.seekTo(to * 1000)
        _position.value = to
    }

    fun endScrub() { scrubbing = false }

    /** One frame on or back. */
    fun step(forward: Boolean) { if (_state.value.error == null) player?.step(forward) }

    /** Moves one end of the trim and shows that exact frame. Call [endScrub] when the mouse button lets go. */
    fun trimTo(start: Long, end: Long, showStart: Boolean) {
        val new = trimmed(start, end, showStart) ?: return
        pause()
        remember("trim")
        changeTrim(new.whole())
        scrubTo(if (showStart) new.start else new.end)
    }

    /** I and O: the frame on screen becomes the first or the last one to keep. */
    fun trimHere(first: Boolean) {
        val player = player ?: return
        val duration = _state.value.durationMs
        val now = if (_state.value.playing) clipPosition(player) else player.shownUs / 1000
        val old = _trim.value ?: Trim(0, duration)
        val new = if (first) trimmed(now, if (old.end - now < MIN_TRIM_MS) duration else old.end, true)
            // Up to where the next frame starts, so this one still counts.
            else (now + (1000 / (info?.fps ?: 30f)).toLong() + 1).let { end -> trimmed(if (end - old.start < MIN_TRIM_MS) 0 else old.start, end, false) }
        remember("trim " + System.nanoTime())
        changeTrim(new?.whole() ?: return)
    }

    private fun trimmed(start: Long, end: Long, moveStart: Boolean): Trim? {
        val duration = _state.value.durationMs
        if (duration <= 0) return null
        val shortest = minOf(MIN_TRIM_MS, duration)
        return if (moveStart) Trim(start.coerceIn(0, (end - shortest).coerceAtLeast(0)), end) else Trim(start, end.coerceIn((start + shortest).coerceAtMost(duration), duration))
    }

    /** Null if it keeps everything. */
    private fun Trim.whole() = takeUnless { it.start == 0L && it.end == _state.value.durationMs }

    fun resetTrim() { remember("trim reset"); changeTrim(null) }

    private fun changeTrim(trim: Trim?) {
        _trim.value = trim
        player?.stopAtUs = stopAt()
    }

    private fun stopAt() = _trim.value?.let { it.end * 1000 } ?: Long.MAX_VALUE

    // Undo and redo

    private fun look() = Look(_luts.value.active, _adjust.value, _trim.value, _stab.value.on, _stab.value.settings)

    /** Call before a change. A whole drag, or a few scrolls in a row, count as one. */
    private fun remember(what: String) {
        val now = System.nanoTime() / 1_000_000
        val (last, at) = lastChange
        lastChange = what to now
        if (what == last && now - at < 900) return
        undos.addLast(look())
        if (undos.size > 100) undos.removeFirst()
        redos.clear()
        showHistory()
    }

    fun undo() = swap(undos, redos)
    fun redo() = swap(redos, undos)

    private fun swap(from: ArrayDeque<Look>, to: ArrayDeque<Look>) {
        if (_export.value != null) return
        val now = look()
        // Some changes end up where they began. Skip those.
        var back = from.removeLastOrNull() ?: return showHistory()
        while (back == now) back = from.removeLastOrNull() ?: return showHistory()
        to.addLast(now)
        lastChange = "" to 0L
        if (back.lut?.id != now.lut?.id) showLut(back.lut?.takeIf { lut -> _luts.value.library.any { it.id == lut.id } })
        _adjust.value = back.adjust
        grade.adjustments = back.adjust
        changeTrim(back.trim)
        if (back.stab != now.stab) { stabStore.settings = back.stab; _stab.update { it.copy(settings = back.stab) } }
        if (back.stabOn != now.stabOn) switchStab(back.stabOn) else if (back.stab != now.stab && back.stabOn) stabilise(ask = false)
        redraw()
        showHistory()
    }

    private fun showHistory() { _history.value = undos.isNotEmpty() to redos.isNotEmpty() }

    // Stabilising

    /** Lets go of the last clip's gyro data. */
    private fun forgetGyro() {
        stabJob?.cancel()
        lensJob?.cancel()
        grade.steady = null
        _state.value.gyro?.stabiliser?.close()
        _stab.value = StabState(settings = stabStore.settings)
    }

    fun toggleStabilise() {
        if (_state.value.gyro?.found != true) return
        remember("stabilise " + System.nanoTime())
        switchStab(!_stab.value.on)
    }

    private fun switchStab(on: Boolean) {
        stabStore.on = on
        if (on) stabilise(ask = true) else {
            stabJob?.cancel()
            grade.steady = null
            _stab.update { it.copy(on = false, busy = false) }
            redraw()
        }
    }

    fun setStab(settings: StabSettings) {
        remember("stabiliser")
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
        stabJob = scope.launch {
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
                    Log.e("Couldn't stabilise: ${result.problem}")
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
        lensJob = scope.launch {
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

    // Export

    fun startExport() {
        val state = _state.value
        val info = info
        if (state.file == null || info == null || state.loading || state.error != null || state.durationMs <= 0 || exportJob?.isActive == true) return
        pause()
        settle()
        _export.value = ExportState.Running(0f)
        exportJob = scope.launch {
            try {
                lutJob?.join()
                stabJob?.join()
                // A copy, so nothing can change the look halfway. The before side stays out of it.
                val look = GradeSettings().also {
                    it.lut = grade.lut // without any fade
                    it.adjustments = grade.adjustments
                    it.bypass = grade.bypass
                    it.steady = grade.steady
                }
                val exporter = ClipExporter(state.file, info, _trim.value, look)
                val video = suspendCancellableCoroutine { waiting ->
                    waiting.invokeOnCancellation { exporter.cancel() }
                    thread(name = "SkyGrade export", isDaemon = true) {
                        runCatching {
                            exporter.export(AppFolders.exports, exportName(state.name)) { done -> if (waiting.isActive) _export.value = ExportState.Running(done) }
                        }.onSuccess { video -> waiting.resume(video) }.onFailure { waiting.resumeWithException(it) }
                    }
                }
                _export.value = ExportState.Done(video.file, when {
                    info.hdr || !info.tenBit -> null
                    video.tenBit -> "It kept its full 10-bit colour."
                    else -> "This PC saved it with 8-bit colour."
                })
            } catch (e: CancellationException) {
                _export.value = null
                throw e
            } catch (e: Throwable) {
                Log.e("Export failed", e)
                _export.value = ExportState.Failed(describeExportError(e, info))
            }
        }
    }

    fun cancelExport() { exportJob?.cancel() }

    fun dismissExport() { if (_export.value !is ExportState.Running) _export.value = null }

    private fun exportName(clip: String) = "${clip.substringBeforeLast('.').ifBlank { "Clip" }}_SkyGrade.mp4"

    // LUTs

    fun selectLut(entry: LutEntry?) {
        if (entry?.id == _luts.value.active?.id) return
        remember("lut " + System.nanoTime())
        showLut(entry)
    }

    private fun showLut(entry: LutEntry?) {
        lutJob?.cancel()
        _luts.update { it.copy(active = entry) }
        if (entry == null) {
            fadeTo(null)
            return
        }
        lutJob = scope.launch {
            val lut = withContext(Dispatchers.IO) { runCatching { library.load(entry.id) } }
            lut.onSuccess {
                fadeTo(it)
                sweepOnce()
            }.onFailure {
                showLut(null)
                _luts.update { it.copy(problem = "\u201c${entry.name}\u201d couldn't be opened. Try importing it again.") }
            }
        }
    }

    fun importLuts(files: List<File>) {
        if (files.isEmpty()) return
        _luts.update { it.copy(busy = true) }
        scope.launch {
            var added: LutEntry? = null
            val problems = mutableListOf<String>()
            for (file in files) {
                withContext(Dispatchers.IO) { runCatching { library.import(file.name, file.inputStream()) } }
                    .onSuccess { added = it }.onFailure {
                        problems += "${file.name}: ${(it as? LutException)?.message ?: "It couldn't be opened. Make sure it's saved on this PC."}"
                    }
            }
            val entries = withContext(Dispatchers.IO) { library.list() }
            _luts.update { it.copy(library = entries, busy = false, problem = problems.joinToString("\n\n").ifEmpty { null }) }
            added?.let(::selectLut)
        }
    }

    fun deleteLut(entry: LutEntry) {
        if (_luts.value.active?.id == entry.id) selectLut(null)
        scope.launch {
            val entries = withContext(Dispatchers.IO) { library.delete(entry.id); previews.delete(entry); library.list() }
            _luts.update { it.copy(library = entries) }
        }
    }

    fun dismissLutProblem() = _luts.update { it.copy(problem = null) }

    // Things that move on the video itself

    /** The new look fades in over the old one. The graphics card mixes them in the same pass as the rest of the grade. */
    private fun fadeTo(lut: CubeLut?) {
        fadeJob?.cancel()
        val now = grade.fade
        val old = if (now.amount >= 0.5f) now.to else now.from
        if (!canAnimateVideo()) {
            grade.lut = lut
            redraw()
            return
        }
        fadeJob = scope.launch { animateVideo(Motion.MEDIUM) { grade.fade = LutFade(lut, old, it) } }
    }

    /** With the very first LUT, the line sweeps across the picture once to show what it does. Clicking it stops it. */
    private fun sweepOnce() {
        if (!canAnimateVideo() || saved["seen.sweep"] == "true") return
        saved["seen.sweep"] = true
        val home = _split.value
        sweepHome = home
        sweepJob = scope.launch {
            fadeJob?.join()
            animateVideo(Motion.MEDIUM, go(home, 1f))
            animateVideo(Motion.LONG, go(1f, 0f))
            animateVideo(Motion.MEDIUM, go(0f, home))
        }
    }

    private fun go(from: Float, to: Float): (Float) -> Unit = { showSplit(from + (to - from) * it) }

    private var beforeHome = 0.5f
    /** B: the whole picture before any changes, and back again. */
    fun toggleBefore() {
        if (_luts.value.active == null && !_adjust.value.active) return
        val from = _split.value
        sweepJob?.cancel()
        val to = if (from < 0.999f) { beforeHome = from; 1f } else beforeHome.takeIf { it < 0.999f } ?: 0.5f
        sweepHome = to
        if (!canAnimateVideo()) { showSplit(to); redraw(); return }
        sweepJob = scope.launch { animateVideo(Motion.MEDIUM, go(from, to)) }
    }

    private fun canAnimateVideo() = _state.value.run { file != null && !loading && error == null && !hdr } &&
        _export.value == null && Motion.scale > 0

    /** Finishes everything that's still moving on the video, before something else takes over. */
    private fun settle() {
        posterJob?.cancel()
        _poster.value = null
        fadeJob?.cancel()
        grade.lut = grade.fade.to
        if (sweepJob?.isActive == true) {
            sweepJob?.cancel()
            showSplit(sweepHome)
        }
    }

    /** Runs [step] with 0 to 1. A playing clip shows each change with its next frame, so this never adds work to playback. */
    private suspend fun animateVideo(ms: Int, step: (Float) -> Unit) {
        val start = System.nanoTime()
        var drawn = grade.drawn - 1
        var asked = 0L
        while (true) {
            val now = System.nanoTime()
            val part = ((now - start) / 1e6f / ms).coerceAtMost(1f)
            step(Motion.ease(part))
            // On a paused clip, wait for one redraw before asking for the next, or a slow PC would fall behind.
            if (part >= 1f || grade.drawn != drawn || now - asked > 250_000_000) {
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
        showSplit(value.coerceIn(0f, 1f))
        redraw()
    }

    fun setAdjust(tool: Tool, value: Float) {
        remember(tool.name)
        val new = _adjust.value.with(tool, value.coerceIn(tool.min, tool.max))
        _adjust.value = new
        grade.adjustments = new
        redraw()
    }

    /** While playing, the next frame picks up changes by itself. A paused frame needs a nudge. */
    private fun redraw() { player?.let { if (!it.playing) it.redraw() } }

    /** How many pixels of the screen the picture covers. */
    fun setView(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        viewWidth = width; viewHeight = height
        player?.setView(width, height)
    }

    // What the player reports, from its own threads

    override fun onInfo(player: ClipPlayer, info: VideoInfo, graphics: String) {
        this.graphics = graphics
        scope.launch {
            if (player !== this@AppModel.player) return@launch
            this@AppModel.info = info
            grade.bypass = info.hdr
            _state.update { it.copy(details = info.summary(), aspect = info.aspect, hdr = info.hdr, durationMs = info.durationMs) }
        }
    }

    override fun onPicture(player: ClipPlayer, picture: Picture) {
        if (player !== this.player) return
        this.picture?.let(oldPictures::addLast)
        this.picture = picture
        // The screen may still be drawing the last few.
        while (oldPictures.size > 4) oldPictures.removeFirst().image.close()
        if (_state.value.loading) scope.launch { if (player === this@AppModel.player) _state.update { it.copy(loading = false) } }
    }

    override fun onChange(player: ClipPlayer) {
        scope.launch {
            if (player !== this@AppModel.player) return@launch
            _state.update { it.copy(playing = player.playing, ended = player.ended) }
            if (!scrubbing) _position.value = clipPosition(player)
        }
    }

    override fun onError(player: ClipPlayer, error: Exception) {
        Log.e("Playback failed", error)
        scope.launch {
            if (player !== this@AppModel.player) return@launch
            if (error is GpuException && restarts++ < 3) {
                // Something broke inside the graphics driver rather than with the clip. The last try is without it.
                if (restarts == 3) software = true
                restart()
                return@launch
            }
            if (error !is GpuException && player.decodesOnCard && decodeOnCard) {
                Log.i("Decoding on the processor from now on")
                decodeOnCard = false
                restart()
                return@launch
            }
            settle()
            _state.update { it.copy(error = describePlaybackError(error, player.info), loading = false, playing = false) }
        }
    }

    /** Call once, when the app closes. */
    fun shutDown() {
        exportJob?.cancel()
        forgetGyro()
        player?.close()
        previews.close()
        scope.cancel()
    }

    private companion object { const val MIN_TRIM_MS = 500L }
}
