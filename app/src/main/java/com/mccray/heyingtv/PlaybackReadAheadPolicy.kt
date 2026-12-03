package com.mccray.heyingtv

import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.ChunkIndex
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.text.SubtitleParser
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.yield

internal data class PlaybackByteWindow(val start: Long, val end: Long)

/** A byte plan, not evidence that the corresponding media time has been cached. */
@androidx.annotation.OptIn(UnstableApi::class)
internal fun playbackReadAheadWindow(
    index: SeekMap,
    positionMs: Long,
    memoryEndMs: Long,
    durationMs: Long,
    usefulEndMs: Long,
    length: Long,
    budget: Long,
): PlaybackByteWindow? {
    if (!index.isSeekable || durationMs <= 0 || length <= 0 || budget <= 0 ||
        index is ChunkIndex && index.length == 0
    ) return null
    val position = positionMs.coerceIn(0, durationMs)
    val stop = usefulEndMs.coerceIn(position, durationMs)
    val frontier = memoryEndMs.coerceIn(position, durationMs)
    if (stop <= frontier) return null
    // Reuse memory, but include its preceding keyframe rather than leaving a hole
    // at the seam between memory and the committed disk range.
    val first = index.getSeekPoints(frontier.toPlaybackUs()).first
    if (first.timeUs > frontier.toPlaybackUs() || first.position < 0) return null
    val start = first.position
    if (start >= length) return null
    // A seek point is a boundary, not an estimate of all bytes needed to decode that time.
    // In particular, don't select the *next* keyframe beyond an approved stop.
    val boundary = if (stop == durationMs) length else {
        val point = index.getSeekPoints(stop.toPlaybackUs()).first
        if (point.timeUs > stop.toPlaybackUs()) return null
        point.position.coerceAtMost(length)
    }
    if (boundary <= start) return null
    return PlaybackByteWindow(start, start + minOf(boundary - start, budget))
}

/** Only closed ChunkIndex intervals establish disk time; arbitrary seek maps do not. */
@androidx.annotation.OptIn(UnstableApi::class)
internal fun playbackDiskEndMs(
    index: SeekMap,
    positionMs: Long,
    memoryEndMs: Long,
    durationMs: Long,
    cachedLength: (Long, Long) -> Long,
): Long {
    val position = positionMs.coerceAtLeast(0)
    val frontier = maxOf(position, memoryEndMs).let { if (durationMs > 0) minOf(it, durationMs) else it }
    if (index !is ChunkIndex || index.length == 0 || durationMs <= 0 || frontier >= durationMs) return frontier
    var endUs = frontier.toPlaybackUs()
    var byteEnd = -1L
    var cachedUntil = -1L
    for (i in index.getChunkIndex(endUs) until index.length) {
        val time = index.timesUs[i]
        val duration = index.durationsUs[i]
        val offset = index.offsets[i]
        val size = index.sizes[i].toLong()
        if (time < 0 || duration <= 0 || time > Long.MAX_VALUE - duration ||
            offset < 0 || size <= 0 || offset > Long.MAX_VALUE - size
        ) break
        val chunkEndUs = time + duration
        if (time > endUs || chunkEndUs <= endUs) break
        // Later intervals must touch in time, and their intervening bytes must also exist.
        if (byteEnd >= 0 && (time != endUs || offset < byteEnd)) break
        val verifyStart = if (byteEnd >= 0) byteEnd else offset
        val nextByteEnd = offset + size
        if (nextByteEnd > cachedUntil) {
            cachedUntil = playbackCachedByteEnd(verifyStart, cachedLength)
            if (nextByteEnd > cachedUntil) break
        }
        endUs = chunkEndUs
        byteEnd = nextByteEnd
        if (endUs >= durationMs.toPlaybackUs()) break
    }
    return maxOf(frontier, minOf(durationMs, endUs / 1_000))
}

internal fun playbackUsefulEnd(
    positionMs: Long,
    durationMs: Long,
    credits: PlaybackSegment?,
    skipCredits: Boolean,
    speed: Float,
): Long {
    if (durationMs <= 0) return 0
    val end = credits?.endMs ?: return durationMs
    if (credits.startMs < 0 || end <= credits.startMs || end > durationMs) return durationMs
    val position = positionMs.coerceIn(0, durationMs)
    val safeEnd = position + minOf((30_000 * playbackRateOrOne(speed)).toLong(), durationMs - position)
    if (position >= credits.startMs && position < end && end > safeEnd) return safeEnd
    // Do not infer a terminal cutoff from a start-only mark, or starve a nearby landing.
    if (skipCredits && position < credits.startMs && credits.startMs >= safeEnd && end > safeEnd) {
        return credits.startMs
    }
    return durationMs
}

