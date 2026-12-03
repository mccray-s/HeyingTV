package com.mccray.heyingtv

import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.preload.DefaultPreloadManager
import androidx.media3.exoplayer.source.preload.PreloadException
import androidx.media3.exoplayer.source.preload.PreloadManagerListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal data class NextEpisodeTarget(
    val runId: Int,
    val itemId: String,
    val settings: NextEpisodePreloadPreferences,
    val cacheSize: PlaybackCacheSize,
    val segmentRevision: Int,
    val autoSkipIntro: Boolean,
)

internal data class PreparedNextEpisode(
    val target: NextEpisodeTarget,
    val stream: EmbyStream,
    val offers: List<EmbyOffer>,
    val candidateIntro: PlaybackSegment?,
) {
    val startPositionMs get() = candidateIntro?.endMs ?: stream.startPositionMs

    fun confirmIntro(durationMs: Long, seekable: Boolean, segmentRevision: Int, autoSkipIntro: Boolean): PlaybackSegment? =
        candidateIntro?.takeIf {
            // The exact frame range and episode override are keyed by duration. A near match isn't sufficient.
            seekable && autoSkipIntro && segmentRevision == target.segmentRevision &&
                durationMs == stream.sourceDurationMs
        }
}

internal fun canReadNextEpisode(thresholdPercent: Int, positionMs: Long, durationMs: Long,
    bufferedMs: Long, isPlaying: Boolean, speed: Float,
): Boolean {
    if (thresholdPercent == 0 || !isPlaying || positionMs < 0 || durationMs <= 0 || positionMs >= durationMs) return false
    if (positionMs.toDouble() / durationMs < thresholdPercent / 100.0) return false
    // Already buffered to the end: don't require eight seconds of runtime remaining.
    return bufferedMs >= durationMs || bufferedMs - positionMs >= 8_000 * speed.coerceAtLeast(1f)
}

internal fun preloadByteBudget(requestedBytes: Long, heapLimit: Long, heapUsed: Long): Long {
    // Media3 holds this input as samples alongside the current player's buffers. Leave room
    // for those buffers to grow and for the extractor's auxiliary allocations.
    val reserve = maxOf(32 * 1_048_576L, heapLimit / 4)
    return minOf(requestedBytes, (heapLimit - heapUsed.coerceAtLeast(0) - reserve).coerceAtLeast(0) / 2)
}

/** Application-thread owner; a prepared source outlives the old playback run only on explicit handoff. */
@androidx.annotation.OptIn(UnstableApi::class)
internal class NextEpisodePreloader(
    context: Context,
    private val client: EmbyClient,
    private val diskCache: PlaybackDiskCache,
    private val scope: CoroutineScope,
) {
    private val application = context.applicationContext
    private var target: NextEpisodeTarget? = null
    private var warm: WarmEpisodeSource? = null
    private var job: Job? = null
    private var attempted = false
    private var allowed = false
    private var reserved = false

    fun update(next: NextEpisodeTarget?, canRead: Boolean, prepare: suspend (NextEpisodeTarget) -> PreparedNextEpisode?) {
        if (reserved) return
        if (target != next) {
            clear()
            target = next
        }
        allowed = canRead
        warm?.setAllowed(canRead)
        if (next == null || !canRead || attempted) return
        attempted = true
        job = scope.launch {
            val plan = prepare(next) ?: return@launch
            if (target != next) return@launch
            val heap = Runtime.getRuntime()
            val budget = preloadByteBudget(next.settings.maxBytes, heap.maxMemory(), heap.totalMemory() - heap.freeMemory())
            if (budget == 0L) return@launch
            val candidate = WarmEpisodeSource(application, client, diskCache, plan, budget)
            warm = candidate
            candidate.start(allowed) {
                if (warm === candidate) {
                    warm = null
                    reserved = false
                    candidate.close()
                }
            }
        }
    }

    fun pause() {
        allowed = false
        warm?.setAllowed(false)
    }

    fun planFor(runId: Int, itemId: String): PreparedNextEpisode? = warm?.plan?.takeIf {
        !reserved && it.target.runId == runId && it.target.itemId == itemId
    }

    fun reserve(plan: PreparedNextEpisode?) {
        if (plan == null || warm?.plan !== plan) clear()
        else {
            reserved = true
            pause()
        }
    }

    fun take(stream: EmbyStream): WarmEpisodeSource? {
        val candidate = warm?.takeIf { reserved && it.plan.stream === stream } ?: return null
        warm = null
        clear()
        return candidate
    }

    fun clear() {
        job?.cancel()
        job = null
        warm?.close()
        warm = null
        target = null
        attempted = false
        allowed = false
        reserved = false
    }
}

@UnstableApi
internal class WarmEpisodeSource(
    private val context: Context,
    client: EmbyClient,
    diskCache: PlaybackDiskCache,
    val plan: PreparedNextEpisode,
    maxPreloadBytes: Long,
) {
    private val gate = PreloadReadGate(maxPreloadBytes)
    private val media = playbackMediaItem(plan.stream, emptyList())
    val renderers = PlaybackRateRenderers(context)
    private val builder = DefaultPreloadManager.Builder(context) {
        DefaultPreloadManager.PreloadStatus.specifiedRangeLoaded(
            plan.startPositionMs, plan.target.settings.durationMs,
        )
    }.setRenderersFactory(renderers)
        .setMediaSourceFactory(playbackMediaSourceFactory(client, plan.stream, diskCache, plan.target.cacheSize.bytes, gate))
    private val manager = builder.build()
    private var completed = false
    val bytesRead: Long get() = gate.bytesRead

    fun start(allowed: Boolean, onFailure: () -> Unit) {
        setAllowed(allowed)
        manager.addListener(object : PreloadManagerListener {
            override fun onCompleted(mediaItem: MediaItem) {
                completed = true
                gate.setAllowed(false)
            }
            override fun onError(exception: PreloadException) = onFailure()
        })
        manager.add(media, 0)
        manager.invalidate()
    }

    fun setAllowed(allowed: Boolean) = gate.setAllowed(allowed && !completed)

    fun buildPlayer(): ExoPlayer = builder.buildExoPlayer(ExoPlayer.Builder(context).setUsePlatformDiagnostics(false))

    fun handoff(): MediaSource {
        // The source must remain registered until the player has taken over its media period.
        gate.promote()
        return checkNotNull(manager.getMediaSource(media))
    }

    fun close() {
        gate.cancel()
        manager.release()
    }
}
