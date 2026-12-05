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
    val introMode: PlaybackSegmentMode,
    val originSourceId: String,
    val preferredSourceId: String? = null,
    val episodeCreditsMode: PlaybackSegmentMode = PlaybackSegmentMode.Prompt,
    val autoplayNextEpisode: Boolean = true,
    val segmentSources: PlaybackSegmentSourcePreferences = PlaybackSegmentSourcePreferences(),
)

internal data class PreparedNextEpisode(
    val target: NextEpisodeTarget,
    val stream: EmbyStream,
    val offers: List<EmbyOffer>,
    val startupIntro: PlaybackStartupIntro?,
    val segmentSeed: PlaybackSegmentSeed? = null,
    val owner: EmbyClient? = null,
) {
    val startPositionMs get() = startupIntro?.endMs ?: stream.startPositionMs
    val targetDurationMs get() = if (startupIntro == null) 12_000L else 5_000L

    fun matches(target: NextEpisodeTarget, requestedStartMs: Long, play: Boolean): Boolean {
        if (this.target != target || stream.item.id != target.itemId || stream.startPositionMs != requestedStartMs) return false
        val intro = startupIntro ?: return true
        return play && requestedStartMs in intro.range.startMs until intro.endMs &&
            intro.confirm(stream.sourceDurationMs, true, startPositionMs, target.segmentRevision,
                target.introMode, target.segmentSources) != null
    }
}

internal data class NextEpisodeWarmth(
    val diskBytes: Long = 0,
    val inputBytes: Long = 0,
    val startPositionMs: Long? = null,
    val targetDurationMs: Long = 0,
    val ready: Boolean = false,
    val budgetReached: Boolean = false,
)

internal fun canReadNextEpisode(thresholdPercent: Int, positionMs: Long, durationMs: Long,
    bufferedMs: Long, isPlaying: Boolean, speed: Float, automaticAdvanceMs: Long? = null,
): Boolean {
    if (thresholdPercent == 0 || !isPlaying || positionMs < 0 || durationMs <= 0 || positionMs >= durationMs) return false
    // When the viewer explicitly enabled a trusted terminal advance, this is the intended switch time.
    val end = automaticAdvanceMs?.takeIf { it > positionMs && it < durationMs } ?: durationMs
    if (positionMs.toDouble() / end < thresholdPercent / 100.0) return false
    return bufferedMs >= end || bufferedMs - positionMs >= 8_000 * speed.coerceAtLeast(1f)
}

internal fun preloadByteBudget(requestedBytes: Long, heapLimit: Long, heapUsed: Long): Long {
    // Media3 holds this input as samples alongside the current player's buffers. Leave room
    // for those buffers to grow and for the extractor's auxiliary allocations.
    val reserve = maxOf(32 * 1_048_576L, heapLimit / 4)
    return minOf(requestedBytes, (heapLimit - heapUsed.coerceAtLeast(0) - reserve).coerceAtLeast(0) / 2)
}

/** Only an identified progressive candidate owns shared disk space. */
internal class NextEpisodeDiskAllocation(private val requiredBytes: Long) {
    fun reservation(settled: Boolean, committedBytes: Long): Long =
        if (requiredBytes <= 0) 0 else if (settled) committedBytes.coerceAtLeast(0)
        else maxOf(requiredBytes, committedBytes)

    fun canRead(freeBytes: Long, settled: Boolean, committedBytes: Long): Boolean =
        requiredBytes <= 0 || freeBytes >= reservation(settled, committedBytes)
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
    private var freeDiskBytes = 0L
    private var allocation: NextEpisodeDiskAllocation? = null

    val warmth: NextEpisodeWarmth
        get() = warm?.let {
            NextEpisodeWarmth(it.disk?.window?.bytes ?: 0, it.bytesRead, it.plan.startPositionMs,
                it.plan.targetDurationMs, it.ready, it.budgetReached)
        } ?: NextEpisodeWarmth()

    val diskReservation: Long
        get() = warm?.let { allocation?.reservation(it.settled, it.disk?.window?.bytes ?: 0) } ?: 0

    private fun allowWarmReads() {
        val candidate = warm ?: return
        candidate.setAllowed(allowed && allocation?.canRead(
            freeDiskBytes, candidate.settled, candidate.disk?.window?.bytes ?: 0) == true)
    }

