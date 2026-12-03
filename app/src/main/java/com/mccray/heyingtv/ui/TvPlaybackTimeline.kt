package com.mccray.heyingtv.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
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

private val playheadRadius = 5.dp
private val heatmapTrackWidth = 6.dp
private val introMarkColor = Color(0xFF82CCFA)
private val creditsMarkColor = Color(0xFFFFC766)

/** A gesture owns its preview until release; playback clock updates never rebase it. */
internal class PlaybackSeekPreview {
    var positionMs: Long? by mutableStateOf(null)
        private set
    private var keyForward: Boolean? = null
    private var keyGesture = 0L
    private var touchGesture: Long? = null
    private var generation = 0L
    private var limit = 0L
    private var keyStepMs = 0L

    fun cancel(): Boolean {
        val pending = positionMs != null
        positionMs = null
        keyForward = null
        touchGesture = null
        return pending
    }

    fun cancelRemote() {
        if (keyForward != null) cancel()
    }

    fun keyDown(forward: Boolean, repeatCount: Int, gesture: Long, position: Long, duration: Long, stepSeconds: Int) {
        if (duration <= 0 || touchGesture != null) return
        if (keyForward == null) {
            // A repeat after focus loss or cancellation cannot start a new gesture.
            if (repeatCount != 0) return
            keyForward = forward
            keyGesture = gesture
            limit = duration
            keyStepMs = stepSeconds.coerceIn(5, 60).toLong() * 1_000L
            positionMs = position.coerceIn(0, limit)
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
    val heatmapLayer = remember(danmakuHeatmap) { danmakuHeatmap?.let(::drawDanmakuHeatmap) ?: Modifier }
    val introDescription = timelineSegmentDescription(PlaybackSegmentKind.Intro, segments.intro?.candidate?.segments.orEmpty())
    val creditsDescription = timelineSegmentDescription(PlaybackSegmentKind.Credits, segments.credits?.candidate?.segments.orEmpty())

    DisposableEffect(preview, available, duration) {
        if (!available) preview.cancel()
        onDispose { preview.cancel() }
    }

    Row(modifier.fillMaxWidth().heightIn(min = 48.dp)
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
        .focusable(available), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val clockWidth = if (duration >= 3_600_000L) 72.dp else 48.dp
        PlaybackText(time, Modifier.widthIn(min = clockWidth), fontSize = 16.sp)
        Box(Modifier.weight(1f).height(48.dp).pointerInput(preview, available, duration) {
            if (available) awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val inset = playheadRadius.toPx()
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
        }) {
            Canvas(Modifier.matchParentSize().then(heatmapLayer)) {
                val radius = playheadRadius.toPx()
                val start = Offset(radius, center.y)
                val end = Offset((size.width - radius).coerceAtLeast(radius), center.y)
                fun marker(ms: Long): Offset {
                    val fraction = if (duration > 0) (ms.toDouble() / duration).toFloat() else 0f
                    return Offset(start.x + (end.x - start.x) * fraction, center.y)
                }
                val played = marker(current)
                val integrated = danmakuHeatmap != null
                val trackWidth = when {
                    integrated -> heatmapTrackWidth.toPx()
                    highlight || target != null -> 5.dp.toPx()
                    else -> 3.dp.toPx()
                }
                val playedColor = if (integrated) Color.White else primaryColor
                val introRanges = segments.intro?.candidate?.segments.orEmpty()
                val creditsRanges = segments.credits?.candidate?.segments.orEmpty()
                val hasSegmentBand = bounded && (introRanges.any { it.endMs != null } || creditsRanges.any { it.endMs != null })
                if (!integrated) {
                    drawLine(Color.Black.copy(alpha = .75f), start, end, trackWidth + 3.dp.toPx(), cap = StrokeCap.Round)
                    drawLine(Color.White.copy(alpha = if (highlight) .32f else .24f), start, end, trackWidth, cap = StrokeCap.Round)
                }
                if (hasSegmentBand) {
                    fun drawBands(ranges: List<PlaybackSegment>, color: Color) {
                        val tint = color.copy(alpha = .38f)
                        for (range in ranges) {
                            val finish = range.endMs ?: continue
                            val from = marker(range.startMs.coerceIn(0, duration))
                            val to = marker(finish.coerceIn(0, duration))
                            if (to.x > from.x) drawLine(tint, from, to, trackWidth, cap = StrokeCap.Butt)
                        }
                    }
                    drawBands(introRanges, introMarkColor)
                    drawBands(creditsRanges, creditsMarkColor)
                }
                if (bounded && hasCurrent) {
                    val progressWidth = if (hasSegmentBand) trackWidth * .5f else trackWidth
                    val buffered = bufferedPosition.coerceIn(current, duration)
                    val diskEnd = diskBufferedPosition.coerceIn(current, duration)
                    if (diskEnd > buffered) {
                        drawLine(primaryColor.copy(alpha = .65f), marker(buffered), marker(diskEnd), progressWidth, cap = StrokeCap.Round)
                    }
                    if (buffered > current) {
                        val bufferColor = Color.White.copy(alpha = if (integrated) .36f else .65f)
                        drawLine(bufferColor, played, marker(buffered), progressWidth, cap = StrokeCap.Round)
                    }
                    if (current > 0) drawLine(playedColor, start, played, progressWidth, cap = StrokeCap.Round)
                }
                if (bounded) {
                    val edge = Color.Black.copy(alpha = .84f)
                    fun drawPoints(ranges: List<PlaybackSegment>, color: Color) {
                        for (range in ranges) {
                            if (range.endMs != null) continue
                            val point = marker(range.startMs.coerceIn(0, duration))
                            drawCircle(edge, 3.dp.toPx(), point)
                            drawCircle(color, 2.dp.toPx(), point)
                        }
                    }
                    drawPoints(introRanges, introMarkColor)
                    drawPoints(creditsRanges, creditsMarkColor)
                }
                if (bounded && hasCurrent) {
                    if (highlight || target != null) {
                        if (highlight && target == null) {
                            drawCircle(primaryColor.copy(alpha = .30f), 10.dp.toPx(), played)
                        }
                        drawCircle(Color.Black.copy(alpha = .75f), 7.dp.toPx(), played)
                        drawCircle(focusIvory, 6.dp.toPx(), played)
                        drawCircle(primaryColor, 3.dp.toPx(), played)
                    } else if (integrated && current > 0) {
                        drawCircle(playedColor, 4.dp.toPx(), played)
                    }
                }
                if (bounded && target != null) {
                    val thumb = marker(target.coerceIn(0, duration))
                    drawCircle(primaryColor.copy(alpha = .32f), 10.dp.toPx(), thumb)
                    drawCircle(Color.Black.copy(alpha = .80f), 7.dp.toPx(), thumb)
                    drawCircle(focusIvory, 6.dp.toPx(), thumb)
                    drawCircle(primaryColor, 3.dp.toPx(), thumb)
                }
            }
            if (showSeekHint && targetTime != null) {
                val previewOffset = if (danmakuHeatmap != null) (-26).dp else (-18).dp
                PlaybackSeekHint(targetTime, Modifier.align(Alignment.TopCenter).offset(y = previewOffset))
            }
        }
        Box(Modifier.widthIn(min = clockWidth), contentAlignment = Alignment.CenterEnd) {
            PlaybackText(endTime, fontSize = 16.sp)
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

private fun drawDanmakuHeatmap(curve: FloatArray): Modifier = Modifier.drawWithCache {
    val start = playheadRadius.toPx()
    val end = (size.width - start).coerceAtLeast(start)
    val halfTrack = heatmapTrackWidth.toPx() / 2f
    val top = size.height / 2f - halfTrack
    val bottom = top + 2 * halfTrack
    val amplitude = 19.dp.toPx()
    val step = (end - start) / curve.size
    val line = Path().apply { moveTo(start, top) }
    var previousX = start
    var previousY = top
    fun curveTo(x: Float, y: Float) {
        val dx = (x - previousX) / 3f
        line.cubicTo(previousX + dx, previousY, x - dx, y, x, y)
        previousX = x
        previousY = y
    }
    for (i in curve.indices) {
        curveTo(start + (i + .5f) * step, top - curve[i] * amplitude)
    }
    curveTo(end, top)
    // The curve is the top edge of the rail; quiet intervals keep the same track height.
    val fill = Path().apply {
        addPath(line)
        lineTo(end, bottom)
        lineTo(start, bottom)
        close()
    }
    val stroke = Stroke(1.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
    onDrawBehind {
        drawPath(fill, Color.White.copy(alpha = .22f))
        drawPath(line, Color.White.copy(alpha = .72f), style = stroke)
    }
}
