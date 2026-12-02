package com.mccray.heyingtv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalTextStyle
import androidx.tv.material3.Text
import com.mccray.heyingtv.LibraryFacets
import com.mccray.heyingtv.LibraryFilters
import com.mccray.heyingtv.LibraryQuery
import com.mccray.heyingtv.LibrarySort
import com.mccray.heyingtv.LibraryView
import com.mccray.heyingtv.R
import com.mccray.heyingtv.WatchFilter
import com.mccray.heyingtv.sortOptions

private const val LibraryToolbarSection = "browse-header"
private val ToolbarRailShape = RoundedCornerShape(12.dp)
private val ToolbarChipShape = RoundedCornerShape(9.dp)
private val DialogSurfaceShape = RoundedCornerShape(16.dp)
private val SegmentShape = RoundedCornerShape(10.dp)

internal enum class LibraryControlPanel { Sort, Filter }

internal fun libraryViewAnchor(view: LibraryView): FocusAnchor = control(LibraryToolbarSection, "view:${view.name}")

internal fun libraryQueryKey(query: LibraryQuery): String =
    "${query.view.name}|${query.sort.name}|${query.descending}|${query.filters.watch.name}|${query.filters.genre.orEmpty()}|${query.filters.year ?: ""}"

internal fun libraryViewLabelRes(view: LibraryView, collectionType: String?): Int = when (view) {
    LibraryView.Media -> when (collectionType) {
        "movies" -> R.string.tv_browse_movies
        "tvshows" -> R.string.tv_browse_series
        else -> R.string.tv_browse_media
    }
    LibraryView.Collections -> R.string.tv_browse_collections
    LibraryView.Favorites -> R.string.tv_browse_favorites
    LibraryView.Folders -> R.string.tv_browse_folders
}

internal fun librarySortLabelRes(sort: LibrarySort): Int = when (sort) {
    LibrarySort.Name -> R.string.tv_browse_sort_name
    LibrarySort.Added -> R.string.tv_browse_sort_added
    LibrarySort.Released -> R.string.tv_browse_sort_released
    LibrarySort.Rating -> R.string.tv_browse_sort_rating
}

internal fun watchFilterLabelRes(filter: WatchFilter): Int = when (filter) {
    WatchFilter.All -> R.string.tv_browse_filter_watch_all
    WatchFilter.Unplayed -> R.string.tv_browse_filter_watch_unplayed
    WatchFilter.Played -> R.string.tv_browse_filter_watch_played
}