    fun update(next: NextEpisodeTarget?, canRead: Boolean, freeDiskBytes: Long,
        prepare: suspend (NextEpisodeTarget) -> PreparedNextEpisode?) {
        if (reserved) return
        if (target != next) {
            clear()
            target = next
        }
        allowed = canRead
        this.freeDiskBytes = freeDiskBytes.coerceAtLeast(0)
        if (!canRead) cancelPreparation()
        allowWarmReads()
        if (next == null || !canRead || attempted) return
        attempted = true
        job = scope.launch {
            val plan = prepare(next) ?: return@launch
            if (target != next || !plan.stream.preloadEligible) return@launch
            val heap = Runtime.getRuntime()
            val budget = preloadByteBudget(NextEpisodeMemoryLimit, heap.maxMemory(), heap.totalMemory() - heap.freeMemory())
            if (budget > 0) {
                val diskBudget = playbackNextDiskBudget(next.cacheSize.bytes, NextEpisodeDiskLimit)
                startWarm(plan, budget, diskBudget.takeUnless { plan.stream.hls } ?: 0)
            }
        }
    }

    private fun startWarm(plan: PreparedNextEpisode, memoryBudget: Long, diskBudget: Long) {
        val candidate = WarmEpisodeSource(application, client, diskCache, plan, memoryBudget, diskBudget)
        warm = candidate
        allocation = NextEpisodeDiskAllocation(diskBudget)
        candidate.start(false) {
            if (warm === candidate && !reserved) {
                warm = null
                allocation = null
                candidate.close()
                // Sources without verifiable ranges can still warm a small sample queue.
                if (diskBudget > 0 && target == plan.target) startWarm(plan, memoryBudget, 0)
            }
        }
        allowWarmReads()
    }

    fun pause() {
        allowed = false
        warm?.setAllowed(false)
        cancelPreparation()
    }

    private fun cancelPreparation() {
        if (warm == null && job?.isActive == true) {
            job?.cancel()
            job = null
            attempted = false
        }
    }

    fun planFor(runId: Int, itemId: String): PreparedNextEpisode? = warm?.plan?.takeIf {
        !reserved && it.stream.preloadEligible && it.target.runId == runId && it.target.itemId == itemId
    }

    fun reserve(plan: PreparedNextEpisode?) {
        if (plan == null || warm?.plan !== plan) clear()
        else {
            reserved = true
            pause()
        }
    }

    fun take(stream: EmbyStream): WarmEpisodeSource? {
        val candidate = warm?.takeIf { reserved && it.plan.stream === stream } ?: run {
            clear()
            return null
        }
        warm = null
        clear()
        return candidate
    }

    fun clear() {
        job?.cancel()
        job = null
        allocation = null
        warm?.close()
        warm = null
        target = null
        attempted = false
        allowed = false
        reserved = false
        freeDiskBytes = 0
    }
}

@UnstableApi
internal class WarmEpisodeSource(
    private val context: Context,
    client: EmbyClient,
    diskCache: PlaybackDiskCache,
    val plan: PreparedNextEpisode,
    maxPreloadBytes: Long,
    val diskBudget: Long,
) {
    private val gate = PreloadReadGate(maxPreloadBytes) { diskCache.ioPriority.idle }
    val hudDownload = PlaybackDownloadMeter()
    val disk = if (!plan.stream.hls && plan.target.cacheSize.bytes > 0) {
        PlaybackDiskBuffer(client, plan.stream, diskCache, plan.target.cacheSize.bytes, initiallyWarming = true)
    } else null
    private val media = playbackMediaItem(plan.stream, emptyList())
    val renderers = PlaybackRateRenderers(context)
    private val builder = DefaultPreloadManager.Builder(context) {
        DefaultPreloadManager.PreloadStatus.specifiedRangeLoaded(plan.startPositionMs, plan.targetDurationMs)
    }.setRenderersFactory(renderers)
        .setMediaSourceFactory(playbackMediaSourceFactory(client, plan.stream, diskCache, 0, hudDownload, gate,
            disk = disk, warmBudget = diskBudget))
    private val manager = builder.build()
    var ready = false
        private set
    val bytesRead: Long get() = gate.bytesRead
    val budgetReached: Boolean get() = gate.budgetReached
    val settled: Boolean get() = ready || budgetReached

    fun start(allowed: Boolean, onFailure: () -> Unit) {
        setAllowed(allowed)
        manager.addListener(object : PreloadManagerListener {
            override fun onCompleted(mediaItem: MediaItem) {
                ready = true
                setAllowed(false)
            }
            override fun onError(exception: PreloadException) = onFailure()
        })
        manager.add(media, 0)
        manager.invalidate()
    }

    fun setAllowed(allowed: Boolean) {
        if (allowed && !settled) {
            disk?.setWarmAllowed(true)
            gate.setAllowed(true)
        } else {
            gate.setAllowed(false)
            disk?.setWarmAllowed(false)
        }
    }

    fun buildPlayer(): ExoPlayer = builder.buildExoPlayer(ExoPlayer.Builder(context).setUsePlatformDiagnostics(false))

    fun handoff(): MediaSource {
        // The source must remain registered until the player has taken over its media period.
        disk?.promote()
        gate.promote()
        return checkNotNull(manager.getMediaSource(media))
    }

    fun close() {
        gate.cancel()
        manager.release()
        disk?.close()
    }
}
