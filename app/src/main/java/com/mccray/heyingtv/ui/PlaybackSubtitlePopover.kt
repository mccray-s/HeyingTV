package com.mccray.heyingtv.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.mccray.heyingtv.BuildConfig
import com.mccray.heyingtv.CachedOnlineSubtitle
import com.mccray.heyingtv.OnlineSubtitleCache
import com.mccray.heyingtv.OnlineSubtitleCandidate
import com.mccray.heyingtv.OnlineSubtitleProviders
import com.mccray.heyingtv.OnlineSubtitleQuery
import com.mccray.heyingtv.PlaybackOption
import com.mccray.heyingtv.R
import java.io.IOException

private val subtitleProviders by lazy {
    OnlineSubtitleProviders(BuildConfig.ASSRT_SUBTITLE_TOKEN, BuildConfig.OPEN_SUBTITLES_API_KEY)
}
private const val SearchOption = "online-search"
private const val CachedOption = "online-cached"

@Composable
internal fun PlaybackSubtitlePopover(
    tracks: List<PlaybackOption>,
    tracksBusy: Boolean,
    trackNotice: String?,
    online: Boolean,
    attached: Boolean,
    cache: OnlineSubtitleCache?,
    query: suspend () -> OnlineSubtitleQuery?,
    onTrack: (String) -> Unit,
    onUse: (CachedOnlineSubtitle) -> Boolean,
    onDismiss: () -> Unit,
) {
    val useSubtitle by rememberUpdatedState(onUse)
    var cached by remember(cache) { mutableStateOf<CachedOnlineSubtitle?>(null) }
    var search by remember { mutableIntStateOf(0) }
    var results by remember { mutableStateOf<List<OnlineSubtitleCandidate>?>(null) }
    var download by remember { mutableStateOf<OnlineSubtitleCandidate?>(null) }
    var notice by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(cache, online, attached) {
        cached = if (online && !attached) try { cache?.read() } catch (_: IOException) { null } else null
    }
    LaunchedEffect(search) {
        if (search == 0) return@LaunchedEffect
        results = null
        notice = null
        if (!subtitleProviders.configured) {
            results = emptyList()
            notice = R.string.tv_playback_online_subtitles_unconfigured
            return@LaunchedEffect
        }
        val lookup = query()
        if (lookup == null) {
            results = emptyList()
            notice = R.string.tv_playback_online_subtitles_unknown_episode
            return@LaunchedEffect
        }
        results = try {
            subtitleProviders.search(lookup)
        } catch (_: IOException) {
            notice = R.string.tv_playback_online_subtitles_search_failed
            emptyList()
        }
    }
    LaunchedEffect(download) {
        val selected = download ?: return@LaunchedEffect
        notice = null
        try {
            val file = subtitleProviders.download(selected)
            val subtitle = CachedOnlineSubtitle(selected.label, selected.language, file.extension, file.bytes)
            checkNotNull(cache).save(subtitle)
            cached = subtitle
            if (!useSubtitle(subtitle)) notice = R.string.tv_playback_online_subtitles_use_failed
        } catch (_: IOException) {
            notice = R.string.tv_playback_online_subtitles_download_failed
        } finally {
            if (download == selected) download = null
        }
    }
    if (search == 0) {
        PlaybackPopover(
            stringResource(R.string.tv_playback_subtitles),
            if (!online) tracks else buildList {
                addAll(tracks)
                cached?.let { add(PlaybackOption(CachedOption, stringResource(R.string.tv_playback_online_subtitles_saved), it.label)) }
                add(PlaybackOption(SearchOption, stringResource(R.string.tv_playback_online_subtitles)))
            },
            busy = tracksBusy,
            notice = notice?.let { stringResource(it) } ?: trackNotice,
            emptyMessage = stringResource(R.string.tv_playback_no_subtitles),
            onSelect = { id ->
                when (id) {
                    SearchOption -> search = 1
                    CachedOption -> cached?.let { if (!useSubtitle(it)) notice = R.string.tv_playback_online_subtitles_use_failed }
                    else -> onTrack(id)
                }
            },
            onDismiss = onDismiss,
        )
    } else {
        val busy = results == null || download != null
        val options = results?.map { PlaybackOption(it.id, it.label, it.detail) }.orEmpty()
        key("online-results", results == null) {
            PlaybackPopover(
                stringResource(R.string.tv_playback_online_subtitles),
                if (!busy && options.isEmpty() && notice == R.string.tv_playback_online_subtitles_search_failed)
                    listOf(PlaybackOption(SearchOption, stringResource(R.string.tv_playback_retry_search))) else options,
                busy = busy || tracksBusy,
                busyLabel = when {
                    download != null -> stringResource(R.string.tv_playback_online_subtitles_downloading)
                    results == null -> stringResource(R.string.tv_playback_online_subtitles_searching)
                    else -> null
                },
                notice = notice?.let { stringResource(it) },
                emptyMessage = if (!busy && notice == null) stringResource(R.string.tv_playback_online_subtitles_empty) else null,
                onSelect = { id ->
                    if (id == SearchOption) {
                        results = null
                        search++
                    } else {
                        download = results?.firstOrNull { it.id == id }
                    }
                },
                onDismiss = { download = null; search = 0; notice = null },
            )
        }
    }
}
