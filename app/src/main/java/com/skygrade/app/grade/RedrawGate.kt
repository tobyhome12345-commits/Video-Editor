package com.skygrade.app.grade

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Lets a redraw finish before the player jumps somewhere else.
 *
 * Media3 1.10 forgets a redraw that's cut short by a jump, but goes on waiting for its frame and throws away every other one.
 * The preview would then stay on the old picture. So call [settle] before a jump, and before the next redraw.
 *
 * Everything but [finished] has to be called on the player's thread.
 */
class RedrawGate(private val drawn: () -> Int) {
    @Volatile private var running: CountDownLatch? = null
    private var drawnBefore = drawn()
    private var longest = SHORT

    fun started() {
        // Without a frame since the last jump there may be nothing to redraw, and then it never finishes.
        longest = if (drawn() != drawnBefore) LONG else SHORT
        running = CountDownLatch(1)
    }

    /** The redrawn frame is there, or there won't be one. Any thread. */
    fun finished() { running?.countDown() }

    /** Waits for the redraw, if there is one. */
    fun settle() {
        val latch = running ?: return
        latch.await(longest, TimeUnit.MILLISECONDS)
        running = null
    }

    fun jumped() { drawnBefore = drawn() }

    companion object {
        /** The very first frame with a new shader can take a while. */
        const val LONG = 2000L
        const val SHORT = 50L
    }
}
