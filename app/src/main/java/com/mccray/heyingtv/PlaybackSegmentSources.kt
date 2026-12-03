package com.mccray.heyingtv

internal enum class PlaybackSegmentSource { Episode, Emby, TheIntroDb, IntroDb, Local }
internal val videoSegmentProviders = listOf(PlaybackSegmentSource.Emby, PlaybackSegmentSource.TheIntroDb, PlaybackSegmentSource.IntroDb)
internal enum class PlaybackSegmentStatus { NoData, Loading, MissingIdentity, Unavailable, Unverified, Conflict }

internal data class PlaybackSegmentSourceOrder(
    val order: List<PlaybackSegmentSource> = PlaybackSegmentSource.entries,
    val disabled: Set<PlaybackSegmentSource> = emptySet(),
) {
    fun move(source: PlaybackSegmentSource, delta: Int): PlaybackSegmentSourceOrder {
        val from = order.indexOf(source)
        val to = from + delta
        if (from < 0 || to !in order.indices || to == from) return this
        return copy(order = order.toMutableList().apply { add(to, removeAt(from)) })
    }

    fun toggle(source: PlaybackSegmentSource): PlaybackSegmentSourceOrder =
        copy(disabled = if (source in disabled) disabled - source else disabled + source)
}

internal data class PlaybackSegmentSourcePreferences(
    val intro: PlaybackSegmentSourceOrder = PlaybackSegmentSourceOrder(),
    val credits: PlaybackSegmentSourceOrder = PlaybackSegmentSourceOrder(),
) {
    operator fun get(kind: PlaybackSegmentKind): PlaybackSegmentSourceOrder =
        if (kind == PlaybackSegmentKind.Intro) intro else credits

    fun withOrder(kind: PlaybackSegmentKind, order: PlaybackSegmentSourceOrder): PlaybackSegmentSourcePreferences =
        if (kind == PlaybackSegmentKind.Intro) copy(intro = order) else copy(credits = order)

    fun enabled(source: PlaybackSegmentSource): Boolean = source !in intro.disabled || source !in credits.disabled
}

internal data class PlaybackSegmentCandidate(
    val segments: List<PlaybackSegment> = emptyList(),
    val allowsAutoSkip: Boolean = false,
    val noSegment: Boolean = false,
    val advanceAtEnd: Boolean = false,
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
): PlaybackResolvedSegments {
    if (durationMs <= 0) return PlaybackResolvedSegments()
    return resolveSegmentSources(durationMs, local, providers, preferences)
}

/** A confirmed local rule can decide startup without waiting for optional providers. */
internal fun savedStartupIntros(local: PlaybackSegmentRules, preferences: PlaybackSegmentSourcePreferences):
    List<PlaybackSegment>? = resolveSegmentSources(0, local, emptyMap(), preferences).intro?.candidate
        ?.takeIf { it.allowsAutoSkip || it.noSegment }?.segments

internal fun List<PlaybackSegment>.startupRange(positionMs: Long, durationMs: Long = 0,
    allowLocalOpening: Boolean = false,
): PlaybackSegment? = firstOrNull {
    val end = it.endMs
    // A manually marked start displayed as 0:00 can include a fraction of a second.
    val start = if (allowLocalOpening && it.startMs in 0..<1_000L) 0L else it.startMs
    end != null && positionMs >= start && positionMs < end && (durationMs <= 0 || end < durationMs)
}

/** Startup markers describe their own interval even before the selected stream exposes its duration. */
internal fun resolveStartupIntro(
    positionMs: Long,
    declaredDurationMs: Long,
    local: PlaybackSegmentRules?,
    providers: Map<PlaybackSegmentSource, PlaybackSegmentData>,
    preferences: PlaybackSegmentSourcePreferences,
): PlaybackSegment? {
    if (positionMs < 0 || declaredDurationMs > 0 && positionMs >= declaredDurationMs) return null
    val intro = resolveSegmentSources(declaredDurationMs, local, providers, preferences).intro?.candidate
        ?.takeIf { it.allowsAutoSkip && !it.noSegment } ?: return null
    return intro.segments.startupRange(positionMs, declaredDurationMs)
}

