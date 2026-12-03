package com.mccray.heyingtv.ui

import com.mccray.heyingtv.DanmakuComment
import com.mccray.heyingtv.DanmakuMode
import com.mccray.heyingtv.DanmakuStyle
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

/** All times are media milliseconds, never wall clock. A discontinuity discards the old interval. */
internal class DanmakuScheduler(private val measure: (String) -> Float) {
    internal class Entry(
        val comment: DanmakuComment, val text: String, val width: Float,
        val lane: Int, val startMs: Long, val endMs: Long,
    )

    private var comments: List<DanmakuComment> = emptyList()
    private var cursor = 0
    private var lastTime = Long.MIN_VALUE
    private var style = DanmakuStyle()
    private var width = 0f
    private var lanes = 0
    private var permittedLanes = 0
    private var velocity = 0.1f
    private var gap = 8f
    val active = ArrayList<Entry>(MAX_ACTIVE)
    // Indices are rebuilt only when admitting a batch, never on animation-only frames.
    private val laneHeads = IntArray(96)
    private val laneNext = IntArray(MAX_ACTIVE)

    /** LogVar and local imports both supply a bounded, time-sorted list. */
    fun replace(source: List<DanmakuComment>, timeMs: Long) {
        comments = source
        reset(timeMs)
    }

    fun configure(style: DanmakuStyle, width: Float, height: Float, laneHeight: Float, timeMs: Long) {
        val oldStyle = this.style
        val oldWidth = this.width
        val oldVelocity = velocity
        this.style = style
        this.width = width
        lanes = if (laneHeight > 0f) (height / laneHeight).toInt().coerceIn(0, 96) else 0
        val area = style.areaPercent.coerceIn(0, 100)
        permittedLanes = if (lanes == 0 || area == 0) 0 else (lanes * area / 100).coerceAtLeast(1)
        velocity = max(width, 1f) / 8_000f * style.speedPercent.coerceIn(25, 400) / 100f
        gap = max(8f, laneHeight * 0.3f)
        if (oldStyle.offsetSeconds != style.offsetSeconds) {
            reset(timeMs)
            return
        }
        // Rendering changes do not rewind the source. Preserve active tracks where they still fit.
        val fontChanged = oldStyle.fontSize != style.fontSize
        val retime = fontChanged || oldWidth != width || oldVelocity != velocity ||
            oldStyle.speedPercent.coerceIn(25, 400) != style.speedPercent.coerceIn(25, 400)
        for (i in active.lastIndex downTo 0) {
            val entry = active[i]
            val mode = entry.comment.mode
            if (entry.endMs <= timeMs || !style.enabled || style.densityPercent <= 0 ||
                !enabled(mode) || !lanePermitted(mode, entry.lane)) {
                active.removeAt(i)
            } else if (retime) {
                val textWidth = if (fontChanged) measure(entry.text) else entry.width
                if (textWidth <= 0f || (mode != DanmakuMode.Scroll && textWidth > width)) {
                    active.removeAt(i)
                    continue
                }
                val oldDuration = entry.endMs - entry.startMs
                val elapsed = (timeMs - entry.startMs).coerceIn(0, oldDuration)
                val duration = durationMs(mode, textWidth)
                if (duration != oldDuration || textWidth != entry.width) {
                    val start = timeMs - (elapsed.toDouble() / oldDuration * duration).roundToLong()
                    active[i] = Entry(entry.comment, entry.text, textWidth, entry.lane, start, start + duration)
                }
            }
        }
    }

    fun reset(timeMs: Long) {
        active.clear()
        cursor = lowerBound(timeMs - offsetMs())
        lastTime = timeMs
    }

    fun clear() {
        comments = emptyList()
        active.clear()
        cursor = 0
        lastTime = Long.MIN_VALUE
    }

    fun advance(timeMs: Long) {
        if (timeMs < lastTime) reset(timeMs)
        lastTime = timeMs
        var i = active.lastIndex
        while (i >= 0) {
            if (active[i].endMs <= timeMs) active.removeAt(i)
            i--
        }
        val sourceTime = timeMs - offsetMs()
        if (cursor == comments.size || comments[cursor].timeMs > sourceTime) return
        val end = upperBound(sourceTime)
        // Late frames never replay an unbounded backlog. Drop excess candidates before measuring.
        cursor = max(cursor, end - MAX_CANDIDATES)
        laneHeads.fill(-1)
        for (index in active.indices) {
            val lane = active[index].lane
            laneNext[index] = laneHeads[lane]
            laneHeads[lane] = index
        }
        while (cursor < end) {
            val index = cursor++
            val comment = comments[index]
            if (!style.enabled || permittedLanes == 0 || active.size >= MAX_ACTIVE ||
                !enabled(comment.mode) || (index * 37 % 100) >= style.densityPercent.coerceIn(0, 100)) continue
            val start = comment.timeMs + offsetMs()
            val bottom = comment.mode == DanmakuMode.Bottom
            var lane = if (bottom) lanes - 1 else 0
            val limit = if (bottom) lanes - permittedLanes - 1 else permittedLanes
            val step = if (bottom) -1 else 1
            var chosen = -1
            while (lane != limit) {
                var previousIndex = laneHeads[lane]
                while (previousIndex >= 0) {
                    val previous = active[previousIndex]
                    if (comment.mode != DanmakuMode.Scroll || previous.comment.mode != DanmakuMode.Scroll ||
                        x(previous, start) + previous.width + gap > width) break
                    previousIndex = laneNext[previousIndex]
                }
                if (previousIndex < 0) { chosen = lane; break }
                lane += step
            }
            // Lane admission is independent of the incoming width. Dense rejected batches
            // need neither text truncation nor native font measurement.
            if (chosen < 0) continue
            val text = comment.text.take(MAX_TEXT)
            if (text.isBlank()) continue
            val textWidth = measure(text)
            if (textWidth <= 0f || (comment.mode != DanmakuMode.Scroll && textWidth > width)) continue
            val duration = durationMs(comment.mode, textWidth)
            val finish = start + duration
            if (finish <= timeMs) continue
            val entryIndex = active.size
            active.add(Entry(comment, text, textWidth, chosen, start, finish))
            laneNext[entryIndex] = laneHeads[chosen]
            laneHeads[chosen] = entryIndex
        }
    }

