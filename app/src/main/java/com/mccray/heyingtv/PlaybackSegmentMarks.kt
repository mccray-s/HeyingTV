package com.mccray.heyingtv

internal enum class PlaybackSegmentKind { Intro, Credits }

internal data class PlaybackSegment(val startMs: Long, val endMs: Long? = null, val toEnd: Boolean = false) {
    val isDraft: Boolean get() = endMs == null && !toEnd
}

internal data class PlaybackSegmentMarks(
    val intro: PlaybackSegment? = null,
    val credits: PlaybackSegment? = null,
    val pendingKind: PlaybackSegmentKind? = null,
) {
    fun get(kind: PlaybackSegmentKind): PlaybackSegment? = when (kind) {
        PlaybackSegmentKind.Intro -> intro
        PlaybackSegmentKind.Credits -> credits
    }

    fun withStart(kind: PlaybackSegmentKind, positionMs: Long, durationMs: Long): PlaybackSegmentMarks? {
        val segment = get(kind)?.copy(startMs = positionMs) ?: PlaybackSegment(positionMs)
        return replacing(kind, segment)
            .copy(pendingKind = if (segment.isDraft) kind else pendingKind.takeUnless { it == kind })
            .takeIf { it.isValid(durationMs) }
    }

    fun withEnd(kind: PlaybackSegmentKind, positionMs: Long, durationMs: Long): PlaybackSegmentMarks? {
        val segment = get(kind)?.takeUnless { it.toEnd } ?: return null
        return replacing(kind, segment.copy(endMs = positionMs))
            .copy(pendingKind = pendingKind.takeUnless { it == kind })
            .takeIf { it.isValid(durationMs) }
    }

    fun withTerminalCredits(startMs: Long, durationMs: Long): PlaybackSegmentMarks? =
        withRange(PlaybackSegmentKind.Credits, PlaybackSegment(startMs, toEnd = true), durationMs)

    fun withRange(kind: PlaybackSegmentKind, segment: PlaybackSegment, durationMs: Long): PlaybackSegmentMarks? =
        replacing(kind, segment).copy(pendingKind = if (segment.isDraft) kind else pendingKind.takeUnless { it == kind })
            .takeIf { it.isValid(durationMs) }

    fun without(kind: PlaybackSegmentKind): PlaybackSegmentMarks = replacing(kind, null)
        .copy(pendingKind = pendingKind.takeUnless { it == kind })

    internal fun isValid(durationMs: Long): Boolean {
        if (durationMs <= 0) return false
        fun valid(segment: PlaybackSegment?): Boolean = segment == null || segment.fits(durationMs)
        if (intro?.toEnd == true || !valid(intro) || !valid(credits)) return false
        if (credits?.toEnd == true && credits.endMs != null && credits.endMs != durationMs) return false
        if (pendingKind != null && get(pendingKind)?.isDraft != true) return false
        if (intro != null && credits != null) {
            if (intro.startMs >= credits.startMs) return false
            if (intro.endMs != null && intro.endMs > credits.startMs) return false
        }
        return true
    }

    private fun replacing(kind: PlaybackSegmentKind, segment: PlaybackSegment?): PlaybackSegmentMarks = when (kind) {
        PlaybackSegmentKind.Intro -> copy(intro = segment)
        PlaybackSegmentKind.Credits -> copy(credits = segment)
    }
}
