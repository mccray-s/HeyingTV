package com.mccray.heyingtv.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.mccray.heyingtv.DanmakuAnime
import com.mccray.heyingtv.DanmakuApi
import com.mccray.heyingtv.DanmakuEpisode
import com.mccray.heyingtv.DanmakuException
import com.mccray.heyingtv.DanmakuSettings
import com.mccray.heyingtv.DanmakuStyle
import com.mccray.heyingtv.PlaybackOption
import com.mccray.heyingtv.R
import kotlin.math.abs

private enum class DanmakuPage { Menu, Lines, Modes, Display, Search }

@Composable
internal fun DanmakuMenu(
    settings: DanmakuSettings,
    playback: DanmakuPlaybackState,
    muted: Boolean,
    onMute: (Boolean) -> Unit,
    onImport: () -> Unit,
    onClose: () -> Unit,
) {
    var page by remember { mutableStateOf(DanmakuPage.Menu) }
    val style = settings.style
    val currentApi = playback.api
    when (page) {
        DanmakuPage.Menu -> {
            val active = style.enabled && !muted
            val options = listOf(
                PlaybackOption("search", stringResource(R.string.danmaku_search), enabled = currentApi != null),
                PlaybackOption("import", stringResource(R.string.danmaku_import)),
                PlaybackOption("line", stringResource(R.string.danmaku_line), currentApi?.name ?: stringResource(R.string.danmaku_no_api)),
                PlaybackOption("auto", stringResource(R.string.danmaku_auto), enabled = currentApi != null && active),
                PlaybackOption("toggle", stringResource(if (muted) R.string.danmaku_unmute else R.string.danmaku_mute), enabled = style.enabled),
                PlaybackOption("modes", stringResource(R.string.danmaku_modes)),
                PlaybackOption("display", stringResource(R.string.danmaku_display)),
                PlaybackOption("permanent", stringResource(if (style.enabled) R.string.danmaku_disable else R.string.danmaku_enable)),
            )
            val status = playback.notice?.let { stringResource(it) }
                ?: if (playback.busy) stringResource(R.string.danmaku_loading) else playback.source
            PlaybackPopover(stringResource(R.string.danmaku), options, preferAbove = true,
                onSelect = { option ->
                    when (option) {
                        "search" -> page = DanmakuPage.Search
                        "import" -> { onClose(); onImport() }
                        "line" -> page = DanmakuPage.Lines
                        "auto" -> playback.retryAutomatic()
                        "toggle" -> onMute(!muted)
                        "modes" -> page = DanmakuPage.Modes
                        "display" -> page = DanmakuPage.Display
                        "permanent" -> { settings.setDisplay(style.copy(enabled = !style.enabled)); onMute(false) }
                    }
                }, onDismiss = onClose, footer = status, notice = playback.error)
        }
        DanmakuPage.Lines -> PlaybackPopover(stringResource(R.string.danmaku_line), settings.apis.map { api ->
            PlaybackOption(api.id, api.name, selected = api.id == currentApi?.id)
        }, preferAbove = true, emptyMessage = stringResource(R.string.danmaku_no_api),
            onSelect = { playback.switchApi(it, style.enabled && !muted); page = DanmakuPage.Menu },
            onDismiss = { page = DanmakuPage.Menu })
        DanmakuPage.Modes -> PlaybackPopover(stringResource(R.string.danmaku_modes), listOf(
            PlaybackOption("scroll", stringResource(R.string.danmaku_scroll), selected = style.scroll),
            PlaybackOption("top", stringResource(R.string.danmaku_top), selected = style.top),
            PlaybackOption("bottom", stringResource(R.string.danmaku_bottom), selected = style.bottom),
        ), preferAbove = true, onSelect = {
            settings.setDisplay(when (it) {
                "scroll" -> style.copy(scroll = !style.scroll)
                "top" -> style.copy(top = !style.top)
                else -> style.copy(bottom = !style.bottom)
            })
        }, onDismiss = { page = DanmakuPage.Menu })
        DanmakuPage.Display -> DanmakuDisplayPanel(settings, onClose)
        DanmakuPage.Search -> if (currentApi != null) DanmakuSearchPanel(settings, currentApi, playback, onClose)
    }
}

