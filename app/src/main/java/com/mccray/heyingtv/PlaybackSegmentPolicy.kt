package com.mccray.heyingtv

internal enum class PlaybackSegmentCue { SkipIntro, SkipCredits, NextEpisode }

internal data class PlaybackSegmentAction(
    val cue: PlaybackSegmentCue,
    val kind: PlaybackSegmentKind,
    val range: PlaybackSegment,
    val automatic: Boolean,
)

internal fun PlaybackResolvedSegments.actionAt(positionMs: Long, hasNextEpisode: Boolean): PlaybackSegmentAction? {
    val introCandidate = intro?.candidate
    introCandidate?.segments?.firstOrNull { it.contains(positionMs) }?.let {
        return PlaybackSegmentAction(PlaybackSegmentCue.SkipIntro, PlaybackSegmentKind.Intro, it, introCandidate.allowsAutoSkip)
    }
    val candidate = credits?.candidate ?: return null
    for (range in candidate.segments) {
        if (range.endMs == null && positionMs >= range.startMs && hasNextEpisode) {
            return PlaybackSegmentAction(PlaybackSegmentCue.NextEpisode, PlaybackSegmentKind.Credits, range, false)
        }
        if (!range.contains(positionMs)) continue
        if (candidate.advanceAtEnd) {
            return if (hasNextEpisode) PlaybackSegmentAction(PlaybackSegmentCue.NextEpisode,
                PlaybackSegmentKind.Credits, range, candidate.allowsAutoSkip) else null
        }
        return PlaybackSegmentAction(PlaybackSegmentCue.SkipCredits, PlaybackSegmentKind.Credits, range, candidate.allowsAutoSkip)
    }
    return null
}

/** Only a trusted automatic advance shortens the preloader's horizon. A credits prompt does not. */
internal fun PlaybackResolvedSegments.automaticCreditsAdvance(): PlaybackSegment? {
    val start = credits?.candidate?.segments?.firstOrNull()?.startMs ?: return null
    return actionAt(start, hasNextEpisode = true)
        ?.takeIf { it.cue == PlaybackSegmentCue.NextEpisode && it.automatic }?.range
}

private fun PlaybackSegment.contains(positionMs: Long): Boolean =
    endMs != null && positionMs >= startMs && positionMs < endMs

/** Suppression is per range, not per kind: later credits/intro ranges can still be skipped. */
internal class PlaybackSegmentPass {
    private val suppressed = mutableSetOf<PlaybackSegment>()
    private var startupIntro: PlaybackSegment? = null
    private var seekBeforeResolution: Pair<Long, Long>? = null

    fun shouldSkip(action: PlaybackSegmentAction, enabled: Boolean, playing: Boolean): Boolean =
        action.automatic && (action.kind != PlaybackSegmentKind.Intro || !overlapsStartupIntro(action.range)) &&
            canSkip(action.range, enabled, playing)

    fun canSkip(range: PlaybackSegment, enabled: Boolean, playing: Boolean): Boolean =
        enabled && playing && range !in suppressed &&
            seekBeforeResolution?.let { (from, to) -> !range.replaying(from, to) } != false

    fun onUserSeek(fromMs: Long, targetMs: Long, ranges: List<PlaybackSegment>) {
        seekBeforeResolution = if (ranges.isEmpty()) fromMs to targetMs else null
        ranges.filterTo(suppressed) { it.replaying(fromMs, targetMs) }
    }

    fun suppress(range: PlaybackSegment) { suppressed.add(range) }

    fun suppressStartupIntro(range: PlaybackSegment) {
        startupIntro = range
        suppress(range)
    }

    private fun overlapsStartupIntro(range: PlaybackSegment): Boolean {
        val skipped = startupIntro ?: return false
        val skippedEnd = skipped.endMs ?: return false
        val end = range.endMs ?: return false
        // A late provider must not extend an intro that was already bypassed at startup.
        return range.startMs < skippedEnd && skipped.startMs < end
    }

    private fun PlaybackSegment.replaying(fromMs: Long, targetMs: Long): Boolean =
        endMs != null && (contains(targetMs) || targetMs < fromMs && fromMs >= startMs && targetMs < endMs)
}
