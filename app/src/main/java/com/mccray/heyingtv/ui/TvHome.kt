package com.mccray.heyingtv.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.mccray.heyingtv.EmbyClient
import com.mccray.heyingtv.EmbyHomeSection
import com.mccray.heyingtv.EmbyItem
import com.mccray.heyingtv.EmbyRoute
import com.mccray.heyingtv.EmbySectionKind
import com.mccray.heyingtv.EmbyViewModel
import com.mccray.heyingtv.LoadPhase
import com.mccray.heyingtv.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

private const val HomeNav = "home:navigation"
private val homeAction = control(HomeNav, "home")
private val homeRetry = control(HomeNav, "retry")
private val HomeBarHeight = 64.dp
private enum class HomeLineKind { Notice, Featured, Heading, Grid, Status, Shelf }
private data class HomeLine(
    val key: String, val section: EmbyHomeSection?, val kind: HomeLineKind, val start: Int = -1,
)

@Composable
internal fun HomeScreen(
    client: EmbyClient, route: EmbyRoute.Home, model: EmbyViewModel,
    canFocus: Boolean, canRotate: Boolean,
) {
    val input = LocalTvInput.current
    val focusManager = LocalFocusManager.current
    fun rememberHomeFocus(anchor: FocusAnchor) {
        route.focusAnchor = anchor
        if (anchor.sectionId != HomeNav || anchor == homeRetry) route.lastContentFocus = anchor
    }
    val focus = rememberTvFocus(::rememberHomeFocus)
    val contentFocus = remember { HomeContentFocus() }
    val list = rememberLazyListState()
    var revealTopPress by remember { mutableStateOf<Long?>(null) }
    val coverPrefetcher = rememberCoverPrefetcher(client)
    val fastFling = remember { mutableStateOf(false) }
    val deferShelves = remember(input) { derivedStateOf { fastFling.value && !input.remote } }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val railHeights = remember(density) { mutableMapOf<EmbySectionKind, Int>() }
    val scrimThreshold = with(LocalDensity.current) { 96.dp.roundToPx() }
    val barBottom = with(LocalDensity.current) { HomeBarHeight.toPx() }
    val data = route.data
    val latestData by rememberUpdatedState(data)
    val startingActivity = remember(route.key) { input.activity }
    val entryAnchor = remember(route.key) { route.focusAnchor }
    var restoreAnchor by remember(route.key) { mutableStateOf(entryAnchor) }
    var initialHeroFocused by rememberSaveable { mutableStateOf(entryAnchor != null) }
    val rowStates = mutableMapOf<String, LazyListState>()
    data.sections.forEach { section ->
        key(section.id) { rowStates[section.id] = rememberSaveable(saver = LazyListState.Saver) { LazyListState() } }
    }
    val theme = HeyingTheme.colors
    val ambientStage = theme.ambientStage
    val ambientPrimary = theme.ambientPrimary
    BoxWithConstraints(
        Modifier.fillMaxSize().background(theme.background).drawWithCache {
            val ambient = Brush.radialGradient(
                colors = listOf(ambientStage.copy(alpha = 0.40f), ambientPrimary.copy(alpha = 0.05f), Color.Transparent),
                center = Offset(size.width * 0.78f, 0f),
                radius = size.width * 0.85f,
            )
            onDrawBehind { drawRect(ambient) }
        }
    ) {
        val columns = max(1, ((maxWidth - TvSafe * 2 + 18.dp) / 154.dp).toInt())
        val lines = remember(data.sections, columns) {
            buildList {
                add(HomeLine("home:notice", null, HomeLineKind.Notice))
                data.sections.forEach { section ->
                    if (section.id == "legacy:latest" && section.loaded && section.items.isEmpty() && section.error == null) return@forEach
                    if (section.kind == EmbySectionKind.SPOTLIGHT) {
                        if (section.items.isNotEmpty() || !section.loaded)
                            add(HomeLine("${section.id}:hero", section, HomeLineKind.Featured))
                    } else {
                        add(HomeLine("${section.id}:heading", section, HomeLineKind.Heading))
                        if (section.vertical && section.items.isNotEmpty()) {
                            section.items.indices.step(columns).forEach {
                                add(HomeLine("${section.id}:row:$it", section, HomeLineKind.Grid, it))
                            }
                            if (section.loading || section.error != null)
                                add(HomeLine("${section.id}:status", section, HomeLineKind.Status))
                        } else add(HomeLine("${section.id}:content", section, HomeLineKind.Shelf))
                    }
                }
            }
        }
        val currentLines by rememberUpdatedState(lines)
        val currentRows by rememberUpdatedState(rowStates)
        val scrolling by remember { derivedStateOf { list.isScrollInProgress || currentRows.values.any { it.isScrollInProgress } } }
        val scrolled by remember(scrimThreshold) { derivedStateOf {
            list.firstVisibleItemIndex > 1 || list.firstVisibleItemScrollOffset > scrimThreshold
        } }
        LaunchedEffect(list, canFocus, coverPrefetcher) {
            if (!canFocus) return@LaunchedEffect
            snapshotFlow {
                if (input.touched || scrolling) return@snapshotFlow null
                val snapshot = currentLines
                val visible = list.layoutInfo.visibleItemsInfo
                if (visible.none { snapshot.getOrNull(it.index)?.section?.items?.isNotEmpty() == true }) {
                    return@snapshotFlow null
                }
                val last = visible.lastOrNull()?.index ?: return@snapshotFlow null
                val next = (last + 1..min(snapshot.lastIndex, last + 3)).firstNotNullOfOrNull { index ->
                    snapshot[index].takeIf { line ->
                        (line.kind == HomeLineKind.Shelf || line.kind == HomeLineKind.Grid) &&
                            line.section?.let { it.error == null && (!it.loaded || it.items.isNotEmpty()) } == true
                    }
                } ?: return@snapshotFlow null
                val section = next.section ?: return@snapshotFlow null
                if (!section.loaded) {
                    if (section.loading) null else HomeCoverAhead(sectionToLoad = section.id)
                } else {
                    val start = if (next.start >= 0) next.start else currentRows[section.id]?.firstVisibleItemIndex ?: 0
                    val limit = if (next.kind == HomeLineKind.Grid) columns else MaxCoverPrefetch
                    HomeCoverAhead(covers = coverCandidates(section.items, start, limit, section.isWide()))
                }
            }.collectLatest { ahead ->
                if (ahead != null) {
                    ahead.sectionToLoad?.let { id ->
                        if (route.data.sections.firstOrNull { it.id == id }?.loaded == false) model.loadHomeSection(id)
                    }
                    coverPrefetcher.load(ahead.covers)
                }
            }
        }
        @Composable
        fun target(anchor: FocusAnchor): Modifier {
            val placement = if (anchor.sectionId != HomeNav || anchor == homeRetry) contentFocus.track(anchor) else Modifier
            return Modifier.anchor(focus, anchor).then(placement).focusProperties { this.canFocus = canFocus }
        }
        fun activate(anchor: FocusAnchor, action: () -> Unit) {
            rememberHomeFocus(anchor)
            action()
        }
        val recoveredRetry = route.focusAnchor?.takeIf { it.controlId == "retry" }?.let { anchor ->
            if (anchor.sectionId == HomeNav) data.initial == LoadPhase.Ready
            else data.sections.firstOrNull { it.id == anchor.sectionId }?.let {
                it.loaded && !it.loading && it.error == null
            } ?: true
        } ?: false
        val missing = route.focusAnchor?.let { anchor ->
            anchor.itemId != null && data.sections.any { row ->
                row.id == anchor.sectionId && row.loaded && row.items.none { it.id == anchor.itemId }
            }
        } == true
        RestoreTvFocus(focus, canFocus, Triple(route.key, recoveredRetry, missing)) {
            // A newly attached home screen can receive default focus before restoration runs.
            val anchor = restoreAnchor ?: route.focusAnchor ?: homeAction
            restoreAnchor = null
            if (anchor.sectionId == HomeNav) {
                if (anchor.controlId == "retry" && latestData.initial == LoadPhase.Failed) {
                    list.reveal(0)
                    anchor
                } else anchor.takeUnless { it.controlId == "retry" } ?: homeAction
            } else {
                val existing = latestData.sections.firstOrNull { it.id == anchor.sectionId }
                val section = if (existing != null && existing.items.isEmpty() && !existing.loaded && existing.error == null) {
                    currentLines.indexOfFirst { it.section?.id == existing.id }.takeIf { it >= 0 }?.let { list.reveal(it) }
                    snapshotFlow { latestData.sections.firstOrNull { it.id == existing.id } }
                        .first { it == null || it.loaded || it.error != null || it.items.isNotEmpty() }
                } else existing
                if (section == null) homeAction
                else if (section.kind == EmbySectionKind.SPOTLIGHT) {
                    val index = currentLines.indexOfFirst { it.section?.id == section.id }
                    if (index >= 0) {
                        list.reveal(index)
                        when {
                            section.items.isNotEmpty() -> control(section.id, "featured")
                            section.error != null -> control(section.id, "retry")
                            else -> homeAction
                        }
                    } else homeAction
                } else {
                    val itemIndex = nearestIndex(section.items.map { it.id }, anchor)
                    val lineIndex = if (anchor.controlId == "item" && itemIndex != null) {
                        currentLines.indexOfFirst {
                            it.section?.id == section.id && (if (section.vertical) it.start == itemIndex / columns * columns else it.key == "${section.id}:content")
                        }
                    } else currentLines.indexOfFirst { it.key == "${section.id}:heading" }
                    if (lineIndex >= 0) list.reveal(lineIndex)
                    if (anchor.controlId == "item" && itemIndex != null) {
                        if (!section.vertical) currentRows[section.id]?.reveal(itemIndex)
                        mediaAnchor(section.id, section.items[itemIndex].id, itemIndex)
                    } else if (anchor.controlId == "retry" && section.error != null) {
                        val status = currentLines.indexOfFirst { it.section?.id == section.id && (it.key.endsWith(":status") || it.key.endsWith(":content")) }
                        if (status >= 0) list.reveal(status)
                        control(section.id, "retry")
                    } else if (section.latestLibrary != null) control(section.id, "all") else homeAction
                }
            }
        }
        val firstHero = data.sections.firstOrNull { it.kind == EmbySectionKind.SPOTLIGHT && it.items.isNotEmpty() }
        val pendingHero = data.sections.any { it.kind == EmbySectionKind.SPOTLIGHT && !it.loaded && it.error == null }
        val initialSection = firstHero ?: data.sections.firstOrNull { it.items.isNotEmpty() }
        LaunchedEffect(initialSection?.id, pendingHero, canFocus) {
            if (entryAnchor == null && !initialHeroFocused && canFocus && initialSection != null && (firstHero != null || !pendingHero) &&
                input.remote && input.activity == startingActivity) {
                val index = currentLines.indexOfFirst {
                    it.section?.id == initialSection.id && !it.key.endsWith(":heading")
                }
                if (index >= 0 && list.layoutInfo.visibleItemsInfo.any { it.index == index }) {
                    initialHeroFocused = true
                    if (firstHero != null) focus.request(control(firstHero.id, "featured"))
                    else focus.request(mediaAnchor(initialSection.id, initialSection.items.first().id, 0))
                }
            }
        }
        val heroUnderHeader = lines.firstOrNull { it.section != null }?.let {
            it.section?.let { section -> section.kind == EmbySectionKind.SPOTLIGHT && section.items.isNotEmpty() } == true
        } == true && data.initial == LoadPhase.Ready && data.warning == null && model.error == null
        val firstContentIndex = if (lines.size > 1 && data.initial == LoadPhase.Ready &&
            data.warning == null && model.error == null) 1 else 0
        fun canRevealTop(): Boolean {
            // The empty notice row has zero height. LazyColumn may report a backward
            // direction there even though the first real row is already at offset zero.
            return list.canScrollBackward && list.layoutInfo.visibleItemsInfo.none {
                it.index == firstContentIndex && it.offset >= 0
            }
        }
        fun revealTop(downTime: Long): Boolean {
            if (revealTopPress == downTime) return true
            if (!canRevealTop()) return false
            revealTopPress = downTime
            scope.launch { list.scrollToItem(0) }
            return true
        }
        val fling = rememberFastTouchFling(fastFling, { list.isScrollInProgress }) { list.layoutInfo.viewportSize.height }
        var interceptedTopExit = false
        LazyColumn(state = list, flingBehavior = fling,
            contentPadding = PaddingValues(top = if (heroUnderHeader) 0.dp else HomeBarHeight, bottom = 40.dp),
            modifier = Modifier.fillMaxSize().focusProperties {
                // The fixed header sits above the lazy viewport, not outside its clipped bounds.
                onExit = {
                    if (requestedFocusDirection == FocusDirection.Up && canRevealTop()) {
                        interceptedTopExit = true
                        cancelFocusChange()
                    }
                }
            }.focusGroup().onKeyEvent { event ->
                if (event.key != Key.DirectionUp || !canFocus) return@onKeyEvent false
                val downTime = event.nativeKeyEvent.downTime
                if (event.type == KeyEventType.KeyUp) {
                    if (revealTopPress == downTime) revealTopPress = null
                } else if (event.type == KeyEventType.KeyDown && revealTopPress != downTime) {
                    interceptedTopExit = false
                    val moved = focusManager.moveFocus(FocusDirection.Up)
                    if ((interceptedTopExit || !moved) && !revealTop(downTime)) {
                        focus.requester(homeAction)?.requestFocus()
                    }
                }
                true
            }) {
            items(lines, key = HomeLine::key, contentType = HomeLine::kind) { line ->
                val section = line.section
                // Let the lazy window start visible/prefetched sections instead of observing every scroll offset.
                if (canFocus && section != null && !section.loaded && !section.loading && section.error == null &&
                    (line.kind == HomeLineKind.Featured || line.kind == HomeLineKind.Heading || line.kind == HomeLineKind.Shelf)) {
                    LaunchedEffect(section.id) { model.loadHomeSection(section.id) }
                }
                if (section == null) {
                    val notices = listOfNotNull(data.warning, model.error).distinct()
                    if (notices.isNotEmpty() || data.initial == LoadPhase.Failed || (data.initial == LoadPhase.Ready && data.sections.isEmpty())) {
                        Column(Modifier.padding(horizontal = TvSafe)) {
                            notices.forEach { TvStatus(it) }
                            when (data.initial) {
                                LoadPhase.Failed -> TvStatus(data.initialError ?: stringResource(R.string.tv_home_failed)) {
                                    val anchor = homeRetry
                                    Action(stringResource(R.string.tv_home_retry), { activate(anchor) { model.refresh() } }, target(anchor))
                                }
                                LoadPhase.Ready -> if (data.sections.isEmpty()) TvStatus(stringResource(R.string.tv_home_empty))
                                else -> Unit
                            }
                        }
                    }
                    if (data.initial == LoadPhase.Unsubmitted || data.initial == LoadPhase.Loading) {
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            TvHeroSkeleton(height = 350.dp)
                            TvShelfSkeleton(wide = true, count = 4)
                            TvShelfSkeleton(wide = false, count = 6)
                        }
                    }
                } else if (section.kind == EmbySectionKind.SPOTLIGHT) {
                    val halfVisible by remember(list, line.key) { derivedStateOf {
                        val info = list.layoutInfo
                        info.visibleItemsInfo.firstOrNull { it.key == line.key }?.let {
                            min(it.offset + it.size, info.viewportEndOffset) - max(it.offset, info.viewportStartOffset) >= it.size / 2
                        } ?: false
                    } }
                    HomeFeatured(client, section, canRotate && canFocus && halfVisible && !scrolling,
                        target(control(section.id, "featured")),
                        onInteract = { rememberHomeFocus(control(section.id, "featured")) },
                        onChoose = { item -> activate(control(section.id, "featured")) { model.openEntry(item) } },
                        onRetry = { activate(control(section.id, "retry")) { model.retryHomeSection(section.id) } },
                        retryModifier = target(control(section.id, "retry")))
                } else if (line.key.endsWith(":heading")) {
                    val anchor = control(section.id, "all")
                    Row(Modifier.fillMaxWidth().padding(start = TvSafe, end = TvSafe, top = 18.dp, bottom = 12.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Text(section.title, Modifier.weight(1f), fontSize = 22.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        section.latestLibrary?.let { library ->
                            val label = section.totalCount?.let { stringResource(R.string.tv_home_view_count, it) }
                                ?: stringResource(R.string.tv_home_view_all)
                            Action(label, { activate(anchor) {
                                model.openLatestLibrary(library)
                            } }, target(anchor))
                        }
                    }
                } else if (line.start >= 0) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = TvSafe, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                        repeat(columns) { column ->
                            val index = line.start + column
                            val item = section.items.getOrNull(index)
                            if (item == null) Spacer(Modifier.weight(1f))
                            else {
                                val anchor = mediaAnchor(section.id, item.id, index)
                                val tile = target(anchor).weight(1f)
                                    .horizontalBoundary(column == 0, column == columns - 1 || index == section.items.lastIndex)
                                MediaTile(client, item, tile,
                                    wide = section.isWide(), resume = section.kind == EmbySectionKind.CONTINUE,
                                    librarySummary = section.kind == EmbySectionKind.LIBRARIES) {
                                    activate(anchor) { if (section.kind == EmbySectionKind.CONTINUE) model.select(item) else model.openEntry(item) }
                                }
                            }
                        }
                    }
                    if (section.latestLibrary == null && section.hasMore && section.error == null && !section.loading && line.start + columns >= section.items.size - 6) {
                        LaunchedEffect(section.id, section.items.size) { model.loadHomeSection(section.id) }
                    }
                } else if (line.key.endsWith(":status")) {
                    HomeSectionStatus(section, target(control(section.id, "retry"))) {
                        activate(control(section.id, "retry")) { model.retryHomeSection(section.id) }
                    }
                } else if (section.items.isEmpty()) {
                    HomeSectionStatus(section, target(control(section.id, "retry"))) {
                        activate(control(section.id, "retry")) { model.retryHomeSection(section.id) }
                    }
                } else {
                    val state = rowStates.getValue(section.id)
                    if (mountOnceIdle(deferShelves)) {
                        HomeShelf(client, section, state, canFocus, target = { target(it) },
                            modifier = Modifier.onSizeChanged { railHeights[section.kind] = it.height },
                            onMore = { model.loadHomeSection(section.id) },
                            onChoose = { item, index -> activate(mediaAnchor(section.id, item.id, index)) {
                                if (section.kind == EmbySectionKind.CONTINUE) model.select(item) else model.openEntry(item)
                            } })
                    } else {
                        val height = railHeights[section.kind]?.let { with(density) { it.toDp() } }
                        FlingShelfPreview(client, section, state, maxWidth, height)
                    }
                    if (section.loading || section.error != null) HomeSectionStatus(section, target(control(section.id, "retry"))) {
                        activate(control(section.id, "retry")) { model.retryHomeSection(section.id) }
                    }
                }
            }
        }
        val topScrim = remember(scrolled, theme.background, theme.scrimTop) {
            Brush.verticalGradient(
                if (scrolled) listOf(theme.background, theme.background.copy(alpha = 0.90f), Color.Transparent)
                else listOf(theme.scrimTop.copy(alpha = 0.80f), theme.scrimTop.copy(alpha = 0.36f), Color.Transparent)
            )
        }
        Box(Modifier.fillMaxWidth().height(104.dp).background(topScrim))
        Row(Modifier.fillMaxWidth().height(HomeBarHeight).padding(horizontal = TvSafe).onPreviewKeyEvent { event ->
            when (event.key) {
                Key.DirectionDown -> {
                    if (event.type == KeyEventType.KeyDown) contentFocus.enter(focus, route.lastContentFocus, barBottom)
                    true
                }
                Key.DirectionUp -> {
                    val downTime = event.nativeKeyEvent.downTime
                    when (event.type) {
                        KeyEventType.KeyDown -> revealTop(downTime)
                        KeyEventType.KeyUp -> (revealTopPress == downTime).also { if (it) revealTopPress = null }
                        else -> false
                    }
                }
                else -> false
            }
        },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    Modifier.size(32.dp).clip(RoundedCornerShape(8.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        painterResource(R.drawable.ic_launcher_foreground),
                        contentDescription = null,
                        Modifier.fillMaxSize().graphicsLayer { scaleX = 1.48f; scaleY = 1.48f },
                        contentScale = ContentScale.Fit,
                    )
                }
                Text(
                    stringResource(R.string.tv_home_brand),
                    fontSize = 23.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            NavIcon(Icons.Default.Home, stringResource(R.string.tv_home_home), {
                activate(homeAction) {
                    route.lastContentFocus = null
                    scope.launch { list.scrollToItem(0) }
                }
            }, target(homeAction), selected = true, focusCircle = true)
            val browse = control(HomeNav, "browse")
            NavIcon(Icons.AutoMirrored.Filled.List, stringResource(R.string.tv_home_library),
                { activate(browse) { model.openBrowse() } }, target(browse), focusCircle = true)
            val search = control(HomeNav, "search")
            NavIcon(Icons.Default.Search, stringResource(R.string.tv_home_search),
                { activate(search) { model.openBrowse(search = true) } }, target(search), focusCircle = true)
            val settings = control(HomeNav, "settings")
            Box {
                NavIcon(Icons.Default.Settings, stringResource(R.string.tv_home_settings),
                    { activate(settings) { model.openSettings() } }, target(settings), focusCircle = true)
                if (model.updates.hasUpdate) {
                    Box(Modifier.align(Alignment.TopEnd).size(9.dp).background(theme.primary, CircleShape))
                }
            }
        }
    }
}