private sealed interface SearchStep {
    data object Entry : SearchStep
    data class Titles(val api: DanmakuApi, val term: String) : SearchStep
    data class Episodes(val titles: Titles, val anime: DanmakuAnime) : SearchStep
}

@Composable
private fun DanmakuSearchPanel(settings: DanmakuSettings, initialApi: DanmakuApi, playback: DanmakuPlaybackState, onClose: () -> Unit) {
    var api by remember { mutableStateOf(initialApi) }
    var term by remember { mutableStateOf(playback.query) }
    var editing by remember { mutableStateOf(false) }
    var step by remember { mutableStateOf<SearchStep>(SearchStep.Entry) }
    var results by remember { mutableStateOf(emptyList<DanmakuAnime>()) }
    var episodes by remember { mutableStateOf(emptyList<DanmakuEpisode>()) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    val focus = rememberTvFocus()
    val titleScroll = androidx.compose.foundation.lazy.rememberLazyListState()
    val field = control("danmaku-search", "query")
    val firstEpisode = control("danmaku-search", "first-episode")
    val backToTitles = control("danmaku-search", "back")
    val keyboard = LocalSoftwareKeyboardController.current
    val invalid = stringResource(R.string.danmaku_search_invalid)
    val failed = stringResource(R.string.danmaku_failed)
    val noTitles = stringResource(R.string.danmaku_no_titles)
    val noEpisodes = stringResource(R.string.danmaku_no_episodes)
    fun back() {
        val current = step
        if (current is SearchStep.Episodes) { status = null; step = current.titles } else onClose()
    }
    fun search() {
        keyboard?.hide(); editing = false
        val query = term.trim()
        if (query.isEmpty() || containsUrl(query)) {
            step = SearchStep.Entry; results = emptyList(); busy = false; status = invalid
            return
        }
        results = emptyList()
        step = SearchStep.Titles(api, query)
        revision++
    }
    LaunchedEffect(step, revision) {
        when (val current = step) {
            SearchStep.Entry -> Unit
            is SearchStep.Titles -> {
                if (results.isNotEmpty()) return@LaunchedEffect
                busy = true; status = null
                try {
                    titleScroll.scrollToItem(0)
                    results = settings.client.search(current.api, current.term)
                    if (results.isEmpty()) status = noTitles
                } catch (error: DanmakuException) { status = error.message ?: failed }
                finally { busy = false }
            }
            is SearchStep.Episodes -> {
                busy = true; status = null; episodes = emptyList()
                try {
                    episodes = settings.client.episodes(current.titles.api, current.anime.id)
                    if (episodes.isEmpty()) status = noEpisodes
                } catch (error: DanmakuException) { status = error.message ?: failed }
                finally { busy = false }
            }
        }
    }
    Panel(::back) {
        Column(Modifier.imePadding(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.danmaku_search), fontSize = 23.sp)
            Text(playback.item.displayTitle, fontSize = 15.sp, color = TvMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val current = step
            if (current is SearchStep.Episodes) {
                Text(current.anime.title, fontSize = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 260.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    items(episodes.size) { index ->
                        val episode = episodes[index]
                        Action(episode.title, {
                            playback.select(current.titles.api, current.titles.term, current.anime, episode)
                            onClose()
                        }, Modifier.fillMaxWidth().then(if (index == 0) Modifier.anchor(focus, firstEpisode) else Modifier))
                    }
                }
                Action(stringResource(R.string.tv_back), ::back, Modifier.anchor(focus, backToTitles))
            } else {
                if (settings.apis.size > 1) {
                    androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(settings.apis, key = { it.id }) { line ->
                            Action(line.name, {
                                if (api.id != line.id) { api = line; step = SearchStep.Entry; results = emptyList(); status = null }
                            }, selected = api.id == line.id)
                        }
                    }
                } else Text(api.name, fontSize = 15.sp, color = TvMuted)
                RemoteTextField(term, { term = it.take(160) }, stringResource(R.string.danmaku_search_keyword),
                    Modifier.anchor(focus, field), hint = playback.query, action = ImeAction.Search, editing = editing,
                    onEdit = { editing = true }, onLeave = { editing = false }, onSubmit = ::search)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Action(stringResource(R.string.danmaku_search_submit), { if (!busy) search() })
                    Action(stringResource(R.string.tv_playback_close), onClose)
                }
                if (!editing) {
                    LazyColumn(state = titleScroll, modifier = Modifier.fillMaxWidth().heightIn(max = 206.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        items(results) { anime ->
                            val detail = listOf(anime.source, anime.type, if (anime.episodeCount > 0)
                                stringResource(R.string.danmaku_episode_count, anime.episodeCount) else "")
                                .filter(String::isNotBlank).joinToString(" · ")
                            TvTarget({ (step as? SearchStep.Titles)?.let { step = SearchStep.Episodes(it, anime) } }, Modifier.fillMaxWidth()) {
                                Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp)) {
                                    Text(anime.title, fontSize = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    if (detail.isNotEmpty()) Text(detail, fontSize = 14.sp, color = TvMuted)
                                }
                            }
                        }
                    }
                }
            }
            val message = if (busy) stringResource(R.string.danmaku_loading) else status
            message?.let { Text(it, fontSize = 14.sp, color = TvMuted) }
        }
        LaunchedEffect(step, episodes.isNotEmpty(), busy) {
            if (step is SearchStep.Episodes) {
                if (!busy) focus.request(if (episodes.isEmpty()) backToTitles else firstEpisode)
            } else if (step == SearchStep.Entry || !busy && results.isNotEmpty()) focus.request(field)
        }
    }
}

