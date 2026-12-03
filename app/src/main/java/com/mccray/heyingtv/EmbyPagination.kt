package com.mccray.heyingtv

internal enum class LoadPhase { Unsubmitted, Loading, Ready, Failed }
internal enum class AppendPhase { Idle, Loading, Failed, End }

internal data class PageScope(val routeKey: Int, val filter: String?)
internal data class PageCursor(val start: Int = 0, val rawIds: List<String?> = emptyList())
internal class PageRequest(val scope: PageScope, val cursor: PageCursor)

/** A replacement invalidates outstanding work even when the user returns to the same term or season. */
internal class PageLedger {
    private var scope: PageScope? = null
    private var cursor = PageCursor()
    private var active: PageRequest? = null

    fun reset(scope: PageScope, start: Int = 0) {
        this.scope = scope
        cursor = PageCursor(start)
        active = null
    }

    fun begin(scope: PageScope): PageRequest? {
        if (this.scope != scope || active != null) return null
        return PageRequest(scope, cursor).also { active = it }
    }

    fun commit(request: PageRequest, result: PageResult): Boolean {
        if (active !== request) return false
        active = null
        cursor = result.cursor
        return true
    }

    fun fail(request: PageRequest): Boolean {
        if (active !== request) return false
        active = null
        return true
    }
}

internal data class PageResult(
    val items: List<EmbyItem>, val cursor: PageCursor, val hasMore: Boolean, val totalCount: Int?,
)

/** A failed multi-page scan commits nothing. The next explicit retry starts at the same raw offset. */
internal suspend fun nextVisiblePage(
    previous: List<EmbyItem>, origin: PageCursor, endExclusive: Int = Int.MAX_VALUE,
    fetch: suspend (start: Int) -> EmbyPage,
): PageResult {
    var cursor = origin
    var filtered = false
    val ids = previous.mapTo(HashSet()) { it.id }
    while (true) {
        val page = fetch(cursor.start)
        val repeated = page.rawIds.isNotEmpty() && cursor.rawIds == page.rawIds && page.rawTotalUnknown
        val nextStart = cursor.start.toLong() + page.consumed
        val hasMore = page.hasMore && page.consumed > 0 && !repeated && nextStart < endExclusive
        cursor = PageCursor(nextStart.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), page.rawIds)
        filtered = filtered || page.items.size < page.consumed
        val additions = page.items.filter { ids.add(it.id) }
        if (additions.isNotEmpty() || !hasMore) {
            val items = if (additions.isEmpty()) previous else previous + additions
            return PageResult(items, cursor, hasMore, page.totalCount.takeUnless { filtered })
        }
    }
}
