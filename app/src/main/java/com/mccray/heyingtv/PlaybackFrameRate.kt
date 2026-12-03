package com.mccray.heyingtv

import kotlin.math.abs
import kotlin.math.roundToInt

internal data class PlaybackDisplayMode(val id: Int, val width: Int, val height: Int, val hz: Float)

/** Return a mode only for a materially better integer cadence at the current resolution. */
internal fun matchPlaybackFrameRate(
    sourceFps: Float, current: PlaybackDisplayMode, modes: Iterable<PlaybackDisplayMode>, speed: Float = 1f,
): Int? {
    val fps = sourceFps * speed
    if (!fps.isFinite() || fps !in 10f..240f) return null
    fun cadenceError(hz: Float): Float {
        if (!hz.isFinite() || hz < fps - 0.06f) return Float.POSITIVE_INFINITY
        val multiple = (hz / fps).roundToInt().coerceAtLeast(1)
        return abs(hz / multiple - fps)
    }
    var best = current
    var bestError = cadenceError(current.hz)
    for (mode in modes) {
        if (mode.width != current.width || mode.height != current.height) continue
        val error = cadenceError(mode.hz)
        if (error < bestError - 0.005f) {
            best = mode
            bestError = error
        }
    }
    return best.id.takeIf { best.id != current.id && bestError <= 0.06f }
}
