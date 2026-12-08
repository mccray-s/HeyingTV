package com.mccray.heyingtv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Text
import com.mccray.heyingtv.CachedOnlineSubtitle
import com.mccray.heyingtv.OnlineSubtitleCache
import com.mccray.heyingtv.OnlineSubtitleCandidate
import com.mccray.heyingtv.OnlineSubtitleProviders
import com.mccray.heyingtv.OnlineSubtitleQuery
import com.mccray.heyingtv.OnlineSubtitleSources
import com.mccray.heyingtv.seriesReleaseKey
import com.mccray.heyingtv.PlaybackOption
import com.mccray.heyingtv.R
import java.io.IOException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job

private const val SearchOption = "online-search"
private const val CachedOption = "online-cached"
private const val StyleOption = "subtitle-style"

@Composable
internal fun PlaybackSubtitlePopover(
    tracks: List<PlaybackOption>,
    tracksBusy: Boolean,
    trackNotice: String?,
    online: Boolean,
    attached: Boolean,
    cache: OnlineSubtitleCache?,
    sources: OnlineSubtitleSources,
    providers: OnlineSubtitleProviders?,
    query: suspend () -> OnlineSubtitleQuery?,
    onTrack: (String) -> Unit,
    onUse: (CachedOnlineSubtitle) -> Boolean,
    stylePanel: @Composable (onDismiss: () -> Unit) -> Unit,
    onDismiss: () -> Unit,
) {
    val useSubtitle by rememberUpdatedState(onUse)
    var cached by remember(cache) { mutableStateOf<CachedOnlineSubtitle?>(null) }
    var subPanel by remember { mutableStateOf<String?>(null) }
    var restoreFocusId by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(cache, attached) {
        cached = if (!attached) try { cache?.read() } catch (_: IOException) { null } else null
    }
    if (subPanel == StyleOption) {
        stylePanel { subPanel = null; restoreFocusId = StyleOption }
    } else if (subPanel == SearchOption) {
        key(providers, sources) {
            OnlineSubtitleSearchPanel(
                cache = cache,
                sources = sources,
                providers = providers,
                query = query,
                onUse = { subtitle ->
                    cached = subtitle
                    useSubtitle(subtitle)
                },
                onBack = { subPanel = null; restoreFocusId = SearchOption },
            )
        }
    } else {
        PlaybackPopover(
            stringResource(R.string.tv_playback_subtitles),
            buildList {
                addAll(tracks)
                cached?.let { add(PlaybackOption(CachedOption, stringResource(R.string.tv_playback_online_subtitles_saved), it.label)) }
                if (online) add(PlaybackOption(SearchOption, stringResource(R.string.tv_playback_online_subtitles)))
                add(PlaybackOption(StyleOption, stringResource(R.string.subtitle_settings_style)))
            },
            busy = tracksBusy,
            notice = notice?.let { stringResource(it) } ?: trackNotice,
            footer = if (tracks.isEmpty() && !tracksBusy && !online && cached == null) stringResource(R.string.tv_playback_no_subtitles) else null,
            initialFocusId = restoreFocusId,
            onSelect = { id ->
                when (id) {
                    SearchOption, StyleOption -> { notice = null; subPanel = id }
                    CachedOption -> cached?.let { if (!useSubtitle(it)) notice = R.string.tv_playback_online_subtitles_use_failed }
                    else -> onTrack(id)
                }
            },
            onDismiss = onDismiss,
        )
    }
}

