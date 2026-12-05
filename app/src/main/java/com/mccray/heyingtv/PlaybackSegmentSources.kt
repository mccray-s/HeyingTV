package com.mccray.heyingtv

internal enum class PlaybackSegmentSource { Episode, Emby, TheIntroDb, IntroDb, Local }
internal val videoSegmentProviders = listOf(PlaybackSegmentSource.Emby, PlaybackSegmentSource.TheIntroDb, PlaybackSegmentSource.IntroDb)
internal enum class PlaybackSegmentStatus { NoData, Loading, MissingIdentity, Unavailable, Unverified, Conflict }

internal data class PlaybackSegmentSourceOrder(
    val disabled: Set<PlaybackSegmentSource> = emptySet(),
) {
    fun toggle(source: PlaybackSegmentSource): PlaybackSegmentSourceOrder =
        copy(disabled = if (source in disabled) disabled - source else disabled + source)
}

internal data class PlaybackSegmentSourcePreferences(
    val intro: PlaybackSegmentSourceOrder = PlaybackSegmentSourceOrder(),
    val credits: PlaybackSegmentSourceOrder = PlaybackSegmentSourceOrder(),
) {
    operator fun get(kind: PlaybackSegmentKind): PlaybackSegmentSourceOrder =
        if (kind == PlaybackSegmentKind.Intro) intro else credits

    fun withSourceSettings(kind: PlaybackSegmentKind, settings: PlaybackSegmentSourceOrder): PlaybackSegmentSourcePreferences =
        if (kind == PlaybackSegmentKind.Intro) copy(intro = settings) else copy(credits = settings)

    fun enabled(source: PlaybackSegmentSource): Boolean = source !in intro.disabled || source !in credits.disabled
}

internal data class PlaybackSegmentCandidate(
    val segments: List<PlaybackSegment> = emptyList(),
    val allowsAutoSkip: Boolean = false,
    val noSegment: Boolean = false,
    val allowsPrompt: Boolean = true,
)

internal data class PlaybackSegmentData(
    val intro: PlaybackSegmentCandidate? = null,
    val credits: PlaybackSegmentCandidate? = null,
    val status: PlaybackSegmentStatus = PlaybackSegmentStatus.NoData,
) {
    operator fun get(kind: PlaybackSegmentKind): PlaybackSegmentCandidate? =
        if (kind == PlaybackSegmentKind.Intro) intro else credits
}

internal data class PlaybackResolvedSegment(
    val source: PlaybackSegmentSource,
    val candidate: PlaybackSegmentCandidate,
    val scope: PlaybackSegmentScope? = null,
)

internal data class PlaybackResolvedSegments(
    val intro: PlaybackResolvedSegment? = null,
    val credits: PlaybackResolvedSegment? = null,
    val introStatus: PlaybackSegmentStatus = PlaybackSegmentStatus.NoData,
    val creditsStatus: PlaybackSegmentStatus = PlaybackSegmentStatus.NoData,
) {
    operator fun get(kind: PlaybackSegmentKind): PlaybackResolvedSegment? =
        if (kind == PlaybackSegmentKind.Intro) intro else credits

}

