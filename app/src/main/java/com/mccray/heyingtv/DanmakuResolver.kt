package com.mccray.heyingtv

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** 仅在本次播放器内复用分集表，不持久化 LogVar 可重建的 ID 或弹幕内容。 */
internal class DanmakuEpisodeCache {
    private data class Key(val api: String, val keyword: String, val title: String, val source: String)
    private val lists = linkedMapOf<Key, List<DanmakuEpisode>>()

    private fun key(binding: DanmakuBinding) = with(binding) { Key(apiId, keyword, title, source) }

    fun remember(binding: DanmakuBinding, episodes: List<DanmakuEpisode>) {
        if (episodes.isEmpty() || episodes.size > 3_000) return
        lists[key(binding)] = episodes
        if (lists.size > 3) lists.remove(lists.keys.first())
    }

    fun get(binding: DanmakuBinding): List<DanmakuEpisode>? = lists[key(binding)]

    fun forget(binding: DanmakuBinding) { lists.remove(key(binding)) }
}

internal data class DanmakuResult(
    val apiId: String, val label: String, val comments: List<DanmakuComment>, val scope: DanmakuScope?,
)

internal fun trustedDanmakuMatch(
    match: DanmakuMatch, item: EmbyItem, remembered: DanmakuSeriesBinding?,
): Boolean {
    if (match.animeTitle.isBlank()) return false
    if (item.kind == EmbyKind.MOVIE) return true
    if (!item.isNumberedDanmakuEpisode()) return false
    val number = danmakuEpisodeNumber(match.episodeTitle) ?: return false
    if (number.season != null && number.season != item.seasonNumber) return false
    val expected = if (remembered == null) item.episodeNumber else remembered.expectedEpisode(item) ?: return false
    if (number.episode != expected) return false
    // 人工确认过的偏移只对同一部弹幕作品成立。
    return expected == item.episodeNumber || match.animeTitle == remembered?.binding?.title
}

/** 每次换集单独解析，当前请求取消时预取也随之取消。 */
internal class DanmakuResolver(
    private val client: LogVarClient,
    private val cache: DanmakuEpisodeCache,
    private val item: EmbyItem,
) {
    private val attempted = mutableSetOf<Pair<String, String>>()
    private var failure: DanmakuException? = null
    private var empty = false

    private suspend fun directory(api: DanmakuApi, binding: DanmakuBinding): List<DanmakuEpisode> {
        val anime = danmakuBoundAnime(binding, client.search(api, binding.keyword)) ?: return emptyList()
        return client.episodes(api, anime.id).also { cache.remember(binding, it) }
    }

    private suspend fun fetch(api: DanmakuApi, id: String, label: String, scope: DanmakuScope?): DanmakuResult? {
        if (!attempted.add(api.id to id)) return null
        val comments = client.comments(api, id)
        if (comments.isEmpty()) {
            empty = true
            return null
        }
        return DanmakuResult(api.id, label, comments, scope)
    }

    private suspend fun saved(api: DanmakuApi, record: DanmakuRecord,
        prepared: List<DanmakuEpisode>? = null): DanmakuResult? {
        val binding = record.binding
        suspend fun from(episodes: List<DanmakuEpisode>): DanmakuResult? {
            val episode = withContext(Dispatchers.Default) {
                danmakuSeriesEpisode(record.anchor, item, episodes)
            } ?: return null
            val label = listOf(binding.source, binding.title, episode.title).filter(String::isNotBlank).joinToString(" · ")
            return fetch(api, episode.id, label, record.scope)
        }
        if (prepared != null) return from(prepared)
        val cached = cache.get(binding)
        if (cached != null) {
            try {
                from(cached)?.let { return it }
            } catch (error: DanmakuException) {
                failure = error
            }
            // 连载更新或服务重建 ID 后，重新查找一次，不能把上一集的弹幕留在屏幕上。
            cache.forget(binding)
        }
        return from(directory(api, binding))
    }

    suspend fun resolve(
        api: DanmakuApi,
        filename: String?,
        records: List<DanmakuRecord>,
        apis: List<DanmakuApi>,
        automaticOnly: Boolean = false,
    ): DanmakuResult? = coroutineScope {
        val exact = records.firstOrNull { it.scope == DanmakuScope.Episode && it.binding.apiId == api.id }
        val shared = records.filter { it.scope != DanmakuScope.Episode && it.binding != exact?.binding }
        // 跨季不可用的旧模板不参与本季匹配；同季偏移算出非正集号时不能退回原集号。
        // 用户主动重试时跳过无法解析的本集记录，仍需校验本季已确认的偏移。
        val reference = (exact?.takeUnless { automaticOnly && it.anchor.expectedEpisode(item) == null } ?: shared.firstOrNull {
            it.anchor.expectedEpisode(item) != null ||
                (it.anchor.season == item.seasonNumber && it.offset != null)
        })?.anchor
        if (!automaticOnly && exact != null) {
            try {
                saved(api, exact)?.let { return@coroutineScope it }
            } catch (error: DanmakuException) {
                failure = error
            }
        }
        val expected = reference?.expectedEpisode(item)
        val fallback = if (automaticOnly || expected == null) emptyList() else shared.filter {
            // 同一作品有多条记录时，不能在找不到偏移后的分集时改用另一集。
            val number = it.anchor.expectedEpisode(item)
            number != null && (it.binding.title != reference.binding.title ||
                it.binding.source != reference.binding.source || number == expected)
        }
        val first = fallback.firstOrNull()?.binding
        // 快速命中时不多发请求；自动匹配较慢时并行准备目录，不提前下载整集弹幕。
        val needHistory = CompletableDeferred<Unit>()
        val prepare: Deferred<List<DanmakuEpisode>>? = if (first != null && cache.get(first) == null && first.apiId == api.id) async {
            withTimeoutOrNull(300) { needHistory.await() }
            try { directory(api, first) } catch (error: DanmakuException) {
                failure = error
                emptyList()
            }
        } else null
        try {
            if (filename != null && (item.kind == EmbyKind.MOVIE || reference == null || expected != null)) {
                try {
                    val matches = if (fallback.isEmpty()) client.match(api, filename)
                        else withTimeoutOrNull(3_500) { client.match(api, filename) }
                    val match = matches?.singleOrNull()?.takeIf { trustedDanmakuMatch(it, item, reference) }
                    if (match != null) {
                        fetch(api, match.episodeId, "${match.animeTitle} · ${match.episodeTitle}", null)
                            ?.let { return@coroutineScope it }
                    }
                } catch (error: DanmakuException) {
                    failure = error
                }
            }
            needHistory.complete(Unit)
            for ((index, record) in fallback.withIndex()) {
                val line = apis.firstOrNull { it.id == record.binding.apiId } ?: continue
                try {
                    val prepared = if (index == 0) prepare?.await() else null
                    saved(line, record, prepared)?.let { return@coroutineScope it }
                } catch (error: DanmakuException) {
                    failure = error
                }
            }
            if (!empty) failure?.let { throw it }
            if (empty) DanmakuResult(api.id, "", emptyList(), null) else null
        } finally {
            prepare?.cancel()
        }
    }
}
