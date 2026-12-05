package com.mccray.heyingtv

internal enum class PlaybackSegmentScope { Episode, Season, Series }

/** Editor state is independent of executable marks, including an end marked before a start. */
internal data class PlaybackSegmentDraft(
    val startMs: Long? = null,
    val endMs: Long? = null,
    val toEnd: Boolean = false,
) {
    internal fun isValid(kind: PlaybackSegmentKind, durationMs: Long, isEpisode: Boolean): Boolean =
        durationMs > 0 && (startMs == null || startMs in 0 until durationMs) &&
            (endMs == null || endMs in 1..durationMs) &&
            (!toEnd || (kind == PlaybackSegmentKind.Credits && isEpisode && endMs == null))

    fun complete(kind: PlaybackSegmentKind, durationMs: Long, isEpisode: Boolean): PlaybackSegment? {
        if (!isValid(kind, durationMs, isEpisode)) return null
        val start = startMs ?: return null
        if (toEnd) return PlaybackSegment(start, toEnd = true)
        val end = endMs?.takeIf { it > start } ?: return null
        return PlaybackSegment(start, end)
    }
}

internal fun PlaybackSegmentMarks.confirmed(): PlaybackSegmentMarks =
    if (pendingKind == null && intro?.isDraft != true && credits?.isDraft != true) this
    else PlaybackSegmentMarks(intro = intro?.takeUnless { it.isDraft }, credits = credits?.takeUnless { it.isDraft })

/** Explicit templates use absolute intro times and credits relative to the end of each episode. */
internal data class PlaybackSegmentTemplate(
    val segment: PlaybackSegment,
    val referenceDurationMs: Long,
) {
    fun forPlayback(kind: PlaybackSegmentKind, durationMs: Long): PlaybackSegment? {
        if (durationMs <= 0) return null
        val end = segment.endMs ?: referenceDurationMs.takeIf { segment.toEnd } ?: return null
        val delta = durationMs - referenceDurationMs
        val start = segment.startMs + if (kind == PlaybackSegmentKind.Credits) delta else 0L
        val finish = end + if (kind == PlaybackSegmentKind.Credits) delta else 0L
        return if (start >= 0 && finish > start && finish <= durationMs) {
            PlaybackSegment(start, finish.takeUnless { segment.toEnd }, segment.toEnd)
        } else null
    }
}

internal data class PlaybackSegmentRules(
    val episode: PlaybackSegmentMarks = PlaybackSegmentMarks(),
    val season: PlaybackSegmentMarks = PlaybackSegmentMarks(),
    val series: PlaybackSegmentMarks = PlaybackSegmentMarks(),
    val episodeDisabled: Set<PlaybackSegmentKind> = emptySet(),
    val sharedDrafts: Map<PlaybackSegmentScope, PlaybackSegmentMarks> = emptyMap(),
    val editorDrafts: Map<PlaybackSegmentKind, PlaybackSegmentDraft> = emptyMap(),
) {
    fun at(scope: PlaybackSegmentScope): PlaybackSegmentMarks = when (scope) {
        PlaybackSegmentScope.Episode -> episode.confirmed()
        PlaybackSegmentScope.Season -> season.confirmed()
        PlaybackSegmentScope.Series -> series.confirmed()
    }

    fun draft(kind: PlaybackSegmentKind): PlaybackSegmentDraft? {
        editorDrafts[kind]?.let { return it }
        val legacy = episode.get(kind)?.takeIf { it.isDraft }
            ?: listOf(PlaybackSegmentScope.Episode, PlaybackSegmentScope.Season, PlaybackSegmentScope.Series)
                .firstNotNullOfOrNull { sharedDrafts[it]?.get(kind)?.takeIf { segment -> segment.isDraft } }
        return legacy?.let { PlaybackSegmentDraft(startMs = it.startMs) }
    }

}

internal fun segmentEditorDraft(
    rules: PlaybackSegmentRules?, resolved: PlaybackResolvedSegments, kind: PlaybackSegmentKind,
): PlaybackSegmentDraft {
    rules?.draft(kind)?.let { return it }
    val segment = resolved[kind]?.candidate?.takeIf { it.allowsPrompt && !it.noSegment }?.segments?.singleOrNull()
        ?: rules?.at(PlaybackSegmentScope.Episode)?.get(kind)
    return if (segment == null) PlaybackSegmentDraft()
        else PlaybackSegmentDraft(segment.startMs, segment.endMs.takeUnless { segment.toEnd }, segment.toEnd)
}
