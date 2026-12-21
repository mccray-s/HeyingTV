package com.mccray.heyingtv.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mccray.heyingtv.R
import com.mccray.heyingtv.PlaybackSegmentKind
import com.mccray.heyingtv.PlaybackResolvedSegments
import com.mccray.heyingtv.PlaybackSegment

private val timelineTouchHeight = 48.dp
private val timelineInset = 6.dp
private val timelineRailCenter = 38.dp
private val timelineRailHeight = 4.dp
private val timelineSegmentHeight = 3.dp
private val timelineHeatmapHeight = 16.dp
private val segmentMarkColor = Color(0xFF7DD3FC)

/** A gesture owns its preview until release; playback clock updates never rebase it. */
internal class PlaybackSeekPreview(private var touchStartMs: Long? = null) {
    var positionMs: Long? by mutableStateOf(null)
        private set
    var queuedMs: Long? by mutableStateOf(null)
        private set
    private var keyForward: Boolean? = null
    private var keyGesture = 0L
    private var touchGesture: Long? = null
    private var generation = 0L
    private var limit = 0L
    private var keyStepMs = 0L

    // 起播期间只保留最后一个松手位置，连续短按基于上次目标累加。
    fun queue(position: Long) {
        queuedMs = position
    }

    fun takeQueued(): Long? = queuedMs.also { queuedMs = null }

    fun cancel(): Boolean {
        val pending = positionMs != null || queuedMs != null
        positionMs = null
        queuedMs = null
        touchStartMs = null
        keyForward = null
        touchGesture = null
        return pending
    }

    fun cancelRemote() {
        touchStartMs = null
        if (keyForward != null) cancel()
    }

    // 部分设备退出触摸模式时，系统消耗第一下方向键的按下，只送达重复或松开。
    // 仅补本次触摸起播后的首个手势，正常按下、取消和失焦都会关闭补偿。
    fun recoverFirstPress(gesture: Long): Boolean {
        val start = touchStartMs ?: return false
        touchStartMs = null
        return gesture >= start && gesture - start <= 3_000 && keyForward == null && touchGesture == null
    }

    fun keyDown(forward: Boolean, repeatCount: Int, gesture: Long, position: Long, duration: Long, stepSeconds: Int) {
        if (duration <= 0 || touchGesture != null) return
        if (keyForward == null) {
            // A repeat after focus loss or cancellation cannot start a new gesture.
            if (repeatCount != 0) return
            touchStartMs = null
            keyForward = forward
            keyGesture = gesture
            limit = duration
            keyStepMs = stepSeconds.coerceIn(5, 60).toLong() * 1_000L
            positionMs = (takeQueued() ?: position).coerceIn(0, limit)
        } else if (keyForward != forward || keyGesture != gesture || repeatCount == 0) return
        val current = positionMs ?: return
        positionMs = if (forward) current + minOf(keyStepMs, limit - current)
            else current - minOf(keyStepMs, current)
    }

    fun keyUp(forward: Boolean, gesture: Long, canceled: Boolean = false): Long? {
        if (keyForward != forward || keyGesture != gesture) return null
        val target = positionMs.takeUnless { canceled }
        cancel()
        return target
    }

    fun touchDown(target: Long, duration: Long): Long {
        cancel()
        val gesture = ++generation
        if (duration > 0) {
            limit = duration
            touchGesture = gesture
            positionMs = target.coerceIn(0, limit)
        }
        return gesture
    }

    fun touchMove(gesture: Long, target: Long) {
        if (touchGesture == gesture) positionMs = target.coerceIn(0, limit)
    }

    fun touchCancel(gesture: Long) {
        if (touchGesture == gesture) cancel()
    }

    fun touchUp(gesture: Long): Long? {
        if (touchGesture != gesture) return null
        val target = positionMs
        cancel()
        return target
    }
}

internal inline fun PlaybackSeekPreview.handleRemoteKey(
    event: KeyEvent,
    duration: Long,
    stepSeconds: Int,
    currentPosition: () -> Long,
    onSeek: (Long) -> Unit,
): Boolean {
    val forward = when (event.key) {
        Key.DirectionRight -> true
        Key.DirectionLeft -> false
        else -> return false
    }
    val native = event.nativeKeyEvent
    if (!native.isCanceled && (event.type == KeyEventType.KeyUp || native.repeatCount > 0) &&
        recoverFirstPress(native.downTime)) {
        keyDown(forward, 0, native.downTime, currentPosition(), duration, stepSeconds)
    }
    when {
        native.isCanceled -> cancelRemote()
        event.type == KeyEventType.KeyDown -> {
            // Only the initial press latches the playback clock; repeats extend that target.
            val baseline = if (native.repeatCount == 0) currentPosition() else 0L
            keyDown(forward, native.repeatCount, native.downTime, baseline, duration, stepSeconds)
        }
        event.type == KeyEventType.KeyUp -> keyUp(forward, native.downTime)?.let(onSeek)
    }
    return true
}