@Composable
private fun FlingShelfPreview(
    client: EmbyClient, section: EmbyHomeSection, state: LazyListState, viewport: Dp, measuredHeight: Dp?,
) {
    val wide = section.isWide()
    val card = if (wide) 240.dp else 136.dp
    val art = if (wide) 135.dp else 204.dp
    val extra = when (section.kind) {
        EmbySectionKind.LIBRARIES -> 50.dp
        EmbySectionKind.CONTINUE -> 74.dp
        else -> 68.dp
    }
    val first = state.firstVisibleItemIndex.coerceAtMost(section.items.lastIndex)
    val count = ceil(((viewport - TvSafe) / (card + 18.dp)).coerceAtLeast(0f)).toInt() + 1
    Box(Modifier.fillMaxWidth().height(measuredHeight ?: (art + extra)).clipToBounds()) {
        Row(
            Modifier.wrapContentWidth(Alignment.Start, unbounded = true).padding(start = TvSafe, top = 8.dp)
                .offset { IntOffset(-state.firstVisibleItemScrollOffset, 0) },
            horizontalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            for (i in first until min(section.items.size, first + count)) {
                MediaTilePreview(client, section.items[i], Modifier.width(card), wide = wide)
            }
        }
    }
}

private data class HomeCoverAhead(val sectionToLoad: String? = null, val covers: List<AheadCover> = emptyList())