/** A separate dialog window: removing it cancels both lookup and download effects. */
@Composable
private fun OnlineSubtitleSearchPanel(
    cache: OnlineSubtitleCache?,
    sources: OnlineSubtitleSources,
    providers: OnlineSubtitleProviders?,
    query: suspend () -> OnlineSubtitleQuery?,
    onUse: (CachedOnlineSubtitle) -> Boolean,
    onBack: () -> Unit,
) {
    val useSubtitle by rememberUpdatedState(onUse)
    var identity by remember { mutableStateOf<OnlineSubtitleQuery?>(null) }
    var identityRequest by remember { mutableIntStateOf(0) }
    var identityFailed by remember { mutableStateOf(false) }
    var keyword by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf(false) }
    var request by remember { mutableIntStateOf(0) }
    var lookup by remember { mutableStateOf<OnlineSubtitleQuery?>(null) }
    var searching by remember { mutableStateOf(true) }
    var results by remember { mutableStateOf(emptyList<OnlineSubtitleCandidate>()) }
    var incomplete by remember { mutableStateOf(false) }
    var download by remember { mutableStateOf<OnlineSubtitleCandidate?>(null) }
    var failedDownload by remember { mutableStateOf<OnlineSubtitleCandidate?>(null) }
    var identityJob by remember { mutableStateOf<Job?>(null) }
    var searchJob by remember { mutableStateOf<Job?>(null) }
    var downloadJob by remember { mutableStateOf<Job?>(null) }
    var notice by remember { mutableStateOf<Int?>(null) }
    val keyboard = LocalSoftwareKeyboardController.current
    val searchFocus = remember { FocusRequester() }
    val backFocus = remember { FocusRequester() }
    val retryFocus = remember { FocusRequester() }
    val leave = {
        identityJob?.cancel()
        searchJob?.cancel()
        downloadJob?.cancel()
        results = emptyList()
        failedDownload = null
        editing = false
        keyboard?.hide()
        onBack()
    }

    LaunchedEffect(identityRequest) {
        identityJob = currentCoroutineContext().job
        if (!sources.any || providers?.configured(sources) != true) {
            searching = false
            notice = when {
                !sources.any -> R.string.tv_playback_online_subtitles_sources_disabled
                providers == null -> R.string.subtitle_settings_credentials_loading
                else -> R.string.tv_playback_online_subtitles_unconfigured
            }
            return@LaunchedEffect
        }
        try {
            identityFailed = false
            val initial = query()
            currentCoroutineContext().ensureActive()
            identity = initial
            if (initial == null) {
                searching = false
                notice = R.string.tv_playback_online_subtitles_unknown_episode
            } else {
                if (identityRequest == 0 || keyword.isBlank()) keyword = initial.title
                val title = keyword.trim()
                lookup = initial.copy(title = title, imdbId = initial.imdbId.takeIf { title == initial.title.trim() })
                request++
            }
        } catch (_: IOException) {
            currentCoroutineContext().ensureActive()
            identityFailed = true
            searching = false
            notice = R.string.tv_playback_online_subtitles_identity_failed
        }
    }
    LaunchedEffect(request) {
        if (request == 0) return@LaunchedEffect
        searchJob = currentCoroutineContext().job
        val current = lookup ?: return@LaunchedEffect
        searching = true
        results = emptyList()
        incomplete = false
        notice = null
        failedDownload = null
        try {
            val response = checkNotNull(providers).search(current, sources = sources)
            currentCoroutineContext().ensureActive()
            results = response.candidates
            incomplete = response.incomplete
        } catch (error: IOException) {
            currentCoroutineContext().ensureActive()
            notice = error.subtitleFailureRes(R.string.tv_playback_online_subtitles_search_failed)
        } finally {
            if (currentCoroutineContext().isActive) searching = false
        }
    }
    LaunchedEffect(download) {
        downloadJob = currentCoroutineContext().job
        val selected = download ?: return@LaunchedEffect
        val targetCache = cache ?: return@LaunchedEffect
        failedDownload = null
        notice = null
        editing = false
        keyboard?.hide()
        backFocus.requestFocus()
        var saving = false
        try {
            val subtitle = try {
                // Resolve the candidate again on every attempt; never reuse an expired file URL.
                val file = checkNotNull(providers).download(selected)
                currentCoroutineContext().ensureActive()
                val subtitle = CachedOnlineSubtitle(selected.label, selected.language, file.extension, file.bytes, selected.seriesReleaseKey())
                saving = true
                targetCache.save(subtitle)
                currentCoroutineContext().ensureActive()
                subtitle
            } catch (error: IOException) {
                currentCoroutineContext().ensureActive()
                failedDownload = selected
                notice = if (saving) R.string.tv_playback_online_subtitles_save_failed
                    else error.subtitleFailureRes(R.string.tv_playback_online_subtitles_download_failed)
                return@LaunchedEffect
            }
            notice = if (useSubtitle(subtitle)) R.string.tv_playback_online_subtitles_applied
                else R.string.tv_playback_online_subtitles_use_failed
        } finally {
            // A cancelled operation must not publish into the closing panel.
            if (currentCoroutineContext().isActive) download = null
        }
    }
    LaunchedEffect(failedDownload, download) {
        if (failedDownload != null && download == null) {
            withFrameNanos { }
            retryFocus.requestFocus()
        }
    }
    val submit = {
        if (!searching && download == null) {
            val title = keyword.trim()
            when {
                !sources.any ->
                    notice = R.string.tv_playback_online_subtitles_sources_disabled
                providers == null -> notice = R.string.subtitle_settings_credentials_loading
                !providers.configured(sources) -> notice = R.string.tv_playback_online_subtitles_unconfigured
                SubtitleLink.containsMatchIn(title) || (title.isEmpty() && !identityFailed) ->
                    notice = R.string.tv_playback_online_subtitles_invalid_keyword
                identity == null && identityFailed -> {
                    searching = true
                    notice = null
                    identityRequest++
                }
                identity == null ->
                    notice = R.string.tv_playback_online_subtitles_unknown_episode
                else -> {
                    val original = checkNotNull(identity)
                    lookup = original.copy(
                        title = title,
                        imdbId = original.imdbId.takeIf { title == original.title.trim() },
                    )
                    searching = true
                    results = emptyList()
                    failedDownload = null
                    incomplete = false
                    notice = null
                    editing = false
                    keyboard?.hide()
                    searchFocus.requestFocus()
                    request++
                }
            }
        }
    }
    val input = LocalTvInput.current
    val theme = HeyingTheme.colors
    Dialog(
        onDismissRequest = leave,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        val focusManager = LocalFocusManager.current
        val focused = LocalWindowInfo.current.isWindowFocused
        LaunchedEffect(focused) {
            if (focused) {
                withFrameNanos { }
                if (!editing) backFocus.requestFocus()
            }
        }
        BoxWithConstraints(
            Modifier.fillMaxSize().imePadding().observeInput(input),
            contentAlignment = Alignment.Center,
        ) {
            val width = 900.dp.coerceAtMost((maxWidth - 24.dp).coerceAtLeast(1.dp))
            val height = (maxHeight - 24.dp).coerceAtLeast(1.dp)
            Column(
                Modifier.width(width).heightIn(max = height)
                    .onPreviewKeyEvent {
                        if (it.key == Key.Back || it.key == Key.Escape) {
                            if (it.type == KeyEventType.KeyUp) leave()
                            true
                        } else false
                    }
                    .onKeyEvent {
                        if (it.direction) {
                            if (it.type == KeyEventType.KeyDown) focusManager.moveFocus(
                                when (it.key) {
                                    Key.DirectionUp -> FocusDirection.Up
                                    Key.DirectionDown -> FocusDirection.Down
                                    Key.DirectionLeft -> FocusDirection.Left
                                    else -> FocusDirection.Right
                                },
                            )
                            true
                        } else false
                    }
                    .clip(playbackMenuShape)
                    .background(theme.panelSurface)
                    .border(1.dp, theme.panelBorder, playbackMenuShape)
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                PlaybackSurfaceRow(onClick = leave, modifier = Modifier.focusRequester(backFocus)) {
                    Text(stringResource(R.string.tv_playback_online_subtitles_back), color = theme.onSurface, fontSize = 17.sp)
                }
                if (failedDownload != null && download == null) {
                    notice?.let { Text(stringResource(it), color = theme.primary, fontSize = 16.sp) }
                    PlaybackSurfaceRow(
                        onClick = { failedDownload?.let { download = it } },
                        modifier = Modifier.focusRequester(retryFocus),
                    ) {
                        Text(stringResource(R.string.tv_playback_online_subtitles_retry_download), color = theme.onSurface, fontSize = 17.sp)
                    }
                }
                Column(
                    Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        stringResource(R.string.tv_playback_online_subtitles),
                        color = theme.onSurface,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    val current = identity
                    if (current != null || searching) {
                        Text(
                            when {
                                current == null -> stringResource(R.string.tv_playback_online_subtitles_scope_loading)
                                current.season != null && current.episode != null ->
                                    stringResource(R.string.tv_playback_online_subtitles_scope_episode, current.season, current.episode)
                                else -> stringResource(R.string.tv_playback_online_subtitles_scope_movie)
                            },
                            color = theme.muted,
                            fontSize = 15.sp,
                        )
                    }
                    RemoteTextField(
                        value = keyword,
                        onChange = { if (download == null) keyword = it },
                        label = stringResource(R.string.tv_playback_online_subtitles_keyword),
                        action = ImeAction.Search,
                        editing = editing && download == null,
                        onEdit = { if (download == null) editing = true },
                        onLeave = { editing = false },
                        onSubmit = submit,
                    )
                    PlaybackSurfaceRow(onClick = submit, modifier = Modifier.focusRequester(searchFocus)) {
                        Text(
                            stringResource(R.string.tv_playback_retry_search),
                            color = if (searching || download != null) theme.muted else theme.onSurface,
                            fontSize = 17.sp,
                        )
                    }
                    if (searching || download != null) {
                        Text(
                            stringResource(
                                if (download != null) R.string.tv_playback_online_subtitles_downloading
                                else R.string.tv_playback_online_subtitles_searching,
                            ),
                            color = theme.primary,
                            fontSize = 16.sp,
                        )
                    }
                    if (failedDownload == null) {
                        notice?.let { Text(stringResource(it), color = theme.primary, fontSize = 16.sp) }
                    }
                    if (!searching && incomplete) {
                        Text(
                            stringResource(
                                if (results.isEmpty()) R.string.tv_playback_online_subtitles_partial_empty
                                else R.string.tv_playback_online_subtitles_partial,
                            ),
                            color = theme.muted,
                            fontSize = 16.sp,
                        )
                    } else if (!searching && results.isEmpty() && notice == null) {
                        Text(stringResource(R.string.tv_playback_online_subtitles_empty), color = theme.muted, fontSize = 16.sp)
                    }
                    results.forEach { candidate ->
                        PlaybackSurfaceRow(
                            onClick = { if (!searching && download == null && cache != null) download = candidate },
                            enabled = cache != null,
                        ) {
                            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(candidate.label, color = theme.onSurface, fontSize = 18.sp, lineHeight = 25.sp)
                                val format = candidate.label.substringAfterLast('.', "").uppercase()
                                    .takeIf { it in SubtitleFormats }
                                val information = listOfNotNull(format, candidate.language, candidate.detail)
                                    .filter { it.isNotBlank() }.distinct()
                                if (information.isNotEmpty()) {
                                    Text(information.joinToString(" · "), color = theme.muted, fontSize = 15.sp, lineHeight = 21.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private val SubtitleLink = Regex("""(?i)(?:[a-z][a-z0-9+.-]*://|www\.|(?:https?|magnet|file):)""")
private val SubtitleFormats = setOf("SRT", "ASS", "SSA", "VTT", "SUB", "SUP", "SMI")