    fun x(entry: Entry, timeMs: Long): Float = if (entry.comment.mode == DanmakuMode.Scroll) {
        width - (timeMs - entry.startMs) * velocity
    } else (width - entry.width) / 2f

    /** Occluded scrolling text still expires, but does not require animation frames. */
    fun nextChangeMs(timeMs: Long, visibleLanes: Int = lanes): Long? {
        if (!style.enabled || permittedLanes == 0 || style.densityPercent <= 0 ||
            (!style.scroll && !style.top && !style.bottom)) return null
        var next = if (cursor < comments.size) comments[cursor].timeMs + offsetMs() else Long.MAX_VALUE
        for (entry in active) {
            if (entry.comment.mode == DanmakuMode.Scroll && entry.lane < visibleLanes) return timeMs
            next = min(next, entry.endMs)
        }
        return next.takeIf { it != Long.MAX_VALUE }
    }

    private fun enabled(mode: DanmakuMode) = when (mode) {
        DanmakuMode.Scroll -> style.scroll
        DanmakuMode.Top -> style.top
        DanmakuMode.Bottom -> style.bottom
    }

    private fun lanePermitted(mode: DanmakuMode, lane: Int): Boolean =
        if (mode == DanmakuMode.Bottom) lane >= lanes - permittedLanes && lane < lanes
        else lane >= 0 && lane < permittedLanes

    private fun durationMs(mode: DanmakuMode, textWidth: Float): Long =
        if (mode == DanmakuMode.Scroll) ((width + textWidth) / velocity).toLong().coerceAtLeast(1L)
        else 4_000L * 100 / style.speedPercent.coerceIn(25, 400)

    private fun offsetMs() = style.offsetSeconds.toLong() * 1_000L

    private fun lowerBound(time: Long): Int = bound(time, inclusive = false)
    private fun upperBound(time: Long): Int = bound(time, inclusive = true)
    private fun bound(time: Long, inclusive: Boolean): Int {
        var low = 0
        var high = comments.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (comments[mid].timeMs < time || (inclusive && comments[mid].timeMs == time)) low = mid + 1
            else high = mid
        }
        return low
    }

    internal companion object {
        const val MAX_ACTIVE = 64
        const val MAX_CANDIDATES = 128
        const val MAX_TEXT = 500
    }
}

internal data class DanmakuViewport(val left: Float, val top: Float, val width: Float, val height: Float) {
    fun visibleBottom(windowHeightPx: Int, bottomInsetPx: Int): Float =
        min(top + height, (windowHeightPx - bottomInsetPx.coerceAtLeast(0)).toFloat()).coerceAtLeast(top)
}

internal fun danmakuViewport(width: Int, height: Int, aspect: Float, topInsetPx: Int = 0): DanmakuViewport {
    val w = width.coerceAtLeast(0).toFloat()
    val h = height.coerceAtLeast(0).toFloat()
    val videoW = if (aspect.isFinite() && aspect > 0f) min(w, h * aspect) else w
    val videoH = if (aspect.isFinite() && aspect > 0f) min(h, w / aspect) else h
    val left = (w - videoW) / 2f
    val videoTop = (h - videoH) / 2f
    // Always leave the lowest fifth for subtitles, even when controls are absent.
    // Reuse letterbox safe area above the video frame before reducing danmaku height for top HUD.
    val usableBottom = videoTop + videoH * 0.8f
    val top = max(videoTop, topInsetPx.coerceAtLeast(0).toFloat()).coerceAtMost(usableBottom)
    return DanmakuViewport(left, top, videoW, (usableBottom - top).coerceAtLeast(0f))
}

/** Only the overlay is paced. Entry positions still use Media3's media clock. */
internal class DanmakuMotionClock {
    private var deadline = Long.MIN_VALUE

    fun takeFrame(frameNanos: Long): Boolean {
        if (deadline != Long.MIN_VALUE && frameNanos + 500_000L < deadline) return false
        // Don't catch up by issuing more frames after a stall.
        deadline = if (deadline == Long.MIN_VALUE || frameNanos - deadline >= frameNanosInterval)
            frameNanos + frameNanosInterval else deadline + frameNanosInterval
        return true
    }

    /** Delay the callback itself, rather than waking on every display vsync and rejecting it. */
    fun delayMillis(nowNanos: Long): Long = if (deadline == Long.MIN_VALUE) 0L
        else ((deadline - nowNanos - 500_000L) / 1_000_000L).coerceAtLeast(0L)

    private companion object {
        const val frameNanosInterval = 1_000_000_000L / 30L
    }
}
