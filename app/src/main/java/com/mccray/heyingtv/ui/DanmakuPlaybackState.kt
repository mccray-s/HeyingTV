package com.mccray.heyingtv.ui

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.mccray.heyingtv.DanmakuAnime
import com.mccray.heyingtv.DanmakuApi
import com.mccray.heyingtv.DanmakuBinding
import com.mccray.heyingtv.DanmakuComment
import com.mccray.heyingtv.DanmakuEpisode
import com.mccray.heyingtv.DanmakuException
import com.mccray.heyingtv.DanmakuSettings
import com.mccray.heyingtv.DanmakuEpisodeCache
import com.mccray.heyingtv.DanmakuMemory
import com.mccray.heyingtv.DanmakuRecord
import com.mccray.heyingtv.DanmakuResolver
import com.mccray.heyingtv.DanmakuScope
import com.mccray.heyingtv.expectedEpisode
import com.mccray.heyingtv.EmbyItem
import com.mccray.heyingtv.EmbyKind
import com.mccray.heyingtv.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

internal class DanmakuPlaybackState(
    private val settings: DanmakuSettings,
    bindingKey: String,
    namespace: String,
    val item: EmbyItem,
    private val scope: CoroutineScope,
    private val directoryCache: DanmakuEpisodeCache = DanmakuEpisodeCache(),
) {
    val query = (item.seriesTitle ?: item.title).takeUnless(::containsUrl).orEmpty()
    private val filename = item.matchName()
    val memory = DanmakuMemory(settings, bindingKey, namespace, item)
    private fun preferredApi(): String? = memory.records.firstNotNullOfOrNull { record ->
        if (record.scope != DanmakuScope.Episode && record.anchor.expectedEpisode(item) == null) {
            return@firstNotNullOfOrNull null
        }
        record.binding.apiId.takeIf { id -> settings.apis.any { it.id == id } }
    } ?: settings.defaultId
    private var apiId by mutableStateOf(preferredApi())
    private var explicitLine = false
    var matchedScope by mutableStateOf<DanmakuScope?>(null)
        private set
    var automatic by mutableStateOf(false)
        private set
    val api get() = settings.apis.firstOrNull { it.id == apiId }
    var comments by mutableStateOf(emptyList<DanmakuComment>())
        private set
    var source by mutableStateOf<String?>(null)
        private set
    var notice by mutableStateOf<Int?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    private var attempted = false
    private var request: Job? = null

    fun start() {
        if (attempted || busy) return
        val current = api ?: return
        autoLoad(current)
    }

    fun stop() {
        request?.cancel()
        busy = false
        if (comments.isEmpty()) attempted = false
    }

    fun switchApi(id: String, enabled: Boolean) {
        if (id == apiId) return
        explicitLine = true
        reload(id, enabled)
    }

    fun retryAutomatic() {
        val current = api ?: return
        autoLoad(current, automaticOnly = true)
    }

    fun select(api: DanmakuApi, keyword: String, anime: DanmakuAnime, episode: DanmakuEpisode,
        requested: DanmakuScope = memory.defaultScope, episodes: List<DanmakuEpisode> = emptyList(),
        uniqueTitle: Boolean = true): DanmakuScope? {
        apiId = api.id
        explicitLine = false
        val binding = DanmakuBinding(api.id, keyword, anime.title, anime.source, episode.title)
        // ID 会重建；同名候选只能保证这次手动选择，不能复用旧目录或覆盖已确认的范围。
        directoryCache.forget(binding)
        val identifiable = uniqueTitle && anime.title.isNotBlank() && episode.title.isNotBlank() &&
            (episodes.isEmpty() || episodes.singleOrNull { it.title == episode.title } == episode)
        val saved = if (identifiable) memory.save(binding, requested) else null
        if (identifiable) directoryCache.remember(binding, episodes)
        load {
            val data = settings.client.comments(api, episode.id)
            matchedScope = DanmakuScope.Episode
            display(data, listOf(anime.source, anime.title, episode.title).filter(String::isNotBlank).distinct().joinToString(" · "))
        }
        return saved
    }

    fun clearMemory(record: DanmakuRecord, enabled: Boolean) {
        if (record !in memory.records) return
        memory.clear(record.scope)
        explicitLine = false
        reload(preferredApi(), enabled)
    }

    fun moveMemory(record: DanmakuRecord, to: DanmakuScope, enabled: Boolean) {
        if (!memory.canMove(record, to)) return
        memory.move(record, to)
        explicitLine = false
        reload(preferredApi(), enabled)
    }

    private fun reload(id: String?, enabled: Boolean) {
        stop()
        apiId = id
        matchedScope = null
        automatic = false
        comments = emptyList()
        source = null
        notice = null
        error = null
        attempted = false
        if (enabled) start()
    }

    fun import(context: Context, uri: Uri) {
        load { display(settings.client.importComments(context, uri), context.getString(R.string.danmaku_local_source)) }
    }

    fun pickerUnavailable() {
        error = null
        notice = R.string.danmaku_picker_unavailable
    }

    private fun autoLoad(api: DanmakuApi, automaticOnly: Boolean = false) {
        val records = memory.records.filter { !explicitLine || it.binding.apiId == api.id }
        load {
            val result = DanmakuResolver(settings.client, directoryCache, item)
                .resolve(api, filename, records, settings.apis, automaticOnly)
            if (result == null) {
                notice = if (automaticOnly || records.isEmpty()) R.string.danmaku_match_missing
                    else R.string.danmaku_saved_missing
                return@load
            }
            apiId = result.apiId
            matchedScope = result.scope
            automatic = result.scope == null
            display(result.comments, result.label)
        }
    }

    private fun display(data: List<DanmakuComment>, label: String) {
        if (data.isEmpty()) { notice = R.string.danmaku_no_comments; return }
        comments = data
        source = label
    }

    private fun load(action: suspend () -> Unit) {
        request?.cancel()
        attempted = true
        busy = true
        matchedScope = null
        automatic = false
        notice = null
        error = null
        comments = emptyList()
        source = null
        request = scope.launch(start = CoroutineStart.LAZY) {
            try { action() }
            catch (failure: DanmakuException) { error = failure.message }
            finally { if (request === coroutineContext[Job]) busy = false }
        }
        request?.start()
    }
}

private val urlInTitle = Regex("[a-zA-Z][a-zA-Z0-9+.-]*://")
internal fun containsUrl(value: String) = urlInTitle.containsMatchIn(value)

private fun EmbyItem.matchName(): String? {
    val name = (if (kind == EmbyKind.EPISODE) seriesTitle else title)?.trim()
        ?.takeIf { it.isNotEmpty() && !containsUrl(it) } ?: return null
    val named = if (year != null) "$name ($year)" else name
    return when {
        kind == EmbyKind.MOVIE -> named
        kind != EmbyKind.EPISODE || seasonNumber == null || seasonNumber < 0 || episodeNumber == null || episodeNumber < 1 -> null
        else -> "$named S${seasonNumber.toString().padStart(2, '0')}E${episodeNumber.toString().padStart(2, '0')}"
    }
}
