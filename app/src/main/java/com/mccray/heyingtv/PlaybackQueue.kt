package com.mccray.heyingtv

internal data class PlaybackQueue(
    val items: List<EmbyItem> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
) {
    fun nextAfter(itemId: String): EmbyItem? {
        val index = items.indexOfFirst { it.id == itemId }
        return if (index < 0) null else items.getOrNull(index + 1)
    }
}

/** Queue navigation starts a new episode; an explicit resume is a different action. */
internal fun EmbyItem.forQueuePlayback(): EmbyItem = copy(positionMs = 0)

/** Scans raw pages in server order. No adjacent item is exposed until membership is confirmed. */
internal suspend fun loadPlaybackQueue(
    current: EmbyItem,
    details: suspend (String) -> EmbyItem,
    episodes: suspend (seriesId: String, start: Int, limit: Int) -> EmbyPage,
    publish: (List<EmbyItem>) -> Unit,
) {
    if (current.kind != EmbyKind.EPISODE) {
        publish(listOf(current))
        return
    }
    val seriesId = current.seriesId ?: details(current.id).seriesId ?: return
    val items = ArrayList<EmbyItem>()
    val ids = HashSet<String>()
    val seenPages = HashSet<List<String?>>()
    var start = 0
    while (true) {
        val page = episodes(seriesId, start, 36)
        if (page.rawIds.isNotEmpty() && !seenPages.add(page.rawIds)) return
        for (item in page.items) {
            if (item.kind == EmbyKind.EPISODE && item.playable &&
                (item.seriesId == null || item.seriesId == seriesId) && ids.add(item.id)) items.add(item)
        }
        if (current.id in ids) publish(items.toList())
        val next = start.toLong() + page.consumed
        if (!page.hasMore || page.consumed <= 0 || next > Int.MAX_VALUE) return
        start = next.toInt()
    }
}
