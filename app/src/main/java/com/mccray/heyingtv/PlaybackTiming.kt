package com.mccray.heyingtv

import android.os.SystemClock

internal enum class PlaybackColdStart { NoWarmSource, RulesChanged, ExternalSubtitle, IntroUnconfirmed }

internal data class PlaybackStartupMetrics(
    val negotiatedMs: Long?,
    val probeMs: Long?,
    val prepareMs: Long?,
    val mediaOpenMs: Long?,
    val firstByteMs: Long?,
    val firstByteFromNetwork: Boolean?,
    val decoderInitializationMs: Long?,
    val firstFrameMs: Long?,
    val episodeGapMs: Long?,
    val coldStart: PlaybackColdStart? = null,
)

/** Per-attempt timings only; no URLs, identifiers or events kept in memory. */
internal class PlaybackTiming(
    private val switchFromEndAtMs: Long? = null,
    private val clock: () -> Long = SystemClock::elapsedRealtime,
) {
    private val startedAt = clock()
    private var negotiated: Long? = null
    private var probed: Long? = null
    private var prepared: Long? = null
    private var mediaOpen: Long? = null
    private var firstByte: Long? = null
    private var byteFromNetwork: Boolean? = null
    private var decoderInitialization: Long? = null
    private var firstFrame: Long? = null
    private var coldStart: PlaybackColdStart? = null

    @Synchronized fun markNegotiated() { negotiated = clock() }
    @Synchronized fun markProbed() { probed = clock() }
    @Synchronized fun markPrepared() { if (prepared == null) prepared = clock() }
    @Synchronized fun markMediaOpen() { if (mediaOpen == null) mediaOpen = clock() }
    @Synchronized fun markFirstByte(network: Boolean) {
        if (firstByte == null) {
            firstByte = clock()
            byteFromNetwork = network
        }
    }
    @Synchronized fun markDecoderInitialization(durationMs: Long) {
        if (firstFrame == null && durationMs >= 0) decoderInitialization = durationMs
    }
    @Synchronized fun markFirstFrame() { if (firstFrame == null) firstFrame = clock() }
    @Synchronized fun markColdStart(reason: PlaybackColdStart) { coldStart = reason }

    @Synchronized fun snapshot(): PlaybackStartupMetrics {
        fun elapsed(time: Long?) = time?.let { (it - startedAt).coerceAtLeast(0L) }
        return PlaybackStartupMetrics(elapsed(negotiated), elapsed(probed), elapsed(prepared), elapsed(mediaOpen),
            elapsed(firstByte), byteFromNetwork, decoderInitialization, elapsed(firstFrame),
            switchFromEndAtMs?.let { from -> firstFrame?.let { (it - from).coerceAtLeast(0L) } }, coldStart)
    }
}