@Composable
internal fun PlaybackTimeline(
    position: Long,
    duration: Long,
    enabled: Boolean,
    preview: PlaybackSeekPreview,
    modifier: Modifier = Modifier,
    bufferedPosition: Long,
    diskBufferedPosition: Long,
    seekStepSeconds: Int,
    showRemainingTime: Boolean,
    segments: PlaybackResolvedSegments,
    danmakuHeatmap: FloatArray?,
    showSeekHint: Boolean,
    currentPosition: () -> Long,
    onSeek: (Long) -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val input = LocalTvInput.current
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    val available = enabled && duration > 0 && windowFocused
    val applySeek by rememberUpdatedState(onSeek)
    val stepSeconds = seekStepSeconds.coerceIn(5, 60)
    val label = stringResource(R.string.tv_playback_timeline, stepSeconds)
    val target = if (duration > 0) preview.positionMs?.coerceIn(0, duration) else null
    val bounded = duration > 0
    val current = if (bounded) position.coerceIn(0, duration) else position.coerceAtLeast(0)
    val hasCurrent = position >= 0
    val unknown = stringResource(R.string.playback_unknown)
    val time = if (hasCurrent) clock(current) else unknown
    val targetTime = target?.let { stringResource(R.string.tv_playback_seek_target, clock(it)) }
    val total = if (bounded) clock(duration) else unknown
    val remainingTime = if (showRemainingTime && bounded && hasCurrent) clock(duration - current) else null
    val remainingDescription = remainingTime?.let { stringResource(R.string.playback_settings_remaining_a11y, it) }
    val endTime = remainingTime?.let { stringResource(R.string.playback_settings_remaining_clock, it) } ?: total
    val highlight = focused && input.remote
    val theme = HeyingTheme.colors
    val primaryColor = theme.primary
    val focusIvory = theme.focusIvory
    val introRanges = segments.intro?.candidate?.takeIf { it.allowsPrompt }?.segments.orEmpty()
    val creditsRanges = segments.credits?.candidate?.takeIf { it.allowsPrompt }?.segments.orEmpty()
    val introDescription = timelineSegmentDescription(PlaybackSegmentKind.Intro, introRanges)
    val creditsDescription = timelineSegmentDescription(PlaybackSegmentKind.Credits, creditsRanges)

    DisposableEffect(preview, available, duration) {
        if (!available) preview.cancel()
        onDispose { preview.cancel() }
    }

    Column(
        modifier.fillMaxWidth()
            .onFocusChanged {
                focused = it.isFocused
                if (!it.isFocused) preview.cancelRemote()
            }
            .semantics(mergeDescendants = true) {
                contentDescription = label
                stateDescription = buildString {
                    append("$time / $total")
                    if (remainingDescription != null) append(" · $remainingDescription")
                    if (targetTime != null) append(" · $targetTime")
                    if (introDescription != null) append(" · $introDescription")
                    if (creditsDescription != null) append(" · $creditsDescription")
                }
                if (available) {
                    if (target != null || hasCurrent) {
                        progressBarRangeInfo = ProgressBarRangeInfo((target ?: current).toFloat(), 0f..duration.toFloat())
                    }
                    setProgress { value ->
                        if (!value.isFinite()) false else {
                            preview.cancel()
                            applySeek(value.toLong().coerceIn(0, duration))
                            true
                        }
                    }
                } else disabled()
            }
            .onPreviewKeyEvent { event ->
                focused && available && preview.handleRemoteKey(event, duration, stepSeconds, currentPosition, applySeek)
            }
            .focusable(available),
    ) {
        Box(
            Modifier.fillMaxWidth().height(timelineTouchHeight).pointerInput(preview, available, duration) {
                if (available) awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val inset = timelineInset.toPx()
                    val span = (size.width - 2 * inset).coerceAtLeast(1f)
                    fun targetAt(x: Float): Long =
                        (((x - inset) / span).coerceIn(0f, 1f).toDouble() * duration).toLong()
                    val gesture = preview.touchDown(targetAt(down.position.x), duration)
                    down.consume()
                    try {
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (change.isConsumed) break
                            val released = change.changedToUp()
                            preview.touchMove(gesture, targetAt(change.position.x))
                            change.consume()
                            if (released) {
                                preview.touchUp(gesture)?.let(applySeek)
                                break
                            }
                        }
                    } finally {
                        preview.touchCancel(gesture)
                    }
                }
            },
        ) {
            TimelineTrack(
                duration, position, bufferedPosition, diskBufferedPosition, target, highlight,
                primaryColor, focusIvory, introRanges, creditsRanges, danmakuHeatmap,
            )
            if (showSeekHint && targetTime != null) {
                PlaybackSeekHint(targetTime, Modifier.align(Alignment.TopCenter).offset(y = (-12).dp))
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = timelineInset),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PlaybackText(time, fontSize = 14.sp, maxLines = 1)
            PlaybackText(endTime, fontSize = 14.sp, maxLines = 1)
        }
    }
}

