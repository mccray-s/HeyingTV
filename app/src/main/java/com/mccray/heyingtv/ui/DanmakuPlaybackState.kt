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
import com.mccray.heyingtv.DanmakuSeriesBinding
import com.mccray.heyingtv.danmakuBoundAnime
import com.mccray.heyingtv.danmakuSeriesBinding
import com.mccray.heyingtv.danmakuSeriesEpisode
import com.mccray.heyingtv.danmakuEpisodeNumber
import com.mccray.heyingtv.danmakuSeriesKey
import com.mccray.heyingtv.EmbyItem
import com.mccray.heyingtv.EmbyKind
import com.mccray.heyingtv.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

internal class DanmakuPlaybackState(
    private val settings: DanmakuSettings,
    private val bindingKey: String,
    namespace: String,
    val item: EmbyItem,
    private val scope: CoroutineScope,
) {
    val query = (item.seriesTitle ?: item.title).takeUnless(::containsUrl).orEmpty()
    private val filename = item.matchName()
    private val seriesKey = danmakuSeriesKey(namespace, item)
    private val series = seriesKey?.let(settings::seriesBinding)
    private val remembered = series?.binding ?: settings.binding(bindingKey)
    private var apiId by mutableStateOf(remembered?.apiId?.takeIf { id -> settings.apis.any { it.id == id } }
        ?: settings.defaultId)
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
        val series = seriesKey?.let(settings::seriesBinding)
        val remembered = series?.binding ?: settings.binding(bindingKey)
        autoLoad(current, remembered?.takeIf { it.apiId == current.id },
            series?.takeIf { it.binding.apiId == current.id })
    }

    fun stop() {
        request?.cancel()
        busy = false
        if (comments.isEmpty()) attempted = false
    }

    fun switchApi(id: String, enabled: Boolean) {
        if (id == apiId) return
        stop()
        apiId = id
        comments = emptyList()
        source = null
        notice = null
        error = null
        attempted = false
        if (enabled) start()
    }

    fun retryAutomatic() {
        val current = api ?: return
        autoLoad(current, null)
    }

    fun select(api: DanmakuApi, keyword: String, anime: DanmakuAnime, episode: DanmakuEpisode) {
        load {
            apiId = api.id
            val binding = DanmakuBinding(api.id, keyword, anime.title, anime.source, episode.title)
            settings.rememberBinding(bindingKey, binding)
            rememberSeries(binding)
            val data = settings.client.comments(api, episode.id)
            display(data, listOf(anime.source, anime.title, episode.title).filter(String::isNotBlank).distinct().joinToString(" · "))
        }
    }

    fun import(context: Context, uri: Uri) {
        load { display(settings.client.importComments(context, uri), context.getString(R.string.danmaku_local_source)) }
    }

    fun pickerUnavailable() {
        error = null
        notice = R.string.danmaku_picker_unavailable
    }

    private fun rememberSeries(binding: DanmakuBinding, seed: Boolean = false) {
        val key = seriesKey ?: return
        val value = danmakuSeriesBinding(binding, item)
        if (seed) {
            val number = danmakuEpisodeNumber(binding.episode) ?: return
            if (value.season == null || value.episode == null || number.season != null && number.season != value.season) return
        }
        settings.rememberSeriesBinding(key, value)
    }

    private fun autoLoad(api: DanmakuApi, binding: DanmakuBinding?, series: DanmakuSeriesBinding? = null) {
        load {
            if (binding != null) {
                // LogVar may rebuild its ID cache. Resolve the confirmed titles against this deployment again.
                val anime = danmakuBoundAnime(binding, settings.client.search(api, binding.keyword))
                val episodes = anime?.let { settings.client.episodes(api, it.id) }.orEmpty()
                val episode = if (series != null) danmakuSeriesEpisode(series, item, episodes)
                    else episodes.singleOrNull { it.title == binding.episode }
                if (episode == null) { notice = R.string.danmaku_saved_missing; return@load }
                if (series == null) rememberSeries(binding, seed = true)
                display(settings.client.comments(api, episode.id), "${binding.title} · ${episode.title}")
            } else {
                val title = filename
                if (title == null) { notice = R.string.danmaku_match_missing; return@load }
                val match = settings.client.match(api, title).singleOrNull()
                if (match == null) { notice = R.string.danmaku_match_missing; return@load }
                display(settings.client.comments(api, match.episodeId), "${match.animeTitle} · ${match.episodeTitle}")
            }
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
