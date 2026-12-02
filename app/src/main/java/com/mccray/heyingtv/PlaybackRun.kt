package com.mccray.heyingtv

internal data class PlaybackRun(
    val id: Int,
    val stream: EmbyStream,
    val offers: List<EmbyOffer>,
    val playOnStart: Boolean = true,
    val recovery: PlaybackCheckpoint? = null,
    val recoveryItem: EmbyItem? = null,
    val recoveryOffers: List<EmbyOffer>? = null,
)

/** A source change negotiates from this snapshot without changing the live player or its reported time. */
internal data class PlaybackCheckpoint(
    val positionMs: Long,
    val play: Boolean,
    val sourceId: String,
    val method: EmbyMethod,
    val choice: EmbyTrackChoice,
)