internal enum class PlaybackReadAheadMode { Stopped, Playing, Paused }

/** While playing, keep hysteresis for Media3's forward buffer. Paused disk writes check resources separately. */
internal class PlaybackReadAheadGate {
    private var playingAllowed = false

    fun update(positionMs: Long, availableUntilMs: Long, durationMs: Long,
        mode: PlaybackReadAheadMode, speed: Float,
    ): Boolean {
        val hasPosition = positionMs in 0..<durationMs
        val floorMs = (if (playingAllowed) 2_000 else 4_000) * playbackRateOrOne(speed)
        playingAllowed = hasPosition && mode == PlaybackReadAheadMode.Playing &&
            (availableUntilMs >= durationMs || availableUntilMs > positionMs && availableUntilMs - positionMs >= floorMs)
        return playingAllowed || hasPosition && mode == PlaybackReadAheadMode.Paused
    }
}

/** A burst owns no timer or queue. Stop on no progress, cancellation, or sixteen bounded blocks. */
internal suspend fun pumpPlaybackReadAhead(step: () -> Boolean) {
    repeat(16) {
        if (!currentCoroutineContext().isActive || !step()) return
        yield() // Release the writer lane before another block or cancellation.
    }
}

/** Only bytes entirely inside the unneeded skip interval may make way for its landing. */
internal fun playbackCreditsEvictionWindow(seam: Long, playableEnd: Long,
    landing: PlaybackByteWindow, safetyBytes: Long,
): PlaybackByteWindow? {
    val endOfPlayableData = maxOf(seam, playableEnd)
    if (endOfPlayableData >= landing.start || landing.start - endOfPlayableData <= safetyBytes) return null
    return PlaybackByteWindow(endOfPlayableData + safetyBytes, landing.start)
}

internal fun playbackCachedByteEnd(start: Long, cachedLength: (Long, Long) -> Long): Long =
    start + cachedLength(start, Long.MAX_VALUE - start).coerceAtLeast(0)

private fun playbackRateOrOne(speed: Float): Double =
    if (speed.isFinite() && speed > 0) speed.toDouble() else 1.0

internal fun playbackCreditsLandingMs(positionMs: Long, availableUntilMs: Long, durationMs: Long,
    credits: PlaybackSegment?, skipCredits: Boolean): Long? {
    val end = credits?.endMs ?: return null
    return end.takeIf {
        skipCredits && credits.startMs in 0..<end && positionMs < end &&
            availableUntilMs >= credits.startMs && end < durationMs
    }
}

internal fun playbackNextDiskBudget(totalBytes: Long, requestedBytes: Long): Long =
    minOf(totalBytes.coerceAtLeast(0) / 4, requestedBytes.coerceAtLeast(0), 128L * 1024 * 1024)

private fun Long.toPlaybackUs(): Long = coerceIn(0, Long.MAX_VALUE / 1_000) * 1_000

/** Attach to the active progressive source, so only its initialized extractor publishes an index. */
@androidx.annotation.OptIn(UnstableApi::class)
internal class PlaybackIndexExtractors(
    private val delegate: ExtractorsFactory,
    private val publish: (SeekMap) -> Unit,
) : ExtractorsFactory {
    override fun createExtractors(): Array<Extractor> = wrap(delegate.createExtractors())

    override fun createExtractors(uri: Uri, responseHeaders: Map<String, List<String>>): Array<Extractor> =
        wrap(delegate.createExtractors(uri, responseHeaders))

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun experimentalSetTextTrackTranscodingEnabled(enabled: Boolean): ExtractorsFactory {
        delegate.experimentalSetTextTrackTranscodingEnabled(enabled)
        return this
    }

    override fun setSubtitleParserFactory(subtitleParserFactory: SubtitleParser.Factory): ExtractorsFactory {
        delegate.setSubtitleParserFactory(subtitleParserFactory)
        return this
    }

    override fun experimentalSetCodecsToParseWithinGopSampleDependencies(codecs: Int): ExtractorsFactory {
        delegate.experimentalSetCodecsToParseWithinGopSampleDependencies(codecs)
        return this
    }

    private fun wrap(extractors: Array<Extractor>): Array<Extractor> = Array(extractors.size) { i ->
        val extractor = extractors[i]
        object : Extractor by extractor {
            override fun init(output: ExtractorOutput) {
                extractor.init(object : ExtractorOutput by output {
                    override fun seekMap(seekMap: SeekMap) {
                        output.seekMap(seekMap)
                        publish(seekMap)
                    }
                })
            }

            override fun getUnderlyingImplementation(): Extractor = extractor.underlyingImplementation
        }
    }
}