internal fun resolvePlaybackSegments(
    durationMs: Long,
    local: PlaybackSegmentRules?,
    providers: Map<PlaybackSegmentSource, PlaybackSegmentData>,
    preferences: PlaybackSegmentSourcePreferences,
    localLoaded: Boolean = true,
    allowSharedAuto: Boolean = true,
    isEpisode: Boolean = true,
): PlaybackResolvedSegments {
    fun choose(kind: PlaybackSegmentKind): Pair<PlaybackResolvedSegment?, PlaybackSegmentStatus> {
        val preference = preferences[kind]
        var provisional: PlaybackResolvedSegment? = null
        var waiting = !localLoaded
        var status = PlaybackSegmentStatus.NoData
        val levels = listOf(
            PlaybackSegmentSource.Episode to PlaybackSegmentScope.Episode,
            PlaybackSegmentSource.Local to PlaybackSegmentScope.Season,
            PlaybackSegmentSource.Local to PlaybackSegmentScope.Series,
        ) + videoSegmentProviders.map { it to null }
        for ((source, scope) in levels) {
            if (source in preference.disabled) continue
            val data = if (scope == null) providers[source] else null
            if (data?.status == PlaybackSegmentStatus.Loading) waiting = true
            if (status == PlaybackSegmentStatus.NoData && data != null) status = data.status
            val candidate = if (scope != null) {
                val mark = when (scope) {
                    PlaybackSegmentScope.Episode -> local?.episode
                    PlaybackSegmentScope.Season -> local?.season
                    PlaybackSegmentScope.Series -> local?.series
                }?.get(kind)?.takeUnless { it.isDraft } ?: continue
                PlaybackSegmentCandidate(listOf(mark), allowsAutoSkip = true)
            } else data?.get(kind) ?: continue
            val ranges = if (durationMs > 0 && candidate.segments.any { it.toEnd && it.endMs == null }) {
                candidate.segments.map { if (it.toEnd && it.endMs == null) it.copy(endMs = durationMs) else it }
            } else candidate.segments
            val valid = durationMs > 0 && candidate.segments.all {
                it.fits(durationMs) && !it.isDraft &&
                    (!it.toEnd || kind == PlaybackSegmentKind.Credits && isEpisode &&
                        (it.endMs == null || it.endMs == durationMs))
            } && ranges.zipWithNext().all { (a, b) -> a.endMs != null && a.endMs <= b.startMs }
            val providerTrusted = when (data?.status) {
                PlaybackSegmentStatus.Conflict, PlaybackSegmentStatus.Loading,
                PlaybackSegmentStatus.Unavailable, PlaybackSegmentStatus.MissingIdentity -> false
                PlaybackSegmentStatus.Unverified -> candidate.allowsAutoSkip && source != PlaybackSegmentSource.IntroDb
                else -> source != PlaybackSegmentSource.IntroDb
            }
            val trusted = (scope != null || providerTrusted) && candidate.allowsPrompt &&
                (scope == null || scope == PlaybackSegmentScope.Episode || allowSharedAuto)
            if (candidate.noSegment && candidate.allowsAutoSkip && trusted && localLoaded && !waiting) {
                return PlaybackResolvedSegment(source, candidate.copy(segments = emptyList()), scope) to PlaybackSegmentStatus.NoData
            }
            if (ranges.isEmpty()) continue
            val executable = valid && trusted && localLoaded && !waiting
            val selected = PlaybackResolvedSegment(source, candidate.copy(
                segments = ranges,
                allowsAutoSkip = executable && candidate.allowsAutoSkip && kind !in local?.episodeDisabled.orEmpty(),
                allowsPrompt = executable,
            ), scope)
            if (valid && trusted) {
                return selected to when {
                    waiting -> PlaybackSegmentStatus.Loading
                    !executable -> PlaybackSegmentStatus.Unverified
                    else -> PlaybackSegmentStatus.NoData
                }
            }
            if (provisional == null) provisional = selected
            if (!valid && status == PlaybackSegmentStatus.NoData) status = PlaybackSegmentStatus.Conflict
        }
        return provisional to when {
            waiting -> PlaybackSegmentStatus.Loading
            provisional != null && status == PlaybackSegmentStatus.NoData -> PlaybackSegmentStatus.Unverified
            else -> status
        }
    }

    val (intro, introStatus) = choose(PlaybackSegmentKind.Intro)
    val (credits, creditsStatus) = choose(PlaybackSegmentKind.Credits)
    val overlaps = intro?.candidate?.takeIf { it.allowsPrompt }?.segments.orEmpty().any { a ->
        credits?.candidate?.takeIf { it.allowsPrompt }?.segments.orEmpty().any { b ->
            a.startMs < (b.endMs ?: b.startMs) && b.startMs < (a.endMs ?: a.startMs)
        }
    }
    return if (overlaps) PlaybackResolvedSegments(intro?.panelOnly(), credits?.panelOnly(),
        PlaybackSegmentStatus.Conflict, PlaybackSegmentStatus.Conflict)
    else PlaybackResolvedSegments(intro, credits, introStatus, creditsStatus)
}

internal fun PlaybackSegment.fits(durationMs: Long): Boolean =
    startMs in 0 until durationMs && (endMs == null || endMs > startMs && endMs <= durationMs)

private fun PlaybackResolvedSegment.panelOnly(): PlaybackResolvedSegment =
    copy(candidate = candidate.copy(allowsAutoSkip = false, allowsPrompt = false))
