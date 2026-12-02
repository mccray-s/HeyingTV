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
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalFocusManager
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
import com.mccray.heyingtv.PlaybackQueue
import com.mccray.heyingtv.PlaybackRun
import com.mccray.heyingtv.PlaybackSession
import com.mccray.heyingtv.R
import kotlinx.coroutines.flow.first

internal enum class PlaybackPanel { More, Segments, IntroMark, CreditsMark, Versions, Diagnostics, Queue }

private val queuePanelShape = RoundedCornerShape(20.dp)
private val queueArtworkShape = RoundedCornerShape(7.dp)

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
    segmentContent: @Composable ColumnScope.(() -> Unit) -> Unit,
) {
    key(panel) {
        val input = LocalTvInput.current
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
                val compact = when (panel) {
                    PlaybackPanel.More, PlaybackPanel.Segments, PlaybackPanel.IntroMark, PlaybackPanel.CreditsMark -> true
                    else -> false
                }
                val roundedPanel = panel == PlaybackPanel.Queue || compact
                val panelWidth = when (panel) {
                    PlaybackPanel.Diagnostics -> (maxWidth * .45f).coerceIn(392.dp, 520.dp)
                    PlaybackPanel.Queue -> (maxWidth * .53f).coerceIn(380.dp, 560.dp)
                    PlaybackPanel.Versions -> (maxWidth * .36f).coerceAtLeast(300.dp)
                    PlaybackPanel.More, PlaybackPanel.Segments, PlaybackPanel.IntroMark, PlaybackPanel.CreditsMark ->
                        (maxWidth * .43f).coerceIn(360.dp, 490.dp)
                }
                Column(Modifier.align(Alignment.CenterEnd)
                    .then(if (roundedPanel) Modifier.padding(end = 20.dp) else Modifier)
                    .width(panelWidth.coerceAtMost(maxWidth))
                    .then(when {
                        panel == PlaybackPanel.More -> Modifier.clip(queuePanelShape)
                        roundedPanel -> Modifier.height(maxHeight * .86f).clip(queuePanelShape)
                        else -> Modifier.fillMaxHeight()
                    })
                    .then(if (compact) {
                        val theme = HeyingTheme.colors
                        Modifier.background(theme.panelSurface.copy(alpha = .90f))
                            .border(1.dp, theme.panelBorder, queuePanelShape)
                    } else {
                        Modifier.background(TvColors.surface.copy(alpha = if (panel == PlaybackPanel.Versions) .77f else .96f))
                    })
                    .pointerInput(Unit) { detectTapGestures(onTap = {}) }
                    .padding(horizontal = 22.dp, vertical = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    when (panel) {
                        PlaybackPanel.More, PlaybackPanel.Segments, PlaybackPanel.IntroMark, PlaybackPanel.CreditsMark ->
                            segmentContent(dismiss)
                        PlaybackPanel.Versions -> VersionPanel(versions, busy, notice, terminal, onVersion, dismiss)
                        PlaybackPanel.Queue -> QueuePanel(client, queue, run.stream.item.id, busy,
                            onQueueItem, onRetryQueue, dismiss)
                        PlaybackPanel.Diagnostics -> PlaybackInfoPanel(session.diagnostics, run.stream, session.preloadBytes, display, dismiss)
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
    Text(stringResource(R.string.tv_playback_versions), fontSize = 25.sp)
    ClosePlaybackPanel(close,
        Modifier.focusRequester(closeFocus).onFocusChanged { if (it.isFocused) focusedRow = null })
    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (rows.isEmpty()) {
            Text(stringResource(R.string.playback_unknown), color = theme.muted, fontSize = 16.sp)
        }
        rows.forEach { row ->
            key(row.id) {
                val requester = requesters.getOrPut(row.id) { FocusRequester() }
                PlaybackTarget(onClick = { if (!busy && !terminal && row.enabled && !row.selected) onChoose(row.id) },
                    modifier = Modifier.fillMaxWidth().focusRequester(requester)
                        .onFocusChanged { if (it.isFocused) focusedRow = row.id },
                    enabled = row.enabled && !terminal, selected = row.selected) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        // Selection stays marked independently of the remote focus outline.
                        Text(if (row.selected) "✓" else "", Modifier.width(18.dp), fontSize = 16.sp)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(row.label, fontSize = 16.sp)
                            row.detail?.let { Text(it, fontSize = 13.sp) }
                        }
                    }
                }
            }
        }
    }
    if (busy) Text(stringResource(R.string.tv_playback_switching), color = theme.muted, fontSize = 14.sp)
    notice?.let { Text(it, color = theme.error, fontSize = 14.sp) }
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
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.tv_playback_queue), Modifier.weight(1f), fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
        ClosePlaybackPanel(close, Modifier.focusRequester(closeFocus)
            .onFocusChanged { if (it.isFocused) focusedRow = null })
    }
    LazyColumn(state = list, modifier = Modifier.weight(1f).fillMaxWidth()) {
        items(queue.items, key = { it.id }) { item ->
            val requester = remember { FocusRequester() }
            DisposableEffect(item.id) {
                requesters[item.id] = requester
                onDispose { requesters.remove(item.id) }
            }
            val current = item.id == currentId
            PlaybackTarget(onClick = { if (!busy && !current) onQueueItem(item.id) },
                modifier = Modifier.fillMaxWidth().focusRequester(requester)
                    .onFocusChanged { if (it.isFocused) focusedRow = item.id },
                selected = current, scaleOnFocus = false) {
                QueueEpisodeRow(client, item, current)
            }
            Spacer(Modifier.fillMaxWidth().height(1.dp).background(theme.hairline))
        }
    }
    if (queue.loading) Text(stringResource(R.string.tv_playback_queue_loading), color = theme.muted, fontSize = 14.sp)
    if (queue.error != null || (queue.items.isEmpty() && !queue.loading)) {
        Text(stringResource(R.string.tv_playback_queue_unavailable), color = theme.muted, fontSize = 14.sp)
    }
    if (queue.error != null) {
        PlaybackAction(stringResource(R.string.emby_retry), { if (!queue.loading && !busy) onRetryQueue() },
            Modifier.focusRequester(retryFocus).onFocusChanged { if (it.isFocused) focusedRow = null })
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
private fun QueueEpisodeRow(client: EmbyClient, item: EmbyItem, current: Boolean) {
    val theme = HeyingTheme.colors
    // Parent artwork may be part of the item DTO, but it isn't this episode's still.
    val art = item.thumb?.takeIf { it.itemId == item.id }
        ?: item.poster?.takeIf { it.itemId == item.id }
        ?: item.backdrop?.takeIf { it.itemId == item.id }
    val numbering = episodeLabel(item)
    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Artwork(client, art, 320, Modifier.fillMaxWidth(.30f).aspectRatio(16f / 9f)
            .clip(queueArtworkShape).background(theme.background)) {
            Icon(Icons.Default.PlayArrow, null, Modifier.size(24.dp), tint = theme.muted)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(item.title, fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (numbering != null || current) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (numbering != null) Text(numbering, color = theme.muted, fontSize = 13.sp, lineHeight = 17.sp)
                    if (current) Text(stringResource(R.string.tv_playback_queue_current), color = theme.primary,
                        fontSize = 13.sp, lineHeight = 17.sp)
                }
            }
            item.overview?.takeIf { it.isNotBlank() }?.let {
                Text(it, color = theme.muted, fontSize = 13.sp, lineHeight = 18.sp, maxLines = 2,
                    overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
internal fun ClosePlaybackPanel(close: () -> Unit, modifier: Modifier) {
    PlaybackIcon(rememberVectorPainter(Icons.Default.Close), stringResource(R.string.tv_playback_close), close, modifier)
}
