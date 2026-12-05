package com.mccray.heyingtv.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.mccray.heyingtv.PlaybackSegmentDraft
import com.mccray.heyingtv.R
import kotlin.math.roundToLong

private const val LocalPreviewMs = 120_000L
private const val PreviewSeekIntervalMs = 100L
private val previewRailInset = 10.dp
private val previewShape = RoundedCornerShape(8.dp)

internal data class SegmentPreviewWindow(val startMs: Long, val endMs: Long) {
    fun fractionOf(positionMs: Long): Float =
        if (endMs == startMs) 0f else ((positionMs.coerceIn(startMs, endMs) - startMs).toDouble() / (endMs - startMs)).toFloat()

    fun positionAt(fraction: Double): Long =
        startMs + ((endMs - startMs) * fraction.coerceIn(0.0, 1.0)).roundToLong()

    companion object {
        fun around(positionMs: Long, durationMs: Long, local: Boolean): SegmentPreviewWindow {
            val duration = durationMs.coerceAtLeast(0L)
            if (!local || duration <= LocalPreviewMs) return SegmentPreviewWindow(0L, duration)
            val before = (positionMs.coerceIn(0L, duration) - 1L).coerceAtLeast(0L)
            val start = (before - before % LocalPreviewMs).coerceAtMost(duration - LocalPreviewMs)
            return SegmentPreviewWindow(start, start + LocalPreviewMs)
        }
    }
}

internal fun stepSegmentPreview(positionMs: Long, durationMs: Long, direction: Int, local: Boolean): Long {
    val current = positionMs.coerceIn(0L, durationMs)
    val step = if (local) 1_000L else 15_000L
    return if (direction < 0) current - minOf(step, current) else current + minOf(step, durationMs - current)
}

/** The cursor moves without changing either saved boundary. Only the active player supplies preview frames. */
@Composable
internal fun SegmentPreviewTimeline(
    durationMs: Long,
    positionMs: Long,
    draft: PlaybackSegmentDraft,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (durationMs <= 0L) return
    var local by remember { mutableStateOf(true) }
    var focused by remember { mutableStateOf(false) }
    var dragWindow by remember { mutableStateOf<SegmentPreviewWindow?>(null) }
    var draggedPosition by remember { mutableStateOf<Long?>(null) }
    val position = draggedPosition ?: positionMs.coerceIn(0L, durationMs)
    val window = dragWindow ?: SegmentPreviewWindow.around(position, durationMs, local)
    val latestWindow by rememberUpdatedState(window)
    val seek by rememberUpdatedState(onSeek)
    val theme = HeyingTheme.colors
    val rail = theme.hairline
    val marker = theme.primary
    val cursor = theme.focusIvory
    val lit = focused && LocalTvInput.current.remote
    val timelineLabel = stringResource(R.string.segments_preview_timeline)
    val positionLabel = stringResource(R.string.segments_preview_position, clock(position))
    val modeLabel = stringResource(if (local) R.string.segments_preview_local else R.string.segments_preview_whole)
    val stepBack = stringResource(R.string.segments_preview_prev_second)
    val stepForward = stringResource(R.string.segments_preview_next_second)

    Column(
        modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }
            .border(1.dp, if (lit) theme.primary else theme.panelBorder, previewShape)
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .semantics(mergeDescendants = false) {
                contentDescription = timelineLabel
                stateDescription = "$positionLabel · $modeLabel"
                progressBarRangeInfo = ProgressBarRangeInfo(position.toFloat(), window.startMs.toFloat()..window.endMs.toFloat())
                setProgress { requested ->
                    if (!requested.isFinite()) false else {
                        seek(requested.toLong().coerceIn(0L, durationMs))
                        true
                    }
                }
            }.onPreviewKeyEvent { event ->
                when {
                    event.key == Key.DirectionLeft || event.key == Key.DirectionRight -> {
                        if (event.type == KeyEventType.KeyDown) {
                            val direction = if (event.key == Key.DirectionLeft) -1 else 1
                            seek(stepSegmentPreview(positionMs, durationMs, direction, local))
                        }
                        true
                    }
                    event.confirmation -> {
                        if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) local = !local
                        true
                    }
                    else -> false
                }
            }.focusable(),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(positionLabel, Modifier.weight(1f), fontSize = 15.sp, maxLines = 1)
            PreviewTouchButton("−1s", stepBack) { seek(stepSegmentPreview(positionMs, durationMs, -1, local = true)) }
            PreviewTouchButton("+1s", stepForward) { seek(stepSegmentPreview(positionMs, durationMs, 1, local = true)) }
            PreviewTouchButton(modeLabel, modeLabel) { local = !local }
        }
        Canvas(Modifier.fillMaxWidth().height(42.dp).pointerInput(durationMs) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val range = latestWindow
                val inset = previewRailInset.toPx()
                val width = (size.width - inset * 2).coerceAtLeast(1f)
                fun positionAt(x: Float) = range.positionAt(((x - inset) / width).toDouble())
                var sent = positionAt(down.position.x)
                var lastSeek = down.uptimeMillis
                dragWindow = range
                draggedPosition = sent
                down.consume()
                seek(sent)
                try {
                    while (true) {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        if (change.isConsumed) break
                        val up = change.changedToUp()
                        val target = positionAt(change.position.x)
                        draggedPosition = target
                        if (target != sent && (up || change.uptimeMillis - lastSeek >= PreviewSeekIntervalMs)) {
                            seek(target)
                            sent = target
                            lastSeek = change.uptimeMillis
                        }
                        change.consume()
                        if (up) break
                    }
                } finally {
                    draggedPosition = null
                    dragWindow = null
                }
            }
        }) {
            val inset = previewRailInset.toPx()
            val width = (size.width - inset * 2).coerceAtLeast(1f)
            val centerY = size.height / 2f
            fun x(ms: Long) = inset + window.fractionOf(ms) * width
            val start = draft.startMs
            val end = if (draft.toEnd) durationMs else draft.endMs
            drawLine(rail, Offset(inset, centerY), Offset(inset + width, centerY), 4.dp.toPx(), StrokeCap.Round)
            if (start != null && end != null && end > start && end > window.startMs && start < window.endMs) {
                drawLine(marker.copy(alpha = .5f), Offset(x(start), centerY), Offset(x(end), centerY), 4.dp.toPx())
            }
            fun boundary(ms: Long?, above: Boolean) {
                if (ms != null && ms in window.startMs..window.endMs) {
                    val at = x(ms)
                    val height = if (above) -10.dp.toPx() else 10.dp.toPx()
                    drawLine(marker, Offset(at, centerY), Offset(at, centerY + height), 2.dp.toPx())
                }
            }
            boundary(start, above = true)
            boundary(end, above = false)
            drawCircle(cursor, 5.dp.toPx(), Offset(x(position), centerY))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(clock(window.startMs), color = theme.muted, fontSize = 12.sp)
            Text(clock(window.endMs), color = theme.muted, fontSize = 12.sp)
        }
        Text(stringResource(R.string.segments_preview_seek_hint), color = theme.muted, fontSize = 12.sp)
    }
}

@Composable
private fun PreviewTouchButton(label: String, description: String, onClick: () -> Unit) {
    val theme = HeyingTheme.colors
    Row(Modifier.sizeIn(minWidth = 48.dp, minHeight = 40.dp).clip(previewShape)
        .border(1.dp, theme.panelBorder, previewShape).focusProperties { canFocus = false }
        .clickable(onClick = onClick).semantics { contentDescription = description }.padding(horizontal = 7.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        Text(label, color = theme.primary, fontSize = 13.sp)
    }
}
