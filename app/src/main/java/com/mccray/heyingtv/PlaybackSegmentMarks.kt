package com.mccray.heyingtv

internal enum class PlaybackSegmentKind { Intro, Credits }

internal data class PlaybackSegment(val startMs: Long, val endMs: Long? = null)

internal data class PlaybackSegmentMarks(
    val intro: PlaybackSegment? = null,
    val credits: PlaybackSegment? = null,
    val pendingKind: PlaybackSegmentKind? = null,
) {
    fun get(kind: PlaybackSegmentKind): PlaybackSegment? = when (kind) {
        PlaybackSegmentKind.Intro -> intro
        PlaybackSegmentKind.Credits -> credits
    }

    fun suggestedKind(positionMs: Long, durationMs: Long): PlaybackSegmentKind =
        pendingKind ?: if (positionMs < durationMs - positionMs) {
            PlaybackSegmentKind.Intro
        } else {
            PlaybackSegmentKind.Credits
        }

    fun withStart(kind: PlaybackSegmentKind, positionMs: Long, durationMs: Long): PlaybackSegmentMarks? {
        val end = get(kind)?.endMs
        return replacing(kind, PlaybackSegment(positionMs, end))
            .copy(pendingKind = if (end == null) kind else pendingKind)
            .takeIf { it.isValid(durationMs) }
    }

    fun withEnd(kind: PlaybackSegmentKind, positionMs: Long, durationMs: Long): PlaybackSegmentMarks? {
        val segment = get(kind) ?: return null
        return replacing(kind, segment.copy(endMs = positionMs))
            .copy(pendingKind = pendingKind.takeUnless { it == kind })
            .takeIf { it.isValid(durationMs) }
    }

    fun withRange(kind: PlaybackSegmentKind, segment: PlaybackSegment, durationMs: Long): PlaybackSegmentMarks? =
        replacing(kind, segment).copy(pendingKind = if (segment.endMs == null) kind else pendingKind.takeUnless { it == kind })
            .takeIf { it.isValid(durationMs) }

    fun without(kind: PlaybackSegmentKind): PlaybackSegmentMarks = replacing(kind, null)
        .copy(pendingKind = pendingKind.takeUnless { it == kind })

    internal fun isValid(durationMs: Long): Boolean {
        if (durationMs <= 0) return false
        fun valid(segment: PlaybackSegment?): Boolean = segment == null || segment.fits(durationMs)
        if (!valid(intro) || !valid(credits)) return false
        if (pendingKind != null && get(pendingKind)?.let { it.endMs == null } != true) return false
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
