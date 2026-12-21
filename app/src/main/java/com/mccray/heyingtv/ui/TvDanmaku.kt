package com.mccray.heyingtv.ui

import android.view.WindowManager
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.tv.material3.Text
import com.mccray.heyingtv.DanmakuAnime
import com.mccray.heyingtv.DanmakuApi
import com.mccray.heyingtv.DanmakuEpisode
import com.mccray.heyingtv.DanmakuException
import com.mccray.heyingtv.DanmakuRecord
import com.mccray.heyingtv.DanmakuScope
import com.mccray.heyingtv.DanmakuSettings
import com.mccray.heyingtv.EmbyKind
import com.mccray.heyingtv.expectedEpisode
import com.mccray.heyingtv.DanmakuStyle
import com.mccray.heyingtv.PlaybackOption
import com.mccray.heyingtv.R
import kotlin.math.abs

private enum class DanmakuPage(val trigger: String) {
    Menu(""), Lines("line"), Modes("modes"), Display("display"), Search("search"), Memory("memory"),
}

private val danmakuSubmenus = DanmakuPage.entries.drop(1).associateBy { it.trigger }
private val danmakuMenuLayout = CompactPlaybackMenu(
    submenus = danmakuSubmenus.keys,
    groupHeadersBefore = mapOf(
        DanmakuPage.Display.trigger to R.string.danmaku_group_display,
        DanmakuPage.Search.trigger to R.string.danmaku_group_source,
        "toggle" to R.string.danmaku_group_switches,
    ),
)
private val danmakuChoiceLayout = CompactPlaybackMenu(showChecks = true, isSubmenu = true)
internal val playbackSettingsSideWidth = 420.dp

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
    var returnTo by remember { mutableStateOf<String?>(null) }
    var editingRecord by remember { mutableStateOf<DanmakuRecord?>(null) }
    var fromMemory by remember { mutableStateOf(false) }
    fun backToMenu() {
        returnTo = page.trigger
        fromMemory = false
        editingRecord = null
        page = DanmakuPage.Menu
    }
    val style = settings.style
    val currentApi = playback.api
    when (page) {
        DanmakuPage.Menu -> {
            val active = style.enabled && !muted
            val records = playback.memory.records
            val shared = records.firstOrNull { it.scope != DanmakuScope.Episode && it.anchor.expectedEpisode(playback.item) != null }
            val summary = (shared ?: records.firstOrNull())?.let { record ->
                val label = danmakuScopeLabel(record.scope, playback.item.kind == EmbyKind.EPISODE)
                val offset = record.offset?.takeIf { it != 0 }
                if (offset == null) label else stringResource(R.string.danmaku_memory_summary, label, offset)
            }
            val options = listOf(
                PlaybackOption(DanmakuPage.Display.trigger, stringResource(R.string.danmaku_display)),
                PlaybackOption(DanmakuPage.Modes.trigger, stringResource(R.string.danmaku_modes)),
                PlaybackOption(DanmakuPage.Search.trigger, stringResource(R.string.danmaku_search), enabled = currentApi != null),
                PlaybackOption(DanmakuPage.Memory.trigger, stringResource(R.string.danmaku_memory), summary,
                    enabled = currentApi != null || records.isNotEmpty()),
                PlaybackOption("import", stringResource(R.string.danmaku_import)),
                PlaybackOption(
                    DanmakuPage.Lines.trigger,
                    stringResource(R.string.danmaku_line),
                    currentApi?.name ?: stringResource(R.string.danmaku_not_configured),
                ),
                PlaybackOption("auto", stringResource(R.string.danmaku_auto), enabled = currentApi != null && active),
                PlaybackOption("toggle", stringResource(if (muted) R.string.danmaku_unmute else R.string.danmaku_mute), enabled = style.enabled),
                PlaybackOption("permanent", stringResource(if (style.enabled) R.string.danmaku_disable else R.string.danmaku_enable)),
            )
            val icons = mapOf(
                DanmakuPage.Display.trigger to painterResource(R.drawable.ic_playback_tune),
                DanmakuPage.Modes.trigger to painterResource(R.drawable.ic_playback_danmaku),
                "toggle" to rememberVectorPainter(if (muted) Icons.Default.Check else Icons.Default.Close),
                DanmakuPage.Search.trigger to rememberVectorPainter(Icons.Default.Search),
                DanmakuPage.Memory.trigger to rememberVectorPainter(Icons.Default.Check),
                "import" to rememberVectorPainter(Icons.Default.Add),
                DanmakuPage.Lines.trigger to rememberVectorPainter(Icons.AutoMirrored.Filled.List),
                "auto" to rememberVectorPainter(Icons.Default.Refresh),
                "permanent" to rememberVectorPainter(if (style.enabled) Icons.Default.Close else Icons.Default.Check),
            )
            val status = playback.notice?.let { stringResource(it) }
                ?: when {
                    playback.busy -> stringResource(R.string.danmaku_loading)
                    playback.source != null -> {
                        val origin = when (playback.matchedScope) {
                            DanmakuScope.Episode -> R.string.danmaku_origin_manual
                            DanmakuScope.Season -> R.string.danmaku_origin_season
                            DanmakuScope.Series -> R.string.danmaku_origin_series
                            null -> if (playback.automatic) R.string.danmaku_origin_auto else null
                        }
                        if (origin == null) playback.source else stringResource(origin) + " · " + playback.source
                    }
                    currentApi == null -> stringResource(R.string.danmaku_configure_hint)
                    else -> null
                }
            PlaybackPopover(
                stringResource(R.string.danmaku),
                options,
                preferredWidth = playbackSettingsSideWidth,
                dockToEnd = true,
                onSelect = { option ->
                    val submenu = danmakuSubmenus[option]
                    if (submenu != null) page = submenu
                    else when (option) {
                        "import" -> { onClose(); onImport() }
                        "auto" -> playback.retryAutomatic()
                        "toggle" -> onMute(!muted)
                        "permanent" -> { settings.setDisplay(style.copy(enabled = !style.enabled)); onMute(false) }
                    }
                },
                onDismiss = onClose,
                footer = status,
                notice = playback.error,
                compact = danmakuMenuLayout,
                initialFocusId = returnTo,
                optionIcons = icons,
            )
        }
        DanmakuPage.Lines -> PlaybackPopover(
            stringResource(R.string.danmaku_line),
            settings.apis.map { api ->
                PlaybackOption(api.id, api.name, selected = api.id == currentApi?.id)
            },
            preferredWidth = playbackSettingsSideWidth,
            dockToEnd = true,
            emptyMessage = stringResource(R.string.danmaku_no_api),
            onSelect = { playback.switchApi(it, style.enabled && !muted); backToMenu() },
            onDismiss = ::backToMenu,
            compact = danmakuChoiceLayout,
        )
        DanmakuPage.Modes -> PlaybackPopover(
            stringResource(R.string.danmaku_modes),
            listOf(
                PlaybackOption("scroll", stringResource(R.string.danmaku_scroll), selected = style.scroll),
                PlaybackOption("top", stringResource(R.string.danmaku_top), selected = style.top),
                PlaybackOption("bottom", stringResource(R.string.danmaku_bottom), selected = style.bottom),
            ),
            preferredWidth = playbackSettingsSideWidth,
            dockToEnd = true,
            onSelect = {
                settings.setDisplay(
                    when (it) {
                        "scroll" -> style.copy(scroll = !style.scroll)
                        "top" -> style.copy(top = !style.top)
                        else -> style.copy(bottom = !style.bottom)
                    }
                )
            },
            onDismiss = ::backToMenu,
            compact = danmakuChoiceLayout,
        )
        DanmakuPage.Display -> DanmakuDisplayPanel(settings, ::backToMenu)
        DanmakuPage.Memory -> DanmakuMemoryMenu(settings, playback, style.enabled && !muted, editingRecord?.scope,
            onBack = ::backToMenu, onSearch = {
                fromMemory = true
                editingRecord = it
                page = DanmakuPage.Search
            })
        DanmakuPage.Search -> if (currentApi != null) {
            val record = editingRecord
            val line = settings.apis.firstOrNull { it.id == record?.binding?.apiId } ?: currentApi
            DanmakuSearchPanel(settings, line, playback, record, onBack = {
                if (fromMemory) page = DanmakuPage.Memory else backToMenu()
            }, onSelected = onClose)
        }
    }
}

