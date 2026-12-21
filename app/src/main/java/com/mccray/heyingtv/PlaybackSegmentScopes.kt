package com.mccray.heyingtv

internal enum class PlaybackSegmentScope { Episode, Season, Series }

internal fun recommendedQuickSegmentKind(positionMs: Long, durationMs: Long): PlaybackSegmentKind =
    if (durationMs > 0 && positionMs.coerceIn(0L, durationMs).let { it < durationMs - it })
        PlaybackSegmentKind.Intro else PlaybackSegmentKind.Credits

internal fun quickPlaybackSegment(
    kind: PlaybackSegmentKind,
    positionMs: Long,
    durationMs: Long,
    isEpisode: Boolean,
): PlaybackSegment? {
    if (durationMs <= 0 || positionMs !in 0 until durationMs) return null
    return when (kind) {
        PlaybackSegmentKind.Intro -> if (positionMs > 0L) PlaybackSegment(0L, positionMs) else null
        PlaybackSegmentKind.Credits -> if (isEpisode) PlaybackSegment(positionMs, toEnd = true)
            else PlaybackSegment(positionMs, durationMs)
    }
}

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
    val unavailableTemplates: Set<Pair<PlaybackSegmentScope, PlaybackSegmentKind>> = emptySet(),
) {
    fun at(scope: PlaybackSegmentScope): PlaybackSegmentMarks = when (scope) {
        PlaybackSegmentScope.Episode -> episode.confirmed()
        PlaybackSegmentScope.Season -> season.confirmed()
        PlaybackSegmentScope.Series -> series.confirmed()
    }

    fun requiresOverwrite(scope: PlaybackSegmentScope, kind: PlaybackSegmentKind, segment: PlaybackSegment): Boolean {
        // 短集装不下原来的范围，但保存仍会替换其他集正在使用的模板。
        val current = at(scope).get(kind)
        return (scope to kind) in unavailableTemplates || (current != null && current != segment)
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
    val selected = resolved[kind]
    val sharedTemplate = selected?.source == PlaybackSegmentSource.Local &&
        (selected.scope == PlaybackSegmentScope.Season || selected.scope == PlaybackSegmentScope.Series)
    val segment = selected?.candidate?.takeIf { (it.allowsPrompt || sharedTemplate) && !it.noSegment }
        ?.segments?.singleOrNull()
        ?: rules?.at(PlaybackSegmentScope.Episode)?.get(kind)
    return if (segment == null) PlaybackSegmentDraft()
        else PlaybackSegmentDraft(segment.startMs, segment.endMs.takeUnless { segment.toEnd }, segment.toEnd)
}
