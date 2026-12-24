package com.skygrade.app.engine

import com.skygrade.app.Log
import com.skygrade.app.grade.GradeSettings
import org.bytedeco.ffmpeg.avutil.AVFrame
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** A finished picture for the screen. */
class Picture(val image: Image, val width: Int, val height: Int)

/**
 * Plays one clip. One thread decodes a few frames ahead, and another one grades each frame when it's due and hands it to
 * the screen. The sound sets the pace, or the PC's clock if there is none.
 *
 * [Events] can come from any thread.
 */
class ClipPlayer(private val file: File, private val grade: GradeSettings, private val events: Events, startUs: Long, play: Boolean, private val software: Boolean = false,
    private val decodeOnCard: Boolean = !software) : AutoCloseable {

    interface Events {
        fun onInfo(player: ClipPlayer, info: VideoInfo, graphics: String)
        fun onPicture(player: ClipPlayer, picture: Picture)
        /** Playing, paused or ended. */
        fun onChange(player: ClipPlayer)
        fun onError(player: ClipPlayer, error: Exception)
    }

    private class Item(val turn: Int, val us: Long, val frame: AVFrame?)
    private class Wish(val turn: Int, val us: Long, val before: Boolean)

    private val lock = ReentrantLock()
    private val changed = lock.newCondition()
    private val queue = ArrayDeque<Item>()
    /** The result of a jump that has been overtaken already. */
    private var glimpse: Item? = null
    /** Goes up with every jump, so frames from before it can be told apart. */
    private var turn = 0
    private var wish: Wish? = Wish(0, startUs, false)
    /** The jump whose first frame hasn't been shown yet. */
    private var waitingFor: Int? = 0
    /** Single frames still to go, on or back. */
    private var steps = 0
    private var redraw = false
    private var closed = false
    private var viewWidth = 0
    private var viewHeight = 0

    @Volatile var info: VideoInfo? = null
        private set
    /** Whether it should be playing. */
    @Volatile var playing = play
        private set
    /** Finished: at the end of the clip or the trim. */
    @Volatile var ended = false
        private set
    /** The time of the frame on screen. */
    @Volatile var shownUs = startUs
        private set
    @Volatile private var jumpingTo: Long? = startUs
    /** Playing stops here, where the trim ends. */
    @Volatile var stopAtUs = Long.MAX_VALUE
    @Volatile var dropped = 0
        private set
    @Volatile var shown = 0
        private set
    /** Also still true after something went wrong. */
    val decodesOnCard get() = reader?.onGraphicsCard == true
    @Volatile private var reader: ClipReader? = null

    private val sound = Sound(file)

    // The clock. Runs from [clockAt] since [clockSince], both guarded by the lock.
    private var clockAt = startUs
    private var clockSince = 0L
    private var clockRuns = false
    private var soundSince = 0L

    private val decoder = Thread(::decode, "SkyGrade decoder").apply { isDaemon = true }
    private val painter = Thread(::paint, "SkyGrade graphics").apply { isDaemon = true; priority = Thread.MAX_PRIORITY }

    init { decoder.start(); painter.start() }

    /** Where the clip is now. */
    val positionUs: Long
        get() = lock.withLock { jumpingTo ?: if (clockRuns) clock().coerceIn(shownUs - 100_000, shownUs + 100_000) else shownUs }

    fun play() = lock.withLock {
        if (playing) return
        playing = true; ended = false; steps = 0
        if (waitingFor == null) startClock(shownUs)
        signal()
    }

    fun pause() = lock.withLock {
        if (!playing) return
        playing = false
        stopClock()
        signal()
    }

    /** Shows the first frame at or after [us], and the last frame if there is none. */
    fun seekTo(us: Long) = lock.withLock { steps = 0; jump(us.coerceAtLeast(0), before = false) }

    /** Goes one frame on or back. Steps that come too fast wait in line, but only a few, so holding the key stays under control. */
    fun step(forward: Boolean) = lock.withLock {
        pause()
        steps = (steps + if (forward) 1 else -1).coerceIn(-6, 6)
        nextStep()
    }

    private fun nextStep() {
        if (steps == 0 || wish != null || waitingFor != null) return
        ended = false
        if (steps < 0) { steps++; jump(shownUs, before = true); return }
        steps--
        // The next frame is usually waiting already.
        waitingFor = turn
        signal()
    }

    private fun jump(us: Long, before: Boolean): Unit = lock.withLock {
        turn++
        clearQueue()
        wish = Wish(turn, us, before)
        waitingFor = turn
        jumpingTo = us.takeUnless { before }
        ended = false
        stopClock()
        signal()
    }

    /** How many pixels the picture takes up on screen. */
    fun setView(width: Int, height: Int) = lock.withLock {
        if (width == viewWidth && height == viewHeight) return
        viewWidth = width; viewHeight = height
        redraw = true
        changed.signalAll()
    }

    /** Draws the frame on screen again with the newest look. A playing clip shows it with its next frame anyway. */
    fun redraw() = lock.withLock { redraw = true; changed.signalAll() }

    override fun close() {
        lock.withLock { closed = true; changed.signalAll() }
        sound.close()
        decoder.join(3000)
        painter.join(3000)
    }

    private fun signal() { changed.signalAll(); events.onChange(this) }

    private fun clearQueue() { queue.forEach { ClipReader.free(it.frame) }; queue.clear() }

    private fun startClock(us: Long) {
        clockAt = us
        clockSince = System.nanoTime()
        clockRuns = true
        if (info?.hasAudio == true) { sound.play(us); soundSince = clockSince }
    }

    private fun stopClock() {
        clockRuns = false
        sound.stop()
    }

    private fun clock(): Long {
        val now = System.nanoTime()
        val heard = sound.nowUs
        if (heard != null) {
            // Follows the speakers. Tiny differences are only how sound cards report their position.
            val mine = clockAt + (now - clockSince) / 1000
            if (soundSince != 0L || kotlin.math.abs(heard - mine) > 40_000) { clockAt = heard; clockSince = now }
            soundSince = 0
        } else if (soundSince != 0L) {
            // The sound needs a moment to start, so the picture waits for it, but not forever.
            if (now - soundSince < 400_000_000) return clockAt
            clockSince = now
            soundSince = 0
        }
        return clockAt + (now - clockSince) / 1000
    }

    private fun decode() {
        try {
            ClipReader.open(file, hardware = decodeOnCard).use { reader ->
                this.reader = reader
                info = reader.info
                lock.withLock { changed.signalAll() }
                var at = NO_TIME // the last frame that was decoded
                var finished = false
                while (true) {
                    val job = lock.withLock {
                        while (!closed && wish == null && (finished || queue.size >= AHEAD)) changed.await()
                        if (closed) return
                        wish.also { wish = null }
                    }
                    if (job == null) {
                        val frame = reader.next()
                        if (frame == null) { finished = true; put(Item(turnNow(), at, null)); continue }
                        at = frame.pts()
                        put(Item(turnNow(), at, frame))
                        continue
                    }
                    finished = false
                    // Files count in their own units, so times can be a hair off.
                    val wanted = if (job.before) job.us - 500 else job.us - 1000
                    // Going a little ahead is faster by just carrying on.
                    if (at == NO_TIME || job.before || wanted <= at || wanted > at + 700_000) reader.seek(wanted.coerceAtLeast(0))
                    var last: AVFrame? = null
                    while (true) {
                        val frame = reader.next()
                        if (frame == null || frame.pts() >= wanted) {
                            if (job.before) {
                                // The one just before this, which then comes next again.
                                if (last != null) put(Item(job.turn, last.pts(), last), first = true)
                                if (frame != null) { at = frame.pts(); put(Item(job.turn, at, frame), first = last == null) }
                            } else if (frame != null) {
                                ClipReader.free(last)
                                at = frame.pts()
                                put(Item(job.turn, at, frame), first = true)
                            } else {
                                // Past the end: stay on the last frame.
                                finished = true
                                if (last == null) last = lastFrame(reader)
                                if (last != null) { at = last.pts(); put(Item(job.turn, at, last), first = true) }
                                put(Item(job.turn, at, null))
                            }
                            break
                        }
                        ClipReader.free(last)
                        last = frame
                    }
                }
            }
        } catch (e: InterruptedException) {
            // Closing.
        } catch (e: Exception) {
            if (!closed) events.onError(this, e)
        } catch (e: LinkageError) {
            if (!closed) events.onError(this, MediaException(MediaException.Kind.Broken, "FFMPEG", e))
        }
    }

    private fun lastFrame(reader: ClipReader): AVFrame? {
        reader.seek((reader.info.durationMs * 1000 - 2_000_000).coerceAtLeast(0))
        var last: AVFrame? = null
        while (true) {
            val frame = reader.next() ?: return last
            ClipReader.free(last)
            last = frame
        }
    }

    private fun turnNow() = lock.withLock { turn }

    /** [first] is the frame that a jump was for. If that's been overtaken by another jump, it's still nice to see it go by. */
    private fun put(item: Item, first: Boolean = false) = lock.withLock {
        if (closed) ClipReader.free(item.frame)
        else if (item.turn == turn) queue.addLast(item)
        else if (first) { ClipReader.free(glimpse?.frame); glimpse = item }
        else ClipReader.free(item.frame)
        changed.signalAll()
    }

    private fun paint() {
        var current: AVFrame? = null
        try {
            val info = lock.withLock { while (info == null && !closed) changed.await(); if (closed) return; info!! }
            GpuContext(preferSoftware = software).use { gpu ->
                Painter(info).use { painter ->
                    Log.i("Graphics: ${gpu.name}${if (gpu.software) " (processor)" else ""}, decoding on the ${if (decodesOnCard) "graphics card" else "processor"}")
                    events.onInfo(this, info, gpu.name)
                    // Without a graphics card it works at about the size of the window while things move, and in full once
                    // they're still. A card that can't keep up gets the same help.
                    var late = 0
                    var help = if (gpu.software) 1 else 0
                    var rough = false
                    while (true) {
                        var fresh: Item? = null
                        var finer = false
                        val since = System.nanoTime()
                        val size = lock.withLock {
                            while (true) {
                                if (closed) return
                                fresh = due()
                                if (fresh != null && viewWidth > 0) break
                                if (fresh != null) { if (fresh!!.turn == turn) queue.addFirst(fresh!!) else ClipReader.free(fresh!!.frame); fresh = null }
                                else if (redraw && current != null && viewWidth > 0) break
                                else if (rough && !playing && System.nanoTime() - since > 400_000_000) { finer = true; break }
                                val head = queue.firstOrNull()
                                if (clockRuns && head != null && viewWidth > 0) changed.await(((head.us - clock()) / 2).coerceIn(500, 20_000), TimeUnit.MICROSECONDS)
                                else changed.await(100, TimeUnit.MILLISECONDS)
                            }
                            redraw = false
                            viewWidth to viewHeight
                        }
                        val began = System.nanoTime()
                        fresh?.frame?.let {
                            ClipReader.free(current)
                            current = it
                            painter.load(it)
                        }
                        val us = fresh?.us ?: shownUs
                        val shrink = if (help == 0 || finer) 1 else (info.shownWidth / size.first).coerceAtLeast(1).let { fits ->
                            // At worst half as sharp as the window.
                            (fits + help - 1).coerceIn(1, (2 * info.shownWidth / size.first).coerceIn(1, 12))
                        }
                        rough = shrink > 1
                        painter.grade(grade, us, shrink)
                        val picture = picture(painter, size.first, size.second)
                        if (playing && fresh != null) {
                            // Counts frames that took longer than they're shown for.
                            if ((System.nanoTime() - began) / 1000 > 1_000_000 / info.fps) late++ else if (late > 0) late--
                            if (late > 8 && help < 5) { help++; late = 0 }
                        }
                        lock.withLock {
                            shownUs = us
                            val item = fresh
                            if (item != null && item.turn == turn && waitingFor == turn) {
                                waitingFor = null
                                jumpingTo = null
                                if (playing) startClock(us) else nextStep()
                            }
                            if (fresh != null) shown++
                            changed.signalAll()
                        }
                        grade.drawn++
                        events.onPicture(this, picture)
                        if (fresh != null) events.onChange(this)
                    }
                }
            }
        } catch (e: InterruptedException) {
            // Closing.
        } catch (e: Exception) {
            if (!closed) events.onError(this, e)
        } catch (e: LinkageError) {
            if (!closed) events.onError(this, GpuException(e.toString()))
        } finally {
            ClipReader.free(current)
            lock.withLock { closed = true; clearQueue(); ClipReader.free(glimpse?.frame); glimpse = null; changed.signalAll() }
        }
    }

    /** The frame to show right now, if any. */
    private fun due(): Item? {
        glimpse?.let { glimpse = null; return it }
        val head = queue.firstOrNull() ?: return null
        if (waitingFor == head.turn) {
            queue.removeFirst()
            changed.signalAll()
            if (head.frame != null) return head
            // Stepping past the last frame.
            waitingFor = null; jumpingTo = null; steps = 0
            finish()
            return null
        }
        if (!clockRuns) return null
        val now = clock()
        if (head.us >= stopAtUs && head.frame != null && now >= head.us - 2000) { finish(); return null }
        if (head.frame == null) {
            // The last frame gets its full time too.
            if (now >= shownUs + (1_000_000 / (info?.fps ?: 30f)).toLong()) { queue.removeFirst(); finish() }
            return null
        }
        if (now < head.us - 2000) return null
        // Too late for this one if the next is due as well.
        while (queue.size > 1 && queue[1].frame != null && queue[1].us <= now && queue[1].us < stopAtUs) {
            ClipReader.free(queue.removeFirst().frame)
            dropped++
        }
        changed.signalAll()
        return queue.removeFirst()
    }

    private fun finish() {
        playing = false
        ended = true
        stopClock()
        signal()
    }

    private fun picture(painter: Painter, width: Int, height: Int): Picture {
        val bitmap = Bitmap()
        bitmap.allocPixels(ImageInfo(width, height, ColorType.RGBA_8888, ColorAlphaType.OPAQUE), width * 4)
        painter.show(width, height, bitmap.peekPixels()!!.addr)
        bitmap.setImmutable()
        // Shares the pixels, which stay for as long as the picture does.
        return Picture(Image.makeFromBitmap(bitmap), width, height).also { bitmap.close() }
    }

    private companion object { const val AHEAD = 4 }
}