@Composable
private fun timelineSegmentDescription(kind: PlaybackSegmentKind, ranges: List<PlaybackSegment>): String? {
    if (ranges.isEmpty()) return null
    val times = ranges.map { segmentTimeLabel(it) }.joinToString("；")
    return stringResource(R.string.segments_timeline_range, segmentKindLabel(kind), times)
}

@Composable
internal fun PlaybackSeekHint(text: String, modifier: Modifier = Modifier, thumbnail: ImageBitmap? = null) {
    val theme = HeyingTheme.colors
    if (thumbnail != null) {
        val shape = RoundedCornerShape(12.dp)
        Column(
            modifier.width(224.dp).clip(shape)
                .background(theme.panelSurface)
                .border(1.dp, theme.panelBorder, shape),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Image(
                bitmap = thumbnail,
                contentDescription = stringResource(R.string.tv_playback_seek_thumbnail),
                modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color.Black),
                contentScale = ContentScale.Fit,
            )
            PlaybackText(text, Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                color = theme.primary, fontSize = 15.sp, maxLines = 1)
        }
        return
    }
    Box(
        modifier.clip(CircleShape)
            .background(theme.panelSurface.copy(alpha = 0.92f))
            .border(1.dp, theme.primary.copy(alpha = 0.55f), CircleShape)
            .padding(horizontal = 10.dp, vertical = 3.dp),
    ) {
        PlaybackText(text, color = theme.primary, fontSize = 14.sp, maxLines = 1)
    }
}

