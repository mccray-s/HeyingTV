package com.mccray.heyingtv

import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.mp4.Track
import androidx.media3.extractor.mp4.TrackSampleTable

/** Closed GOPs, not seek anchors. No sample tables or per-sample objects survive construction. */
internal class PlaybackMp4Coverage internal constructor(
    private val startsUs: LongArray,
    private val endsUs: LongArray,
    private val byteStarts: LongArray,
    private val byteEnds: LongArray,
) {
    /** A bounded byte request only; even a partial request establishes no media time. */
    fun readAhead(frontierMs: Long, usefulEndMs: Long, budget: Long): PlaybackByteWindow? {
        if (budget <= 0 || usefulEndMs <= frontierMs) return null
        val first = containing(frontierMs.coverageUs())
        if (first < 0) return null
        val stopUs = usefulEndMs.coverageUs()
        var start = Long.MAX_VALUE
        var end = -1L
        var i = first
        while (i < startsUs.size && endsUs[i] > startsUs[i] && endsUs[i] <= stopUs) {
            start = minOf(start, byteStarts[i])
            end = maxOf(end, byteEnds[i])
            if (end - start >= budget) break
            i++
        }
        if (end <= start) return null
        return PlaybackByteWindow(start, start + minOf(end - start, budget))
    }

    fun bufferedEndMs(frontierMs: Long, cachedLength: (Long, Long) -> Long): Long {
        val frontier = frontierMs.coerceAtLeast(0)
        var endUs = frontier.coverageUs()
        var i = containing(endUs)
        if (i < 0) return frontier
        var cachedFrom = Long.MAX_VALUE
        var cachedUntil = 0L
        while (i < startsUs.size && startsUs[i] <= endUs && endsUs[i] > endUs) {
            val from = byteStarts[i]
            val until = byteEnds[i]
            // Reuse a contiguous proof across GOPs; a later disjoint envelope still needs its own check.
            if (from < cachedFrom || until > cachedUntil) {
                cachedFrom = from
                cachedUntil = playbackCachedByteEnd(from, cachedLength)
                if (until > cachedUntil) break
            }
            endUs = endsUs[i]
            i++
        }
        return maxOf(frontier, endUs / 1_000)
    }

    private fun containing(timeUs: Long): Int {
        var low = 0
        var high = startsUs.size
        while (low < high) {
            val middle = (low + high) ushr 1
            if (startsUs[middle] <= timeUs) low = middle + 1 else high = middle
        }
        val index = low - 1
        return if (index >= 0 && timeUs < endsUs[index]) index else -1
    }
}

/**
 * Accepts one ordinary, independently seekable video track and all its audio tracks.
 * Presentation reordering inside a GOP is supported; reordering across sync boundaries is not.
 * Each audio timestamp must advance: the next timestamp closes that sample's presentation interval.
 * Unsupported layouts fail closed rather than estimating bytes or time from bitrate.
 */
@androidx.annotation.OptIn(UnstableApi::class)
internal fun buildPlaybackMp4Coverage(
    tables: List<TrackSampleTable>,
    resourceLength: Long,
): PlaybackMp4Coverage? {
    if (resourceLength <= 0) return null
    var video: TrackSampleTable? = null
    var audioCount = 0
    for (table in tables) {
        when (table.track.type) {
            C.TRACK_TYPE_VIDEO -> {
                if (video != null) return null
                video = table
            }
            C.TRACK_TYPE_AUDIO -> audioCount++
        }
    }
    val picture = video ?: return null
    // Media3 already applies edit lists to these tables. Validate the resulting byte ranges and
    // timestamps, so forward edits work without accepting repeated or reordered samples.
    for (table in tables) {
        val audio = table.track.type == C.TRACK_TYPE_AUDIO
        if (!audio && table.track.type != C.TRACK_TYPE_VIDEO) continue
        if (table.sampleCount == 0 || table.durationUs <= 0 ||
            table.track.sampleTransformation != Track.TRANSFORMATION_NONE
        ) return null
        var previousEnd = -1L
        var previousTime = Long.MIN_VALUE
        for (sample in 0 until table.sampleCount) {
            val offset = table.offsets[sample]
            val size = table.sizes[sample].toLong()
            val time = table.timestampsUs[sample]
            if (offset < previousEnd || size <= 0 || offset < 0 || offset > resourceLength - size) return null
            // AAC priming/padding may straddle edits. Only video GOP times must stay inside
            // the timeline; the audio envelope below includes samples that overlap it.
            if (audio) {
                if (time <= previousTime) return null
            } else if (time < 0 || time >= table.durationUs) return null
            previousEnd = offset + size
            previousTime = time
        }
    }
    if (picture.flags[0] and C.BUFFER_FLAG_KEY_FRAME == 0) return null
    var count = 0
    for (flag in picture.flags) if (flag and C.BUFFER_FLAG_KEY_FRAME != 0) count++
    val starts = LongArray(count)
    val ends = LongArray(count)
    val byteStarts = LongArray(count)
    val byteEnds = LongArray(count)
    var gop = 0
    var firstSample = 0
    for (boundary in 1..picture.sampleCount) {
        if (boundary < picture.sampleCount && picture.flags[boundary] and C.BUFFER_FLAG_KEY_FRAME == 0) continue
        val start = picture.timestampsUs[firstSample]
        val end = if (boundary == picture.sampleCount) picture.durationUs else picture.timestampsUs[boundary]
        if (end <= start) return null
        for (sample in firstSample until boundary) {
            // An open/ambiguous GOP cannot establish independent coverage at its sync sample.
            if (picture.timestampsUs[sample] < start || picture.timestampsUs[sample] >= end) return null
        }
        starts[gop] = start
        ends[gop] = end
        byteStarts[gop] = picture.offsets[firstSample]
        byteEnds[gop] = picture.offsets[boundary - 1] + picture.sizes[boundary - 1]
        firstSample = boundary
        gop++
    }
    // Monotonic cursors: each audio sample is visited once, plus at most one straddler per GOP.
    // A GOP not completely spanned by every audio timeline is retained as an unprovable barrier.
    val valid = BooleanArray(count) { true }
    if (audioCount > 0) for (table in tables) {
        if (table.track.type != C.TRACK_TYPE_AUDIO) continue
        var cursor = 0
        for (index in 0 until count) {
            val start = starts[index]
            val end = ends[index]
            if (table.timestampsUs[0] > start || table.durationUs < end) {
                valid[index] = false
                continue
            }
            while (cursor + 1 < table.sampleCount && table.timestampsUs[cursor + 1] <= start) cursor++
            var sample = cursor
            while (sample < table.sampleCount && table.timestampsUs[sample] < end) {
                byteStarts[index] = minOf(byteStarts[index], table.offsets[sample])
                byteEnds[index] = maxOf(byteEnds[index], table.offsets[sample] + table.sizes[sample])
                sample++
            }
            cursor = maxOf(cursor, sample - 1)
        }
    }
    // Keep barriers in time, not a global end: a later seek can still prove a later valid GOP.
    // Invalid GOPs must never become provable merely because the entire resource is cached.
    // Remove them by zeroing their temporal extent, preserving binary-search ordering.
    for (index in 0 until count) if (!valid[index]) ends[index] = starts[index]
    return PlaybackMp4Coverage(starts, ends, byteStarts, byteEnds)
}

private fun Long.coverageUs(): Long = coerceIn(0, Long.MAX_VALUE / 1_000) * 1_000
