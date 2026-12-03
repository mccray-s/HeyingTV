package com.mccray.heyingtv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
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
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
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
import androidx.tv.material3.LocalTextStyle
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
private val DetailActionShape = RoundedCornerShape(11.dp)

@Composable
internal fun DetailsScreen(client: EmbyClient, route: EmbyRoute.Details, model: EmbyViewModel,
    canFocus: Boolean, onBack: () -> Unit) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val theme = HeyingTheme.colors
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

    val heroHeight = (maxHeight * .86f).coerceIn(400.dp, 590.dp)
    val heroHorizontal = remember(theme.background) {
        Brush.horizontalGradient(
            0f to theme.background.copy(alpha = 0.96f),
            0.40f to theme.background.copy(alpha = 0.74f),
            0.66f to theme.background.copy(alpha = 0.24f),
            1f to Color.Transparent,
        )
    }
    val heroVertical = remember(theme.background) {
        Brush.verticalGradient(
            0f to Color.Transparent,
            0.52f to theme.background.copy(alpha = 0.24f),
            0.84f to theme.background.copy(alpha = 0.82f),
            1f to theme.background,
        )
    }
    val topHeaderScrim = remember(theme.scrimTop) {
        Brush.verticalGradient(
            0f to theme.scrimTop.copy(alpha = 0.76f),
            0.55f to theme.scrimTop.copy(alpha = 0.26f),
            1f to Color.Transparent,
        )
    }

    LazyColumn(
        state = list,
        modifier = Modifier.fillMaxSize().background(theme.background),
        contentPadding = PaddingValues(bottom = 48.dp),
    ) {
        itemsIndexed(sections, key = { _, s -> s }) { _, section ->
            when (section) {
                Hero -> Box(Modifier.fillMaxWidth().height(heroHeight)) {
                    val ambientStage = theme.ambientStage
                    val ambientPrimary = theme.ambientPrimary
                    val fallbackBg = theme.background
                    Artwork(client, item.backdrop ?: item.thumb, 1280, Modifier.fillMaxSize()) {
                        Spacer(Modifier.fillMaxSize().drawWithCache {
                            val glow = Brush.radialGradient(
                                colors = listOf(ambientStage.copy(alpha = 0.65f), ambientPrimary.copy(alpha = 0.08f), fallbackBg),
                                center = Offset(size.width * 0.75f, size.height * 0.25f),
                                radius = size.width * 0.82f,
                            )
                            onDrawBehind { drawRect(glow) }
                        })
                    }
                    Box(Modifier.fillMaxSize().background(heroHorizontal))
                    Box(Modifier.fillMaxSize().background(heroVertical))

                    Column(
                        Modifier.align(Alignment.BottomStart)
                            .fillMaxWidth(.68f)
                            .widthIn(max = 640.dp)
                            .padding(start = TvSafe, end = 24.dp, bottom = 26.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        // 1. Hero Title / Logo
                        if (item.logo == null) DetailTitle(item.title)
                        else Artwork(
                            client, item.logo, 480,
                            Modifier.widthIn(max = 380.dp).fillMaxWidth().height(78.dp),
                            ContentScale.Fit, Alignment.CenterStart, showPlaceholder = false,
                        ) {
                            DetailTitle(item.title)
                        }

                        // 2. Structured Metadata Row (Rating / Year / Official Rating / Duration / Genres)
                        val durationLabel = target?.durationMs?.takeIf { it > 0 }?.let { clock(it) }
                        val genresLabel = item.genres.take(3).joinToString(" · ").ifEmpty { null }
                        val hasMeta = item.rating != null || item.year != null || data.officialRating != null ||
                            durationLabel != null || genresLabel != null
                        if (hasMeta) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                item.rating?.let { score ->
                                    Box(
                                        Modifier.clip(RoundedCornerShape(6.dp))
                                            .background(theme.ratingRibbonBg)
                                            .padding(horizontal = 8.dp, vertical = 3.dp),
                                    ) {
                                        Text(
                                            "★ ${rating(score)}",
                                            color = theme.ratingRibbonText,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                                        )
                                    }
                                }
                                data.officialRating?.let { cert ->
                                    Box(
                                        Modifier.clip(RoundedCornerShape(6.dp))
                                            .background(theme.panelSurface.copy(alpha = 0.78f))
                                            .border(1.dp, theme.panelBorder, RoundedCornerShape(6.dp))
                                            .padding(horizontal = 8.dp, vertical = 3.dp),
                                    ) {
                                        Text(cert, color = theme.onSurface.copy(alpha = 0.90f), fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                    }
                                }
                                val inlineMeta = listOfNotNull(item.year?.toString(), durationLabel, genresLabel).joinToString("  ·  ")
                                if (inlineMeta.isNotEmpty()) {
                                    Text(
                                        inlineMeta,
                                        color = theme.muted,
                                        fontSize = 15.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                                    )
                                }
                            }
                        }

                        // 3. Technical Source Badges (distinct from device output)
                        if (target != null) {
                            val source = data.videoVersions?.takeIf { it.itemId == target.id }
                            val badges = source?.selectedId?.let { id -> source.options.firstOrNull { it.id == id } }?.sourceBadges
                                ?: source?.options?.singleOrNull()?.takeIf { source.selectedId == null }?.sourceBadges.orEmpty()
                            if (badges.isNotEmpty()) {
                                val sourceSummary = stringResource(R.string.tv_detail_source, badges.joinToString(" / "))
                                Row(
                                    Modifier.semantics(mergeDescendants = true) { contentDescription = sourceSummary },
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    badges.take(5).forEach { badge ->
                                        Box(
                                            Modifier.clip(RoundedCornerShape(6.dp))
                                                .background(theme.panelSurface.copy(alpha = 0.76f))
                                                .border(1.dp, theme.panelBorder, RoundedCornerShape(6.dp))
                                                .padding(horizontal = 8.dp, vertical = 3.dp),
                                        ) {
                                            Text(
                                                badge,
                                                color = theme.onSurface.copy(alpha = 0.86f),
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // 4. Synopsis / Overview
                        item.overview?.takeIf { it.isNotBlank() }?.let { overview ->
                            Text(
                                overview,
                                Modifier.widthIn(max = 580.dp),
                                color = theme.onSurface.copy(alpha = 0.86f),
                                maxLines = 3,
                                fontSize = 15.sp,
                                lineHeight = 22.sp,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        // 5. Up-Next Episode Cue (Series)
                        if (target != null && target.id != item.id) {
                            val episode = listOfNotNull(episodeLabel(target), target.title).joinToString(" · ")
                            Row(
                                Modifier.clip(RoundedCornerShape(8.dp))
                                    .background(theme.panelSurface.copy(alpha = 0.80f))
                                    .border(1.dp, theme.panelBorder, RoundedCornerShape(8.dp))
                                    .padding(horizontal = 11.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Box(Modifier.size(7.dp).clip(CircleShape).background(theme.primary))
                                Text(
                                    stringResource(R.string.tv_detail_next, episode),
                                    color = theme.onSurface.copy(alpha = 0.92f),
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }

                        // 6. Primary Action Bar
                        Row(
                            Modifier.padding(top = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (target != null) {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    DetailPlayButton(target, upper(modifier(playAnchor))) {
                                        activate(playAnchor) { model.select(target) }
                                    }
                                    if (versions != null) Box {
                                        DetailVersionButton(
                                            modifier = upper(modifier(versionAnchor)),
                                            onClick = { activate(versionAnchor) { menuItem = versions.itemId } },
                                        )
                                        if (menu) VersionPopup(versions, { menuItem = null }) { id ->
                                            model.selectVideoVersion(id)
                                            menuItem = null
                                        }
                                    }
                                }
                            } else if (item.kind == EmbyKind.SERIES &&
                                (data.episodesInitial == LoadPhase.Loading || data.episodesInitial == LoadPhase.Unsubmitted)
                            ) {
                                val pulse = rememberLoadingPulse()
                                Box(
                                    Modifier.width(126.dp).height(50.dp)
                                        .graphicsLayer { alpha = pulse.value }
                                        .clip(DetailActionShape)
                                        .background(theme.skeletonHighlight.copy(alpha = 0.55f))
                                )
                            }
                            DetailFavoriteButton(
                                saved = item.favorite,
                                busy = data.favoriteBusy,
                                modifier = upper(modifier(favoriteAnchor)),
                                onClick = { activate(favoriteAnchor, model::toggleFavorite) },
                            )
                            if (model.versionUnavailable && versions == null && data.videoVersions?.selectedId != null) {
                                Action(stringResource(R.string.tv_detail_auto), { model.selectVideoVersion(null) })
                            }
                        }

                        data.favoriteError?.let { Text(it, color = theme.error, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        model.error?.let { Text(it, color = theme.error, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                        data.detailError?.let {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Action(stringResource(R.string.emby_retry), { activate(detailRetry, model::refresh) }, upper(modifier(detailRetry)))
                                Text(it, color = theme.muted, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
                    }, contentPadding = PaddingValues(horizontal = TvSafe), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        itemsIndexed(data.seasons, key = { _, season -> season.id }) { index, season ->
                            val anchor = mediaAnchor(Seasons, season.id, index)
                            val isSelected = season.id == data.seasonId
                            TvTarget(
                                onClick = { activate(anchor) { model.selectSeason(season.id) } },
                                modifier = modifier(anchor).horizontalBoundary(index == 0, index == data.seasons.lastIndex),
                                selected = isSelected,
                                scaleOnFocus = false,
                                containerColor = if (isSelected) theme.primary.copy(alpha = 0.14f) else theme.panelSurface,
                            ) {
                                Box(
                                    Modifier.border(
                                        1.dp,
                                        if (isSelected) LocalContentColor.current.copy(alpha = 0.38f)
                                        else theme.panelBorder,
                                        RoundedCornerShape(9.dp),
                                    ).padding(horizontal = 18.dp, vertical = 10.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        season.title,
                                        fontSize = 15.sp,
                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                    )
                                }
                            }
                        }
                    }
                }
                Episodes -> Column {
                    SectionTitle(stringResource(R.string.tv_detail_episodes))
                    if (data.episodes.isNotEmpty()) EpisodeShelf(client, data, episodes, focus, controlsEnabled) { media, index ->
                        activate(mediaAnchor(Episodes, media.id, index)) { model.select(media) }
                    }
                    when (data.episodesInitial) {
                        LoadPhase.Loading, LoadPhase.Unsubmitted -> TvShelfSkeleton(wide = true, count = 4)
                        LoadPhase.Failed -> TvStatus(data.episodesInitialError ?: stringResource(R.string.tv_detail_episodes_empty)) {
                            Action(stringResource(R.string.emby_retry), { activate(episodeRetry, model::retryEpisodes) }, modifier(episodeRetry))
                        }
                        LoadPhase.Ready -> if (data.episodes.isEmpty()) TvStatus(stringResource(R.string.tv_detail_episodes_empty))
                    }
                    when (data.episodesAppend) {
                        AppendPhase.Loading -> TvLoadingInline(stringResource(R.string.tv_detail_loading_more))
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
                            Column(
                                Modifier.width(114.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Box(
                                    Modifier.size(76.dp).clip(CircleShape)
                                        .background(theme.panelSurface)
                                        .border(1.dp, theme.panelBorder, CircleShape),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Artwork(client, person.portrait, 192, Modifier.fillMaxSize()) {
                                        Text(
                                            person.name.take(1),
                                            color = theme.muted,
                                            fontSize = 24.sp,
                                            fontWeight = FontWeight.Medium,
                                        )
                                    }
                                }
                                Text(
                                    person.name,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center,
                                )
                                person.role?.let {
                                    Text(it, fontSize = 13.sp, color = theme.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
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
    Box(Modifier.align(Alignment.TopCenter).fillMaxWidth().height(92.dp).background(topHeaderScrim))
    BackIcon(onBack, modifier(backAnchor).align(Alignment.TopStart).padding(start = TvSafe, top = 8.dp), focusCircle = true)
}

@Composable
private fun DetailTitle(title: String) = Text(
    title,
    Modifier.fillMaxWidth(),
    fontSize = 36.sp,
    lineHeight = 42.sp,
    fontWeight = FontWeight.Bold,
    letterSpacing = (-0.3).sp,
    maxLines = 2,
    overflow = TextOverflow.Ellipsis,
)

@Composable
private fun SectionTitle(title: String) {
    val theme = HeyingTheme.colors
    Row(
        Modifier.fillMaxWidth().padding(start = TvSafe, end = TvSafe, top = 22.dp, bottom = 12.dp)
            .semantics { heading() },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.width(3.dp).height(18.dp).clip(CircleShape).background(theme.primary))
        Text(title, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.weight(1f).height(1.dp).background(theme.hairline))
    }
}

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
    val theme = HeyingTheme.colors
    val focus = rememberTvFocus()
    val input = LocalTvInput.current
    val row = rememberLazyListState()
    val options = listOf(null) + versions.options
    val initial = options.indexOfFirst { it?.id == versions.selectedId }.coerceAtLeast(0)
    val gap = with(LocalDensity.current) { 6.dp.roundToPx() }
    val position = remember(gap) { VersionPlacement(gap) }
    val shape = RoundedCornerShape(12.dp)
    Popup(position, onDismissRequest = close, properties = PopupProperties(focusable = true)) {
        LazyColumn(
            state = row,
            modifier = Modifier.observeInput(input).width(356.dp).heightIn(max = 340.dp)
                .clip(shape)
                .background(theme.panelSurface)
                .border(1.dp, theme.panelBorder, shape),
            contentPadding = PaddingValues(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            itemsIndexed(options, key = { _, version -> version?.id ?: "automatic" }) { index, version ->
                val selected = version?.id == versions.selectedId
                val label = version?.label ?: stringResource(R.string.tv_detail_auto)
                TvTarget(
                    { choose(version?.id) },
                    Modifier.fillMaxWidth().anchor(focus, mediaAnchor("version-menu", version?.id ?: "automatic", index)),
                    selected = selected,
                    scaleOnFocus = false,
                    containerColor = if (selected) theme.primary.copy(alpha = 0.12f) else Color.Transparent,
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(label, Modifier.weight(1f), fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (selected) Icon(Icons.Default.Check, contentDescription = null, Modifier.size(18.dp))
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
    TvTarget(
        onClick,
        modifier.clip(DetailActionShape).then(if (description == null) Modifier else Modifier.semantics {
            stateDescription = description
        }),
        primary = true,
        scaleOnFocus = false,
    ) {
        Box(contentAlignment = Alignment.CenterStart) {
            if (progress != null) {
                Box(Modifier.matchParentSize(), contentAlignment = Alignment.BottomStart) {
                    Spacer(Modifier.fillMaxWidth(progress).fillMaxHeight()
                        .background(LocalContentColor.current.copy(alpha = .14f)))
                    Spacer(Modifier.fillMaxWidth(progress).height(3.dp)
                        .background(LocalContentColor.current.copy(alpha = .55f)))
                }
            }
            Row(
                Modifier.heightIn(min = 50.dp).padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Default.PlayArrow, null, Modifier.size(22.dp))
                Text(label, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun DetailVersionButton(modifier: Modifier, onClick: () -> Unit) {
    val theme = HeyingTheme.colors
    val label = stringResource(R.string.tv_detail_versions)
    TvTarget(
        onClick = onClick,
        modifier = modifier.size(50.dp).clip(DetailActionShape),
        scaleOnFocus = false,
        containerColor = theme.controlSurface,
    ) {
        Box(
            Modifier.fillMaxSize().border(1.dp, theme.panelBorder, RoundedCornerShape(9.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Default.ArrowDropDown, label, Modifier.size(26.dp))
        }
    }
}

@Composable
private fun DetailFavoriteButton(saved: Boolean, busy: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val theme = HeyingTheme.colors
    val label = stringResource(
        when {
            busy -> R.string.tv_detail_saving
            saved -> R.string.tv_detail_saved
            else -> R.string.tv_detail_favorite
        }
    )
    TvTarget(
        onClick = onClick,
        modifier = modifier.clip(DetailActionShape),
        selected = saved,
        scaleOnFocus = false,
        containerColor = if (saved) theme.primary.copy(alpha = 0.14f) else theme.controlSurface,
    ) {
        Row(
            Modifier.heightIn(min = 50.dp)
                .border(
                    1.dp,
                    if (saved) LocalContentColor.current.copy(alpha = 0.35f) else theme.panelBorder,
                    RoundedCornerShape(9.dp),
                )
                .padding(horizontal = 18.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                if (saved) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                contentDescription = null,
                Modifier.size(19.dp),
            )
            Text(label, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
