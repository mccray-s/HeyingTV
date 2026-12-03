package com.mccray.heyingtv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.mccray.heyingtv.PlaybackOption
import com.mccray.heyingtv.PlaybackSegmentKind
import com.mccray.heyingtv.PlaybackSegmentMarks
import com.mccray.heyingtv.PlaybackSegmentScope
import com.mccray.heyingtv.PlaybackSegment
import com.mccray.heyingtv.PlaybackResolvedSegments
import com.mccray.heyingtv.R

internal const val MoreOptionSegments = "segments"
internal const val MoreOptionVersions = "versions"

private sealed interface MorePage {
    data object Root : MorePage
    data object Segments : MorePage
    data object SegmentScope : MorePage
    data class SegmentDetail(val kind: PlaybackSegmentKind) : MorePage
    data class SegmentEdit(val kind: PlaybackSegmentKind) : MorePage
    data class SegmentApply(val kind: PlaybackSegmentKind) : MorePage
}

private val moreMenuWidth = 328.dp
private val moreSegmentsWidth = 388.dp

@Composable
internal fun PlaybackMorePopover(
    showSegments: Boolean,
    showVersions: Boolean,
    segmentSummary: String?,
    selectedVersion: String?,
    initialFocusId: String?,
    marks: PlaybackSegmentMarks?,
    resolved: PlaybackResolvedSegments,
    scopes: List<PlaybackSegmentScope>,
    selectedScope: PlaybackSegmentScope,
    onSelectScope: (PlaybackSegmentScope) -> Unit,
    durationMs: Long,
    currentPosition: () -> Long,
    saving: Boolean,
    segmentNotice: String?,
    autoSkipLocalIntro: Boolean,
    onToggleAutoSkipIntro: () -> Unit,
    autoSkipLocalCredits: Boolean,
    onToggleAutoSkipCredits: () -> Unit,
    onStartSegment: (PlaybackSegmentKind) -> Unit,
    onEndSegment: (PlaybackSegmentKind) -> Unit,
    onDeleteSegment: (PlaybackSegmentKind) -> Unit,
    onSaveSegment: (PlaybackSegmentKind, PlaybackSegment) -> Unit,
    onApplySegment: (PlaybackSegmentKind, PlaybackSegmentScope) -> Unit,
    episodeDisabled: Set<PlaybackSegmentKind>,
    onToggleEpisodeSkip: (PlaybackSegmentKind) -> Unit,
    autoNextAtFixedCredits: Boolean,
    onToggleAutoNextAtFixedCredits: () -> Unit,
    onClearSegmentNotice: () -> Unit,
    onVersions: () -> Unit,
    onDismiss: () -> Unit,
) {
    var page by remember { mutableStateOf<MorePage>(MorePage.Root) }
    var rootFocusId by remember(initialFocusId) { mutableStateOf(initialFocusId) }
    var segmentReturnTo by remember { mutableStateOf<PlaybackSegmentKind?>(null) }
    var returnToScope by remember { mutableStateOf(false) }
    var detailReturnTo by remember { mutableStateOf<String?>(null) }
    var dismissed by remember { mutableStateOf(false) }
    val closeAll by rememberUpdatedState(onDismiss)

    fun dismissPopup() {
        if (!dismissed) {
            dismissed = true
            closeAll()
        }
    }

    fun stepBack() {
        when (val current = page) {
            is MorePage.SegmentEdit -> {
                detailReturnTo = "edit"
                page = MorePage.SegmentDetail(current.kind)
            }
            is MorePage.SegmentApply -> {
                detailReturnTo = "apply"
                page = MorePage.SegmentDetail(current.kind)
            }
            MorePage.SegmentScope -> {
                returnToScope = true
                page = MorePage.Segments
            }
            is MorePage.SegmentDetail -> {
                onClearSegmentNotice()
                segmentReturnTo = current.kind
                page = MorePage.Segments
            }
            MorePage.Segments -> {
                onClearSegmentNotice()
                segmentReturnTo = null
                rootFocusId = MoreOptionSegments
                page = MorePage.Root
            }
            MorePage.Root -> dismissPopup()
        }
    }

    LaunchedEffect(showSegments, showVersions) {
        if (!showSegments && page != MorePage.Root) {
            onClearSegmentNotice()
            segmentReturnTo = null
            returnToScope = false
            if (showVersions) {
                rootFocusId = MoreOptionVersions
                page = MorePage.Root
            } else {
                dismissPopup()
            }
        }
    }

    val options = buildList {
        if (showSegments) {
            add(PlaybackOption(MoreOptionSegments, stringResource(R.string.segments_title), detail = segmentSummary))
        }
        if (showVersions) {
            add(PlaybackOption(MoreOptionVersions, stringResource(R.string.tv_playback_versions), detail = selectedVersion))
        }
    }
    val icons = mapOf(
        MoreOptionSegments to painterResource(R.drawable.ic_playback_segments),
        MoreOptionVersions to painterResource(R.drawable.ic_playback_versions),
    )

    PlaybackMenuPopup(
        preferredWidth = if (page == MorePage.Root) moreMenuWidth else moreSegmentsWidth,
        maxHeight = 468.dp,
        dockToEnd = true,
        onDismiss = ::stepBack,
        onKeyEvent = { event ->
            if (event.direction) {
                if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0 && event.key == Key.DirectionLeft) {
                    stepBack()
                }
                true
            } else event.confirmation
        },
    ) {
        when (val current = page) {
            MorePage.Root -> MoreRootContent(
                options = options,
                icons = icons,
                initialFocusId = rootFocusId,
                onSelect = { id ->
                    when (id) {
                        MoreOptionSegments -> {
                            onClearSegmentNotice()
                            rootFocusId = MoreOptionSegments
                            segmentReturnTo = null
                            returnToScope = false
                            page = MorePage.Segments
                        }
                        MoreOptionVersions -> {
                            rootFocusId = MoreOptionVersions
                            onVersions()
                        }
                    }
                },
                onClose = ::dismissPopup,
            )
            MorePage.Segments, MorePage.SegmentScope, is MorePage.SegmentDetail,
            is MorePage.SegmentEdit, is MorePage.SegmentApply -> PlaybackSegmentsMenuContent(
                marks = marks,
                resolved = resolved,
                scopes = scopes,
                selectedScope = selectedScope,
                pickingScope = current == MorePage.SegmentScope,
                returnToScope = returnToScope,
                onOpenScope = { page = MorePage.SegmentScope },
                onSelectScope = {
                    onSelectScope(it)
                    stepBack()
                },
                durationMs = durationMs,
                currentPosition = currentPosition,
                detail = when (current) {
                    is MorePage.SegmentDetail -> current.kind
                    is MorePage.SegmentEdit -> current.kind
                    is MorePage.SegmentApply -> current.kind
                    else -> null
                },
                editing = current is MorePage.SegmentEdit,
                applying = current is MorePage.SegmentApply,
                detailReturnTo = detailReturnTo,
                onEdit = { page = MorePage.SegmentEdit(it) },
                onOpenApply = { page = MorePage.SegmentApply(it) },
                onSave = { kind, range ->
                    onSaveSegment(kind, range)
                    detailReturnTo = "edit"
                    page = MorePage.SegmentDetail(kind)
                },
                onApply = { kind, scope ->
                    onApplySegment(kind, scope)
                    detailReturnTo = "apply"
                    page = MorePage.SegmentDetail(kind)
                },
                episodeDisabled = episodeDisabled,
                onToggleEpisodeSkip = onToggleEpisodeSkip,
                autoNextAtFixedCredits = autoNextAtFixedCredits,
                onToggleAutoNextAtFixedCredits = onToggleAutoNextAtFixedCredits,
                returnTo = segmentReturnTo,
                saving = saving,
                notice = segmentNotice,
                autoSkipLocalIntro = autoSkipLocalIntro,
                onToggleAutoSkipIntro = onToggleAutoSkipIntro,
                autoSkipLocalCredits = autoSkipLocalCredits,
                onToggleAutoSkipCredits = onToggleAutoSkipCredits,
                onDetail = { kind ->
                    onClearSegmentNotice()
                    returnToScope = false
                    detailReturnTo = null
                    page = MorePage.SegmentDetail(kind)
                },
                onStart = onStartSegment,
                onEnd = onEndSegment,
                onDelete = onDeleteSegment,
                onBack = ::stepBack,
            )
        }
    }
}

