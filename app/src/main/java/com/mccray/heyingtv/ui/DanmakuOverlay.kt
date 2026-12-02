package com.mccray.heyingtv.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.TypedValue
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
    modifier: Modifier = Modifier,
) {
    key(player) {
        AndroidView(
            factory = { DanmakuCanvas(it, player) },
            modifier = modifier,
            onRelease = { it.release() },
            update = { it.update(comments, style, viewportAspect, bottomInsetPx) },
        )
    }
}

private class DanmakuCanvas(context: Context, private val player: Player) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = android.graphics.Typeface.DEFAULT_BOLD }
    private val scheduler = DanmakuScheduler { paint.measureText(it) }
    private var source: List<DanmakuComment>? = null
    private var style = DanmakuStyle()
    private var aspect = 0f
    private var bottomInset = 0
    private var viewport = DanmakuViewport(0f, 0f, 0f, 0f)
    private var laneHeight = 1f
    private var baseline = 0f
    private var strokeWidth = 0f
    private var alpha = 255
    private var released = false
    private var visibleToUser = true
    private val wake = Runnable { invalidate() }
    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (released) return
            // Each PlaybackSession owns a new player. Its initial item can arrive after attachment.
            if (events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION) ||
                events.contains(Player.EVENT_POSITION_DISCONTINUITY)) {
                scheduler.reset(position())
            }
            removeCallbacks(wake)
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

    fun update(comments: List<DanmakuComment>, nextStyle: DanmakuStyle, nextAspect: Float, inset: Int) {
        if (released) return
        val geometryChanged = style != nextStyle || aspect != nextAspect || bottomInset != inset
        style = nextStyle
        aspect = nextAspect
        bottomInset = inset
        if (geometryChanged) configure()
        val sourceChanged = source !== comments
        if (sourceChanged) {
            source = comments
            scheduler.replace(comments, position())
        }
        if (geometryChanged || sourceChanged) {
            removeCallbacks(wake)
            invalidate()
        }
    }

    private fun position(): Long = player.currentPosition.coerceAtLeast(0L)

    private fun configure() {
        paint.textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP,
            style.fontSize.coerceIn(10, 64).toFloat(), resources.displayMetrics)
        strokeWidth = style.outlineTenths.coerceIn(0, 60) / 10f * resources.displayMetrics.density
        val metrics = paint.fontMetrics
        laneHeight = ceil(metrics.descent - metrics.ascent + strokeWidth * 2f + 4f * resources.displayMetrics.density)
        baseline = -metrics.ascent + strokeWidth
        alpha = style.opacityPercent.coerceIn(0, 100) * 255 / 100
        viewport = danmakuViewport(width, height, aspect, bottomInset)
        scheduler.configure(style, viewport.width, viewport.height, laneHeight, position())
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        configure()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        removeCallbacks(wake)
        if (released || !visibleToUser || !style.enabled || alpha == 0 || viewport.height <= 0f) return
        val time = position()
        scheduler.advance(time)
        val checkpoint = canvas.save()
        canvas.clipRect(viewport.left, viewport.top, viewport.left + viewport.width, viewport.top + viewport.height)
        for (entry in scheduler.active) {
            val x = viewport.left + scheduler.x(entry, time)
            val y = viewport.top + entry.lane * laneHeight + baseline
            if (strokeWidth > 0f) {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = strokeWidth * 2f
                paint.color = Color.BLACK
                paint.alpha = alpha
                canvas.drawText(entry.text, x, y, paint)
            }
            paint.style = Paint.Style.FILL
            paint.color = Color.rgb((entry.comment.rgb shr 16) and 255, (entry.comment.rgb shr 8) and 255, entry.comment.rgb and 255)
            paint.alpha = alpha
            canvas.drawText(entry.text, x, y, paint)
        }
        canvas.restoreToCount(checkpoint)
        if (!player.isPlaying || !isAttachedToWindow) return
        val next = scheduler.nextChangeMs(time) ?: return
        if (next <= time) postInvalidateOnAnimation()
        else {
            val delay = ceil((next - time) / player.playbackParameters.speed.toDouble()).toLong()
            postDelayed(wake, max(1L, delay))
        }
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        visibleToUser = isVisible
        removeCallbacks(wake)
        if (!released) scheduler.reset(position())
        if (isVisible) invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!released) {
            scheduler.reset(position())
            invalidate()
        }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(wake)
        scheduler.active.clear()
        super.onDetachedFromWindow()
    }

    fun release() {
        if (released) return
        released = true
        removeCallbacks(wake)
        player.removeListener(listener)
        source = null
        scheduler.clear()
    }
}
