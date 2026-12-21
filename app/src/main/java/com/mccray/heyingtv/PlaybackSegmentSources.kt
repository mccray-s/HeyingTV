package com.mccray.heyingtv

internal enum class PlaybackSegmentSource { Episode, Emby, TheIntroDb, IntroDb, Local }
internal val videoSegmentProviders = listOf(PlaybackSegmentSource.Emby, PlaybackSegmentSource.TheIntroDb, PlaybackSegmentSource.IntroDb)

private val segmentPlaybackPriority = listOf(
    PlaybackSegmentSource.Episode to PlaybackSegmentScope.Episode,
    PlaybackSegmentSource.Local to PlaybackSegmentScope.Season,
    PlaybackSegmentSource.Local to PlaybackSegmentScope.Series,
) + videoSegmentProviders.map { it to null }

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
    isEpisode: Boolean = true,
    episodeIdentityPending: Boolean = false,
): PlaybackResolvedSegments {
    fun choose(kind: PlaybackSegmentKind): Pair<PlaybackResolvedSegment?, PlaybackSegmentStatus> {
        val preference = preferences[kind]
        var provisional: PlaybackResolvedSegment? = null
        var waiting = !localLoaded
        var status = PlaybackSegmentStatus.NoData
        for ((source, scope) in segmentPlaybackPriority) {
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
                PlaybackSegmentCandidate(listOf(mark))
            } else data?.get(kind) ?: continue
            val exact = scope == PlaybackSegmentScope.Episode
            val ready = !waiting && (exact || !episodeIdentityPending)
            val terminalAllowed = scope != null && kind == PlaybackSegmentKind.Credits && isEpisode
            val ranges = if (terminalAllowed && durationMs > 0 && candidate.segments.any { it.toEnd && it.endMs == null }) {
                candidate.segments.map { if (it.toEnd && it.endMs == null) it.copy(endMs = durationMs) else it }
            } else candidate.segments
            val valid = durationMs > 0 && ranges.all {
                it.fits(durationMs) && !it.isDraft &&
                    (!it.toEnd || terminalAllowed && it.endMs == durationMs)
            } && ranges.zipWithNext().all { (a, b) -> a.endMs != null && a.endMs <= b.startMs }
            val providerTrusted = source != PlaybackSegmentSource.IntroDb && data?.status == PlaybackSegmentStatus.NoData
            val trusted = (scope != null || providerTrusted) && candidate.allowsPrompt
            // Compare only results already fetched. A disagreement is not a vote for the first provider.
            val ambiguous = trusted && scope == null &&
                listOf(PlaybackSegmentSource.Emby, PlaybackSegmentSource.TheIntroDb).any { otherSource ->
                    if (otherSource == source || otherSource in preference.disabled) false else {
                        val otherData = providers[otherSource]
                        val other = otherData?.get(kind)
                        otherData?.status == PlaybackSegmentStatus.NoData && other?.allowsPrompt == true &&
                            (other.noSegment || other.segments.isNotEmpty() && other.segments.all {
                                it.fits(durationMs) && !it.isDraft && !it.toEnd
                            }) && candidate.materiallyDiffersFrom(other)
                    }
                }
            if (candidate.noSegment && valid && trusted && ready && !ambiguous) {
                return PlaybackResolvedSegment(source, candidate.copy(segments = emptyList(), allowsAutoSkip = false), scope) to PlaybackSegmentStatus.NoData
            }
            if (ranges.isEmpty()) continue
            val executable = valid && trusted && ready && !ambiguous
            // 共享标记套到短集时可能恰好覆盖整集，保留手动跳过，避免连播时直接跳过该集。
            val coversEntireItem = !exact && ranges.any { it.startMs == 0L && it.endMs == durationMs }
            val selected = PlaybackResolvedSegment(source, candidate.copy(
                segments = ranges,
                allowsAutoSkip = executable && !coversEntireItem && kind !in local?.episodeDisabled.orEmpty(),
                allowsPrompt = executable,
            ), scope)
            if (valid && trusted) {
                return selected to when {
                    ambiguous -> PlaybackSegmentStatus.Conflict
                    !ready -> PlaybackSegmentStatus.Loading
                    !executable -> PlaybackSegmentStatus.Unverified
                    else -> PlaybackSegmentStatus.NoData
                }
            }
            if (provisional == null) provisional = selected
            if (!valid && status == PlaybackSegmentStatus.NoData) status = PlaybackSegmentStatus.Conflict
        }
        return provisional to when {
            waiting || episodeIdentityPending -> PlaybackSegmentStatus.Loading
            provisional != null && status == PlaybackSegmentStatus.NoData -> PlaybackSegmentStatus.Unverified
            else -> status
        }
    }

    val (intro, introStatus) = choose(PlaybackSegmentKind.Intro)
    val (credits, creditsStatus) = choose(PlaybackSegmentKind.Credits)
    val introRanges = intro?.candidate?.takeIf { it.allowsPrompt }?.segments.orEmpty()
    val creditsRanges = credits?.candidate?.takeIf { it.allowsPrompt }?.segments.orEmpty()
    val overlaps = introRanges.any { a ->
        creditsRanges.any { b -> a.startMs < (b.endMs ?: durationMs) && b.startMs < (a.endMs ?: durationMs) }
    }
    if (!overlaps) return PlaybackResolvedSegments(intro, credits, introStatus, creditsStatus)
    val introRank = intro?.scope?.ordinal ?: Int.MAX_VALUE
    val creditsRank = credits?.scope?.ordinal ?: Int.MAX_VALUE
    val keepIntro = introRank < creditsRank
    val keepCredits = creditsRank < introRank
    return PlaybackResolvedSegments(
        if (keepIntro) intro else intro?.panelOnly(), if (keepCredits) credits else credits?.panelOnly(),
        if (keepIntro) introStatus else PlaybackSegmentStatus.Conflict,
        if (keepCredits) creditsStatus else PlaybackSegmentStatus.Conflict,
    )
}

internal fun PlaybackSegment.fits(durationMs: Long): Boolean =
    startMs in 0 until durationMs && (endMs == null || endMs > startMs && endMs <= durationMs)

private fun PlaybackResolvedSegment.panelOnly(): PlaybackResolvedSegment =
    copy(candidate = candidate.copy(allowsAutoSkip = false, allowsPrompt = false))

private fun PlaybackSegmentCandidate.materiallyDiffersFrom(other: PlaybackSegmentCandidate): Boolean =
    noSegment != other.noSegment || segments.size != other.segments.size ||
        segments.zip(other.segments).any { (a, b) ->
            kotlin.math.abs(a.startMs - b.startMs) > 1_000 ||
                (a.endMs == null) != (b.endMs == null) ||
                a.endMs != null && b.endMs != null && kotlin.math.abs(a.endMs - b.endMs) > 1_000
        }
