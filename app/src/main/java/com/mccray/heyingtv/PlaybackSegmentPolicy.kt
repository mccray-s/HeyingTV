package com.mccray.heyingtv

internal enum class PlaybackSegmentCue { SkipIntro, SkipCredits, NextEpisode }

internal fun PlaybackSegmentMarks.cueAt(positionMs: Long, hasNextEpisode: Boolean): PlaybackSegmentCue? = when {
    intro?.contains(positionMs) == true -> PlaybackSegmentCue.SkipIntro
    credits?.contains(positionMs) == true -> PlaybackSegmentCue.SkipCredits
    credits != null && credits.endMs == null && positionMs >= credits.startMs && hasNextEpisode -> PlaybackSegmentCue.NextEpisode
    else -> null
}

private fun PlaybackSegment.contains(positionMs: Long): Boolean =
    positionMs >= startMs && endMs?.let { positionMs < it } == true

/** One pass of a segment during logical playback, including re-streams and local track changes. */
internal class PlaybackSegmentPass(private val target: PlaybackSegmentCue) {
    private var suppressed = false

    fun shouldSkip(cue: PlaybackSegmentCue?, enabled: Boolean, playing: Boolean): Boolean =
        !suppressed && enabled && playing && cue == target

    fun onUserSeek(fromMs: Long, targetMs: Long, segment: PlaybackSegment?) {
        val end = segment?.endMs ?: return
        if (segment.contains(targetMs) || (targetMs < fromMs && fromMs >= segment.startMs && targetMs < end)) suppress()
    }

    fun suppress() { suppressed = true }
}
