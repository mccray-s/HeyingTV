package com.mccray.heyingtv.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import com.mccray.heyingtv.DanmakuComment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.sqrt

private const val heatmapBuckets = 120

@Composable
internal fun rememberDanmakuHeatmap(source: DanmakuPlaybackState, durationMs: Long, offsetMs: Long): State<FloatArray?> {
    val comments = source.comments
    // A new source, offset or duration starts with no curve. An older worker cannot publish to it.
    val result = remember(source, comments, durationMs, offsetMs) { mutableStateOf<FloatArray?>(null) }
    LaunchedEffect(result) {
        if (comments.isNotEmpty() && durationMs > 0) {
            result.value = withContext(Dispatchers.Default) {
                val context = currentCoroutineContext()
                buildDanmakuHeatmap(comments, durationMs, offsetMs) { context.ensureActive() }
            }
        }
    }
    return result
}

internal fun buildDanmakuHeatmap(
    comments: List<DanmakuComment>,
    durationMs: Long,
    offsetMs: Long,
    checkActive: () -> Unit = {},
): FloatArray? {
    if (comments.isEmpty() || durationMs <= 0) return null
    val counts = IntArray(heatmapBuckets)
    var hasComments = false
    var scanned = 0
    val pending = comments.iterator()
    while (pending.hasNext()) {
        // Check before reading the next batch, including the first item.
        if (scanned++ % 256 == 0) checkActive()
        val comment = pending.next()
        val time = comment.timeMs + offsetMs
        if (time < 0 || time > durationMs) continue
        val index = (time.toDouble() / durationMs * heatmapBuckets).toInt().coerceAtMost(counts.lastIndex)
        counts[index]++
        hasComments = true
    }
    if (!hasComments) return null

    var peak = 0f
    val curve = FloatArray(heatmapBuckets) { i ->
        // One neighboring bucket on each side, so quiet parts of the timeline stay flat.
        val weight = (2 * counts[i] + (counts.getOrNull(i - 1) ?: 0) + (counts.getOrNull(i + 1) ?: 0)).toFloat()
        peak = maxOf(peak, weight)
        weight
    }
    for (i in curve.indices) curve[i] = sqrt(curve[i] / peak)
    return curve
}
