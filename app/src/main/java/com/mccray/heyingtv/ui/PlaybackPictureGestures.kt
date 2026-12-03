package com.mccray.heyingtv.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import kotlin.math.abs
import kotlin.math.roundToLong

internal enum class PictureDoubleTapAction { Rewind, TogglePlayback, FastForward }
internal enum class PictureDragKind { Brightness, Volume, Seek }

internal fun pictureDoubleTapAction(x: Float, y: Float, width: Int, height: Int): PictureDoubleTapAction = when {
    y < height * .75f -> PictureDoubleTapAction.TogglePlayback
    x < width / 3f -> PictureDoubleTapAction.Rewind
    x >= width * (2f / 3f) -> PictureDoubleTapAction.FastForward
    else -> PictureDoubleTapAction.TogglePlayback
}

internal fun pictureDragKind(startX: Float, width: Int, dx: Float, dy: Float): PictureDragKind = when {
    abs(dx) >= abs(dy) -> PictureDragKind.Seek
    startX < width / 2f -> PictureDragKind.Brightness
    else -> PictureDragKind.Volume
}

internal fun pictureSeekTarget(fromMs: Long, durationMs: Long, fraction: Float): Long {
    val baseline = fromMs.coerceIn(0, durationMs)
    val span = (durationMs / 4).coerceIn(15_000L, 300_000L)
    val delta = (span * fraction.coerceIn(-1f, 1f).toDouble()).roundToLong()
    return baseline + delta.coerceIn(-baseline, durationMs - baseline)
}

internal interface PictureDrag {
    fun move(fraction: Float)
    fun finish(commit: Boolean)
}

/** Installed behind the controls, so a press on a real button or timeline never enters here. */
@Composable
internal fun Modifier.playbackPictureGestures(
    playbackId: Int,
    doubleTapSlop: Int,
    onTap: () -> Unit,
    onDoubleTap: (PictureDoubleTapAction) -> Unit,
    onDrag: (PictureDragKind) -> PictureDrag?,
): Modifier {
    val tap by rememberUpdatedState(onTap)
    val doubleTap by rememberUpdatedState(onDoubleTap)
    val beginDrag by rememberUpdatedState(onDrag)
    return pointerInput(playbackId, doubleTapSlop) {
        val startDrag = { kind: PictureDragKind -> beginDrag(kind) }
        awaitEachGesture {
            var down = awaitFirstDown()
            if (down.type != PointerType.Touch) {
                down.consume()
                waitForUpOrCancellation()?.let { it.consume(); tap() }
                return@awaitEachGesture
            }
            while (true) {
                val upTime = trackPicturePress(down, startDrag) ?: break
                val next = withTimeoutOrNull(viewConfiguration.doubleTapTimeoutMillis) { awaitFirstDown() }
                if (next == null) {
                    tap()
                    break
                }
                val action = pictureDoubleTapAction(down.position.x, down.position.y, size.width, size.height)
                val matched = next.type == PointerType.Touch &&
                    pictureDoubleTapAction(next.position.x, next.position.y, size.width, size.height) == action &&
                    next.uptimeMillis - upTime >= viewConfiguration.doubleTapMinTimeMillis &&
                    (next.position - down.position).getDistanceSquared() <= doubleTapSlop.toFloat() * doubleTapSlop
                if (matched) {
                    if (trackPicturePress(next, startDrag) != null) doubleTap(action)
                    break
                }
                tap()
                if (next.type != PointerType.Touch) break
                down = next
            }
        }
    }
}

private suspend fun AwaitPointerEventScope.trackPicturePress(
    down: PointerInputChange,
    beginDrag: (PictureDragKind) -> PictureDrag?,
): Long? {
    val origin = down.position
    down.consume()
    var drag: PictureDrag? = null
    var dragKind: PictureDragKind? = null
    try {
        while (true) {
            val event = awaitPointerEvent()
            val change = event.changes.firstOrNull { it.id == down.id } ?: return null
            if (change.isConsumed || event.changes.any { it.id != down.id && it.pressed }) return null
            val held = change.uptimeMillis - down.uptimeMillis >= viewConfiguration.longPressTimeoutMillis
            val released = change.changedToUp()
            val delta: Offset = change.position - origin
            if (drag == null && maxOf(abs(delta.x), abs(delta.y)) > viewConfiguration.touchSlop) {
                if (released) return null
                dragKind = pictureDragKind(origin.x, size.width, delta.x, delta.y)
                drag = beginDrag(dragKind) ?: return null
            }
            if (drag != null) {
                change.consume()
                drag.move(if (dragKind == PictureDragKind.Seek) delta.x / size.width else -delta.y / size.height)
                if (released) {
                    drag.finish(commit = true)
                    drag = null
                    return null
                }
            } else if (released) {
                change.consume()
                return change.uptimeMillis.takeUnless { held }
            }
        }
    } finally {
        drag?.finish(commit = false)
    }
}