@Composable
private fun danmakuScopeLabel(scope: DanmakuScope, isEpisode: Boolean): String = stringResource(when (scope) {
    DanmakuScope.Episode -> if (isEpisode) R.string.danmaku_scope_episode else R.string.danmaku_scope_item
    DanmakuScope.Season -> R.string.danmaku_scope_season
    DanmakuScope.Series -> R.string.danmaku_scope_series
})

@Composable
private fun DanmakuMemoryMenu(
    settings: DanmakuSettings, playback: DanmakuPlaybackState, enabled: Boolean, initialScope: DanmakuScope?,
    onBack: () -> Unit, onSearch: (DanmakuRecord?) -> Unit,
) {
    val memory = playback.memory
    val records = memory.records
    val episode = playback.item.kind == EmbyKind.EPISODE
    var selected by remember(memory) { mutableStateOf(initialScope) }
    var pending by remember(memory) { mutableStateOf<String?>(null) }
    var returnTo by remember(memory) { mutableStateOf<String?>(null) }
    val record = records.firstOrNull { it.scope == selected }
    val move = DanmakuScope.entries.firstOrNull { it.name == pending }
    val options = mutableListOf<PlaybackOption>()
    val title: String
    val footer: String
    fun back() {
        when {
            pending != null -> pending = null
            record != null -> {
                returnTo = record.scope.name
                selected = null
            }
            else -> onBack()
        }
    }
    if (record == null) {
        title = stringResource(R.string.danmaku_memory)
        for (entry in records) {
            val label = danmakuScopeLabel(entry.scope, episode)
            options += PlaybackOption(entry.scope.name, "$label · ${entry.binding.title}", entry.binding.source)
        }
        options += PlaybackOption("search", stringResource(R.string.danmaku_search))
        footer = stringResource(if (records.isEmpty()) R.string.danmaku_memory_none else R.string.danmaku_memory_hint)
    } else {
        val label = danmakuScopeLabel(record.scope, episode)
        val anchor = record.anchor
        val binding = record.binding
        val line = settings.apis.firstOrNull { it.id == binding.apiId }?.name
        val mapping = if (anchor.season != null && anchor.episode != null) {
            stringResource(R.string.danmaku_memory_mapping, anchor.season, anchor.episode, binding.episode)
        } else binding.episode
        val offset = record.offset?.let { stringResource(R.string.danmaku_memory_offset, it) }
        val projected = if (anchor.itemId != playback.item.id) anchor.expectedEpisode(playback.item)?.let {
            stringResource(R.string.danmaku_memory_projection, it)
        } else null
        footer = listOfNotNull(line, binding.source, binding.title).filter(String::isNotBlank).joinToString(" · ") +
            "\n" + listOfNotNull(offset, projected, mapping).joinToString(" · ")
        val clear = if (record.scope == DanmakuScope.Episode) {
            stringResource(if (episode) R.string.danmaku_clear_episode else R.string.danmaku_clear_item)
        } else stringResource(R.string.danmaku_memory_clear, label)
        if (pending != null) {
            title = stringResource(when {
                move == null -> R.string.danmaku_memory_confirm_clear
                records.any { it.scope == move && it.anchor != anchor } -> R.string.danmaku_memory_overwrite
                else -> R.string.danmaku_memory_confirm_move
            })
            options += PlaybackOption("cancel", stringResource(R.string.emby_cancel))
            options += PlaybackOption("confirm", if (move == null) clear else
                stringResource(R.string.danmaku_memory_change, danmakuScopeLabel(move, episode)))
        } else {
            title = stringResource(R.string.danmaku_memory) + " · " + label
            options += PlaybackOption("search", stringResource(R.string.danmaku_memory_reselect))
            for (target in memory.scopes) {
                if (memory.canMove(record, target)) {
                    options += PlaybackOption(target.name, stringResource(R.string.danmaku_memory_change,
                        danmakuScopeLabel(target, episode)))
                }
            }
            options += PlaybackOption("clear", clear)
        }
    }
    key(record?.scope, pending) {
        PlaybackPopover(title, options, preferredWidth = playbackSettingsSideWidth, dockToEnd = true,
            compact = CompactPlaybackMenu(isSubmenu = true, submenus = if (record == null)
                records.map { it.scope.name }.toSet() else emptySet()),
            initialFocusId = if (record == null) returnTo else null, footer = footer, onDismiss = ::back,
            onSelect = { id ->
                when {
                    id == "search" -> onSearch(record)
                    id == "cancel" -> back()
                    id == "confirm" && record != null -> {
                        if (move == null) playback.clearMemory(record, enabled)
                        else playback.moveMemory(record, move, enabled)
                        returnTo = move?.name
                        selected = null
                        pending = null
                    }
                    record == null -> selected = records.firstOrNull { it.scope.name == id }?.scope
                    else -> pending = id
                }
            })
    }
}

