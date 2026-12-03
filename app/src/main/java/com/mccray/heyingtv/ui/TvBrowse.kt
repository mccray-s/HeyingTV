package com.mccray.heyingtv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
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
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.mccray.heyingtv.AppendPhase
import com.mccray.heyingtv.EmbyClient
import com.mccray.heyingtv.EmbyKind
import com.mccray.heyingtv.EmbyRoute
import com.mccray.heyingtv.EmbyViewModel
import com.mccray.heyingtv.LibraryFilters
import com.mccray.heyingtv.LibraryView
import com.mccray.heyingtv.LoadPhase
import com.mccray.heyingtv.R
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private const val BrowseGrid = "browse-grid"
private const val BrowseHeader = "browse-header"

@Composable
internal fun BrowseScreen(
    client: EmbyClient,
    route: EmbyRoute.Browse,
    model: EmbyViewModel,
    canFocus: Boolean,
    onBack: () -> Unit,
) {
    val page = route.page
    val query = route.libraryQuery
    val entryAnchor = remember(route.key) { route.focusAnchor }
    var restoreAnchor by remember(route.key) { mutableStateOf(entryAnchor) }
    val focus = rememberTvFocus { route.focusAnchor = it }
    val grid = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    var draft by rememberSaveable(route.key) { mutableStateOf(page.query) }
    var displayedQuery by rememberSaveable(route.key) { mutableStateOf(page.query) }
    val currentLibraryKey = if (route.canChooseView) libraryQueryKey(query) else ""
    var displayedLibraryKey by rememberSaveable(route.key) { mutableStateOf(currentLibraryKey) }
    var editing by remember { mutableStateOf(false) }
    var openPanel by remember { mutableStateOf<LibraryControlPanel?>(null) }
    var returnPanelAnchor by remember { mutableStateOf<FocusAnchor?>(null) }
    val controlsEnabled = canFocus && openPanel == null

    val back = control(BrowseHeader, "back")
    val search = control(BrowseHeader, "query")
    val submit = control(BrowseHeader, "submit")
    val retry = control(BrowseHeader, "retry")
    val emptyBack = control(BrowseHeader, "empty-back")
    val emptyClear = control(BrowseHeader, "empty-clear")
    val retryMore = control(BrowseGrid, "retry-more")
    val sortAnchor = control(BrowseHeader, "sort")
    val filterAnchor = control(BrowseHeader, "filter")
    val clearFiltersAnchor = control(BrowseHeader, "clear-filters")
    val selectedViewAnchor = if (route.canChooseView) {
        val active = query.view.takeIf { it in route.libraryViews } ?: route.libraryViews.firstOrNull()
        active?.let(::libraryViewAnchor) ?: sortAnchor
    } else back
    val filteredEmpty = route.canChooseView && query.view.supportsFilters && query.filters.count > 0
    val safe = if (route.search) search else back

    fun submitSearch(anchor: FocusAnchor) {
        route.focusAnchor = anchor
        editing = false
        keyboard?.hide()
        val term = draft.trim()
        draft = term
        model.search(term)
    }

    fun enterResults(): Boolean {
        if (route.page.items.isEmpty()) return false
        scope.launch {
            grid.reveal(0)
            route.page.items.firstOrNull()?.let { focus.request(mediaAnchor(BrowseGrid, it.id, 0)) }
        }
        return true
    }

    fun enterBelowToolbar(): Boolean = when {
        route.page.items.isNotEmpty() -> enterResults()
        route.page.initial == LoadPhase.Failed -> focus.requester(retry)?.requestFocus() ?: false
        route.page.initial == LoadPhase.Ready -> {
            val target = if (filteredEmpty) emptyClear else emptyBack
            focus.requester(target)?.requestFocus() ?: false
        }
        else -> false
    }

    val input = LocalTvInput.current
    val coverPrefetcher = rememberCoverPrefetcher(client)
    val fastFling = remember { mutableStateOf(false) }
    val deferTiles = remember(input) { derivedStateOf { fastFling.value && !input.remote } }
    val fling = rememberFastTouchFling(fastFling, { grid.isScrollInProgress }) { grid.layoutInfo.viewportSize.height }
    val gridDensity = LocalDensity.current
    val captionHeights = remember(gridDensity) { IntArray(2) }
    val entryActivity = remember { input.activity }
    var firstFocusPending by rememberSaveable { mutableStateOf(!route.search && route.focusAnchor == null) }
    LaunchedEffect(controlsEnabled, page.initial, input.activity) {
        if (!firstFocusPending) return@LaunchedEffect
        if (entryActivity != input.activity) {
            firstFocusPending = false
        } else if (controlsEnabled && input.remote && page.initial != LoadPhase.Loading && page.initial != LoadPhase.Unsubmitted) {
            firstFocusPending = false
            if (page.items.isNotEmpty()) {
                grid.reveal(0)
                focus.request(mediaAnchor(BrowseGrid, page.items.first().id, 0))
            } else if (page.initial == LoadPhase.Failed) focus.request(retry)
        }
    }

    LaunchedEffect(openPanel) {
        if (openPanel == null) {
            val target = returnPanelAnchor ?: return@LaunchedEffect
            returnPanelAnchor = null
            withFrameNanos { }
            if (canFocus && input.remote) focus.request(target)
        }
    }

    RestoreTvFocus(focus, canFocus, route.key) {
        val saved = restoreAnchor ?: route.focusAnchor ?: safe
        restoreAnchor = null
        if (saved.sectionId == BrowseGrid && saved.itemId != null) {
            snapshotFlow { route.page.initial }.first { it != LoadPhase.Loading }
            val items = route.page.items
            val index = items.indexOfFirst { it.id == saved.itemId }.takeIf { it >= 0 }
                ?: saved.previousIndex.takeIf { items.isNotEmpty() }?.coerceIn(items.indices)
            if (index != null) {
                grid.reveal(index)
                mediaAnchor(BrowseGrid, items[index].id, index)
            } else safe
        } else when {
            saved == retryMore -> if (route.page.append == AppendPhase.Failed && route.page.items.isNotEmpty()) {
                grid.reveal(route.page.items.size)
                retryMore
            } else safe
            saved == retry -> if (route.page.initial == LoadPhase.Failed) {
                if (route.page.items.isNotEmpty()) grid.reveal(route.page.items.size)
                retry
            } else safe
            saved == search || saved == submit -> if (route.search) saved else back
            saved == sortAnchor -> if (route.canChooseView) sortAnchor else back
            saved == filterAnchor -> when {
                route.canChooseView && route.libraryQuery.view.supportsFilters -> filterAnchor
                route.canChooseView -> selectedViewAnchor
                else -> back
            }
            saved == clearFiltersAnchor -> when {
                route.canChooseView && route.libraryQuery.view.supportsFilters && route.libraryQuery.filters.count > 0 -> clearFiltersAnchor
                route.canChooseView && route.libraryQuery.view.supportsFilters -> filterAnchor
                route.canChooseView -> selectedViewAnchor
                else -> back
            }
            saved.sectionId == BrowseHeader && saved.controlId.startsWith("view:") -> when {
                route.canChooseView && route.libraryViews.any { libraryViewAnchor(it) == saved } -> saved
                route.canChooseView -> selectedViewAnchor
                else -> back
            }
            saved == emptyClear -> if (route.page.items.isEmpty() && route.page.initial == LoadPhase.Ready && filteredEmpty) emptyClear else safe
            saved == emptyBack -> if (route.page.items.isEmpty() && route.page.initial == LoadPhase.Ready) emptyBack else safe
            else -> back
        }
    }

    // The saved comparisons avoid resetting a returned route's scroll position on real Back navigation.
    LaunchedEffect(page.query) {
        if (displayedQuery != page.query) {
            displayedQuery = page.query
            grid.scrollToItem(0)
        }
    }
    LaunchedEffect(currentLibraryKey) {
        if (displayedLibraryKey != currentLibraryKey) {
            displayedLibraryKey = currentLibraryKey
            grid.scrollToItem(0)
        }
    }
    LaunchedEffect(grid, route, controlsEnabled) {
        if (controlsEnabled) snapshotFlow {
            val current = route.page
            val count = current.items.size
            if (count == 0 || current.append != AppendPhase.Idle || current.initial != LoadPhase.Ready) {
                return@snapshotFlow 0
            }
            val last = grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: return@snapshotFlow 0
            if (last >= count - 7) count else 0
        }.collect { count ->
            if (count != 0) model.loadMore()
        }
    }
    LaunchedEffect(grid, coverPrefetcher, controlsEnabled) {
        if (!controlsEnabled) return@LaunchedEffect
        snapshotFlow {
            if (input.touched || grid.isScrollInProgress) return@snapshotFlow emptyList()
            val current = route.page
            if (current.initial != LoadPhase.Ready || current.items.isEmpty()) return@snapshotFlow emptyList()
            val last = grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: return@snapshotFlow emptyList()
            coverCandidates(current.items, last + 1, MaxCoverPrefetch, wide = false)
        }.collectLatest(coverPrefetcher::load)
    }

    val theme = HeyingTheme.colors
    val ambientStage = theme.ambientStage
    val title = when {
        route.search -> stringResource(R.string.tv_browse_search_title)
        route.latest -> stringResource(R.string.tv_browse_latest_title, route.library?.title.orEmpty())
        else -> route.library?.title ?: stringResource(R.string.tv_browse_all_title)
    }
    Column(Modifier.fillMaxSize().background(theme.background).drawWithCache {
        val glow = Brush.radialGradient(
            colors = listOf(ambientStage.copy(alpha = 0.32f), Color.Transparent),
            center = Offset(size.width * 0.80f, 0f),
            radius = size.width * 0.72f,
        )
        onDrawBehind { drawRect(glow) }
    }.imePadding()) {
        TvHeader(title, {
            editing = false
            keyboard?.hide()
            onBack()
        }, backModifier = Modifier.anchor(focus, back)
            .focusProperties { this.canFocus = controlsEnabled }
            .onPreviewKeyEvent { event ->
                if (route.canChooseView && event.key == Key.DirectionDown) {
                    if (event.type == KeyEventType.KeyDown) focus.requester(selectedViewAnchor)?.requestFocus()
                    true
                } else false
            }) {
            if (page.items.isNotEmpty()) Text(
                if (page.totalCount != null) stringResource(R.string.tv_browse_loaded_total, page.items.size, page.totalCount)
                else stringResource(R.string.tv_browse_loaded, page.items.size),
                color = theme.muted, fontSize = 14.sp,
            )
        }
        if (route.canChooseView) {
            LibraryControlBar(
                views = route.libraryViews,
                query = query,
                collectionType = route.library?.collectionType,
                focus = focus,
                canFocus = controlsEnabled,
                sortAnchor = sortAnchor,
                filterAnchor = filterAnchor,
                clearFiltersAnchor = clearFiltersAnchor,
                onUp = { focus.requester(back)?.requestFocus() ?: false },
                onDown = ::enterBelowToolbar,
                onSelectView = { view ->
                    val anchor = libraryViewAnchor(view)
                    route.focusAnchor = anchor
                    if (query.view != view) {
                        model.chooseLibraryView(view)
                        scope.launch { grid.scrollToItem(0) }
                    }
                },
                onOpenSort = {
                    route.focusAnchor = sortAnchor
                    returnPanelAnchor = sortAnchor
                    openPanel = LibraryControlPanel.Sort
                },
                onOpenFilter = {
                    route.focusAnchor = filterAnchor
                    returnPanelAnchor = filterAnchor
                    if (route.libraryFacets == null && !route.libraryFacetsLoading) {
                        model.loadLibraryFacets()
                    }
                    openPanel = LibraryControlPanel.Filter
                },
                onClearFilters = {
                    route.focusAnchor = filterAnchor
                    model.setLibraryFilters(LibraryFilters())
                    scope.launch {
                        grid.scrollToItem(0)
                        if (input.remote) {
                            withFrameNanos { }
                            focus.request(filterAnchor)
                        }
                    }
                },
            )
        }
        if (route.search) Row(
            Modifier.fillMaxWidth().padding(horizontal = TvSafe, vertical = 12.dp)
                .onPreviewKeyEvent {
                    if (!editing && !imeVisible && it.key == Key.DirectionDown && route.page.items.isNotEmpty()) {
                        if (it.type == KeyEventType.KeyDown) enterResults()
                        true
                    } else false
                },
            horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.Bottom,
        ) {
            Box(Modifier.weight(1f)) {
                RemoteTextField(
                    draft, { draft = it }, stringResource(R.string.tv_browse_query_label),
                    Modifier.anchor(focus, search).focusProperties { this.canFocus = controlsEnabled },
                    hint = stringResource(R.string.tv_browse_query_hint), action = ImeAction.Search,
                    editing = editing,
                    onEdit = { route.focusAnchor = search; editing = true },
                    onLeave = { editing = false; keyboard?.hide() },
                    onSubmit = { submitSearch(search) },
                )
            }
            Action(stringResource(R.string.tv_browse_search_action), { submitSearch(submit) },
                Modifier.anchor(focus, submit).focusProperties { this.canFocus = controlsEnabled })
        }

        if (page.items.isEmpty()) {
            if (page.initial == LoadPhase.Loading) {
                val pulse = rememberLoadingPulse()
                val skeletonShape = RoundedCornerShape(9.dp)
                LazyVerticalGrid(
                    GridCells.Adaptive(136.dp),
                    Modifier.weight(1f).fillMaxWidth().graphicsLayer { alpha = pulse.value },
                    userScrollEnabled = false,
                    contentPadding = PaddingValues(start = TvSafe, end = TvSafe, top = 16.dp, bottom = TvSafe),
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                    verticalArrangement = Arrangement.spacedBy(24.dp),
                ) {
                    items(12) {
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(
                                Modifier.fillMaxWidth().aspectRatio(2f / 3f)
                                    .clip(skeletonShape)
                                    .background(theme.skeletonBase)
                                    .border(1.dp, theme.hairline, skeletonShape)
                            )
                            Box(
                                Modifier.fillMaxWidth(0.75f).height(12.dp)
                                    .clip(CircleShape)
                                    .background(theme.skeletonHighlight.copy(alpha = 0.55f))
                            )
                            Box(
                                Modifier.fillMaxWidth(0.45f).height(10.dp)
                                    .clip(CircleShape)
                                    .background(theme.skeletonBase)
                            )
                        }
                    }
                }
            } else Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = TvSafe), contentAlignment = Alignment.Center) {
                val upToToolbar: Modifier.() -> Modifier = {
                    if (route.canChooseView) upTo { focus.requester(selectedViewAnchor)?.requestFocus() ?: false } else this
                }
                when (page.initial) {
                    LoadPhase.Unsubmitted -> TvStatus(stringResource(R.string.tv_browse_search_prompt))
                    LoadPhase.Loading -> Unit
                    LoadPhase.Failed -> TvStatus(page.initialError ?: stringResource(R.string.tv_browse_load_failed)) {
                        Action(stringResource(R.string.tv_browse_retry), {
                            route.focusAnchor = retry
                            model.refresh()
                        }, Modifier.anchor(focus, retry).focusProperties { this.canFocus = controlsEnabled }.upToToolbar())
                    }
                    LoadPhase.Ready -> TvStatus(stringResource(
                        when {
                            route.search -> R.string.tv_browse_no_results
                            filteredEmpty -> R.string.tv_browse_filtered_empty
                            else -> R.string.tv_browse_empty
                        },
                    )) {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (filteredEmpty) {
                                Action(
                                    stringResource(R.string.tv_browse_filter_clear_all),
                                    {
                                        route.focusAnchor = filterAnchor
                                        model.setLibraryFilters(LibraryFilters())
                                        scope.launch {
                                            grid.scrollToItem(0)
                                            if (input.remote) {
                                                withFrameNanos { }
                                                focus.request(filterAnchor)
                                            }
                                        }
                                    },
                                    Modifier.anchor(focus, emptyClear).focusProperties { this.canFocus = controlsEnabled }.upToToolbar(),
                                    primary = true,
                                )
                            }
                            Action(stringResource(R.string.tv_browse_return), {
                                route.focusAnchor = emptyBack
                                onBack()
                            }, Modifier.anchor(focus, emptyBack).focusProperties { this.canFocus = controlsEnabled }.upToToolbar())
                        }
                    }
                }
            }
        } else LazyVerticalGrid(
            GridCells.Adaptive(136.dp), Modifier.weight(1f).fillMaxWidth(), state = grid,
            contentPadding = PaddingValues(start = TvSafe, end = TvSafe, top = 16.dp, bottom = TvSafe),
            horizontalArrangement = Arrangement.spacedBy(20.dp), verticalArrangement = Arrangement.spacedBy(24.dp),
            flingBehavior = fling,
        ) {
            itemsIndexed(page.items, key = { _, item -> item.id }, contentType = { _, _ -> "media" }) { index, item ->
                val anchor = mediaAnchor(BrowseGrid, item.id, index)
                // Emby exposes series folders as Series, not Folder, in the non-recursive view.
                val folderCard = item.kind == EmbyKind.LIBRARY ||
                    (query.view == LibraryView.Folders && item.kind == EmbyKind.SERIES)
                val captionKind = if (item.kind == EmbyKind.LIBRARY) 0 else 1
                if (!mountOnceIdle(deferTiles)) {
                    val measured = captionHeights[captionKind]
                    val caption = if (measured > 0) with(gridDensity) { measured.toDp() }
                        else if (captionKind == 0) 32.dp else 48.dp
                    Column(Modifier.fillMaxWidth()) {
                        MediaTilePreview(client, item, Modifier.fillMaxWidth(), folderFrame = folderCard)
                        Spacer(Modifier.height(caption))
                    }
                    return@itemsIndexed
                }
                MediaTile(client, item, Modifier.anchor(focus, anchor)
                    .onSizeChanged { size ->
                        captionHeights[captionKind] = (size.height - (size.width * 1.5f).roundToInt()).coerceAtLeast(0)
                    }
                    .focusProperties { this.canFocus = controlsEnabled }
                    .upTo {
                        if (grid.layoutInfo.visibleItemsInfo.any { it.index == index && it.row == 0 }) {
                            focus.requester(if (route.canChooseView) selectedViewAnchor else safe)?.requestFocus() ?: false
                        } else false
                    }, folderFrame = folderCard) {
                    route.focusAnchor = anchor
                    model.openEntry(item)
                }
            }
            item(key = "browse-tail", span = { GridItemSpan(maxLineSpan) }, contentType = "status") {
                when {
                    page.initial == LoadPhase.Failed -> TvStatus(page.initialError ?: stringResource(R.string.tv_browse_load_failed)) {
                        Action(stringResource(R.string.tv_browse_retry), {
                            route.focusAnchor = retry
                            model.refresh()
                        }, Modifier.anchor(focus, retry).focusProperties { this.canFocus = controlsEnabled })
                    }
                    page.initial == LoadPhase.Loading || page.append == AppendPhase.Loading ->
                        TvLoadingInline(stringResource(R.string.tv_browse_loading))
                    page.append == AppendPhase.Failed -> TvStatus(page.pageError ?: stringResource(R.string.tv_browse_more_failed)) {
                        Action(stringResource(R.string.tv_browse_retry_more), {
                            route.focusAnchor = retryMore
                            model.retryMore()
                        }, Modifier.anchor(focus, retryMore).focusProperties { this.canFocus = controlsEnabled })
                    }
                    page.append == AppendPhase.End -> TvStatus(stringResource(R.string.tv_browse_end))
                }
            }
        }
    }

    if (route.canChooseView) {
        when (openPanel) {
            LibraryControlPanel.Sort -> LibrarySortDialog(
                view = query.view,
                currentSort = query.sort,
                descending = query.descending,
                onSelect = { sort, descending ->
                    if (sort != query.sort || descending != query.descending) {
                        model.setLibrarySort(sort, descending)
                        scope.launch { grid.scrollToItem(0) }
                    }
                },
                onClose = { openPanel = null },
            )
            LibraryControlPanel.Filter -> LibraryFilterDialog(
                initialFilters = query.filters,
                facets = route.libraryFacets,
                facetsLoading = route.libraryFacetsLoading,
                facetsError = route.libraryFacetsError,
                onLoadFacets = model::loadLibraryFacets,
                onApply = { filters ->
                    if (filters != query.filters) {
                        model.setLibraryFilters(filters)
                        scope.launch { grid.scrollToItem(0) }
                    }
                },
                onClose = { openPanel = null },
            )
            null -> Unit
        }
    }
}
