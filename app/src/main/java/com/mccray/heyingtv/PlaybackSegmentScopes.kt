package com.mccray.heyingtv

internal enum class PlaybackSegmentScope { Episode, Season, Series }

/** Explicit templates use absolute intro times and credits relative to the end of each episode. */
internal data class PlaybackSegmentTemplate(
    val segment: PlaybackSegment,
    val referenceDurationMs: Long,
) {
    fun forPlayback(kind: PlaybackSegmentKind, durationMs: Long): PlaybackSegment? {
        if (durationMs <= 0) return null
        val end = segment.endMs ?: return null
        val delta = durationMs - referenceDurationMs
        val start = segment.startMs + if (kind == PlaybackSegmentKind.Credits) delta else 0L
        val finish = end + if (kind == PlaybackSegmentKind.Credits) delta else 0L
        return if (start >= 0 && finish > start && finish <= durationMs) PlaybackSegment(start, finish) else null
    }
}

internal data class PlaybackSegmentRules(
    val episode: PlaybackSegmentMarks = PlaybackSegmentMarks(),
    val season: PlaybackSegmentMarks = PlaybackSegmentMarks(),
    val series: PlaybackSegmentMarks = PlaybackSegmentMarks(),
    val episodeDisabled: Set<PlaybackSegmentKind> = emptySet(),
) {
    fun at(scope: PlaybackSegmentScope): PlaybackSegmentMarks = when (scope) {
        PlaybackSegmentScope.Episode -> episode
        PlaybackSegmentScope.Season -> season
        PlaybackSegmentScope.Series -> series
    }

    fun applyCopy(kind: PlaybackSegmentKind, selected: PlaybackSegmentScope): PlaybackSegment? =
        at(selected).get(kind)?.takeIf { it.endMs != null }
            ?: episode.get(kind)?.takeIf { it.endMs != null }
            ?: season.get(kind)?.takeIf { it.endMs != null }
            ?: series.get(kind)?.takeIf { it.endMs != null }
}