@Composable
internal fun LibraryControlBar(
    views: List<LibraryView>,
    query: LibraryQuery,
    collectionType: String?,
    focus: TvFocus,
    canFocus: Boolean,
    sortAnchor: FocusAnchor,
    filterAnchor: FocusAnchor,
    clearFiltersAnchor: FocusAnchor,
    onUp: () -> Boolean,
    onDown: () -> Boolean,
    onSelectView: (LibraryView) -> Unit,
    onOpenSort: () -> Unit,
    onOpenFilter: () -> Unit,
    onClearFilters: () -> Unit,
) {
    val theme = HeyingTheme.colors
    val showFilter = query.view.supportsFilters
    val activeFilterCount = if (showFilter) query.filters.count else 0
    val showClear = activeFilterCount > 0
    val sortName = stringResource(librarySortLabelRes(query.sort))
    val sortButtonText = stringResource(
        if (query.descending) R.string.tv_browse_sort_button_desc else R.string.tv_browse_sort_button_asc,
        sortName,
    )

    Column(Modifier.fillMaxWidth().padding(horizontal = TvSafe)) {
        Row(
            Modifier.fillMaxWidth()
                .padding(top = 4.dp, bottom = 6.dp)
                .focusGroup()
                .onPreviewKeyEvent { event ->
                    if (event.key == Key.DirectionDown) {
                        if (event.type == KeyEventType.KeyDown) onDown()
                        true
                    } else false
                },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (views.isNotEmpty()) {
                    Row(
                        Modifier.horizontalScroll(rememberScrollState())
                            .clip(ToolbarRailShape)
                            .background(theme.panelSurface.copy(alpha = 0.78f))
                            .border(1.dp, theme.hairline, ToolbarRailShape)
                            .padding(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        views.forEachIndexed { index, view ->
                            val anchor = libraryViewAnchor(view)
                            LibraryViewTab(
                                label = stringResource(libraryViewLabelRes(view, collectionType ?: query.collectionType)),
                                selected = query.view == view,
                                modifier = Modifier.anchor(focus, anchor)
                                    .focusProperties { this.canFocus = canFocus }
                                    .horizontalBoundary(first = index == 0, last = false)
                                    .upTo(onUp),
                                onClick = { onSelectView(view) },
                            )
                        }
                    }
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                LibraryToolbarButton(
                    label = sortButtonText,
                    active = false,
                    modifier = Modifier.anchor(focus, sortAnchor)
                        .focusProperties { this.canFocus = canFocus }
                        .horizontalBoundary(first = views.isEmpty(), last = !showFilter)
                        .upTo(onUp),
                    onClick = onOpenSort,
                )

                if (showFilter) {
                    LibraryToolbarButton(
                        label = stringResource(R.string.tv_browse_filter),
                        active = activeFilterCount > 0,
                        badgeCount = activeFilterCount.takeIf { it > 0 },
                        modifier = Modifier.anchor(focus, filterAnchor)
                            .focusProperties { this.canFocus = canFocus }
                            .horizontalBoundary(first = false, last = !showClear)
                            .upTo(onUp),
                        onClick = onOpenFilter,
                    )
                }

                if (showClear) {
                    LibraryToolbarButton(
                        label = stringResource(R.string.tv_browse_filter_clear),
                        active = false,
                        leadingClose = true,
                        modifier = Modifier.anchor(focus, clearFiltersAnchor)
                            .focusProperties { this.canFocus = canFocus }
                            .horizontalBoundary(first = false, last = true)
                            .upTo(onUp),
                        onClick = onClearFilters,
                    )
                }
            }
        }

        if (showClear) {
            ActiveFilterSummaryStrip(query.filters)
        }

        Spacer(Modifier.fillMaxWidth().padding(top = 4.dp).height(1.dp).background(theme.hairline))
    }
}

@Composable
private fun LibraryViewTab(
    label: String,
    selected: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val input = LocalTvInput.current
    val theme = HeyingTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val pressed by interaction.collectIsPressedAsState()
    val lit = focused && input.remote

    val bg = when {
        lit -> theme.focusIvory
        selected -> theme.primary.copy(alpha = 0.16f)
        else -> Color.Transparent
    }
    val border = when {
        lit -> Color.Transparent
        selected -> theme.primary.copy(alpha = 0.42f)
        else -> Color.Transparent
    }
    val textColor = when {
        lit -> theme.focusInk
        selected -> theme.primary
        else -> theme.muted
    }

    Row(
        modifier
            .heightIn(min = 40.dp)
            .graphicsLayer { alpha = if (pressed) 0.72f else 1f }
            .clip(ToolbarChipShape)
            .background(bg)
            .then(if (border != Color.Transparent) Modifier.border(1.dp, border, ToolbarChipShape) else Modifier)
            .semantics { this.selected = selected }
            .clickable(interactionSource = interaction, indication = null, role = Role.Tab, onClick = onClick)
            .padding(horizontal = 15.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        if (selected) {
            Box(
                Modifier.size(6.dp).clip(CircleShape)
                    .background(if (lit) theme.railActiveBar else theme.primary)
            )
        }
        Text(
            label,
            color = textColor,
            fontSize = 15.sp,
            fontWeight = if (lit || selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun LibraryToolbarButton(
    label: String,
    active: Boolean,
    modifier: Modifier,
    badgeCount: Int? = null,
    leadingClose: Boolean = false,
    onClick: () -> Unit,
) {
    val input = LocalTvInput.current
    val theme = HeyingTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val pressed by interaction.collectIsPressedAsState()
    val lit = focused && input.remote

    val bg = when {
        lit -> theme.focusIvory
        active -> theme.primary.copy(alpha = 0.16f)
        else -> theme.panelSurface
    }
    val border = when {
        lit -> Color.Transparent
        active -> theme.primary.copy(alpha = 0.44f)
        else -> theme.panelBorder
    }
    val fg = when {
        lit -> theme.focusInk
        active -> theme.primary
        else -> theme.onSurface.copy(alpha = 0.92f)
    }

    Row(
        modifier
            .heightIn(min = 42.dp)
            .graphicsLayer { alpha = if (pressed) 0.72f else 1f }
            .clip(ToolbarChipShape)
            .background(bg)
            .then(if (border != Color.Transparent) Modifier.border(1.dp, border, ToolbarChipShape) else Modifier)
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        if (leadingClose) {
            Icon(Icons.Default.Close, contentDescription = null, Modifier.size(15.dp), tint = fg)
        }
        Text(
            label,
            color = fg,
            fontSize = 14.sp,
            fontWeight = if (lit || active) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
        )
        if (badgeCount != null) {
            Box(
                Modifier.widthIn(min = 20.dp).height(20.dp)
                    .clip(CircleShape)
                    .background(if (lit) theme.focusInk else theme.primary)
                    .padding(horizontal = 5.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    badgeCount.toString(),
                    color = if (lit) theme.focusIvory else theme.onPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                )
            }
        }
    }
}

@Composable
private fun ActiveFilterSummaryStrip(filters: LibraryFilters) {
    val theme = HeyingTheme.colors
    Row(
        Modifier.fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(top = 2.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            stringResource(R.string.tv_browse_filter_active_count, filters.count),
            color = theme.primary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
        )
        if (filters.watch != WatchFilter.All) {
            ActiveFilterChip(stringResource(watchFilterLabelRes(filters.watch)))
        }
        filters.genre?.let { genre ->
            ActiveFilterChip(genre)
        }
        filters.year?.let { year ->
            ActiveFilterChip(year.toString())
        }
    }
}

@Composable
private fun ActiveFilterChip(text: String) {
    val theme = HeyingTheme.colors
    Box(
        Modifier.clip(CircleShape)
            .background(theme.panelSurface)
            .border(1.dp, theme.panelBorder, CircleShape)
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Text(
            text,
            color = theme.onSurface.copy(alpha = 0.88f),
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
        )
    }
}

@Composable
internal fun LibrarySortDialog(
    view: LibraryView,
    currentSort: LibrarySort,
    descending: Boolean,
    onSelect: (LibrarySort, Boolean) -> Unit,
    onClose: () -> Unit,
) {
    val input = LocalTvInput.current
    val theme = HeyingTheme.colors
    val options = remember(view) { view.sortOptions() }
    val ascFocus = remember { FocusRequester() }
    val descFocus = remember { FocusRequester() }
    val optionRequesters = remember(options) { List(options.size) { FocusRequester() } }
    val closeFocus = remember { FocusRequester() }
    val directionText = stringResource(if (descending) R.string.tv_browse_sort_desc else R.string.tv_browse_sort_asc)
    val summary = stringResource(R.string.tv_browse_sort_summary, stringResource(librarySortLabelRes(currentSort)), directionText)

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnBackPress = true, dismissOnClickOutside = true),
    ) {
        BoxWithConstraints(Modifier.fillMaxSize().observeInput(input), contentAlignment = Alignment.Center) {
            Box(Modifier.matchParentSize().pointerInput(Unit) { detectTapGestures(onTap = { onClose() }) })
            val dialogWidth = 448.dp.coerceAtMost((maxWidth - 48.dp).coerceAtLeast(280.dp))
            val maxDialogHeight = (maxHeight - 40.dp).coerceAtLeast(260.dp)
            Column(
                Modifier.width(dialogWidth)
                    .heightIn(max = maxDialogHeight)
                    .clip(DialogSurfaceShape)
                    .background(theme.panelSurface)
                    .border(1.dp, theme.panelBorder, DialogSurfaceShape)
                    .pointerInput(Unit) { detectTapGestures(onTap = {}) }
                    .verticalScroll(rememberScrollState())
                    .padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        stringResource(R.string.tv_browse_sort_title),
                        Modifier.weight(1f),
                        fontSize = 21.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    SettingsBadge(summary, accent = theme.primary)
                }

                // Sort Direction
                Column(Modifier.fillMaxWidth()) {
                    SettingsSectionHeader(stringResource(R.string.tv_browse_sort_direction))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val firstOption = optionRequesters.firstOrNull() ?: closeFocus
                        DialogSegmentOption(
                            label = "${stringResource(R.string.tv_browse_sort_asc)} ↑",
                            selected = !descending,
                            modifier = Modifier.weight(1f).focusRequester(ascFocus).focusProperties {
                                up = FocusRequester.Cancel
                                down = firstOption
                                left = FocusRequester.Cancel
                                right = descFocus
                            },
                            onClick = { onSelect(currentSort, false) },
                        )
                        DialogSegmentOption(
                            label = "${stringResource(R.string.tv_browse_sort_desc)} ↓",
                            selected = descending,
                            modifier = Modifier.weight(1f).focusRequester(descFocus).focusProperties {
                                up = FocusRequester.Cancel
                                down = firstOption
                                left = ascFocus
                                right = FocusRequester.Cancel
                            },
                            onClick = { onSelect(currentSort, true) },
                        )
                    }
                }

                // Sort Field
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SettingsSectionHeader(stringResource(R.string.tv_browse_sort_field))
                    options.forEachIndexed { index, option ->
                        val isSelected = option == currentSort
                        SettingsInteractiveRow(
                            onClick = {
                                onSelect(option, descending)
                                onClose()
                            },
                            modifier = Modifier.focusRequester(optionRequesters[index])
                                .semantics { selected = isSelected }
                                .focusProperties {
                                    up = optionRequesters.getOrNull(index - 1) ?: if (descending) descFocus else ascFocus
                                    down = optionRequesters.getOrNull(index + 1) ?: closeFocus
                                    left = FocusRequester.Cancel
                                    right = FocusRequester.Cancel
                                },
                            restingSurface = if (isSelected) theme.primary.copy(alpha = 0.12f) else Color.White.copy(alpha = 0.025f),
                            restingBorder = if (isSelected) theme.primary.copy(alpha = 0.34f) else theme.hairline,
                        ) { lit ->
                            Text(
                                stringResource(librarySortLabelRes(option)),
                                Modifier.weight(1f),
                                color = if (isSelected && !lit) theme.primary else theme.onSurface,
                                fontSize = 16.sp,
                                fontWeight = if (lit || isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            )
                            if (isSelected) {
                                Icon(Icons.Default.Check, contentDescription = null, Modifier.size(18.dp), tint = theme.primary)
                            }
                        }
                    }
                }

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    SettingsActionButton(
                        label = stringResource(R.string.tv_browse_filter_close),
                        onClick = onClose,
                        modifier = Modifier.focusRequester(closeFocus).focusProperties {
                            up = optionRequesters.lastOrNull() ?: if (descending) descFocus else ascFocus
                            down = FocusRequester.Cancel
                            left = FocusRequester.Cancel
                            right = FocusRequester.Cancel
                        },
                        tone = SettingsButtonTone.Neutral,
                    )
                }
            }
        }

        LaunchedEffect(Unit) {
            val initial = options.indexOf(currentSort).takeIf { it >= 0 } ?: 0
            optionRequesters.getOrNull(initial)?.requestFocus() ?: closeFocus.requestFocus()
        }
    }
}

private enum class FilterDialogPage { Main, Genre, Year }

@Composable
internal fun LibraryFilterDialog(
    initialFilters: LibraryFilters,
    facets: LibraryFacets?,
    facetsLoading: Boolean,
    facetsError: Boolean,
    onLoadFacets: () -> Unit,
    onApply: (LibraryFilters) -> Unit,
    onClose: () -> Unit,
) {
    val input = LocalTvInput.current
    val theme = HeyingTheme.colors
    var draft by remember(initialFilters) { mutableStateOf(initialFilters) }
    var page by remember { mutableStateOf(FilterDialogPage.Main) }
    var returnTarget by remember { mutableStateOf<FilterDialogPage?>(null) }

    LaunchedEffect(Unit) {
        if (facets == null && !facetsLoading) onLoadFacets()
    }

    fun backFromSubPage() {
        returnTarget = page
        page = FilterDialogPage.Main
    }

    Dialog(
        onDismissRequest = {
            if (page != FilterDialogPage.Main) backFromSubPage() else onClose()
        },
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnBackPress = true, dismissOnClickOutside = true),
    ) {
        BoxWithConstraints(Modifier.fillMaxSize().observeInput(input), contentAlignment = Alignment.Center) {
            Box(Modifier.matchParentSize().pointerInput(Unit) {
                detectTapGestures(onTap = { onClose() })
            })
            val dialogWidth = 500.dp.coerceAtMost((maxWidth - 48.dp).coerceAtLeast(300.dp))
            val maxDialogHeight = (maxHeight - 48.dp).coerceAtLeast(280.dp)
            Column(
                Modifier.width(dialogWidth)
                    .heightIn(max = maxDialogHeight)
                    .clip(DialogSurfaceShape)
                    .background(theme.panelSurface)
                    .border(1.dp, theme.panelBorder, DialogSurfaceShape)
                    .pointerInput(Unit) { detectTapGestures(onTap = {}) }
                    .padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                when (page) {
                    FilterDialogPage.Main -> FilterMainContent(
                        draft = draft,
                        facets = facets,
                        facetsLoading = facetsLoading,
                        facetsError = facetsError,
                        returnTarget = returnTarget,
                        onReturnHandled = { returnTarget = null },
                        onWatchChange = { draft = draft.copy(watch = it) },
                        onOpenGenre = {
                            if (facets == null && !facetsLoading) onLoadFacets()
                            page = FilterDialogPage.Genre
                        },
                        onOpenYear = {
                            if (facets == null && !facetsLoading) onLoadFacets()
                            page = FilterDialogPage.Year
                        },
                        onRetryFacets = onLoadFacets,
                        onClearDraft = { draft = LibraryFilters() },
                        onCancel = onClose,
                        onApply = {
                            onApply(draft)
                            onClose()
                        },
                    )
                    FilterDialogPage.Genre -> FilterFacetPicker(
                        title = stringResource(R.string.tv_browse_filter_select_genre),
                        options = facets?.genres.orEmpty(),
                        selectedValue = draft.genre,
                        loading = facetsLoading,
                        error = facetsError,
                        formatOption = { it },
                        onRetry = onLoadFacets,
                        onBack = ::backFromSubPage,
                        onPick = { picked ->
                            draft = draft.copy(genre = picked)
                            backFromSubPage()
                        },
                    )
                    FilterDialogPage.Year -> FilterFacetPicker(
                        title = stringResource(R.string.tv_browse_filter_select_year),
                        options = facets?.years.orEmpty(),
                        selectedValue = draft.year,
                        loading = facetsLoading,
                        error = facetsError,
                        formatOption = { it.toString() },
                        onRetry = onLoadFacets,
                        onBack = ::backFromSubPage,
                        onPick = { picked ->
                            draft = draft.copy(year = picked)
                            backFromSubPage()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun FilterMainContent(
    draft: LibraryFilters,
    facets: LibraryFacets?,
    facetsLoading: Boolean,
    facetsError: Boolean,
    returnTarget: FilterDialogPage?,
    onReturnHandled: () -> Unit,
    onWatchChange: (WatchFilter) -> Unit,
    onOpenGenre: () -> Unit,
    onOpenYear: () -> Unit,
    onRetryFacets: () -> Unit,
    onClearDraft: () -> Unit,
    onCancel: () -> Unit,
    onApply: () -> Unit,
) {
    val theme = HeyingTheme.colors
    val watchOptions = WatchFilter.entries
    val watchRequesters = remember { List(watchOptions.size) { FocusRequester() } }
    val genreFocus = remember { FocusRequester() }
    val yearFocus = remember { FocusRequester() }
    val retryFocus = remember { FocusRequester() }
    val clearFocus = remember { FocusRequester() }
    val cancelFocus = remember { FocusRequester() }
    val applyFocus = remember { FocusRequester() }
    val showRetry = facetsError && facets == null && !facetsLoading
    val selectedWatchIndex = watchOptions.indexOf(draft.watch).coerceAtLeast(0)

    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            stringResource(R.string.tv_browse_filter_title),
            Modifier.weight(1f),
            fontSize = 21.sp,
            fontWeight = FontWeight.SemiBold,
        )
        SettingsBadge(
            text = if (draft.count > 0) stringResource(R.string.tv_browse_filter_active_count, draft.count)
            else stringResource(R.string.tv_browse_filter_all),
            accent = if (draft.count > 0) theme.primary else theme.muted,
            dot = draft.count > 0,
        )
    }

    // Watch status segmented selector
    Column(Modifier.fillMaxWidth()) {
        SettingsSectionHeader(stringResource(R.string.tv_browse_filter_watch))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            watchOptions.forEachIndexed { index, option ->
                DialogSegmentOption(
                    label = stringResource(watchFilterLabelRes(option)),
                    selected = draft.watch == option,
                    modifier = Modifier.weight(1f)
                        .focusRequester(watchRequesters[index])
                        .focusProperties {
                            up = FocusRequester.Cancel
                            down = genreFocus
                            left = watchRequesters.getOrNull(index - 1) ?: FocusRequester.Cancel
                            right = watchRequesters.getOrNull(index + 1) ?: FocusRequester.Cancel
                        },
                    onClick = { onWatchChange(option) },
                )
            }
        }
    }

    // Genre & Year sub-picker triggers
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val allLabel = stringResource(R.string.tv_browse_filter_all)
        val loadingHint = if (facetsLoading && facets == null) stringResource(R.string.tv_browse_loading) else null

        FilterValueRow(
            label = stringResource(R.string.tv_browse_filter_genre),
            value = draft.genre ?: loadingHint ?: allLabel,
            active = draft.genre != null,
            modifier = Modifier.focusRequester(genreFocus).focusProperties {
                up = watchRequesters[selectedWatchIndex]
                down = yearFocus
                left = FocusRequester.Cancel
                right = FocusRequester.Cancel
            },
            onClick = onOpenGenre,
        )

        FilterValueRow(
            label = stringResource(R.string.tv_browse_filter_year),
            value = draft.year?.toString() ?: loadingHint ?: allLabel,
            active = draft.year != null,
            modifier = Modifier.focusRequester(yearFocus).focusProperties {
                up = genreFocus
                down = if (showRetry) retryFocus else applyFocus
                left = FocusRequester.Cancel
                right = FocusRequester.Cancel
            },
            onClick = onOpenYear,
        )
    }

    if (facetsLoading && facets == null) {
        Text(
            stringResource(R.string.tv_browse_facets_loading),
            color = theme.muted,
            fontSize = 13.sp,
        )
    } else if (showRetry) {
        Row(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(theme.dangerFill.copy(alpha = 0.55f))
                .border(1.dp, theme.error.copy(alpha = 0.30f), RoundedCornerShape(10.dp))
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(R.string.tv_browse_facets_failed),
                Modifier.weight(1f),
                color = theme.error,
                fontSize = 13.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            SettingsActionButton(
                label = stringResource(R.string.tv_browse_retry),
                onClick = onRetryFacets,
                modifier = Modifier.focusRequester(retryFocus).focusProperties {
                    up = yearFocus
                    down = applyFocus
                    left = FocusRequester.Cancel
                    right = FocusRequester.Cancel
                },
                tone = SettingsButtonTone.Neutral,
            )
        }
    }

    Spacer(Modifier.fillMaxWidth().height(1.dp).background(theme.hairline))

    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val aboveFooter = if (showRetry) retryFocus else yearFocus
        SettingsActionButton(
            label = stringResource(R.string.tv_browse_filter_clear),
            onClick = {
                onClearDraft()
                applyFocus.requestFocus()
            },
            modifier = Modifier.focusRequester(clearFocus).focusProperties {
                up = aboveFooter
                down = FocusRequester.Cancel
                left = FocusRequester.Cancel
                right = cancelFocus
            },
            tone = SettingsButtonTone.Neutral,
        )
        Spacer(Modifier.weight(1f))
        SettingsActionButton(
            label = stringResource(R.string.tv_browse_filter_cancel),
            onClick = onCancel,
            modifier = Modifier.focusRequester(cancelFocus).focusProperties {
                up = aboveFooter
                down = FocusRequester.Cancel
                left = clearFocus
                right = applyFocus
            },
            tone = SettingsButtonTone.Neutral,
        )
        SettingsActionButton(
            label = stringResource(R.string.tv_browse_filter_apply),
            onClick = onApply,
            modifier = Modifier.focusRequester(applyFocus).focusProperties {
                up = aboveFooter
                down = FocusRequester.Cancel
                left = cancelFocus
                right = FocusRequester.Cancel
            },
            tone = SettingsButtonTone.Primary,
        )
    }

    LaunchedEffect(returnTarget) {
        when (returnTarget) {
            FilterDialogPage.Genre -> {
                onReturnHandled()
                genreFocus.requestFocus()
            }
            FilterDialogPage.Year -> {
                onReturnHandled()
                yearFocus.requestFocus()
            }
            else -> watchRequesters[selectedWatchIndex].requestFocus()
        }
    }
}

@Composable
private fun FilterValueRow(
    label: String,
    value: String,
    active: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val theme = HeyingTheme.colors
    SettingsInteractiveRow(
        onClick = onClick,
        modifier = modifier,
        restingSurface = if (active) theme.primary.copy(alpha = 0.11f) else Color.White.copy(alpha = 0.025f),
        restingBorder = if (active) theme.primary.copy(alpha = 0.34f) else theme.hairline,
    ) { lit ->
        Text(
            label,
            Modifier.weight(1f),
            color = theme.onSurface,
            fontSize = 15.sp,
            fontWeight = if (lit) FontWeight.SemiBold else FontWeight.Medium,
        )
        Text(
            value,
            color = when {
                active -> theme.primary
                lit -> theme.onSurface.copy(alpha = 0.90f)
                else -> theme.muted
            },
            fontSize = 15.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
        )
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            Modifier.size(20.dp),
            tint = if (lit || active) theme.primary else theme.muted.copy(alpha = 0.72f),
        )
    }
}

@Composable
private fun <T> FilterFacetPicker(
    title: String,
    options: List<T>,
    selectedValue: T?,
    loading: Boolean,
    error: Boolean,
    formatOption: (T) -> String,
    onRetry: () -> Unit,
    onBack: () -> Unit,
    onPick: (T?) -> Unit,
) {
    val theme = HeyingTheme.colors
    val focus = rememberTvFocus()
    val listState = rememberLazyListState()
    val backAnchor = control("filter-facet", "back")
    val retryAnchor = control("filter-facet", "retry")
    val entries: List<T?> = remember(options) { listOf(null) + options }
    val allLabel = stringResource(R.string.tv_browse_filter_all)

    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        BackIcon(
            onBack = onBack,
            modifier = Modifier.anchor(focus, backAnchor).focusProperties {
                up = FocusRequester.Cancel
                left = FocusRequester.Cancel
                right = FocusRequester.Cancel
            },
            focusCircle = true,
        )
        Text(title, Modifier.weight(1f), fontSize = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (options.isNotEmpty()) {
            SettingsBadge(
                text = stringResource(R.string.tv_browse_filter_option_count, options.size),
                accent = theme.muted,
            )
        }
    }

    Spacer(Modifier.fillMaxWidth().height(1.dp).background(theme.hairline))

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxWidth().heightIn(max = 310.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        contentPadding = PaddingValues(vertical = 2.dp),
    ) {
        itemsIndexed(entries, key = { _, value -> value?.toString() ?: "__all__" }) { index, value ->
            val isSelected = value == selectedValue
            val label = if (value == null) allLabel else formatOption(value)
            val anchor = mediaAnchor("filter-facet", value?.toString() ?: "__all__", index)
            SettingsInteractiveRow(
                onClick = { onPick(value) },
                modifier = Modifier.anchor(focus, anchor)
                    .semantics { selected = isSelected }
                    .focusProperties {
                        left = FocusRequester.Cancel
                        right = FocusRequester.Cancel
                    }
                    .let { if (index == 0) it.upTo { focus.requester(backAnchor)?.requestFocus() ?: false } else it },
                restingSurface = if (isSelected) theme.primary.copy(alpha = 0.13f) else Color.White.copy(alpha = 0.025f),
                restingBorder = if (isSelected) theme.primary.copy(alpha = 0.34f) else theme.hairline,
            ) { lit ->
                Text(
                    label,
                    Modifier.weight(1f),
                    color = if (isSelected && !lit) theme.primary else theme.onSurface,
                    fontSize = 15.sp,
                    fontWeight = if (lit || isSelected) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                )
                if (isSelected) {
                    Icon(Icons.Default.Check, contentDescription = null, Modifier.size(18.dp), tint = theme.primary)
                }
            }
        }
    }

    if (loading && options.isEmpty()) {
        TvLoadingInline(stringResource(R.string.tv_browse_facets_loading))
    } else if (error && options.isEmpty()) {
        Row(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(theme.dangerFill.copy(alpha = 0.55f))
                .border(1.dp, theme.error.copy(alpha = 0.30f), RoundedCornerShape(10.dp))
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(R.string.tv_browse_facets_failed),
                Modifier.weight(1f),
                color = theme.error,
                fontSize = 13.sp,
            )
            SettingsActionButton(
                label = stringResource(R.string.tv_browse_retry),
                onClick = onRetry,
                modifier = Modifier.anchor(focus, retryAnchor).focusProperties {
                    left = FocusRequester.Cancel
                    right = FocusRequester.Cancel
                },
                tone = SettingsButtonTone.Neutral,
            )
        }
    } else if (!loading && options.isEmpty()) {
        Text(
            stringResource(R.string.tv_browse_facets_empty),
            color = theme.muted,
            fontSize = 13.sp,
        )
    }

    LaunchedEffect(entries.size, selectedValue) {
        val targetIndex = entries.indexOf(selectedValue).takeIf { it >= 0 } ?: 0
        listState.reveal(targetIndex)
        val targetValue = entries[targetIndex]
        focus.request(mediaAnchor("filter-facet", targetValue?.toString() ?: "__all__", targetIndex))
    }
}

@Composable
private fun DialogSegmentOption(
    label: String,
    selected: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val input = LocalTvInput.current
    val theme = HeyingTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val pressed by interaction.collectIsPressedAsState()
    val lit = focused && input.remote

    val bg = when {
        lit -> theme.focusIvory
        selected -> theme.primary.copy(alpha = 0.16f)
        else -> theme.controlSurface
    }
    val border = when {
        lit -> Color.Transparent
        selected -> theme.primary.copy(alpha = 0.44f)
        else -> theme.panelBorder
    }
    val fg = when {
        lit -> theme.focusInk
        selected -> theme.primary
        else -> theme.onSurface.copy(alpha = 0.88f)
    }

    Box(
        modifier
            .heightIn(min = 42.dp)
            .graphicsLayer { alpha = if (pressed) 0.72f else 1f }
            .clip(SegmentShape)
            .background(bg)
            .then(if (border != Color.Transparent) Modifier.border(1.dp, border, SegmentShape) else Modifier)
            .semantics { this.selected = selected }
            .clickable(interactionSource = interaction, indication = null, role = Role.Tab, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = fg,
            fontSize = 14.sp,
            fontWeight = if (lit || selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
