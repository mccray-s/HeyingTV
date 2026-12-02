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

/** One logical playback of an item, including re-streams and local track changes. */
internal class PlaybackIntroPass {
    private var suppressed = false

    fun shouldSkip(cue: PlaybackSegmentCue?, enabled: Boolean, playing: Boolean): Boolean =
        !suppressed && enabled && playing && cue == PlaybackSegmentCue.SkipIntro

    fun onUserSeek(fromMs: Long, targetMs: Long, intro: PlaybackSegment?) {
        val end = intro?.endMs ?: return
        if (intro.contains(targetMs) || (targetMs < fromMs && targetMs < end)) suppress()
    }

    fun suppress() { suppressed = true }
}
