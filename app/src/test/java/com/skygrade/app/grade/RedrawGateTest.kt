package com.skygrade.app.grade

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.concurrent.thread

class RedrawGateTest {
    private var drawn = 0
    private val gate = RedrawGate { drawn }

    private fun wait(): Long {
        val start = System.nanoTime()
        gate.settle()
        return (System.nanoTime() - start) / 1_000_000
    }

    @Test fun aJumpWaitsForTheRedraw_andOnlyForThat() {
        assertTrue("nothing to wait for", wait() < 40)
        drawn++
        gate.started()
        var done = false
        val gpu = thread { Thread.sleep(200); done = true; gate.finished() }
        val waited = wait()
        assertTrue("waited $waited ms", done && waited in 150..1500)
        gpu.join()
        assertTrue("it's over", wait() < 40)
    }

    /** A redraw with nothing to redraw never finishes, and a frame that comes later doesn't change that. */
    @Test fun aFrameThatComesLaterDoesNotMakeItWait() {
        gate.jumped()
        gate.started()
        drawn++
        val waited = wait()
        assertTrue("waited $waited ms", waited < 1000)
    }

    @Test fun withoutAFrameThereIsNothingToWaitLongFor() {
        drawn++
        gate.jumped()
        gate.started()
        val waited = wait()
        assertTrue("waited $waited ms", waited in 30..1000)
        gate.started()
        gate.finished()
        assertTrue("done before the jump", wait() < 40)
    }
}
