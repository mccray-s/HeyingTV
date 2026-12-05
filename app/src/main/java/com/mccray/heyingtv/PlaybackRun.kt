package com.mccray.heyingtv

internal data class PlaybackRun(
    val id: Int,
    val stream: EmbyStream,
    val offers: List<EmbyOffer>,
    val playOnStart: Boolean = true,
    val recovery: PlaybackCheckpoint? = null,
    val recoveryItem: EmbyItem? = null,
    val recoveryOffers: List<EmbyOffer>? = null,
    val startupIntro: PlaybackStartupIntro? = null,
    val segmentSeed: PlaybackSegmentSeed? = null,
    val timing: PlaybackTiming? = null,
    val trackIntent: PlaybackTrackIntent? = null,
    val segmentReturn: PlaybackSegmentReturn? = null,
    val restoredRange: PlaybackSegment? = null,
) {
    val seekThumbnailItemId: String?
        get() {
            if (stream.liveStreamId != null) return null
            val itemId = stream.item.id
            val sourceItemId = stream.sourceItemId
            if (sourceItemId != null && sourceItemId != itemId && offers.none {
                    it.sourceId != stream.sourceId && (it.sourceItemId == sourceItemId ||
                        (it.stream == null && it.reason == null && it.sourceItemId == null))
                }) return sourceItemId
            // The endpoint takes an item ID, not an opaque MediaSourceId. Don't show the default cut for an unknown alternate.
            return itemId.takeIf {
                stream.sourceId == itemId || offers.singleOrNull()?.sourceId == stream.sourceId
            }
        }
}

internal data class PlaybackSegmentSeed(
    val metadata: PlaybackSegmentMetadata,
    val sources: PlaybackSegmentSourcePreferences,
    val lookedUpCommunityIds: Boolean,
    val durationMs: Long,
    val communityIntro: PlaybackSegmentData? = null,
) {
    fun reusableCommunityIntro(currentDurationMs: Long): PlaybackSegmentData? =
        communityIntro?.takeIf { durationMs == currentDurationMs &&
            it.status != PlaybackSegmentStatus.Loading && it.status != PlaybackSegmentStatus.Unavailable }
}

internal data class PlaybackStartupPlan(
    val intro: PlaybackStartupIntro? = null,
    val seed: PlaybackSegmentSeed? = null,
)

/** A warmed bypass is provisional until the actual player timeline confirms the same cut. */
internal data class PlaybackStartupIntro(
    val range: PlaybackSegment,
    private val referenceDurationMs: Long,
    private val segmentRevision: Int,
    private val segmentSources: PlaybackSegmentSourcePreferences,
    private val source: PlaybackSegmentSource = PlaybackSegmentSource.Episode,
) {
    val endMs: Long = requireNotNull(range.endMs)

    fun confirm(durationMs: Long, seekable: Boolean, positionMs: Long, revision: Int,
        introMode: PlaybackSegmentMode, sources: PlaybackSegmentSourcePreferences,
    ): PlaybackSegment? = range.takeIf {
        seekable && positionMs in endMs until durationMs && introMode == PlaybackSegmentMode.Auto &&
            revision == segmentRevision && sources == segmentSources && referenceDurationMs > 0 &&
            (if (source == PlaybackSegmentSource.Emby) kotlin.math.abs(durationMs - referenceDurationMs) <= 1_000
            else durationMs == referenceDurationMs)
    }
}

/** A source change negotiates from this snapshot without changing the live player or its reported time. */
internal data class PlaybackCheckpoint(
    val positionMs: Long,
    val play: Boolean,
    val sourceId: String,
    val method: EmbyMethod,
    val choice: EmbyTrackChoice,
)

internal data class PlaybackSegmentReturn(
    val itemId: String,
    val checkpoint: PlaybackCheckpoint,
    val range: PlaybackSegment,
)

/** Belongs to the episode transition, not to any decoder used to play the successor. */
internal class PlaybackSegmentReturnWindow {
    private var deadlineMs: Long? = null

    fun onReady(nowMs: Long) {
        if (deadlineMs == null) deadlineMs = nowMs + 8_000
    }

    fun remainingMs(nowMs: Long): Long = deadlineMs?.let { (it - nowMs).coerceAtLeast(0) } ?: 0
}
