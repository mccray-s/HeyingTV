package com.mccray.heyingtv

internal enum class PlaybackSegmentCue { SkipIntro, SkipCredits, FinishEpisode, NextEpisode }

internal data class PlaybackSegmentAction(
    val cue: PlaybackSegmentCue,
    val kind: PlaybackSegmentKind,
    val range: PlaybackSegment,
    val automatic: Boolean,
)

internal fun PlaybackResolvedSegments.actionAt(positionMs: Long, isEpisode: Boolean,
    autoplayNextEpisode: Boolean, hasPlayableSuccessor: Boolean,
): PlaybackSegmentAction? {
    for (kind in PlaybackSegmentKind.entries) {
        val candidate = get(kind)?.candidate?.takeIf { it.allowsPrompt && !it.noSegment } ?: continue
        val range = candidate.segments.firstOrNull { it.contains(positionMs) } ?: continue
        val cue = when {
            kind == PlaybackSegmentKind.Intro -> PlaybackSegmentCue.SkipIntro
            range.toEnd && isEpisode -> if (autoplayNextEpisode && hasPlayableSuccessor)
                PlaybackSegmentCue.NextEpisode else PlaybackSegmentCue.FinishEpisode
            range.toEnd -> continue
            else -> PlaybackSegmentCue.SkipCredits
        }
        return PlaybackSegmentAction(cue, kind, range, candidate.allowsAutoSkip)
    }
    return null
}

/** Multiple credit intervals must not shorten the preloader's horizon across intervening scenes. */
internal fun PlaybackResolvedSegments.terminalCredits(): PlaybackSegment? =
    credits?.candidate?.takeIf { it.allowsAutoSkip && it.allowsPrompt && !it.noSegment }
        ?.segments?.singleOrNull()?.takeIf { it.toEnd && it.endMs != null }

internal fun PlaybackSegmentAction.modeFor(preferences: PlaybackPreferences, isEpisode: Boolean): PlaybackSegmentMode {
    val mode = when {
        kind == PlaybackSegmentKind.Intro -> preferences.introMode
        isEpisode -> preferences.episodeCreditsMode
        preferences.movieCreditsPrompt -> PlaybackSegmentMode.Prompt
        else -> PlaybackSegmentMode.Off
    }
    return if (mode == PlaybackSegmentMode.Auto && !automatic) PlaybackSegmentMode.Prompt else mode
}

private fun PlaybackSegment.contains(positionMs: Long): Boolean =
    endMs != null && startMs >= 0 && positionMs >= startMs && positionMs < endMs

private fun PlaybackSegment.overlaps(other: PlaybackSegment): Boolean =
    endMs != null && other.endMs != null && startMs < other.endMs && other.startMs < endMs

/** A late revision of an already consumed or replayed interval must not jump again. */
internal class PlaybackSegmentPass {
    private val suppressed = mutableListOf<PlaybackSegment>()
    private val seeks = mutableListOf<Pair<Long, Long>>()

    fun shouldSkip(action: PlaybackSegmentAction, enabled: Boolean, playing: Boolean): Boolean =
        action.automatic && canSkip(action.range, enabled, playing)

    fun canSkip(range: PlaybackSegment, enabled: Boolean, playing: Boolean): Boolean =
        enabled && playing && !isSuppressed(range)

    fun isSuppressed(range: PlaybackSegment): Boolean =
        suppressed.any { it.overlaps(range) } || seeks.any { (from, to) -> range.replaying(from, to) }

    fun onUserSeek(fromMs: Long, targetMs: Long, ranges: List<PlaybackSegment>) {
        seeks.add(fromMs to targetMs)
        ranges.filter { it.replaying(fromMs, targetMs) }.forEach(::suppress)
    }

    fun suppress(range: PlaybackSegment) {
        if (!suppressed.any { it == range }) suppressed.add(range)
    }

    private fun PlaybackSegment.replaying(fromMs: Long, targetMs: Long): Boolean =
        endMs != null && (contains(targetMs) || targetMs < fromMs && fromMs >= startMs && targetMs < endMs)
}
