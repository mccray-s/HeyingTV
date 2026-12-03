package com.mccray.heyingtv.ui

import android.view.Display
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.media3.common.util.UnstableApi
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.mccray.heyingtv.EmbyClient
import com.mccray.heyingtv.EmbyItem
import com.mccray.heyingtv.PlaybackOption
import com.mccray.heyingtv.NextEpisodeWarmth
import com.mccray.heyingtv.PlaybackQueue
import com.mccray.heyingtv.PlaybackRun
import com.mccray.heyingtv.PlaybackSession
import com.mccray.heyingtv.R
import kotlinx.coroutines.flow.first

internal enum class PlaybackPanel { Versions, Diagnostics, Queue }

private val playbackSidePanelShape = RoundedCornerShape(20.dp)
private val queueArtworkShape = RoundedCornerShape(8.dp)
internal val playbackSideInset = 20.dp

/** A separate modal window: neither pointer nor remote input reaches the player underneath. */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
internal fun PlaybackSidePanel(
    panel: PlaybackPanel,
    versions: List<PlaybackOption>,
    busy: Boolean,
    notice: String?,
    terminal: Boolean,
    session: PlaybackSession,
    run: PlaybackRun,
    display: Display?,
    onVersion: (String) -> Unit,
    onBack: () -> Unit,
    client: EmbyClient,
    queue: PlaybackQueue,
    onQueueItem: (String) -> Unit,
    onRetryQueue: () -> Unit,
    nextWarmth: () -> NextEpisodeWarmth,
) {
    key(panel) {
        val input = LocalTvInput.current
        val theme = HeyingTheme.colors
        val back by rememberUpdatedState(onBack)
        var dismissed by remember { mutableStateOf(false) }
        val dismiss = {
            if (!dismissed) {
                dismissed = true
                back()
            }
        }
        Dialog(onDismissRequest = dismiss, properties = DialogProperties(
            usePlatformDefaultWidth = false, decorFitsSystemWindows = false,
        )) {
            val window = (LocalView.current.parent as DialogWindowProvider).window
            val focusManager = LocalFocusManager.current
            SideEffect {
                // Retain the untouched video outside the opaque panel; no dialog-wide scrim.
                window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            }
            BoxWithConstraints(Modifier.fillMaxSize().observeInput(input)
                .onKeyEvent {
                    if (it.direction) {
                        if (it.type == KeyEventType.KeyDown) {
                            focusManager.moveFocus(when (it.key) {
                                Key.DirectionUp -> FocusDirection.Up
                                Key.DirectionDown -> FocusDirection.Down
                                Key.DirectionLeft -> FocusDirection.Left
                                else -> FocusDirection.Right
                            })
                        }
                        true
                    } else it.confirmation
                }) {
                // The transparent part belongs to this modal too, so a dismissal tap cannot
                // also reveal or activate the underlying player's controls.
                Box(Modifier.matchParentSize().pointerInput(Unit) {
                    detectTapGestures(onTap = { dismiss() })
                })
                val panelWidth = when (panel) {
                    PlaybackPanel.Diagnostics -> (maxWidth * .46f).coerceIn(400.dp, 520.dp)
                    PlaybackPanel.Queue -> (maxWidth * .52f).coerceIn(392.dp, 560.dp)
                    PlaybackPanel.Versions -> (maxWidth * .40f).coerceIn(340.dp, 460.dp)
                }
                Column(
                    Modifier.align(Alignment.CenterEnd)
                        .padding(end = playbackSideInset, top = 20.dp, bottom = 20.dp)
                        .width(panelWidth.coerceAtMost((maxWidth - 28.dp).coerceAtLeast(1.dp)))
                        .then(if (panel == PlaybackPanel.Queue || panel == PlaybackPanel.Diagnostics) Modifier.fillMaxHeight()
                            else Modifier.heightIn(max = (maxHeight - 40.dp).coerceAtLeast(1.dp)))
                        .clip(playbackSidePanelShape)
                        .background(theme.panelSurface.copy(alpha = 0.95f))
                        .border(1.dp, theme.panelBorder, playbackSidePanelShape)
                        .pointerInput(Unit) { detectTapGestures(onTap = {}) }
                        .padding(horizontal = 20.dp, vertical = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    when (panel) {
                        PlaybackPanel.Versions -> VersionPanel(versions, busy, notice, terminal, onVersion, dismiss)
                        PlaybackPanel.Queue -> QueuePanel(client, queue, run.stream.item.id, busy,
                            onQueueItem, onRetryQueue, dismiss)
                        PlaybackPanel.Diagnostics -> PlaybackInfoPanel(
                            session.diagnostics, run.stream, session.preloadBytes, display, dismiss,
                            cacheInfo = { session.cacheInfo(nextWarmth()) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.VersionPanel(
    rows: List<PlaybackOption>,
    busy: Boolean,
    notice: String?,
    terminal: Boolean,
    onChoose: (String) -> Unit,
    close: () -> Unit,
) {
    val theme = HeyingTheme.colors
    val closeFocus = remember { FocusRequester() }
    val requesters = remember { mutableMapOf<String, FocusRequester>() }
    val available = remember(rows, terminal) { rows.filter { it.enabled && !terminal }.map { it.id } }
    var focusedRow by remember { mutableStateOf<String?>(null) }
    var initialized by remember { mutableStateOf(false) }
    val scroll = rememberScrollState()

    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        PlaybackPanelIconButton(
            rememberVectorPainter(Icons.AutoMirrored.Filled.ArrowBack),
            stringResource(R.string.tv_back),
            close,
            Modifier.focusRequester(closeFocus).onFocusChanged { if (it.isFocused) focusedRow = null },
        )
        Text(
            stringResource(R.string.tv_playback_versions),
            Modifier.weight(1f),
            fontSize = 22.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }

    Spacer(Modifier.fillMaxWidth().height(1.dp).background(theme.hairline))

    Column(
        Modifier.weight(1f, fill = false).fillMaxWidth()
            .verticalScroll(scroll)
            .padding(top = 4.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (rows.isEmpty()) {
            Text(stringResource(R.string.playback_unknown), color = theme.muted, fontSize = 15.sp, modifier = Modifier.padding(8.dp))
        }
        rows.forEach { row ->
            key(row.id) {
                val requester = requesters.getOrPut(row.id) { FocusRequester() }
                PlaybackSurfaceRow(
                    onClick = { if (!busy && !terminal && row.enabled && !row.selected) onChoose(row.id) },
                    modifier = Modifier
                        .focusRequester(requester)
                        .onFocusChanged { if (it.isFocused) focusedRow = row.id },
                    enabled = row.enabled && !terminal,
                    selected = row.selected,
                    minHeight = 52.dp,
                    restingSurface = Color.White.copy(alpha = 0.025f),
                    restingBorder = theme.hairline,
                ) { lit ->
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            row.label,
                            fontSize = 16.sp,
                            fontWeight = if (lit || row.selected) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        row.detail?.let {
                            Text(
                                it,
                                color = if (lit) theme.onSurface.copy(alpha = 0.80f) else theme.muted,
                                fontSize = 13.sp,
                                lineHeight = 18.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (row.selected) {
                        Icon(Icons.Default.Check, contentDescription = null, Modifier.size(18.dp), tint = theme.primary)
                    }
                }
            }
        }
    }

    if (busy || notice != null) {
        Spacer(Modifier.fillMaxWidth().height(1.dp).background(theme.hairline))
        if (busy) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(theme.primary))
                Text(stringResource(R.string.tv_playback_switching), color = theme.muted, fontSize = 14.sp)
            }
        }
        notice?.let {
            Text(
                it,
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(theme.dangerFill.copy(alpha = 0.58f))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                color = theme.error,
                fontSize = 14.sp,
            )
        }
    }

    LaunchedEffect(available) {
        // Track observations, a pending request, and changed selection never reclaim focus.
        // Only the first opening or a removed/disabled focused row needs a new target.
        if (!initialized || (focusedRow != null && focusedRow !in available)) {
            val target = rows.firstOrNull { it.selected && it.id in available }?.id ?: available.firstOrNull()
            initialized = true
            if (target == null) closeFocus.requestFocus() else requesters.getValue(target).requestFocus()
        }
    }
}

@Composable
private fun ColumnScope.QueuePanel(
    client: EmbyClient,
    queue: PlaybackQueue,
    currentId: String,
    busy: Boolean,
    onQueueItem: (String) -> Unit,
    onRetryQueue: () -> Unit,
    close: () -> Unit,
) {
    val theme = HeyingTheme.colors
    val closeFocus = remember { FocusRequester() }
    val retryFocus = remember { FocusRequester() }
    val requesters = remember { mutableStateMapOf<String, FocusRequester>() }
    val initialIndex = queue.items.indexOfFirst { it.id == currentId }.coerceAtLeast(0)
    val list = rememberLazyListState(initialFirstVisibleItemIndex = initialIndex)
    var initialized by remember { mutableStateOf(false) }
    var focusedRow by remember { mutableStateOf<String?>(null) }
    val ids = remember(queue.items) { queue.items.map { it.id } }

    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            stringResource(R.string.tv_playback_queue),
            Modifier.weight(1f),
            fontSize = 22.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (queue.items.isNotEmpty()) {
            SettingsBadge(stringResource(R.string.tv_playback_queue_count, queue.items.size), accent = theme.muted)
        }
        ClosePlaybackPanel(
            close,
            Modifier.focusRequester(closeFocus).onFocusChanged { if (it.isFocused) focusedRow = null },
        )
    }

    Spacer(Modifier.fillMaxWidth().height(1.dp).background(theme.hairline))

    LazyColumn(
        state = list,
        modifier = Modifier.weight(1f).fillMaxWidth(),
        contentPadding = PaddingValues(top = 4.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        items(queue.items, key = { it.id }) { item ->
            val requester = remember { FocusRequester() }
            DisposableEffect(item.id) {
                requesters[item.id] = requester
                onDispose { requesters.remove(item.id) }
            }
            val current = item.id == currentId
            PlaybackSurfaceRow(
                onClick = { if (!busy && !current) onQueueItem(item.id) },
                modifier = Modifier.focusRequester(requester)
                    .onFocusChanged { if (it.isFocused) focusedRow = item.id },
                selected = current,
                restingSurface = Color.White.copy(alpha = 0.025f),
                restingBorder = theme.hairline,
            ) { lit ->
                QueueEpisodeRow(client, item, current, lit)
            }
        }
    }

    if (queue.loading) Text(stringResource(R.string.tv_playback_queue_loading), color = theme.muted, fontSize = 14.sp)
    if (queue.error != null || (queue.items.isEmpty() && !queue.loading)) {
        Text(stringResource(R.string.tv_playback_queue_unavailable), color = theme.muted, fontSize = 14.sp)
    }
    if (queue.error != null) {
        SettingsActionButton(
            stringResource(R.string.emby_retry),
            { if (!queue.loading && !busy) onRetryQueue() },
            Modifier.focusRequester(retryFocus).onFocusChanged { if (it.isFocused) focusedRow = null },
            tone = SettingsButtonTone.Neutral,
        )
    }
    LaunchedEffect(ids, queue.loading) {
        // Queue refreshes and loading updates must not take focus from a surviving row.
        if (!initialized || (focusedRow != null && focusedRow !in ids)) {
            initialized = queue.items.isNotEmpty() || !queue.loading
            val index = queue.items.indexOfFirst { it.id == currentId }.takeIf { it >= 0 }
                ?: queue.items.indices.firstOrNull()
            if (index == null) {
                closeFocus.requestFocus()
            } else {
                val id = queue.items[index].id
                list.scrollToItem(index)
                snapshotFlow { requesters[id] }.first { it != null }?.requestFocus()
            }
        }
    }
}

@Composable
private fun RowScope.QueueEpisodeRow(client: EmbyClient, item: EmbyItem, current: Boolean, highlighted: Boolean) {
    val theme = HeyingTheme.colors
    // Parent artwork may be part of the item DTO, but it isn't this episode's still.
    val art = item.thumb?.takeIf { it.itemId == item.id }
        ?: item.poster?.takeIf { it.itemId == item.id }
        ?: item.backdrop?.takeIf { it.itemId == item.id }
    val numbering = episodeLabel(item)
    Artwork(
        client,
        art,
        320,
        Modifier.fillMaxWidth(.30f).aspectRatio(16f / 9f)
            .clip(queueArtworkShape)
            .background(theme.background)
            .border(1.dp, theme.hairline, queueArtworkShape),
    ) {
        Icon(Icons.Default.PlayArrow, null, Modifier.size(22.dp), tint = theme.muted)
    }
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            item.title,
            color = if (highlighted) theme.onSurface else if (current) theme.primary else theme.onSurface,
            fontSize = 15.sp,
            lineHeight = 20.sp,
            fontWeight = if (highlighted || current) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (numbering != null || current) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (numbering != null) Text(numbering, color = theme.muted, fontSize = 12.sp, lineHeight = 16.sp)
                if (current) SettingsBadge(stringResource(R.string.tv_playback_queue_current), accent = theme.primary, dot = true)
            }
        }
        item.overview?.takeIf { it.isNotBlank() }?.let {
            Text(
                it,
                color = if (highlighted) theme.onSurface.copy(alpha = 0.78f) else theme.muted,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun ClosePlaybackPanel(close: () -> Unit, modifier: Modifier) {
    PlaybackPanelIconButton(rememberVectorPainter(Icons.Default.Close), stringResource(R.string.tv_playback_close), close, modifier)
}
