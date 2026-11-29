package com.toongod.mobile.reader

import android.view.Choreographer
import androidx.recyclerview.widget.RecyclerView
import com.toongod.mobile.data.model.AutoScrollSpeed
import kotlin.math.abs

/**
 * 60fps Choreographer-driven hands-free auto-scroller with sub-pixel accumulation.
 */
class AutoScrollDriver(
    private val recyclerView: RecyclerView,
    private val onReachedBottom: () -> Unit
) : Choreographer.FrameCallback {

    private val choreographer = Choreographer.getInstance()
    private var running = false
    private var lastFrameNanos = 0L

    private var speed = AutoScrollSpeed.OFF
    private var pausedByOverlay = false
    private var pausedByTouch = false
    private var subPixelRemainder = 0f

    fun setSpeed(newSpeed: AutoScrollSpeed) {
        speed = newSpeed
        subPixelRemainder = 0f
        ensureLoop()
    }

    fun getSpeed(): AutoScrollSpeed = speed

    fun setPausedByOverlay(paused: Boolean) {
        pausedByOverlay = paused
        if (!paused) ensureLoop() else stopLoop()
    }

    fun setPausedByTouch(paused: Boolean) {
        pausedByTouch = paused
        if (!paused) ensureLoop() else stopLoop()
    }

    fun stop() {
        pausedByOverlay = false
        pausedByTouch = false
        subPixelRemainder = 0f
        stopLoop()
    }

    private fun shouldRun(): Boolean =
        speed != AutoScrollSpeed.OFF && !pausedByOverlay && !pausedByTouch

    private fun ensureLoop() {
        if (!running && shouldRun()) {
            running = true
            lastFrameNanos = System.nanoTime()
            choreographer.postFrameCallback(this)
        }
    }

    private fun stopLoop() {
        if (running) {
            running = false
            choreographer.removeFrameCallback(this)
        }
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (!running || !shouldRun()) {
            running = false
            return
        }

        val dt = ((frameTimeNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
        lastFrameNanos = frameTimeNanos

        if (!recyclerView.canScrollVertically(1)) {
            speed = AutoScrollSpeed.OFF
            subPixelRemainder = 0f
            running = false
            onReachedBottom()
            return
        }

        val delta = speed.pxPerSecond * dt
        if (abs(delta) > 0.001f) {
            subPixelRemainder += delta
            val wholePx = subPixelRemainder.toInt()
            if (wholePx != 0) {
                subPixelRemainder -= wholePx
                recyclerView.scrollBy(0, wholePx)
            }
        }

        choreographer.postFrameCallback(this)
    }
}