@Composable
private fun BoxScope.TimelineTrack(
    duration: Long,
    position: Long,
    bufferedPosition: Long,
    diskBufferedPosition: Long,
    target: Long?,
    highlight: Boolean,
    primary: Color,
    thumbColor: Color,
    intro: List<PlaybackSegment>,
    credits: List<PlaybackSegment>,
    heatmap: FloatArray?,
) {
    val playPosition by rememberUpdatedState(position)
    val memoryPosition by rememberUpdatedState(bufferedPosition)
    val diskPosition by rememberUpdatedState(diskBufferedPosition)
    val previewPosition by rememberUpdatedState(target)
    val focused by rememberUpdatedState(highlight)
    val layer = remember(duration, intro, credits, heatmap, primary, thumbColor) {
        Modifier.drawWithCache {
            val left = timelineInset.toPx()
            val width = (size.width - 2 * left).coerceAtLeast(0f)
            val right = left + width
            val railCenter = timelineRailCenter.toPx()
            val railHeight = timelineRailHeight.toPx()
            val railTop = railCenter - railHeight / 2
            val railRadius = CornerRadius(railHeight / 2)
            val rail = Path().apply { addRoundRect(RoundRect(left, railTop, right, railTop + railHeight, railRadius)) }
            val segmentHeight = timelineSegmentHeight.toPx()
            val segmentTop = railTop - 1.dp.toPx() - segmentHeight
            val amplitude = timelineHeatmapHeight.toPx()
            val heatLine = heatmap?.takeIf { it.isNotEmpty() && width > 0f }?.let {
                heatmapLine(it, left, right, segmentTop, amplitude)
            }
            val heatFill = heatLine?.let {
                Path().apply {
                    addPath(it)
                    lineTo(right, segmentTop)
                    lineTo(left, segmentTop)
                    close()
                }
            }
            val heatStroke = Stroke(1.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            fun xAt(ms: Long): Float = left + width * (ms.toDouble() / duration).coerceIn(0.0, 1.0).toFloat()

            onDrawBehind {
                if (width <= 0f) return@onDrawBehind
                val current = playPosition
                val preview = previewPosition
                val lit = focused
                val hasProgress = duration > 0 && current >= 0
                if (heatLine != null && heatFill != null) {
                    drawPath(heatFill, Color.White.copy(alpha = .18f))
                    drawPath(heatLine, Color.White.copy(alpha = .58f), style = heatStroke)
                }
                if (duration > 0) {
                    // Leave a gap between the segment strip and the grey buffer rail, even where their times overlap.
                    fun drawBands(ranges: List<PlaybackSegment>) {
                        for (range in ranges) {
                            val end = range.endMs ?: continue
                            val from = xAt(range.startMs)
                            val to = xAt(end)
                            if (to <= from) continue
                            drawRoundRect(
                                segmentMarkColor.copy(alpha = .70f), Offset(from, segmentTop),
                                Size(to - from, segmentHeight), CornerRadius(segmentHeight / 2),
                            )
                        }
                    }
                    drawBands(intro)
                    drawBands(credits)
                }

                clipPath(rail) {
                    val railStart = Offset(left, railTop)
                    val railSize = Size(width, railHeight)
                    drawRect(Color.Black.copy(alpha = .55f), railStart, railSize)
                    drawRect(Color.White.copy(alpha = if (lit) .26f else .18f), railStart, railSize)
                    if (hasProgress) {
                        val playedX = xAt(current)
                        val memoryX = xAt(memoryPosition).coerceAtLeast(playedX)
                        val diskX = xAt(diskPosition)
                        if (diskX > memoryX) {
                            drawRect(Color.White.copy(alpha = .34f), Offset(memoryX, railTop), Size(diskX - memoryX, railHeight))
                        }
                        if (memoryX > playedX) {
                            drawRect(Color.White.copy(alpha = .58f), Offset(playedX, railTop), Size(memoryX - playedX, railHeight))
                        }
                        if (playedX > left) {
                            drawRect(primary, Offset(left, railTop), Size(playedX - left, railHeight))
                        }
                    }
                }
                if (duration > 0) {
                    fun drawStartPoints(ranges: List<PlaybackSegment>) {
                        for (range in ranges) {
                            if (range.endMs != null) continue
                            val point = Offset(xAt(range.startMs), segmentTop + segmentHeight / 2)
                            drawCircle(Color.Black.copy(alpha = .82f), 3.dp.toPx(), point)
                            drawCircle(segmentMarkColor, 2.dp.toPx(), point)
                        }
                    }
                    drawStartPoints(intro)
                    drawStartPoints(credits)
                }
                if (hasProgress) {
                    val point = Offset(xAt(current), railCenter)
                    val emphasized = lit && preview == null
                    if (emphasized) drawCircle(primary.copy(alpha = .30f), 9.dp.toPx(), point)
                    drawCircle(Color.Black.copy(alpha = .80f), (if (emphasized) 6.5.dp else 4.5.dp).toPx(), point)
                    drawCircle(thumbColor, (if (emphasized) 5.5.dp else 3.5.dp).toPx(), point)
                    if (emphasized) drawCircle(primary, 2.75.dp.toPx(), point)
                }
                if (preview != null) {
                    val x = xAt(preview)
                    val point = Offset(x, railCenter)
                    drawLine(thumbColor.copy(alpha = .55f), Offset(x, segmentTop - amplitude), point, 1.dp.toPx())
                    drawCircle(primary.copy(alpha = .34f), 9.5.dp.toPx(), point)
                    drawCircle(Color.Black.copy(alpha = .84f), 7.dp.toPx(), point)
                    drawCircle(thumbColor, 6.dp.toPx(), point)
                    drawCircle(primary, 3.dp.toPx(), point)
                }
            }
        }
    }
    Spacer(Modifier.matchParentSize().then(layer))
}

private fun heatmapLine(curve: FloatArray, left: Float, right: Float, split: Float, amplitude: Float): Path {
    val step = (right - left) / curve.size
    val line = Path().apply { moveTo(left, split) }
    var previousX = left
    var previousY = split
    fun curveTo(x: Float, y: Float) {
        val dx = (x - previousX) / 3f
        line.cubicTo(previousX + dx, previousY, x - dx, y, x, y)
        previousX = x
        previousY = y
    }
    for (i in curve.indices) {
        val sample = if (curve[i].isFinite()) curve[i].coerceIn(0f, 1f) else 0f
        curveTo(left + (i + .5f) * step, split - sample * amplitude)
    }
    curveTo(right, split)
    return line
}
