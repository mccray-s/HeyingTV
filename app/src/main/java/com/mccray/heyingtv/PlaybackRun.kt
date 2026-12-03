package com.mccray.heyingtv

internal data class PlaybackRun(
    val id: Int,
    val stream: EmbyStream,
    val offers: List<EmbyOffer>,
    val playOnStart: Boolean = true,
    val recovery: PlaybackCheckpoint? = null,
    val recoveryItem: EmbyItem? = null,
    val recoveryOffers: List<EmbyOffer>? = null,
) {
    val seekThumbnailItemId: String?
        get() {
            if (stream.liveStreamId != null) return null
            val itemId = stream.item.id
            val sourceItemId = stream.sourceItemId
            if (sourceItemId != null && sourceItemId != itemId &&
                offers.none { it.sourceId != stream.sourceId && it.stream?.sourceItemId == sourceItemId }) return sourceItemId
            // The endpoint takes an item ID, not an opaque MediaSourceId. Don't show the default cut for an unknown alternate.
            return itemId.takeIf {
                stream.sourceId == itemId || offers.singleOrNull()?.sourceId == stream.sourceId
            }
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
