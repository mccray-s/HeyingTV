package com.mccray.heyingtv

import kotlin.math.abs

internal enum class PlaybackSegmentScope { Episode, Season, Series }

/** Shared times are an explicit rule, not detection. A different cut must not inherit it blindly. */
internal data class PlaybackSegmentTemplate(
    val segment: PlaybackSegment,
    val referenceDurationMs: Long,
) {
    fun forPlayback(kind: PlaybackSegmentKind, durationMs: Long): PlaybackSegment? {
        if (durationMs <= 0) return null
        val end = segment.endMs ?: return null
        val delta = durationMs - referenceDurationMs
        if (abs(delta) > minOf(referenceDurationMs / 20, 90_000L)) return null
        val start = segment.startMs + if (kind == PlaybackSegmentKind.Credits) delta else 0L
        val finish = end + if (kind == PlaybackSegmentKind.Credits) delta else 0L
        return if (start >= 0 && finish > start && finish <= durationMs) PlaybackSegment(start, finish) else null
    }
}

internal data class PlaybackSegmentRules(
    val episode: PlaybackSegmentMarks = PlaybackSegmentMarks(),
    val season: PlaybackSegmentMarks = PlaybackSegmentMarks(),
    val series: PlaybackSegmentMarks = PlaybackSegmentMarks(),
) {
    fun at(scope: PlaybackSegmentScope): PlaybackSegmentMarks = when (scope) {
        PlaybackSegmentScope.Episode -> episode
        PlaybackSegmentScope.Season -> season
        PlaybackSegmentScope.Series -> series
    }

    /** Resolve independently; never combine boundaries from different scopes or create overlap. */
    fun resolve(durationMs: Long): PlaybackSegmentMarks {
        fun PlaybackSegmentMarks.withFallback(shared: PlaybackSegmentMarks): PlaybackSegmentMarks {
            val candidate = PlaybackSegmentMarks(intro ?: shared.intro, credits ?: shared.credits)
            return if (candidate.isValid(durationMs)) candidate else this
        }
        return episode.withFallback(season).withFallback(series)
    }
}

/** Keep any cold open before the intro; only a verified zero-start rule can change the initial seek. */
internal fun PlaybackSegmentMarks.preloadIntro(enabled: Boolean): PlaybackSegment? =
    intro?.takeIf { enabled && it.startMs == 0L && it.endMs != null }