/** Cached lazy children can still be attached; only their clipped on-screen bounds count. */
private class HomeContentFocus {
    private class Placement(val anchor: FocusAnchor) {
        var coordinates: LayoutCoordinates? = null

        fun visibleArea(below: Float): Rect? {
            val bounds = coordinates?.takeIf { it.isAttached }?.boundsInRoot() ?: return null
            return bounds.takeIf { it.width > 0 && it.bottom > max(it.top, below) }
        }
    }

    private val placements = mutableMapOf<FocusIdentity, Placement>()

    @Composable
    fun track(anchor: FocusAnchor): Modifier {
        val placement = remember(this, anchor.identity) { Placement(anchor) }
        DisposableEffect(placement) {
            placements[anchor.identity] = placement
            onDispose {
                if (placements[anchor.identity] === placement) placements.remove(anchor.identity)
            }
        }
        return Modifier.onGloballyPositioned { placement.coordinates = it }
    }

    fun enter(focus: TvFocus, previous: FocusAnchor?, below: Float) {
        if (previous != null && placements[previous.identity]?.visibleArea(below) != null &&
            focus.requester(previous)?.requestFocus() == true) return
        var first: FocusAnchor? = null
        var top = Float.POSITIVE_INFINITY
        var left = Float.POSITIVE_INFINITY
        for (placement in placements.values) {
            val visible = placement.visibleArea(below) ?: continue
            val y = max(visible.top, below)
            if (y < top || (y == top && visible.left < left)) {
                first = placement.anchor
                top = y
                left = visible.left
            }
        }
        first?.let { focus.requester(it)?.requestFocus() }
    }
}

