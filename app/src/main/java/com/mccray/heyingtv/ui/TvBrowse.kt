package com.mccray.heyingtv.ui

import kotlinx.coroutines.flow.collect

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import com.mccray.heyingtv.LoadPhase
import com.mccray.heyingtv.R
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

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
    val entryAnchor = remember(route.key) { route.focusAnchor }
    var restoreAnchor by remember(route.key) { mutableStateOf(entryAnchor) }
    val focus = rememberTvFocus { route.focusAnchor = it }
    val grid = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    var draft by rememberSaveable(route.key) { mutableStateOf(page.query) }
    var displayedQuery by rememberSaveable(route.key) { mutableStateOf(page.query) }
    var editing by remember { mutableStateOf(false) }
    val back = control(BrowseHeader, "back")
    val search = control(BrowseHeader, "query")
    val submit = control(BrowseHeader, "submit")
    val retry = control(BrowseHeader, "retry")
    val emptyBack = control(BrowseHeader, "empty-back")
    val retryMore = control(BrowseGrid, "retry-more")
    val mediaView = control(BrowseHeader, "media-view")
    val folderView = control(BrowseHeader, "folder-view")
    val selectedView = if (route.folderView) folderView else mediaView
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

    val input = LocalTvInput.current
    val entryActivity = androidx.compose.runtime.remember { input.activity }
    var firstFocusPending by rememberSaveable { mutableStateOf(!route.search && route.focusAnchor == null) }
    LaunchedEffect(canFocus, page.initial, input.activity) {
        if (!firstFocusPending) return@LaunchedEffect
        if (entryActivity != input.activity) {
            firstFocusPending = false
        } else if (canFocus && input.remote && page.initial != LoadPhase.Loading && page.initial != LoadPhase.Unsubmitted) {
            firstFocusPending = false
            if (page.items.isNotEmpty()) {
                grid.reveal(0)
                focus.request(mediaAnchor(BrowseGrid, page.items.first().id, 0))
            } else if (page.initial == LoadPhase.Failed) focus.request(retry)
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
        } else when (saved) {
            retryMore -> if (route.page.append == AppendPhase.Failed && route.page.items.isNotEmpty()) {
                grid.reveal(route.page.items.size)
                retryMore
            } else safe
            retry -> if (route.page.initial == LoadPhase.Failed) {
                if (route.page.items.isNotEmpty()) grid.reveal(route.page.items.size)
                retry
            } else safe
            search, submit -> if (route.search) saved else back
            mediaView, folderView -> if (route.canChooseView) saved else back
            emptyBack -> if (route.page.items.isEmpty() && route.page.initial == LoadPhase.Ready) emptyBack else safe
            else -> back
        }
    }

    // The saved comparison avoids resetting a returned route's scroll position.
    LaunchedEffect(page.query) {
        if (displayedQuery != page.query) {
            displayedQuery = page.query
            grid.scrollToItem(0)
        }
    }
    LaunchedEffect(grid, route, canFocus) {
        if (canFocus) snapshotFlow {
            val current = route.page
            Triple(current.items.size, grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1,
                current.append == AppendPhase.Idle && current.initial == LoadPhase.Ready)
        }.collect { (count, last, ready) ->
            if (ready && count > 0 && last >= 0 && last >= count - 7) model.loadMore()
        }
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
        }, backModifier = Modifier.anchor(focus, back).focusProperties { this.canFocus = canFocus }) {
            if (page.items.isNotEmpty()) Text(
                if (page.totalCount != null) stringResource(R.string.tv_browse_loaded_total, page.items.size, page.totalCount)
                else stringResource(R.string.tv_browse_loaded, page.items.size),
                color = theme.muted, fontSize = 14.sp,
            )
        }
        if (route.canChooseView) {
            val mediaLabel = when (route.library?.collectionType) {
                "movies" -> R.string.tv_browse_movies
                "tvshows" -> R.string.tv_browse_series
                else -> R.string.tv_browse_media
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = TvSafe, vertical = 6.dp)
                .onPreviewKeyEvent {
                    if (it.key == Key.DirectionDown && route.page.items.isNotEmpty()) {
                        if (it.type == KeyEventType.KeyDown) enterResults()
                        true
                    } else false
                }, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (folders in listOf(false, true)) {
                    val anchor = if (folders) folderView else mediaView
                    TvTarget(onClick = {
                        route.focusAnchor = anchor
                        if (route.folderView != folders) {
                            model.chooseLibraryView(folders)
                            scope.launch { grid.scrollToItem(0) }
                        }
                    }, modifier = Modifier.anchor(focus, anchor).focusProperties { this.canFocus = canFocus }
                        .upTo { focus.requester(back)?.requestFocus() ?: false },
                        selected = route.folderView == folders, scaleOnFocus = false) {
                        Text(stringResource(if (folders) R.string.tv_browse_folders else mediaLabel),
                            Modifier.padding(horizontal = 18.dp), fontSize = 16.sp)
                    }
                }
            }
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
                    Modifier.anchor(focus, search).focusProperties { this.canFocus = canFocus },
                    hint = stringResource(R.string.tv_browse_query_hint), action = ImeAction.Search,
                    editing = editing,
                    onEdit = { route.focusAnchor = search; editing = true },
                    onLeave = { editing = false; keyboard?.hide() },
                    onSubmit = { submitSearch(search) },
                )
            }
            Action(stringResource(R.string.tv_browse_search_action), { submitSearch(submit) },
                Modifier.anchor(focus, submit).focusProperties { this.canFocus = canFocus })
        }

        if (page.items.isEmpty()) {
            if (page.initial == LoadPhase.Loading) {
                val pulse = rememberLoadingPulse()
                val skeletonShape = RoundedCornerShape(9.dp)
                LazyVerticalGrid(
                    GridCells.Adaptive(136.dp),
                    Modifier.weight(1f).fillMaxWidth().graphicsLayer { alpha = pulse },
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
                when (page.initial) {
                    LoadPhase.Unsubmitted -> TvStatus(stringResource(R.string.tv_browse_search_prompt))
                    LoadPhase.Loading -> Unit
                    LoadPhase.Failed -> TvStatus(page.initialError ?: stringResource(R.string.tv_browse_load_failed)) {
                        Action(stringResource(R.string.tv_browse_retry), {
                            route.focusAnchor = retry
                            model.refresh()
                        }, Modifier.anchor(focus, retry).focusProperties { this.canFocus = canFocus })
                    }
                    LoadPhase.Ready -> TvStatus(stringResource(
                        if (route.search) R.string.tv_browse_no_results else R.string.tv_browse_empty,
                    )) {
                        Action(stringResource(R.string.tv_browse_return), {
                            route.focusAnchor = emptyBack
                            onBack()
                        }, Modifier.anchor(focus, emptyBack).focusProperties { this.canFocus = canFocus })
                    }
                }
            }
        } else LazyVerticalGrid(
            GridCells.Adaptive(136.dp), Modifier.weight(1f).fillMaxWidth(), state = grid,
            contentPadding = PaddingValues(start = TvSafe, end = TvSafe, top = 16.dp, bottom = TvSafe),
            horizontalArrangement = Arrangement.spacedBy(20.dp), verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            itemsIndexed(page.items, key = { _, item -> item.id }, contentType = { _, _ -> "media" }) { index, item ->
                val anchor = mediaAnchor(BrowseGrid, item.id, index)
                MediaTile(client, item, Modifier.anchor(focus, anchor)
                    .focusProperties { this.canFocus = canFocus }
                    .upTo {
                        if (grid.layoutInfo.visibleItemsInfo.any { it.index == index && it.row == 0 }) {
                            focus.requester(if (route.canChooseView) selectedView else safe)?.requestFocus() ?: false
                        } else false
                    }, folderFrame = item.kind == EmbyKind.LIBRARY) {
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
                        }, Modifier.anchor(focus, retry).focusProperties { this.canFocus = canFocus })
                    }
                    page.initial == LoadPhase.Loading || page.append == AppendPhase.Loading ->
                        TvLoadingInline(stringResource(R.string.tv_browse_loading))
                    page.append == AppendPhase.Failed -> TvStatus(page.pageError ?: stringResource(R.string.tv_browse_more_failed)) {
                        Action(stringResource(R.string.tv_browse_retry_more), {
                            route.focusAnchor = retryMore
                            model.retryMore()
                        }, Modifier.anchor(focus, retryMore).focusProperties { this.canFocus = canFocus })
                    }
                    page.append == AppendPhase.End -> TvStatus(stringResource(R.string.tv_browse_end))
                }
            }
        }
    }
}