private fun resolveSegmentSources(
    durationMs: Long,
    local: PlaybackSegmentRules?,
    providers: Map<PlaybackSegmentSource, PlaybackSegmentData>,
    preferences: PlaybackSegmentSourcePreferences,
): PlaybackResolvedSegments {
    fun choose(kind: PlaybackSegmentKind): Pair<PlaybackResolvedSegment?, PlaybackSegmentStatus> {
        if (kind in local?.episodeDisabled.orEmpty()) {
            return PlaybackResolvedSegment(PlaybackSegmentSource.Episode, PlaybackSegmentCandidate(noSegment = true),
                PlaybackSegmentScope.Episode) to PlaybackSegmentStatus.NoData
        }
        var provisional: PlaybackResolvedSegment? = null
        var waiting = false
        var status = PlaybackSegmentStatus.NoData
        val preference = preferences[kind]
        for (source in preference.order) {
            if (source in preference.disabled) continue
            val selected = when (source) {
                PlaybackSegmentSource.Episode -> local?.episode?.get(kind)?.let {
                    localCandidate(source, PlaybackSegmentScope.Episode, it, kind, durationMs)
                }
                PlaybackSegmentSource.Local -> {
                    val season = local?.season?.get(kind)
                    val series = local?.series?.get(kind)
                    // An unfinished narrower mark doesn't prevent a complete broader intro from working.
                    when {
                        season != null && (season.endMs != null || series == null || kind == PlaybackSegmentKind.Credits) ->
                            localCandidate(source, PlaybackSegmentScope.Season, season, kind, durationMs)
                        series != null -> localCandidate(source, PlaybackSegmentScope.Series, series, kind, durationMs)
                        else -> null
                    }
                }
                else -> providers[source]?.let { data ->
                    if (data.status == PlaybackSegmentStatus.Loading) waiting = true
                    else if (status == PlaybackSegmentStatus.NoData) status = data.status
                    data[kind]?.let { PlaybackResolvedSegment(source, it) }
                }
            } ?: continue
            val candidate = selected.candidate
            val ranges = candidate.segments
            if (ranges.any { !it.fitsSource(durationMs) } || ranges.zipWithNext().any { (a, b) ->
                    a.endMs == null || a.endMs > b.startMs
                }) {
                if (status == PlaybackSegmentStatus.NoData) status = PlaybackSegmentStatus.Conflict
                continue
            }
            if (candidate.noSegment && candidate.allowsAutoSkip) return selected to PlaybackSegmentStatus.NoData
            if (ranges.isEmpty()) continue
            val trustedPrompt = kind == PlaybackSegmentKind.Credits && ranges.size == 1 && ranges[0].endMs == null &&
                (source == PlaybackSegmentSource.Emby || selected.scope != null)
            if (candidate.allowsAutoSkip || trustedPrompt) {
                return if (waiting) selected.manualOnly() to PlaybackSegmentStatus.Loading
                else selected to PlaybackSegmentStatus.NoData
            }
            if (provisional == null) provisional = selected
        }
        return provisional to when {
            waiting -> PlaybackSegmentStatus.Loading
            provisional != null && provisional.scope == null -> PlaybackSegmentStatus.Unverified
            else -> status
        }
    }

    val (intro, introStatus) = choose(PlaybackSegmentKind.Intro)
    val (credits, creditsStatus) = choose(PlaybackSegmentKind.Credits)
    val overlaps = intro?.candidate?.segments.orEmpty().any { a ->
        credits?.candidate?.segments.orEmpty().any { b ->
            (a.endMs ?: a.startMs) > b.startMs && (b.endMs == null || b.endMs > a.startMs)
        }
    }
    return if (overlaps) PlaybackResolvedSegments(intro?.manualOnly(), credits?.manualOnly(),
        PlaybackSegmentStatus.Conflict, PlaybackSegmentStatus.Conflict)
    else PlaybackResolvedSegments(intro, credits, introStatus, creditsStatus)
}

internal fun PlaybackSegment.fits(durationMs: Long): Boolean =
    startMs in 0 until durationMs && (endMs == null || endMs > startMs && endMs <= durationMs)

private fun PlaybackSegment.fitsSource(durationMs: Long): Boolean =
    if (durationMs > 0) fits(durationMs)
    else startMs >= 0 && (endMs == null || endMs > startMs)

private fun PlaybackResolvedSegment.manualOnly(): PlaybackResolvedSegment =
    if (!candidate.allowsAutoSkip) this else copy(candidate = candidate.copy(allowsAutoSkip = false))

private fun localCandidate(source: PlaybackSegmentSource, scope: PlaybackSegmentScope,
    segment: PlaybackSegment, kind: PlaybackSegmentKind, durationMs: Long,
): PlaybackResolvedSegment = PlaybackResolvedSegment(source,
    PlaybackSegmentCandidate(listOf(segment), allowsAutoSkip = segment.endMs != null,
        advanceAtEnd = kind == PlaybackSegmentKind.Credits && durationMs > 0 && segment.endMs == durationMs), scope)