private enum class DanmakuDisplayControl(val label: Int, val min: Int, val max: Int, val step: Int) {
    Offset(R.string.danmaku_offset, -120, 120, 1), Font(R.string.danmaku_font, 12, 48, 2),
    Outline(R.string.danmaku_outline, 0, 40, 5), Speed(R.string.danmaku_speed, 50, 200, 10),
    Opacity(R.string.danmaku_opacity, 10, 100, 5), Area(R.string.danmaku_area, 10, 100, 5),
    Density(R.string.danmaku_density, 10, 100, 10);

    fun get(style: DanmakuStyle) = when (this) {
        Offset -> style.offsetSeconds; Font -> style.fontSize; Outline -> style.outlineTenths
        Speed -> style.speedPercent; Opacity -> style.opacityPercent; Area -> style.areaPercent; Density -> style.densityPercent
    }

    fun adjust(style: DanmakuStyle, amount: Int): DanmakuStyle {
        val value = (get(style) + amount * step).coerceIn(min, max)
        return when (this) {
            Offset -> style.copy(offsetSeconds = value); Font -> style.copy(fontSize = value)
            Outline -> style.copy(outlineTenths = value); Speed -> style.copy(speedPercent = value)
            Opacity -> style.copy(opacityPercent = value); Area -> style.copy(areaPercent = value)
            Density -> style.copy(densityPercent = value)
        }
    }

    fun format(value: Int) = when (this) {
        Offset -> "${if (value > 0) "+" else ""}$value s"
        Font -> "$value sp"
        Outline -> "${value / 10}.${abs(value % 10)} dp"
        else -> "$value%"
    }
}

@Composable
private fun DanmakuDisplayPanel(settings: DanmakuSettings, onClose: () -> Unit) {
    Panel(onClose) {
        val focus = rememberTvFocus()
        val close = control("danmaku-display", "close")
        Text(stringResource(R.string.danmaku_display), fontSize = 23.sp)
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 285.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            items(DanmakuDisplayControl.entries) { control ->
                val label = stringResource(control.label)
                val minus = stringResource(R.string.danmaku_decrease, label)
                val plus = stringResource(R.string.danmaku_increase, label)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(label, Modifier.weight(1f), fontSize = 16.sp)
                    Action("−", { settings.setDisplay(control.adjust(settings.style, -1)) },
                        Modifier.semantics { contentDescription = minus })
                    Text(control.format(control.get(settings.style)), Modifier.width(74.dp), fontSize = 16.sp)
                    Action("+", { settings.setDisplay(control.adjust(settings.style, 1)) },
                        Modifier.semantics { contentDescription = plus })
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Action(stringResource(R.string.tv_playback_close), onClose, Modifier.anchor(focus, close))
            Action(stringResource(R.string.danmaku_defaults), {
                val current = settings.style
                settings.setDisplay(DanmakuStyle(enabled = current.enabled, scroll = current.scroll, top = current.top, bottom = current.bottom))
            })
        }
        LaunchedEffect(Unit) { focus.request(close) }
    }
}
