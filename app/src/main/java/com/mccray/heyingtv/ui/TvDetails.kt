package com.mccray.heyingtv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.ui.focus.onFocusChanged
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
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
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
import com.mccray.heyingtv.EpisodeRangeSize
import com.mccray.heyingtv.EmbyRoute
import com.mccray.heyingtv.EmbyViewModel
import com.mccray.heyingtv.LoadPhase
import com.mccray.heyingtv.PlaybackOption
import com.mccray.heyingtv.PlaybackOptionGroup
import com.mccray.heyingtv.R
import com.mccray.heyingtv.VideoVersions
import com.mccray.heyingtv.isPlayableVideo
import com.mccray.heyingtv.resumePositionMs
import kotlinx.coroutines.launch

private const val Hero = "details:hero"
private const val Seasons = "details:seasons"
private const val Episodes = "details:episodes"
private const val Cast = "details:cast"
private const val Similar = "details:similar"
private val backAnchor = control(Hero, "back")
private val playAnchor = control(Hero, "play")
private val versionAnchor = control(Hero, "version")
private val audioAnchor = control(Hero, "audio")
private val subtitleAnchor = control(Hero, "subtitle")
private val favoriteAnchor = control(Hero, "favorite")
private val watchedAnchor = control(Hero, "watched")
private val restartAnchor = control(Hero, "restart")
private val episodeRetry = control(Episodes, "retry")
private val episodeMore = control(Episodes, "more")
private val episodeRangeAnchor = control(Episodes, "range")
private val detailRetry = control(Hero, "retry")
private val DetailActionShape = RoundedCornerShape(11.dp)
private enum class DetailMenu { Version, Audio, Subtitle }

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DetailsScreen(client: EmbyClient, route: EmbyRoute.Details, model: EmbyViewModel,
    canFocus: Boolean, onBack: () -> Unit) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val theme = HeyingTheme.colors
    val data = route.page
    val item = data.item
    val target = data.playItem
    val source = data.videoVersions?.takeIf { it.itemId == target?.id }
    val versions = source?.takeIf { it.options.size >= 2 }
    val trackOptions = remember(source) { source?.detailTrackOptions() }
    val audioOptions = trackOptions?.audio.orEmpty()
    val subtitleOptions = trackOptions?.subtitles.orEmpty()
    val rangeLabel = stringResource(R.string.tv_detail_range)
    val resumeAt = target?.resumePositionMs
    var openMenu by remember { mutableStateOf<DetailMenu?>(null) }
    var menuTarget by remember { mutableStateOf<String?>(null) }
    var menuSource by remember { mutableStateOf<VideoVersions?>(null) }
    val menuValid = menuTarget == target?.id && menuSource == source
    val versionMenu = openMenu == DetailMenu.Version && menuValid && versions != null
    val audioMenu = openMenu == DetailMenu.Audio && menuValid && audioOptions.isNotEmpty()
    val subtitleMenu = openMenu == DetailMenu.Subtitle && menuValid && subtitleOptions.isNotEmpty()
    val rangeTotal = data.episodeTotalCount?.takeIf { data.episodeRangeCount > 1 }
    var rangePicker by remember(data.seasonId) { mutableStateOf(false) }
    var pendingRange by remember(data.seasonId) { mutableStateOf<Int?>(null) }
    val rangeMenuTotal = rangeTotal.takeIf { rangePicker }
    val menuOpen = versionMenu || audioMenu || subtitleMenu || rangeMenuTotal != null
    var menuReturn by remember { mutableStateOf<FocusAnchor?>(null) }
    val focus = rememberTvFocus {
        if (!menuOpen && menuReturn == null && pendingRange == null) route.focusAnchor = it
    }
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    val list = rememberLazyListState()
    val seasons = rememberLazyListState()
    val episodes = key(data.seasonId, data.episodeRangeStart) { rememberLazyListState() }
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
    val controlsEnabled = canFocus && !menuOpen

    fun safe(data: DetailPage) = if (data.playItem == null) favoriteAnchor else playAnchor
    fun activate(anchor: FocusAnchor, action: () -> Unit) { route.focusAnchor = anchor; action() }
    fun showMenu(menu: DetailMenu, anchor: FocusAnchor) {
        activate(anchor) {
            menuTarget = target?.id
            menuSource = source
            openMenu = menu
        }
    }
    fun closeMenu(anchor: FocusAnchor) {
        route.focusAnchor = anchor
        menuReturn = anchor.takeIf { input.remote }
        openMenu = null
    }
    @Composable fun modifier(anchor: FocusAnchor) = Modifier.anchor(focus, anchor).focusProperties { this.canFocus = controlsEnabled }
    fun keepHeroVisible(modifier: Modifier) = modifier.onFocusChanged {
        if (it.isFocused && input.remote && (list.firstVisibleItemIndex != 0 || list.firstVisibleItemScrollOffset != 0)) {
            scope.launch { list.scrollToItem(0) }
        }
    }
    fun upper(modifier: Modifier) = keepHeroVisible(modifier).upTo { focus.requester(backAnchor)?.requestFocus() ?: false }

    LaunchedEffect(openMenu, menuOpen) {
        val opened = openMenu ?: return@LaunchedEffect
        if (!menuOpen) closeMenu(
            if (menuTarget != target?.id) safe(latest) else when (opened) {
                DetailMenu.Version -> versionAnchor
                DetailMenu.Audio -> audioAnchor
                DetailMenu.Subtitle -> subtitleAnchor
            }
        )
    }
    LaunchedEffect(target?.id, canFocus) {
        if (initialPlay && target != null) {
            initialPlay = false
            if (canFocus && input.remote && input.activity == entryActivity) focus.request(playAnchor)
        }
    }
    LaunchedEffect(menuReturn, controlsEnabled, windowFocused, target?.id, versions != null,
        audioOptions.isNotEmpty(), subtitleOptions.isNotEmpty(), resumeAt != null, rangeTotal != null) {
        val requested = menuReturn ?: return@LaunchedEffect
        if (!controlsEnabled || !windowFocused) return@LaunchedEffect
        val anchor = when {
            requested == episodeRangeAnchor && rangeTotal != null -> episodeRangeAnchor
            requested == episodeRangeAnchor -> safe(latest)
            target == null || requested == versionAnchor && versions == null -> safe(latest)
            requested == audioAnchor && audioOptions.isEmpty() -> safe(latest)
            requested == subtitleAnchor && subtitleOptions.isEmpty() -> safe(latest)
            requested == restartAnchor && resumeAt == null -> safe(latest)
            else -> requested
        }
        // The popup is a separate window. Wait for this window to take focus before restoring.
        if (input.remote) {
            if (anchor == episodeRangeAnchor) latestSections.indexOf(Episodes).takeIf { it >= 0 }?.let { list.reveal(it) }
            else list.reveal(0)
            focus.request(anchor)
        }
        route.focusAnchor = anchor
        menuReturn = null
    }
    LaunchedEffect(target?.id, resumeAt, controlsEnabled, windowFocused) {
        val saved = route.focusAnchor
        if (saved != restartAnchor && saved != watchedAnchor) return@LaunchedEffect
        if (target != null && (saved != restartAnchor || resumeAt != null)) return@LaunchedEffect
        val anchor = safe(latest)
        route.focusAnchor = anchor
        if (controlsEnabled && windowFocused && input.remote) focus.request(anchor)
    }
    LaunchedEffect(pendingRange, data.episodeRangeStart, data.episodesInitial, controlsEnabled, windowFocused) {
        if (pendingRange == null || !controlsEnabled || !windowFocused) return@LaunchedEffect
        val section = latestSections.indexOf(Episodes)
        if (section < 0) return@LaunchedEffect
        when (latest.episodesInitial) {
            LoadPhase.Failed -> {
                list.reveal(section)
                route.focusAnchor = episodeRetry
                if (input.remote) focus.request(episodeRetry)
            }
            LoadPhase.Ready -> {
                list.reveal(section)
                val index = latest.episodes.indexOfFirst { it.isPlayableVideo() }
                val anchor = if (index >= 0) {
                    currentEpisodes.scrollToItem(index)
                    mediaAnchor(Episodes, latest.episodes[index].id, index)
                } else if (rangeTotal != null) episodeRangeAnchor else safe(latest)
                if (input.remote) focus.request(anchor)
                route.focusAnchor = anchor
                pendingRange = null
            }
            else -> Unit
        }
    }
    RestoreTvFocus(focus, controlsEnabled && windowFocused && menuReturn == null && pendingRange == null, route.key) {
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
            episodeRetry, episodeMore, episodeRangeAnchor -> {
                val section = latestSections.indexOf(Episodes)
                val hasAction = when (saved) {
                    episodeRetry -> latest.episodesInitial == LoadPhase.Failed
                    episodeMore -> latest.episodesAppend == AppendPhase.Failed
                    else -> rangeTotal != null
                }
                if (section >= 0 && hasAction) { list.reveal(section); saved }
                else { list.reveal(0); safe(latest) }
            }
            else -> {
                list.reveal(0)
                when (saved) {
                    versionAnchor -> if (versions != null) saved else safe(latest)
                    audioAnchor -> if (audioOptions.isNotEmpty()) saved else safe(latest)
                    subtitleAnchor -> if (subtitleOptions.isNotEmpty()) saved else safe(latest)
                    restartAnchor -> if (resumeAt != null) saved else safe(latest)
                    watchedAnchor -> if (target != null) saved else safe(latest)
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
    val heroWidthFraction = if (maxWidth < 720.dp) 1f else .78f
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
                            .fillMaxWidth(heroWidthFraction)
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
                            val badgesSource = source
                            val badges = badgesSource?.selectedId?.let { id -> badgesSource.options.firstOrNull { it.id == id } }?.sourceBadges
                                ?: badgesSource?.options?.singleOrNull()?.takeIf { badgesSource.selectedId == null }?.sourceBadges.orEmpty()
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

                        // Actions wrap on narrow viewports; focus tips never participate in measurement.
                        FlowRow(
                            Modifier.fillMaxWidth().padding(top = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            if (target != null) {
                                DetailPlayButton(target, resumeAt, upper(modifier(playAnchor))) {
                                    activate(playAnchor) { model.select(target, fromBeginning = resumeAt == null) }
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
                            if (target != null) {
                                val watchedLabel = stringResource(
                                    if (target.played) R.string.tv_detail_mark_unwatched else R.string.tv_detail_mark_watched,
                                )
                                DetailIconAction(
                                    label = watchedLabel,
                                    busyLabel = stringResource(R.string.tv_detail_updating_watched),
                                    selected = target.played,
                                    busy = data.playedBusy,
                                    modifier = upper(modifier(watchedAnchor)),
                                    onClick = { activate(watchedAnchor, model::togglePlayed) },
                                ) {
                                    Icon(painterResource(R.drawable.ic_detail_watched), null, Modifier.size(24.dp))
                                }
                            }
                            val favoriteLabel = stringResource(
                                if (item.favorite) R.string.tv_detail_unfavorite else R.string.tv_detail_favorite,
                            )
                            DetailIconAction(
                                label = favoriteLabel,
                                busyLabel = stringResource(R.string.tv_detail_saving),
                                selected = item.favorite,
                                busy = data.favoriteBusy,
                                modifier = upper(modifier(favoriteAnchor)),
                                onClick = { activate(favoriteAnchor, model::toggleFavorite) },
                            ) {
                                Icon(if (item.favorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                                    null, Modifier.size(23.dp))
                            }
                            if (target != null && resumeAt != null) DetailRestartButton(upper(modifier(restartAnchor))) {
                                activate(restartAnchor) { model.select(target, fromBeginning = true) }
                            }
                        }
                        if (versions != null || audioOptions.isNotEmpty() || subtitleOptions.isNotEmpty()) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (versions != null) Box(Modifier.weight(1f, fill = false).widthIn(max = 192.dp)) {
                                    DetailSourceButton(
                                        title = stringResource(R.string.tv_detail_version),
                                        choice = versions.options.firstOrNull { it.id == versions.selectedId }?.label
                                            ?: stringResource(R.string.tv_detail_auto_short),
                                        modifier = keepHeroVisible(modifier(versionAnchor)),
                                    ) { showMenu(DetailMenu.Version, versionAnchor) }
                                    if (versionMenu) VersionPopup(versions, { closeMenu(versionAnchor) }) { id ->
                                        closeMenu(versionAnchor)
                                        model.selectVideoVersion(id)
                                    }
                                }
                                if (audioOptions.isNotEmpty()) Box(Modifier.weight(1f, fill = false).widthIn(max = 192.dp)) {
                                    DetailSourceButton(
                                        title = stringResource(R.string.tv_detail_audio),
                                        choice = audioOptions.firstOrNull { it.selected }?.label
                                            ?: stringResource(R.string.tv_detail_auto_short),
                                        modifier = keepHeroVisible(modifier(audioAnchor)),
                                    ) { showMenu(DetailMenu.Audio, audioAnchor) }
                                    if (audioMenu) DetailTrackPopup(audioOptions, { closeMenu(audioAnchor) }) { id ->
                                        closeMenu(audioAnchor)
                                        model.selectDetailTrack(PlaybackOptionGroup.AUDIO, id)
                                    }
                                }
                                if (subtitleOptions.isNotEmpty()) Box(Modifier.weight(1f, fill = false).widthIn(max = 192.dp)) {
                                    DetailSourceButton(
                                        title = stringResource(R.string.tv_detail_subtitle),
                                        choice = subtitleOptions.firstOrNull { it.selected }?.label
                                            ?: stringResource(R.string.tv_detail_auto_short),
                                        modifier = keepHeroVisible(modifier(subtitleAnchor)),
                                    ) { showMenu(DetailMenu.Subtitle, subtitleAnchor) }
                                    if (subtitleMenu) DetailTrackPopup(subtitleOptions, { closeMenu(subtitleAnchor) }) { id ->
                                        closeMenu(subtitleAnchor)
                                        model.selectDetailTrack(PlaybackOptionGroup.SUBTITLE, id)
                                    }
                                }
                            }
                        }
                        if (model.versionUnavailable && versions == null && source?.selectedId != null) {
                            Action(stringResource(R.string.tv_detail_auto_short), { model.selectVideoVersion(null) })
                        }

                        data.favoriteError?.let { Text(it, color = theme.error, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        data.playedError?.let { Text(it, color = theme.error, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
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
                        if (event.key == Key.DirectionDown && (latest.episodeRangeCount > 1 || latest.episodes.isNotEmpty())) {
                            if (event.type == KeyEventType.KeyDown) scope.launch {
                                val sectionIndex = latestSections.indexOf(Episodes)
                                if (sectionIndex >= 0) {
                                    list.reveal(sectionIndex)
                                    if (latest.episodeRangeCount > 1) {
                                        focus.request(episodeRangeAnchor)
                                        return@launch
                                    }
                                    val rows = latest.episodes
                                    val selectedId = latest.playItem?.id
                                    val index = rows.indexOfFirst { it.id == selectedId }.coerceAtLeast(0)
                                    currentEpisodes.reveal(index)
                                    rows.getOrNull(index)?.let { focus.request(mediaAnchor(Episodes, it.id, index)) }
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
                    SectionTitle(stringResource(R.string.tv_detail_episodes), if (rangeTotal == null) null else {
                        {
                            val start = data.episodeRangeStart
                            val value = stringResource(R.string.tv_detail_range_value, start + 1,
                                minOf(start.toLong() + EpisodeRangeSize, rangeTotal.toLong()).toInt())
                            TvTarget(onClick = {
                                activate(episodeRangeAnchor) {
                                    pendingRange = null
                                    rangePicker = true
                                }
                            }, modifier = modifier(episodeRangeAnchor).clip(DetailActionShape)
                                .semantics {
                                    contentDescription = rangeLabel
                                    stateDescription = value
                                }.onPreviewKeyEvent { event ->
                                    when (event.key) {
                                        Key.DirectionUp -> {
                                            if (event.type == KeyEventType.KeyDown) scope.launch {
                                                val page = latest
                                                val index = page.seasons.indexOfFirst { it.id == page.seasonId }
                                                val section = latestSections.indexOf(Seasons)
                                                if (index >= 0 && section >= 0) {
                                                    list.reveal(section)
                                                    seasons.reveal(index)
                                                    focus.request(mediaAnchor(Seasons, page.seasons[index].id, index))
                                                } else {
                                                    list.reveal(0)
                                                    focus.request(safe(page))
                                                }
                                            }
                                            true
                                        }
                                        Key.DirectionDown -> {
                                            val rows = latest.episodes
                                            val index = rows.indexOfFirst { it.isPlayableVideo() }
                                            if (index < 0) false else {
                                                if (event.type == KeyEventType.KeyDown) scope.launch {
                                                    currentEpisodes.reveal(index)
                                                    focus.request(mediaAnchor(Episodes, rows[index].id, index))
                                                }
                                                true
                                            }
                                        }
                                        else -> false
                                    }
                                }, scaleOnFocus = false, containerColor = theme.controlSurface) {
                                Row(Modifier.heightIn(min = 44.dp).border(1.dp, theme.panelBorder, DetailActionShape)
                                    .padding(horizontal = 13.dp), horizontalArrangement = Arrangement.spacedBy(7.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    Text(rangeLabel, fontSize = 14.sp)
                                    Text(value, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                                    Icon(Icons.Default.ArrowDropDown, null, Modifier.size(20.dp))
                                }
                            }
                        }
                    })
                    if (data.episodes.isNotEmpty()) EpisodeShelf(client, data, episodes, focus, controlsEnabled,
                        { rangeTotal != null && focus.requester(episodeRangeAnchor)?.requestFocus() == true }) { media, index ->
                        activate(mediaAnchor(Episodes, media.id, index)) { model.selectEpisode(media.id) }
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
    if (rangeMenuTotal != null) EpisodeRangePicker(rangeMenuTotal, data.episodeRangeStart,
        onDismiss = {
            rangePicker = false
            if (input.remote) menuReturn = episodeRangeAnchor
        },
        onSelect = { start ->
            pendingRange = start
            rangePicker = false
            model.selectEpisodeRange(start)
        })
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
private fun SectionTitle(title: String, action: (@Composable () -> Unit)? = null) {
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
        action?.invoke()
    }
}

@Composable
private fun EpisodeShelf(client: EmbyClient, data: DetailPage, row: LazyListState, focus: TvFocus,
    canFocus: Boolean, upToRange: () -> Boolean, onSelect: (EmbyItem, Int) -> Unit) {
    val selectedId = data.playItem?.id
    LazyRow(state = row, modifier = Modifier.focusGroup(), contentPadding = PaddingValues(horizontal = TvSafe, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(18.dp)) {
        itemsIndexed(data.episodes, key = { _, episode -> episode.id }) { index, episode ->
            MediaTile(client, episode, Modifier.width(240.dp).anchor(focus, mediaAnchor(Episodes, episode.id, index))
                .focusProperties { this.canFocus = canFocus }.upTo(upToRange)
                .horizontalBoundary(index == 0, index == data.episodes.lastIndex),
                wide = true, episode = true, selected = episode.id == selectedId, enabled = episode.isPlayableVideo()) {
                onSelect(episode, index)
            }
        }
    }
}

@Composable
private fun VersionPopup(versions: VideoVersions, close: () -> Unit, choose: (String?) -> Unit) {
    val labels = listOf(stringResource(R.string.tv_detail_auto)) + versions.options.map { it.label }
    val selectedIndex = versions.options.indexOfFirst { it.id == versions.selectedId } + 1
    DetailOptionsPopup(labels, selectedIndex, close) { index -> choose(versions.options.getOrNull(index - 1)?.id) }
}

@Composable
private fun DetailTrackPopup(options: List<PlaybackOption>, close: () -> Unit, choose: (String) -> Unit) {
    DetailOptionsPopup(
        labels = options.map { it.label },
        selectedIndex = options.indexOfFirst { it.selected }.takeIf { it >= 0 },
        close = close,
    ) { index -> choose(options[index].id) }
}

@Composable
private fun DetailOptionsPopup(
    labels: List<String>, selectedIndex: Int? = null, close: () -> Unit, width: Dp = 356.dp, choose: (Int) -> Unit,
) {
    val theme = HeyingTheme.colors
    val focus = rememberTvFocus()
    val input = LocalTvInput.current
    val row = rememberLazyListState()
    val initial = selectedIndex ?: 0
    val gap = with(LocalDensity.current) { 6.dp.roundToPx() }
    val position = remember(gap) { DetailOptionPlacement(gap) }
    val shape = RoundedCornerShape(12.dp)
    Popup(position, onDismissRequest = close, properties = PopupProperties(focusable = true)) {
        LazyColumn(
            state = row,
            modifier = Modifier.observeInput(input).width(width).heightIn(max = 340.dp)
                .clip(shape)
                .background(theme.panelSurface)
                .border(1.dp, theme.panelBorder, shape),
            contentPadding = PaddingValues(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            itemsIndexed(labels) { index, label ->
                val selected = index == selectedIndex
                TvTarget(
                    { choose(index) },
                    Modifier.fillMaxWidth().anchor(focus, control("detail-options", index.toString())),
                    selected = selected.takeIf { selectedIndex != null },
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
            focus.request(control("detail-options", initial.toString()))
        }
    }
}

private class DetailOptionPlacement(private val gap: Int) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection,
        popupContentSize: IntSize): IntOffset {
        val x = anchorBounds.left
        val below = anchorBounds.bottom + gap
        val above = anchorBounds.top - gap - popupContentSize.height
        val y = if (below + popupContentSize.height <= windowSize.height || above < 0 &&
            windowSize.height - below >= anchorBounds.top) below else above
        return IntOffset(x.coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0)),
            y.coerceIn(0, (windowSize.height - popupContentSize.height).coerceAtLeast(0)))
    }
}

@Composable
private fun DetailPlayButton(item: EmbyItem, resumeAt: Long?, modifier: Modifier, onClick: () -> Unit) {
    val duration = item.durationMs
    val watched = resumeAt?.takeIf { duration > 0 }
    val progress = watched?.let { (it.toDouble() / duration).toFloat() }
    val label = when {
        resumeAt == null -> stringResource(R.string.tv_detail_play)
        watched != null -> stringResource(R.string.tv_detail_resume_remaining, clock(duration - watched))
        else -> stringResource(R.string.tv_detail_resume_elapsed, clock(resumeAt))
    }
    val theme = HeyingTheme.colors
    val description = watched?.let { stringResource(R.string.tv_progress, clock(it), clock(duration)) }
    TvTarget(
        onClick,
        modifier.then(if (description == null) Modifier else Modifier.semantics {
            stateDescription = description
        }),
        containerColor = theme.focusFill,
    ) {
        Box(Modifier.border(2.dp, theme.primary, DetailActionShape), contentAlignment = Alignment.CenterStart) {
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
private fun DetailRestartButton(modifier: Modifier, onClick: () -> Unit) {
    val theme = HeyingTheme.colors
    TvTarget(onClick, modifier.clip(DetailActionShape),
        scaleOnFocus = false, containerColor = theme.controlSurface) {
        Row(
            Modifier.heightIn(min = 50.dp).border(1.dp, theme.panelBorder, DetailActionShape)
                .padding(horizontal = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(R.drawable.ic_detail_restart), null, Modifier.size(22.dp))
            Text(stringResource(R.string.tv_detail_play_beginning), fontSize = 15.sp,
                fontWeight = FontWeight.Medium, maxLines = 1)
        }
    }
}

@Composable
private fun DetailSourceButton(title: String, choice: String, modifier: Modifier, onClick: () -> Unit) {
    val theme = HeyingTheme.colors
    TvTarget(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().clip(DetailActionShape).semantics(mergeDescendants = true) {
            contentDescription = title
            stateDescription = choice
        },
        scaleOnFocus = false,
        containerColor = theme.controlSurface,
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).border(1.dp, theme.panelBorder, DetailActionShape)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(choice, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.Default.ArrowDropDown, null, Modifier.size(22.dp))
        }
    }
}

@Composable
private fun DetailIconAction(
    label: String, busyLabel: String, selected: Boolean, busy: Boolean, modifier: Modifier,
    onClick: () -> Unit, icon: @Composable () -> Unit,
) {
    val theme = HeyingTheme.colors
    val input = LocalTvInput.current
    var focused by remember { mutableStateOf(false) }
    val gap = with(LocalDensity.current) { 8.dp.roundToPx() }
    val placement = remember(gap) { DetailTipPlacement(gap) }
    Box {
        TvTarget(
            onClick = { if (!busy) onClick() },
            modifier = modifier.size(50.dp).onFocusChanged { focused = it.isFocused }
                .clip(DetailActionShape).semantics {
                    contentDescription = label
                    if (busy) stateDescription = busyLabel
                },
            selected = selected,
            scaleOnFocus = false,
            containerColor = if (selected) theme.primary.copy(alpha = 0.14f) else theme.controlSurface,
        ) {
            Box(
                Modifier.fillMaxSize().border(
                    1.dp,
                    if (selected) LocalContentColor.current.copy(alpha = 0.35f) else theme.panelBorder,
                    DetailActionShape,
                ),
                contentAlignment = Alignment.Center,
            ) { icon() }
        }
        if (focused && input.remote) Popup(
            popupPositionProvider = placement,
            properties = PopupProperties(focusable = false),
        ) {
            Text(
                if (busy) busyLabel else label,
                Modifier.widthIn(max = 240.dp).clip(DetailActionShape)
                    .background(theme.panelSurface).border(1.dp, theme.panelBorder, DetailActionShape)
                    .padding(horizontal = 12.dp, vertical = 8.dp).clearAndSetSemantics {},
                color = theme.onSurface, fontSize = 14.sp, maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private class DetailTipPlacement(private val gap: Int) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize,
    ): IntOffset {
        val x = anchorBounds.left + (anchorBounds.width - popupContentSize.width) / 2
        val above = anchorBounds.top - gap - popupContentSize.height
        val y = if (above >= 0) above else anchorBounds.bottom + gap
        return IntOffset(
            x.coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0)),
            y.coerceIn(0, (windowSize.height - popupContentSize.height).coerceAtLeast(0)),
        )
    }
}
