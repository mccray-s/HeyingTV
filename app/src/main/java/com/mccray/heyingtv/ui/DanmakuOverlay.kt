package com.mccray.heyingtv.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.TypedValue
import android.view.Choreographer
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import com.mccray.heyingtv.DanmakuComment
import com.mccray.heyingtv.DanmakuStyle
import kotlin.math.ceil
import kotlin.math.max

/** Transparent, non-interactive sibling of PlayerView. No per-comment Compose state or video copies. */
@Composable
internal fun DanmakuOverlay(
    player: Player,
    comments: List<DanmakuComment>,
    style: DanmakuStyle,
    viewportAspect: Float,
    bottomInsetPx: Int,
    resumed: Boolean,
    modifier: Modifier = Modifier,
    topInsetPx: Int = 0,
) {
    key(player) {
        AndroidView(
            factory = { DanmakuCanvas(it, player) },
            modifier = modifier,
            onRelease = { it.release() },
            update = { it.update(comments, style, viewportAspect, topInsetPx, bottomInsetPx, resumed) },
        )
    }
}

private class DanmakuCanvas(context: Context, private val player: Player) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = android.graphics.Typeface.DEFAULT_BOLD }
    private val outlinePaint = Paint(paint).apply { style = Paint.Style.STROKE }
    private val scheduler = DanmakuScheduler { paint.measureText(it) }
    private var source: List<DanmakuComment>? = null
    private var style = DanmakuStyle()
    private var aspect = 0f
    private var topInset = 0
    private var bottomInset = 0
    private var viewport = DanmakuViewport(0f, 0f, 0f, 0f)
    private var laneHeight = 1f
    private var baseline = 0f
    private var strokeWidth = 0f
    private var alpha = 255
    private var released = false
    private var visibleToUser = true
    private var resumed = true
    private var positionChanged = false
    private val choreographer = Choreographer.getInstance()
    private val motionClock = DanmakuMotionClock()
    private var motionPending = false
    private var wakePending = false
    private val wake = Runnable {
        wakePending = false
        invalidate()
    }
    private val motion = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            motionPending = false
            if (motionClock.takeFrame(frameTimeNanos)) invalidate()
            else requestMotion()
        }
    }
    private val listener = object : Player.Listener {
        override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
            positionChanged = positionChanged || oldPosition.positionMs != newPosition.positionMs
        }
        override fun onEvents(player: Player, events: Player.Events) {
            if (released) return
            // Each PlaybackSession owns a new player. Its initial item can arrive after attachment.
            if (events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION) || positionChanged) {
                positionChanged = false
                scheduler.reset(position())
            } else if (!events.contains(Player.EVENT_IS_PLAYING_CHANGED) &&
                !events.contains(Player.EVENT_PLAYBACK_PARAMETERS_CHANGED)) return
            cancelWakeups()
            invalidate()
        }
    }

    init {
        isFocusable = false
        isFocusableInTouchMode = false
        isClickable = false
        isLongClickable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        setWillNotDraw(false)
        player.addListener(listener)
    }

    fun update(
        comments: List<DanmakuComment>,
        nextStyle: DanmakuStyle,
        nextAspect: Float,
        nextTopInset: Int,
        inset: Int,
        resumed: Boolean,
    ) {
        if (released) return
        val clampedTop = nextTopInset.coerceAtLeast(0)
        val layoutChanged = style != nextStyle || aspect != nextAspect || topInset != clampedTop
        val drawingChanged = bottomInset != inset || this.resumed != resumed
        style = nextStyle
        aspect = nextAspect
        topInset = clampedTop
        bottomInset = inset
        this.resumed = resumed
        if (layoutChanged) configure()
        val sourceChanged = source !== comments
        if (sourceChanged) {
            source = comments
            scheduler.replace(comments, position())
        }
        if (layoutChanged || drawingChanged || sourceChanged) {
            cancelWakeups()
            invalidate()
        }
    }

    private fun position(): Long = player.currentPosition.coerceAtLeast(0L)

    private fun configure() {
        paint.textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP,
            style.fontSize.coerceIn(10, 64).toFloat(), resources.displayMetrics)
        val density = resources.displayMetrics.density
        val outlineReserve = 6f * density
        strokeWidth = style.outlineTenths.coerceIn(0, 60) / 10f * density
        val metrics = paint.fontMetrics
        // Reserve room once so changing the outline does not move the tracks.
        laneHeight = ceil(metrics.descent - metrics.ascent + outlineReserve * 2f + 4f * density)
        baseline = -metrics.ascent + outlineReserve
        alpha = style.opacityPercent.coerceIn(0, 100) * 255 / 100
        outlinePaint.textSize = paint.textSize
        outlinePaint.strokeWidth = strokeWidth * 2f
        outlinePaint.color = alpha shl 24
        viewport = danmakuViewport(width, height, aspect, topInset)
        scheduler.configure(style, viewport.width, viewport.height, laneHeight, position())
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        configure()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        cancelWakeups()
        if (released || !resumed || !visibleToUser || !style.enabled || alpha == 0) return
        val clipBottom = viewport.visibleBottom(height, bottomInset)
        if (clipBottom <= viewport.top) return
        val time = position()
        scheduler.advance(time)
        val checkpoint = canvas.save()
        val right = viewport.left + viewport.width
        canvas.clipRect(viewport.left, viewport.top, right, clipBottom)
        for (entry in scheduler.active) {
            val top = viewport.top + entry.lane * laneHeight
            if (top >= clipBottom) continue
            val x = viewport.left + scheduler.x(entry, time)
            if (x - strokeWidth >= right || x + entry.width + strokeWidth <= viewport.left) continue
            val y = top + baseline
            if (strokeWidth > 0f) canvas.drawText(entry.text, x, y, outlinePaint)
            paint.color = (alpha shl 24) or entry.comment.rgb
            canvas.drawText(entry.text, x, y, paint)
        }
        canvas.restoreToCount(checkpoint)
        val visibleLanes = ceil((clipBottom - viewport.top) / laneHeight).toInt()
        val next = if (player.isPlaying && isAttachedToWindow) scheduler.nextChangeMs(time, visibleLanes) else null
        if (next == null) {
            cancelWakeups()
            return
        }
        if (next <= time) requestMotion()
        else {
            cancelWakeups()
            val delay = ceil((next - time) / player.playbackParameters.speed.toDouble()).toLong()
            wakePending = true
            postDelayed(wake, max(1L, delay))
        }
    }

    private fun requestMotion() {
        if (motionPending) return
        motionPending = true
        choreographer.postFrameCallbackDelayed(motion, motionClock.delayMillis(System.nanoTime()))
    }

    private fun cancelWakeups() {
        if (motionPending) {
            motionPending = false
            choreographer.removeFrameCallback(motion)
        }
        if (wakePending) {
            wakePending = false
            removeCallbacks(wake)
        }
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        visibleToUser = isVisible
        cancelWakeups()
        if (isVisible) invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!released) invalidate()
    }

    override fun onDetachedFromWindow() {
        cancelWakeups()
        super.onDetachedFromWindow()
    }

    fun release() {
        if (released) return
        released = true
        cancelWakeups()
        player.removeListener(listener)
        source = null
        scheduler.clear()
    }
}