private fun EmbyHomeSection.isWide() = kind == EmbySectionKind.CONTINUE || kind == EmbySectionKind.WIDE || kind == EmbySectionKind.LIBRARIES

@Composable
private fun HomeSectionStatus(section: EmbyHomeSection, retryModifier: Modifier, onRetry: () -> Unit) {
    when {
        section.error != null -> TvStatus(section.error, Modifier.padding(horizontal = TvSafe)) {
            Action(stringResource(R.string.tv_home_retry), onRetry, retryModifier)
        }
        section.loading || !section.loaded -> when {
            section.kind == EmbySectionKind.SPOTLIGHT && section.items.isEmpty() -> TvHeroSkeleton(height = 420.dp)
            section.items.isEmpty() -> TvShelfSkeleton(wide = section.isWide())
            else -> TvLoadingInline(stringResource(R.string.tv_home_loading))
        }
        section.items.isEmpty() -> TvStatus(stringResource(R.string.tv_home_section_empty))
    }
}

@Composable
private fun HomeShelf(
    client: EmbyClient, section: EmbyHomeSection, state: LazyListState, canFocus: Boolean,
    target: @Composable (FocusAnchor) -> Modifier, onMore: () -> Unit, onChoose: (EmbyItem, Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentSection by rememberUpdatedState(section)
    val more by rememberUpdatedState(onMore)
    LaunchedEffect(state, canFocus) {
        if (canFocus) snapshotFlow {
            val current = currentSection
            current.latestLibrary == null && current.hasMore && !current.loading && current.error == null &&
                (state.layoutInfo.visibleItemsInfo.maxOfOrNull { it.index } ?: -1) >= current.items.size - 7
        }.distinctUntilChanged().collect { if (it) more() }
    }
    LazyRow(state = state, contentPadding = PaddingValues(horizontal = TvSafe, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(18.dp), modifier = modifier.fillMaxWidth().focusGroup()) {
        itemsIndexed(section.items, key = { _, item -> item.id }) { index, item ->
            val anchor = mediaAnchor(section.id, item.id, index)
            // 默认的边缘滚动只保证卡片可见。遥控回到首项时还要恢复电视安全边距。
            val firstCard = if (index == 0) {
                val input = LocalTvInput.current
                var focused by remember { mutableStateOf(false) }
                LaunchedEffect(state, focused, input.remote, canFocus) {
                    if (focused && input.remote && canFocus && state.canScrollBackward) {
                        state.animateScrollToItem(0)
                    }
                }
                Modifier.onFocusChanged { focused = it.isFocused }
            } else Modifier
            val modifier = target(anchor).width(if (section.isWide()) 240.dp else 136.dp)
                .then(firstCard)
                .horizontalBoundary(index == 0, index == section.items.lastIndex)
            MediaTile(client, item, modifier,
                wide = section.isWide(), resume = section.kind == EmbySectionKind.CONTINUE,
                librarySummary = section.kind == EmbySectionKind.LIBRARIES) { onChoose(item, index) }
        }
    }
}

@Composable
private fun HomeFeatured(
    client: EmbyClient, section: EmbyHomeSection, canRotate: Boolean, ctaModifier: Modifier,
    onChoose: (EmbyItem) -> Unit, onInteract: () -> Unit, onRetry: () -> Unit, retryModifier: Modifier,
) {
    if (section.items.isEmpty()) {
        HomeSectionStatus(section, retryModifier, onRetry)
        return
    }
    val input = LocalTvInput.current
    var selectedId by rememberSaveable(section.id) { mutableStateOf(section.items.first().id) }
    val index = section.items.indexOfFirst { it.id == selectedId }.takeIf { it >= 0 } ?: 0
    val item = section.items[index]
    var interaction by remember { mutableIntStateOf(0) }
    val currentItems by rememberUpdatedState(section.items)
    val currentId by rememberUpdatedState(item.id)
    val choose by rememberUpdatedState(onChoose)
    val interact by rememberUpdatedState(onInteract)
    fun move(delta: Int, rememberFocus: Boolean = true) {
        val items = currentItems
        val current = items.indexOfFirst { it.id == currentId }.coerceAtLeast(0)
        selectedId = items[(current + delta + items.size) % items.size].id
        interaction++
        if (rememberFocus) interact()
    }
    LaunchedEffect(canRotate, input.held, input.touched, input.activity, item.id, interaction, section.items.size) {
        if (canRotate && !input.held && !input.touched && section.items.size > 1) {
            delay(6_500)
            move(1, rememberFocus = false)
        }
    }
    val animations = rememberTvAnimationsEnabled()
    val theme = HeyingTheme.colors
    val heroHorizontal = remember(theme.background) {
        Brush.horizontalGradient(
            0f to theme.background.copy(alpha = 0.94f),
            0.46f to theme.background.copy(alpha = 0.50f),
            0.78f to theme.background.copy(alpha = 0.12f),
            1f to Color.Transparent,
        )
    }
    val heroVertical = remember(theme.background) {
        Brush.verticalGradient(
            0f to Color.Transparent,
            0.55f to theme.background.copy(alpha = 0.25f),
            0.84f to theme.background.copy(alpha = 0.78f),
            1f to theme.background,
        )
    }
    Box(Modifier.fillMaxWidth().height(420.dp).pointerInput(section.id, section.items.size) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            var horizontal: Boolean? = null
            var triggered = false
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                val delta = change.position - down.position
                if (horizontal == null && max(abs(delta.x), abs(delta.y)) > viewConfiguration.touchSlop) {
                    horizontal = abs(delta.x) > abs(delta.y) * 1.2f
                }
                if (horizontal == true) {
                    change.consume()
                    if (!triggered) {
                        move(if (delta.x < 0) 1 else -1)
                        triggered = true
                    }
                }
            } while (event.changes.any { it.pressed })
        }
    }) {
        Crossfade(item, Modifier.fillMaxSize(), animationSpec = tween(if (animations) 300 else 0), label = "featured") { current ->
            Box(Modifier.fillMaxSize()) {
                Artwork(client, current.backdrop ?: current.thumb ?: current.poster, 1280, Modifier.fillMaxSize())
                Box(Modifier.fillMaxSize().background(heroHorizontal))
                Box(Modifier.fillMaxSize().background(heroVertical))
                Column(Modifier.align(Alignment.BottomStart).fillMaxWidth(.6f).padding(start = TvSafe, bottom = 94.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Artwork(client, current.logo, 480, Modifier.width(320.dp).height(76.dp), ContentScale.Fit, Alignment.CenterStart, showPlaceholder = false) {
                        Text(current.title, fontSize = 34.sp, lineHeight = 38.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    val metadata = listOfNotNull(current.year?.toString(), current.rating?.let { "★ ${rating(it)}" }, current.genres.firstOrNull()).joinToString(" · ")
                    if (metadata.isNotEmpty()) Text(metadata, color = theme.muted, fontSize = 16.sp)
                    current.overview?.takeIf { it.isNotBlank() }?.let {
                        Text(it, color = theme.onSurface.copy(alpha = 0.88f), fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (section.items.size > 1) Row(Modifier.align(Alignment.BottomEnd).padding(end = TvSafe, bottom = 24.dp)) {
                    section.items.forEachIndexed { indicatorIndex, entry ->
                        val label = stringResource(R.string.tv_home_featured_indicator, indicatorIndex + 1, section.items.size)
                        // Pointer-only indicators keep the carousel CTA as its sole D-pad entry.
                        TvTarget({ selectedId = entry.id; interaction++; interact() }, Modifier.size(48.dp)
                            .focusProperties { canFocus = false }.semantics { contentDescription = label }, plain = true) {
                            val active = entry.id == current.id
                            Box(Modifier.width(if (active) 20.dp else 7.dp).height(7.dp)
                                .clip(CircleShape)
                                .background(if (active) theme.primary else theme.muted.copy(alpha = 0.55f)))
                        }
                    }
                }
            }
        }
        Action(stringResource(R.string.tv_home_featured_details), {
            currentItems.firstOrNull { it.id == currentId }?.let { choose(it) }
        }, ctaModifier.align(Alignment.BottomStart).padding(start = TvSafe, bottom = 24.dp)
            .onPreviewKeyEvent {
                if (it.key == Key.DirectionLeft || it.key == Key.DirectionRight) {
                    if (it.type == KeyEventType.KeyDown && it.nativeKeyEvent.repeatCount == 0) move(if (it.key == Key.DirectionRight) 1 else -1)
                    true
                } else false
            }, primary = true)
    }
}