@Composable
private fun ColumnScope.MoreRootContent(
    options: List<PlaybackOption>,
    icons: Map<String, Painter>,
    initialFocusId: String?,
    onSelect: (String) -> Unit,
    onClose: () -> Unit,
) {
    val theme = HeyingTheme.colors
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    val closeFocus = remember { FocusRequester() }
    val requesters = remember { mutableMapOf<String, FocusRequester>() }
    var focusedRow by remember { mutableStateOf<String?>(null) }
    var initialized by remember { mutableStateOf(false) }
    val available = remember(options) { options.filter { it.enabled }.map { it.id } }

    Row(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            stringResource(R.string.tv_playback_more),
            Modifier.weight(1f),
            fontSize = 18.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        PlaybackPanelIconButton(
            rememberVectorPainter(Icons.Default.Close),
            stringResource(R.string.tv_playback_close),
            onClose,
            Modifier
                .focusRequester(closeFocus)
                .focusProperties {
                    up = FocusRequester.Cancel
                    down = available.firstOrNull()?.let { requesters.getOrPut(it) { FocusRequester() } }
                        ?: FocusRequester.Cancel
                    left = FocusRequester.Cancel
                    right = FocusRequester.Cancel
                }
                .onFocusChanged { if (it.isFocused) focusedRow = null },
        )
    }

    Spacer(Modifier.fillMaxWidth().height(1.dp).background(theme.hairline))

    Column(
        Modifier
            .weight(1f, fill = false)
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(top = 2.dp, bottom = 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        options.forEachIndexed { index, option ->
            key(option.id) {
                if (index > 0 && option.id == MoreOptionVersions) {
                    Spacer(
                        Modifier.fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                            .height(1.dp)
                            .background(theme.hairline)
                    )
                }
                val requester = requesters.getOrPut(option.id) { FocusRequester() }
                val navIndex = available.indexOf(option.id)
                val icon = icons[option.id]
                PlaybackSurfaceRow(
                    onClick = { if (option.enabled) onSelect(option.id) },
                    modifier = Modifier
                        .focusRequester(requester)
                        .focusProperties {
                            canFocus = navIndex >= 0
                            up = available.getOrNull(navIndex - 1)?.let { requesters.getOrPut(it) { FocusRequester() } }
                                ?: closeFocus
                            down = available.getOrNull(navIndex + 1)?.let { requesters.getOrPut(it) { FocusRequester() } }
                                ?: FocusRequester.Cancel
                            left = FocusRequester.Cancel
                            right = FocusRequester.Cancel
                        }
                        .onFocusChanged { if (it.isFocused) focusedRow = option.id }
                        .onKeyEvent { event ->
                            when (event.key) {
                                Key.DirectionRight -> {
                                    if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0 && option.enabled) {
                                        onSelect(option.id)
                                    }
                                    true
                                }
                                Key.DirectionLeft -> {
                                    if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) {
                                        onClose()
                                    }
                                    true
                                }
                                else -> false
                            }
                        },
                    enabled = option.enabled,
                    minHeight = 46.dp,
                ) { lit ->
                    if (icon != null) {
                        Icon(
                            icon,
                            contentDescription = null,
                            Modifier.size(20.dp),
                            tint = if (lit) theme.primary else theme.onSurface.copy(alpha = 0.84f),
                        )
                    }
                    Text(
                        option.label,
                        Modifier.weight(1f),
                        fontSize = 15.sp,
                        fontWeight = if (lit) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    option.detail?.let {
                        Text(
                            it,
                            Modifier.widthIn(max = 122.dp),
                            color = if (lit) theme.onSurface.copy(alpha = 0.82f) else theme.muted,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.End,
                        )
                    }
                    Icon(
                        Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = null,
                        Modifier.size(20.dp),
                        tint = if (lit) theme.primary else theme.muted.copy(alpha = 0.72f),
                    )
                }
            }
        }
    }

    LaunchedEffect(windowFocused, available) {
        if (!initialized || (focusedRow != null && focusedRow !in available)) {
            val id = initialFocusId?.takeIf { !initialized && it in available } ?: available.firstOrNull()
            val target = if (id == null) closeFocus else requesters.getValue(id)
            if (target.requestFocus()) initialized = true
        }
    }
}
