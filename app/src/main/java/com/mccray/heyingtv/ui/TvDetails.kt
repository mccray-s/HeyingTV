package com.mccray.heyingtv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.Text
import com.mccray.heyingtv.AppendPhase
import com.mccray.heyingtv.DetailPage
import com.mccray.heyingtv.EmbyClient
import com.mccray.heyingtv.EmbyItem
import com.mccray.heyingtv.EmbyKind
import com.mccray.heyingtv.EmbyRoute
import com.mccray.heyingtv.EmbyViewModel
import com.mccray.heyingtv.LoadPhase
import com.mccray.heyingtv.R
import com.mccray.heyingtv.VideoVersions
import kotlinx.coroutines.launch

private const val Hero = "details:hero"
private const val Seasons = "details:seasons"
private const val Episodes = "details:episodes"
private const val Cast = "details:cast"
private const val Similar = "details:similar"
private val backAnchor = control(Hero, "back")
private val playAnchor = control(Hero, "play")
private val versionAnchor = control(Hero, "version")
private val favoriteAnchor = control(Hero, "favorite")
private val episodeRetry = control(Episodes, "retry")
private val episodeMore = control(Episodes, "more")
private val detailRetry = control(Hero, "retry")

@Composable
internal fun DetailsScreen(client: EmbyClient, route: EmbyRoute.Details, model: EmbyViewModel,
    canFocus: Boolean, onBack: () -> Unit) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val data = route.page
    val item = data.item
    val target = data.playItem
    val versions = data.videoVersions?.takeIf { it.itemId == target?.id && it.options.size >= 2 }
    var menuItem by rememberSaveable { mutableStateOf<String?>(null) }
    val menu = menuItem != null && menuItem == versions?.itemId
    val focus = rememberTvFocus { route.focusAnchor = it }
    val list = rememberLazyListState()
    val seasons = rememberLazyListState()
    val episodes = key(data.seasonId) { rememberLazyListState() }
    val similar = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val input = LocalTvInput.current
    val entryActivity = remember { input.activity }
    var initialPlay by rememberSaveable { mutableStateOf(route.focusAnchor == null && target == null) }
    val sections = remember(data) {
        buildList {
            add(Hero)
            if (data.seasons.isNotEmpty()) add(Seasons)
            if (item.kind == EmbyKind.SERIES) add(Episodes)
            if (data.cast.isNotEmpty()) add(Cast)
            if (data.similar.isNotEmpty()) add(Similar)
        }
    }
    val latest by rememberUpdatedState(data)
    val latestSections by rememberUpdatedState(sections)
    val currentEpisodes by rememberUpdatedState(episodes)
    val controlsEnabled = canFocus && !menu

    fun safe(data: DetailPage) = if (data.playItem == null) favoriteAnchor else playAnchor
    fun activate(anchor: FocusAnchor, action: () -> Unit) { route.focusAnchor = anchor; action() }
    @Composable fun modifier(anchor: FocusAnchor) = Modifier.anchor(focus, anchor).focusProperties { this.canFocus = controlsEnabled }
    fun upper(modifier: Modifier) = modifier.upTo { focus.requester(backAnchor)?.requestFocus() ?: false }

    LaunchedEffect(menuItem, versions?.itemId) {
        if (menuItem != null && !menu) { route.focusAnchor = safe(latest); menuItem = null }
    }
    LaunchedEffect(target?.id, canFocus) {
        if (initialPlay && target != null) {
            initialPlay = false
            if (canFocus && input.remote && input.activity == entryActivity) focus.request(playAnchor)
        }
    }
    RestoreTvFocus(focus, controlsEnabled, route.key to menuItem) {
        val saved = route.focusAnchor ?: safe(latest)
        if (saved.itemId != null) {
            val (rows, rowState) = when (saved.sectionId) {
                Seasons -> latest.seasons to seasons
                Episodes -> latest.episodes to currentEpisodes
                Similar -> latest.similar to similar
                else -> emptyList<EmbyItem>() to seasons
            }
            val index = nearestIndex(rows.map { it.id }, saved)
            val section = latestSections.indexOf(saved.sectionId)
            if (index != null && section >= 0) {
                list.reveal(section)
                rowState.reveal(index)
                mediaAnchor(saved.sectionId, rows[index].id, index)
            } else { list.reveal(0); safe(latest) }
        } else when (saved) {
            backAnchor -> backAnchor
            episodeRetry, episodeMore -> {
                val section = latestSections.indexOf(Episodes)
                val hasAction = if (saved == episodeRetry) latest.episodesInitial == LoadPhase.Failed
                    else latest.episodesAppend == AppendPhase.Failed
                if (section >= 0 && hasAction) { list.reveal(section); saved }
                else { list.reveal(0); safe(latest) }
            }
            else -> {
                list.reveal(0)
                when (saved) {
                    versionAnchor -> if (versions != null) saved else safe(latest)
                    playAnchor -> safe(latest)
                    detailRetry -> if (latest.detailError != null) saved else safe(latest)
                    favoriteAnchor -> saved
                    else -> safe(latest)
                }
            }
        }
    }

    LaunchedEffect(episodes, controlsEnabled) {
        if (controlsEnabled) snapshotFlow {
            val p = latest
            val last = episodes.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
            p.episodesAppend == AppendPhase.Idle && p.episodes.isNotEmpty() && last >= 0 && last >= p.episodes.size - 7
        }.collect { if (it) model.loadMore() }
    }

    val heroHeight = (maxHeight * .84f).coerceIn(390.dp, 590.dp)
    LazyColumn(state = list, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 44.dp)) {
        itemsIndexed(sections, key = { _, s -> s }) { _, section ->
            when (section) {
                Hero -> Box(Modifier.fillMaxWidth().height(heroHeight)) {
                    Artwork(client, item.backdrop ?: item.thumb, 1280, Modifier.fillMaxSize())
                    Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(TvColors.background.copy(alpha = .95f),
                        TvColors.background.copy(alpha = .36f), Color.Transparent))))
                    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, TvColors.background))))
                    Column(Modifier.align(Alignment.BottomStart).fillMaxWidth(.74f).padding(start = TvSafe, bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (item.logo == null) DetailTitle(item.title)
                        else Artwork(client, item.logo, 480, Modifier.widthIn(max = 360.dp).fillMaxWidth().height(76.dp),
                            ContentScale.Fit, Alignment.CenterStart) {
                            DetailTitle(item.title)
                        }
                        val metadata = listOfNotNull(item.genres.take(2).joinToString(" / ").ifEmpty { null }, data.officialRating,
                            item.year?.toString(), item.rating?.let { "★ ${rating(it)}" }).joinToString(" · ")
                        if (metadata.isNotEmpty()) Text(metadata, color = TvMuted, fontSize = 16.sp)
                        item.overview?.takeIf { it.isNotBlank() }?.let { Text(it, maxLines = 3, fontSize = 16.sp,
                            lineHeight = 22.sp, overflow = TextOverflow.Ellipsis) }
                        if (target != null) {
                            if (target.id != item.id) {
                                val episode = listOfNotNull(episodeLabel(target), target.title).joinToString(" · ")
                                Text(stringResource(R.string.tv_detail_next, episode), color = TvMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            val source = data.videoVersions?.takeIf { it.itemId == target.id }
                            val badges = source?.selectedId?.let { id -> source.options.firstOrNull { it.id == id } }?.sourceBadges
                                ?: source?.options?.singleOrNull()?.takeIf { source.selectedId == null }?.sourceBadges.orEmpty()
                            val facts = listOfNotNull(target.durationMs.takeIf { it > 0 }?.let { clock(it) },
                                badges.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.tv_detail_source, it.joinToString(" / ")) })
                            if (facts.isNotEmpty()) Text(facts.joinToString(" · "), color = TvMuted)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (target != null) Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                DetailPlayButton(target, upper(modifier(playAnchor))) {
                                    activate(playAnchor) { model.select(target) }
                                }
                                if (versions != null) Box {
                                    NavIcon(Icons.Default.ArrowDropDown, stringResource(R.string.tv_detail_versions),
                                        { activate(versionAnchor) { menuItem = versions.itemId } }, upper(modifier(versionAnchor)))
                                    if (menu) VersionPopup(versions, { menuItem = null }) { id -> model.selectVideoVersion(id); menuItem = null }
                                }
                            }
                            Action(stringResource(when { data.favoriteBusy -> R.string.tv_detail_saving
                                item.favorite -> R.string.tv_detail_saved; else -> R.string.tv_detail_favorite }),
                                { activate(favoriteAnchor, model::toggleFavorite) }, upper(modifier(favoriteAnchor)), selected = item.favorite)
                            if (model.versionUnavailable && versions == null && data.videoVersions?.selectedId != null) {
                                Action(stringResource(R.string.tv_detail_auto), { model.selectVideoVersion(null) })
                            }
                        }
                        data.favoriteError?.let { Text(it, color = TvColors.error, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        model.error?.let { Text(it, color = TvColors.error, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                        data.detailError?.let {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Action(stringResource(R.string.emby_retry), { activate(detailRetry, model::refresh) }, upper(modifier(detailRetry)))
                                Text(it, color = TvMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
                Seasons -> Column {
                    SectionTitle(stringResource(R.string.tv_detail_seasons))
                    LazyRow(state = seasons, modifier = Modifier.focusGroup().onPreviewKeyEvent { event ->
                        if (event.key == Key.DirectionDown && latest.episodes.isNotEmpty()) {
                            if (event.type == KeyEventType.KeyDown) scope.launch {
                                val sectionIndex = latestSections.indexOf(Episodes)
                                if (sectionIndex >= 0) {
                                    list.reveal(sectionIndex)
                                    currentEpisodes.reveal(0)
                                    latest.episodes.firstOrNull()?.let { focus.request(mediaAnchor(Episodes, it.id, 0)) }
                                }
                            }
                            true
                        } else false
                    }, contentPadding = PaddingValues(horizontal = TvSafe), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        itemsIndexed(data.seasons, key = { _, season -> season.id }) { index, season ->
                            val anchor = mediaAnchor(Seasons, season.id, index)
                            Action(season.title, { activate(anchor) { model.selectSeason(season.id) } },
                                modifier(anchor).horizontalBoundary(index == 0, index == data.seasons.lastIndex), selected = season.id == data.seasonId)
                        }
                    }
                }
                Episodes -> Column {
                    SectionTitle(stringResource(R.string.tv_detail_episodes))
                    if (data.episodes.isNotEmpty()) EpisodeShelf(client, data, episodes, focus, controlsEnabled) { media, index ->
                        activate(mediaAnchor(Episodes, media.id, index)) { model.select(media) }
                    }
                    when (data.episodesInitial) {
                        LoadPhase.Loading, LoadPhase.Unsubmitted -> TvStatus(stringResource(R.string.tv_detail_episodes_loading))
                        LoadPhase.Failed -> TvStatus(data.episodesInitialError ?: stringResource(R.string.tv_detail_episodes_empty)) {
                            Action(stringResource(R.string.emby_retry), { activate(episodeRetry, model::retryEpisodes) }, modifier(episodeRetry))
                        }
                        LoadPhase.Ready -> if (data.episodes.isEmpty()) TvStatus(stringResource(R.string.tv_detail_episodes_empty))
                    }
                    when (data.episodesAppend) {
                        AppendPhase.Loading -> TvStatus(stringResource(R.string.tv_detail_loading_more))
                        AppendPhase.Failed -> TvStatus(data.episodesPageError.orEmpty()) {
                            Action(stringResource(R.string.tv_browse_retry_more), { activate(episodeMore, model::retryMore) }, modifier(episodeMore))
                        }
                        else -> Unit
                    }
                }
                Cast -> Column {
                    SectionTitle(stringResource(R.string.tv_detail_cast))
                    LazyRow(contentPadding = PaddingValues(horizontal = TvSafe), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                        itemsIndexed(data.cast, key = { _, person -> person.id }) { _, person ->
                            Column(Modifier.width(114.dp), horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                if (person.portrait != null) Artwork(client, person.portrait, 192, Modifier.size(76.dp).clip(CircleShape))
                                Text(person.name, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                                person.role?.let { Text(it, fontSize = 14.sp, color = TvMuted, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                            }
                        }
                    }
                }
                Similar -> Column {
                    SectionTitle(stringResource(R.string.tv_detail_similar))
                    LazyRow(state = similar, modifier = Modifier.focusGroup(), contentPadding = PaddingValues(horizontal = TvSafe, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                        itemsIndexed(data.similar, key = { _, related -> related.id }) { index, related ->
                            val anchor = mediaAnchor(Similar, related.id, index)
                            MediaTile(client, related, modifier(anchor).width(142.dp)
                                .horizontalBoundary(index == 0, index == data.similar.lastIndex)) {
                                activate(anchor) { model.openEntry(related) }
                            }
                        }
                    }
                }
            }
        }
    }
    Box(Modifier.align(Alignment.TopCenter).fillMaxWidth().height(98.dp).background(
        Brush.verticalGradient(listOf(Color.Black.copy(alpha = .82f), Color.Transparent))))
    BackIcon(onBack, modifier(backAnchor).align(Alignment.TopStart).padding(start = TvSafe, top = 8.dp))
}

@Composable private fun DetailTitle(title: String) = Text(title, Modifier.fillMaxWidth(), fontSize = 34.sp,
    lineHeight = 38.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)

@Composable private fun SectionTitle(title: String) = Text(title, Modifier.padding(start = TvSafe, top = 18.dp, bottom = 12.dp), fontSize = 22.sp)

@Composable
private fun EpisodeShelf(client: EmbyClient, data: DetailPage, row: LazyListState, focus: TvFocus,
    canFocus: Boolean, onPlay: (EmbyItem, Int) -> Unit) {
    LazyRow(state = row, modifier = Modifier.focusGroup(), contentPadding = PaddingValues(horizontal = TvSafe, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(18.dp)) {
        itemsIndexed(data.episodes, key = { _, episode -> episode.id }) { index, episode ->
            MediaTile(client, episode, Modifier.width(240.dp).anchor(focus, mediaAnchor(Episodes, episode.id, index))
                .focusProperties { this.canFocus = canFocus }.horizontalBoundary(index == 0, index == data.episodes.lastIndex),
                wide = true, episode = true) { onPlay(episode, index) }
        }
    }
}

@Composable
private fun VersionPopup(versions: VideoVersions, close: () -> Unit, choose: (String?) -> Unit) {
    val focus = rememberTvFocus()
    val input = LocalTvInput.current
    val row = rememberLazyListState()
    val options = listOf(null) + versions.options
    val initial = options.indexOfFirst { it?.id == versions.selectedId }.coerceAtLeast(0)
    val gap = with(LocalDensity.current) { 6.dp.roundToPx() }
    val position = remember(gap) { VersionPlacement(gap) }
    Popup(position, onDismissRequest = close, properties = PopupProperties(focusable = true)) {
        LazyColumn(state = row, modifier = Modifier.observeInput(input).width(350.dp).heightIn(max = 340.dp)
            .clip(RoundedCornerShape(11.dp)).background(TvColors.surface), contentPadding = PaddingValues(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            itemsIndexed(options, key = { _, version -> version?.id ?: "automatic" }) { index, version ->
                val selected = version?.id == versions.selectedId
                val label = version?.label ?: stringResource(R.string.tv_detail_auto)
                TvTarget({ choose(version?.id) }, Modifier.fillMaxWidth().anchor(focus,
                    mediaAnchor("version-menu", version?.id ?: "automatic", index)), selected = selected) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(label, Modifier.weight(1f), fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (selected) Text("✓")
                    }
                }
            }
        }
        LaunchedEffect(Unit) {
            row.reveal(initial)
            focus.request(mediaAnchor("version-menu", options[initial]?.id ?: "automatic", initial))
        }
    }
}

private class VersionPlacement(private val gap: Int) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection,
        popupContentSize: IntSize): IntOffset {
        val x = anchorBounds.right - popupContentSize.width
        val below = anchorBounds.bottom + gap
        val above = anchorBounds.top - gap - popupContentSize.height
        val y = if (below + popupContentSize.height <= windowSize.height || above < 0 &&
            windowSize.height - below >= anchorBounds.top) below else above
        return IntOffset(x.coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0)),
            y.coerceIn(0, (windowSize.height - popupContentSize.height).coerceAtLeast(0)))
    }
}

@Composable
private fun DetailPlayButton(item: EmbyItem, modifier: Modifier, onClick: () -> Unit) {
    val resumeAt = item.positionMs.takeIf { it > 0 && !item.played }
    val duration = item.durationMs
    val watched = resumeAt?.takeIf { duration > 0 }?.coerceAtMost(duration)
    val progress = watched?.let { (it.toDouble() / duration).toFloat() }
    val label = when {
        resumeAt == null -> stringResource(R.string.tv_detail_play)
        watched != null -> stringResource(R.string.tv_detail_resume_remaining, clock(duration - watched))
        else -> stringResource(R.string.tv_detail_resume_elapsed, clock(resumeAt))
    }
    val description = watched?.let { stringResource(R.string.tv_progress, clock(it), clock(duration)) }
    TvTarget(onClick, modifier.then(if (description == null) Modifier else Modifier.semantics {
        stateDescription = description
    }), primary = true) {
        Box(contentAlignment = Alignment.CenterStart) {
            if (progress != null) {
                Box(Modifier.matchParentSize(), contentAlignment = Alignment.CenterStart) {
                    Spacer(Modifier.fillMaxWidth(progress).fillMaxHeight()
                        .background(LocalContentColor.current.copy(alpha = .20f)))
                }
            }
            Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.PlayArrow, null, Modifier.size(22.dp))
                Text(label, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