private sealed interface SearchStep {
    data object Entry : SearchStep
    data class Titles(val api: DanmakuApi, val term: String) : SearchStep
    data class Episodes(val titles: Titles, val anime: DanmakuAnime) : SearchStep
}

@Composable
private fun DanmakuSearchPanel(
    settings: DanmakuSettings, initialApi: DanmakuApi, playback: DanmakuPlaybackState,
    record: DanmakuRecord?, onBack: () -> Unit, onSelected: () -> Unit,
) {
    var api by remember { mutableStateOf(initialApi) }
    val context = LocalContext.current
    var term by remember { mutableStateOf(record?.binding?.keyword ?: playback.query) }
    var memoryScope by remember(playback.memory) { mutableStateOf(record?.scope ?: playback.memory.defaultScope) }
    var editing by remember { mutableStateOf(false) }
    var step by remember { mutableStateOf<SearchStep>(SearchStep.Entry) }
    var results by remember { mutableStateOf(emptyList<DanmakuAnime>()) }
    var episodes by remember { mutableStateOf(emptyList<DanmakuEpisode>()) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    val focus = rememberTvFocus()
    // Reset only for a new search. Waiting for scroll before the result list exists blocks the request.
    val titleScroll = key(revision) { rememberLazyListState() }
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
        if (current is SearchStep.Episodes) { status = null; step = current.titles } else onBack()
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
    DanmakuPanel(::back) {
        val theme = HeyingTheme.colors
        Column(Modifier.imePadding(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                PlaybackPanelIconButton(
                    rememberVectorPainter(Icons.AutoMirrored.Filled.ArrowBack),
                    stringResource(R.string.tv_back),
                    ::back,
                    Modifier.anchor(focus, backToTitles),
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(stringResource(R.string.danmaku_search), fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                    Text(playback.item.displayTitle, fontSize = 13.sp, color = theme.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Spacer(Modifier.fillMaxWidth().height(1.dp).background(theme.hairline))
            val current = step
            if (current is SearchStep.Episodes) {
                Text(current.anime.title, fontSize = 17.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (playback.memory.canShare) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.danmaku_scope), color = theme.muted, fontSize = 14.sp)
                        playback.memory.scopes.forEach { scope ->
                            SettingsActionButton(danmakuScopeLabel(scope, true), { memoryScope = scope },
                                tone = if (scope == memoryScope) SettingsButtonTone.Primary else SettingsButtonTone.Neutral)
                        }
                    }
                    if (memoryScope == DanmakuScope.Series) {
                        Text(stringResource(R.string.danmaku_memory_series_hint), fontSize = 13.sp, color = theme.muted)
                    }
                }
                LazyColumn(
                    Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 260.dp),
                    contentPadding = PaddingValues(vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(episodes.size) { index ->
                        val episode = episodes[index]
                        PlaybackSurfaceRow(
                            onClick = {
                                val selected = current.anime
                                val unique = results.count { it.source == selected.source && it.title == selected.title } == 1
                                val saved = playback.select(current.titles.api, current.titles.term, selected, episode,
                                    memoryScope, episodes, uniqueTitle = unique)
                                val message = when {
                                    saved == null -> context.getString(R.string.danmaku_memory_once)
                                    saved != memoryScope -> context.getString(R.string.danmaku_memory_exact_only)
                                    saved == DanmakuScope.Season -> context.getString(R.string.danmaku_memory_saved,
                                        context.getString(R.string.danmaku_scope_season))
                                    saved == DanmakuScope.Series -> context.getString(R.string.danmaku_memory_saved,
                                        context.getString(R.string.danmaku_scope_series))
                                    playback.item.kind == EmbyKind.EPISODE -> context.getString(R.string.danmaku_memory_exact_saved)
                                    else -> context.getString(R.string.danmaku_memory_movie_saved)
                                }
                                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                                onSelected()
                            },
                            modifier = Modifier.then(if (index == 0) Modifier.anchor(focus, firstEpisode) else Modifier),
                            restingSurface = Color.White.copy(alpha = 0.025f),
                            restingBorder = theme.hairline,
                        ) { lit ->
                            Text(
                                episode.title,
                                Modifier.weight(1f),
                                fontSize = 15.sp,
                                fontWeight = if (lit) FontWeight.SemiBold else FontWeight.Medium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            } else {
                if (!editing && settings.apis.size > 1) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(settings.apis, key = { it.id }) { line ->
                            val selected = api.id == line.id
                            SettingsActionButton(
                                line.name,
                                {
                                    if (api.id != line.id) {
                                        api = line
                                        step = SearchStep.Entry
                                        results = emptyList()
                                        status = null
                                    }
                                },
                                tone = if (selected) SettingsButtonTone.Primary else SettingsButtonTone.Neutral,
                            )
                        }
                    }
                } else if (!editing) Text(api.name, fontSize = 14.sp, color = theme.muted)
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(Modifier.weight(1f)) {
                        RemoteTextField(
                            term,
                            { term = it.take(160) },
                            stringResource(R.string.danmaku_search_keyword),
                            Modifier.anchor(focus, field),
                            hint = playback.query,
                            action = ImeAction.Search,
                            editing = editing,
                            onEdit = { editing = true },
                            onLeave = { editing = false },
                            onSubmit = ::search,
                        )
                    }
                    SettingsActionButton(
                        stringResource(R.string.danmaku_search_submit),
                        { if (!busy) search() },
                        modifier = Modifier.heightIn(min = 48.dp),
                        tone = SettingsButtonTone.Primary,
                    )
                }
                if (!editing && results.isNotEmpty()) {
                    LazyColumn(
                        state = titleScroll,
                        modifier = Modifier.fillMaxWidth().heightIn(max = 206.dp),
                        contentPadding = PaddingValues(vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        items(results) { anime ->
                            val detail = listOf(
                                anime.source,
                                anime.type,
                                if (anime.episodeCount > 0) stringResource(R.string.danmaku_episode_count, anime.episodeCount) else "",
                            ).filter(String::isNotBlank).joinToString(" · ")
                            PlaybackSurfaceRow(
                                onClick = { (step as? SearchStep.Titles)?.let { step = SearchStep.Episodes(it, anime) } },
                                restingSurface = Color.White.copy(alpha = 0.025f),
                                restingBorder = theme.hairline,
                            ) { lit ->
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        anime.title,
                                        fontSize = 15.sp,
                                        fontWeight = if (lit) FontWeight.SemiBold else FontWeight.Medium,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (detail.isNotEmpty()) {
                                        Text(
                                            detail,
                                            fontSize = 13.sp,
                                            color = if (lit) theme.onSurface.copy(alpha = 0.78f) else theme.muted,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            val message = if (busy) stringResource(R.string.danmaku_loading) else status
            message?.let { Text(it, fontSize = 13.sp, color = theme.muted) }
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

private val danmakuDisplayGroups = listOf(
    R.string.danmaku_display_group_appearance to listOf(
        DanmakuDisplayControl.Font,
        DanmakuDisplayControl.Outline,
        DanmakuDisplayControl.Opacity,
    ),
    R.string.danmaku_display_group_layout to listOf(
        DanmakuDisplayControl.Area,
        DanmakuDisplayControl.Density,
    ),
    R.string.danmaku_display_group_timing to listOf(
        DanmakuDisplayControl.Speed,
        DanmakuDisplayControl.Offset,
    ),
)

@Composable
private fun DanmakuDisplayPanel(settings: DanmakuSettings, onClose: () -> Unit) {
    DanmakuPanel(onClose, side = true) {
        val theme = HeyingTheme.colors
        val rows = remember { danmakuDisplayGroups.flatMap { it.second } }
        val requesters = remember { List(rows.size) { FocusRequester() } }
        val back = remember { FocusRequester() }
        val reset = remember { FocusRequester() }
        val scroll = rememberScrollState()

        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            PlaybackPanelIconButton(
                rememberVectorPainter(Icons.AutoMirrored.Filled.ArrowBack),
                stringResource(R.string.tv_back),
                onClose,
                Modifier.focusRequester(back)
                    .focusProperties {
                        up = FocusRequester.Cancel
                        down = requesters.first()
                        left = FocusRequester.Cancel
                        right = FocusRequester.Cancel
                    },
            )
            Text(stringResource(R.string.danmaku_display), Modifier.weight(1f), fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
        }
        Text(stringResource(R.string.danmaku_display_remote_hint), color = theme.muted, fontSize = 13.sp)
        Spacer(Modifier.fillMaxWidth().height(1.dp).background(theme.hairline))
        Column(
            Modifier.weight(1f, fill = false).fillMaxWidth()
                .verticalScroll(scroll)
                .padding(top = 4.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            var flatIndex = 0
            danmakuDisplayGroups.forEachIndexed { groupIndex, (headerRes, controls) ->
                PlaybackMenuGroupHeader(
                    stringResource(headerRes),
                    topSpacing = if (groupIndex == 0) 2.dp else 10.dp,
                )
                controls.forEach { stepper ->
                    val index = flatIndex++
                    DanmakuSettingRow(
                        stepper,
                        settings,
                        Modifier
                            .focusRequester(requesters[index])
                            .focusProperties {
                                up = requesters.getOrNull(index - 1) ?: back
                                down = requesters.getOrNull(index + 1) ?: reset
                            },
                    )
                }
            }
        }
        Spacer(Modifier.fillMaxWidth().height(1.dp).background(theme.hairline))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            SettingsActionButton(
                stringResource(R.string.danmaku_defaults),
                {
                    val current = settings.style
                    settings.setDisplay(DanmakuStyle(enabled = current.enabled, scroll = current.scroll, top = current.top, bottom = current.bottom))
                },
                Modifier.focusRequester(reset).focusProperties {
                    up = requesters.last()
                    down = FocusRequester.Cancel
                    left = FocusRequester.Cancel
                    right = FocusRequester.Cancel
                },
                tone = SettingsButtonTone.Neutral,
            )
        }

        LaunchedEffect(Unit) { requesters.first().requestFocus() }
    }
}

@Composable
internal fun DanmakuPanel(onClose: () -> Unit, side: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    val input = LocalTvInput.current
    val theme = HeyingTheme.colors
    val close by rememberUpdatedState(onClose)
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val window = (LocalView.current.parent as DialogWindowProvider).window
        SideEffect { window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND) }
        Box(Modifier.fillMaxSize().observeInput(input)) {
            Box(Modifier.matchParentSize().pointerInput(Unit) { detectTapGestures(onTap = { close() }) })
            Column(
                Modifier.align(if (side) Alignment.CenterEnd else Alignment.Center)
                    .padding(horizontal = playbackSideInset, vertical = 18.dp)
                    .width(if (side) playbackSettingsSideWidth else 520.dp)
                    .clip(playbackMenuShape)
                    .background(theme.panelSurface)
                    .border(1.dp, theme.panelBorder, playbackMenuShape)
                    .pointerInput(Unit) { detectTapGestures(onTap = {}) }
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                content = content,
            )
        }
    }
}

@Composable
private fun DanmakuSettingRow(stepper: DanmakuDisplayControl, settings: DanmakuSettings, modifier: Modifier) {
    val value = stepper.get(settings.style)
    TvSettingStepper(stringResource(stepper.label), stepper.format(value), value > stepper.min, value < stepper.max, modifier) {
        settings.setDisplay(stepper.adjust(settings.style, it))
    }
}
