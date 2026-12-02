package com.mccray.heyingtv.ui

import android.view.Display
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.media3.common.util.UnstableApi
import androidx.tv.material3.Text
import com.mccray.heyingtv.PlaybackOption
import com.mccray.heyingtv.PlaybackOptionGroup
import com.mccray.heyingtv.PlaybackOptions
import com.mccray.heyingtv.PlaybackQueue
import com.mccray.heyingtv.PlaybackRun
import com.mccray.heyingtv.PlaybackSession
import com.mccray.heyingtv.R
import com.mccray.heyingtv.audioDescription
import com.mccray.heyingtv.audioOutputDescription
import com.mccray.heyingtv.displayDescription
import com.mccray.heyingtv.videoDescription
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first

internal enum class PlaybackPanel { More, Versions, Diagnostics, Queue }

/** A separate modal window: neither pointer nor remote input reaches the player underneath. */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
internal fun PlaybackSidePanel(
    panel: PlaybackPanel,
    options: PlaybackOptions,
    busy: Boolean,
    notice: String?,
    terminal: Boolean,
    session: PlaybackSession,
    run: PlaybackRun,
    display: Display?,
    moreFocus: PlaybackPanel?,
    onOpen: (PlaybackPanel) -> Unit,
    onChoose: (PlaybackOptionGroup, String) -> Unit,
    onBack: () -> Unit,
    queue: PlaybackQueue,
    onQueueItem: (String) -> Unit,
    onRetryQueue: () -> Unit,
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
                Column(Modifier.align(Alignment.CenterEnd)
                    .width((maxWidth * .36f).coerceAtLeast(300.dp).coerceAtMost(maxWidth))
                    .then(if (panel == PlaybackPanel.Queue) Modifier.height(maxHeight * .8f) else Modifier.fillMaxHeight())
                    .background(TvColors.surface.copy(alpha = .77f))
                    .pointerInput(Unit) { detectTapGestures(onTap = {}) }
                    .padding(horizontal = 22.dp, vertical = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    when (panel) {
                        PlaybackPanel.Versions -> TrackPanel(panel, PlaybackOptionGroup.VERSION,
                            options.versions, busy, notice, terminal, onChoose, dismiss)
                        PlaybackPanel.Queue -> QueuePanel(queue, run.stream.item.id, busy || terminal,
                            onQueueItem, onRetryQueue, dismiss)
                        PlaybackPanel.More -> MorePanel(options, terminal, moreFocus, onOpen, dismiss)
                        PlaybackPanel.Diagnostics -> DiagnosticsPanel(session, run, display, dismiss)
                    }
                }
            }
        }
    }
}

@Composable
private fun panelTitle(panel: PlaybackPanel): String = stringResource(when (panel) {
    PlaybackPanel.More -> R.string.tv_playback_more
    PlaybackPanel.Versions -> R.string.tv_playback_versions
    PlaybackPanel.Diagnostics -> R.string.tv_playback_diagnostics
    PlaybackPanel.Queue -> R.string.tv_playback_queue
})

@Composable
private fun ColumnScope.TrackPanel(
    panel: PlaybackPanel,
    group: PlaybackOptionGroup,
    rows: List<PlaybackOption>,
    busy: Boolean,
    notice: String?,
    terminal: Boolean,
    onChoose: (PlaybackOptionGroup, String) -> Unit,
    close: () -> Unit,
) {
    val closeFocus = remember { FocusRequester() }
    val requesters = remember { mutableMapOf<String, FocusRequester>() }
    val available = remember(rows, terminal) { rows.filter { it.enabled && !terminal }.map { it.id } }
    var focusedRow by remember { mutableStateOf<String?>(null) }
    var initialized by remember { mutableStateOf(false) }
    val scroll = rememberScrollState()
    Text(panelTitle(panel), fontSize = 25.sp)
    ClosePlaybackPanel(close,
        Modifier.focusRequester(closeFocus).onFocusChanged { if (it.isFocused) focusedRow = null })
    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (rows.isEmpty()) {
            Text(stringResource(R.string.playback_unknown), color = TvMuted, fontSize = 16.sp)
        }
        rows.forEach { row ->
            key(row.id) {
                val requester = requesters.getOrPut(row.id) { FocusRequester() }
                PlaybackTarget(onClick = { if (!busy && !terminal && row.enabled && !row.selected) onChoose(group, row.id) },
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
    if (busy) Text(stringResource(R.string.tv_playback_switching), color = TvMuted, fontSize = 14.sp)
    notice?.let { Text(it, color = TvColors.error, fontSize = 14.sp) }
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
    queue: PlaybackQueue,
    currentId: String,
    busy: Boolean,
    onQueueItem: (String) -> Unit,
    onRetryQueue: () -> Unit,
    close: () -> Unit,
) {
    val closeFocus = remember { FocusRequester() }
    val retryFocus = remember { FocusRequester() }
    val requesters = remember { mutableStateMapOf<String, FocusRequester>() }
    val initialIndex = queue.items.indexOfFirst { it.id == currentId }.coerceAtLeast(0)
    val list = rememberLazyListState(initialFirstVisibleItemIndex = initialIndex)
    var initialized by remember { mutableStateOf(false) }
    var focusedRow by remember { mutableStateOf<String?>(null) }
    val ids = remember(queue.items) { queue.items.map { it.id } }
    Text(panelTitle(PlaybackPanel.Queue), fontSize = 25.sp)
    ClosePlaybackPanel(close, Modifier.focusRequester(closeFocus)
        .onFocusChanged { if (it.isFocused) focusedRow = null })
    LazyColumn(state = list, modifier = Modifier.weight(1f).fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(queue.items, key = { it.id }) { item ->
            val requester = remember { FocusRequester() }
            DisposableEffect(item.id) {
                requesters[item.id] = requester
                onDispose { requesters.remove(item.id) }
            }
            PlaybackTarget(onClick = { if (!busy && item.id != currentId) onQueueItem(item.id) },
                modifier = Modifier.fillMaxWidth().focusRequester(requester)
                    .onFocusChanged { if (it.isFocused) focusedRow = item.id },
                selected = item.id == currentId) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(if (item.id == currentId) "✓" else "", Modifier.width(18.dp), fontSize = 16.sp)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(item.title, fontSize = 16.sp)
                        item.episodeNumber?.let { episode ->
                            Text(listOfNotNull(item.seasonNumber?.let { "S$it" }, "E$episode").joinToString(" · "),
                                color = TvMuted, fontSize = 13.sp)
                        }
                    }
                }
            }
        }
    }
    if (queue.loading) Text(stringResource(R.string.tv_playback_queue_loading), color = TvMuted, fontSize = 14.sp)
    if (queue.error != null || (queue.items.isEmpty() && !queue.loading)) {
        Text(stringResource(R.string.tv_playback_queue_unavailable), color = TvMuted, fontSize = 14.sp)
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
private fun MorePanel(
    options: PlaybackOptions,
    terminal: Boolean,
    moreFocus: PlaybackPanel?,
    onOpen: (PlaybackPanel) -> Unit,
    close: () -> Unit,
) {
    val closeFocus = remember { FocusRequester() }
    val versionsFocus = remember { FocusRequester() }
    val diagnosticsFocus = remember { FocusRequester() }
    val versionsAvailable = options.versions.isNotEmpty() && !terminal
    var focused by remember { mutableStateOf<PlaybackPanel?>(null) }
    var initialized by remember { mutableStateOf(false) }
    Text(panelTitle(PlaybackPanel.More), fontSize = 25.sp)
    ClosePlaybackPanel(close,
        Modifier.focusRequester(closeFocus).onFocusChanged { if (it.isFocused) focused = null })
    if (versionsAvailable) {
        PlaybackAction(stringResource(R.string.tv_playback_versions), { onOpen(PlaybackPanel.Versions) },
            Modifier.fillMaxWidth().focusRequester(versionsFocus)
                .onFocusChanged { if (it.isFocused) focused = PlaybackPanel.Versions })
    }
    PlaybackAction(stringResource(R.string.tv_playback_diagnostics), { onOpen(PlaybackPanel.Diagnostics) },
        Modifier.fillMaxWidth().focusRequester(diagnosticsFocus)
            .onFocusChanged { if (it.isFocused) focused = PlaybackPanel.Diagnostics })
    LaunchedEffect(versionsAvailable) {
        if (!initialized) {
            initialized = true
            when {
                moreFocus == PlaybackPanel.Diagnostics -> diagnosticsFocus.requestFocus()
                versionsAvailable -> versionsFocus.requestFocus()
                else -> diagnosticsFocus.requestFocus()
            }
        } else if (!versionsAvailable && focused == PlaybackPanel.Versions) {
            diagnosticsFocus.requestFocus()
        }
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun ColumnScope.DiagnosticsPanel(session: PlaybackSession, run: PlaybackRun, display: Display?, close: () -> Unit) {
    val context = LocalContext.current
    val closeFocus = remember { FocusRequester() }
    val detailsFocus = remember { FocusRequester() }
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val diagnostics = session.diagnostics
    val detailsLabel = stringResource(R.string.tv_playback_diagnostics_details)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(panelTitle(PlaybackPanel.Diagnostics), Modifier.weight(1f), fontSize = 25.sp)
        ClosePlaybackPanel(close, Modifier.focusRequester(closeFocus).onPreviewKeyEvent {
            if (it.key != Key.DirectionDown) false else {
                if (it.type == KeyEventType.KeyDown) detailsFocus.requestFocus()
                true
            }
        })
    }
    Text(stringResource(R.string.playback_method, run.stream.method.name), color = TvColors.primary, fontSize = 16.sp)
    var detailsFocused by remember { mutableStateOf(false) }
    Column(Modifier.weight(1f).fillMaxWidth()
        .then(if (detailsFocused && LocalTvInput.current.remote) Modifier.border(1.dp, TvColors.onSurface) else Modifier)
        .focusRequester(detailsFocus)
        .onFocusChanged { detailsFocused = it.isFocused }
        .onPreviewKeyEvent {
            if (it.key != Key.DirectionUp && it.key != Key.DirectionDown) false else {
                if (it.type == KeyEventType.KeyDown) {
                    if (it.key == Key.DirectionUp && scroll.value == 0) closeFocus.requestFocus()
                    else {
                        val delta = if (it.key == Key.DirectionDown) 180 else -180
                        scope.launch { scroll.scrollTo((scroll.value + delta).coerceIn(0, scroll.maxValue)) }
                    }
                }
                true
            }
        }.semantics { contentDescription = detailsLabel }.focusable().verticalScroll(scroll).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        DiagnosticHeading(R.string.tv_playback_observed_video)
        val input = if (diagnostics.video == null) stringResource(R.string.tv_playback_unobserved)
            else videoDescription(context, diagnostics.video)
        Text(stringResource(R.string.tv_playback_decoder_input, input), fontSize = 15.sp)
        val hardware = stringResource(when (diagnostics.hardware) {
            true -> R.string.playback_hardware
            false -> R.string.playback_software
            null -> R.string.playback_decoder_unknown
        })
        Text(stringResource(R.string.playback_decoder, diagnostics.decoder ?: stringResource(R.string.playback_unknown), hardware), fontSize = 15.sp)
        DiagnosticHeading(R.string.tv_playback_source_heading)
        Text(run.stream.sourceVideo ?: stringResource(R.string.playback_unknown), fontSize = 15.sp)
        DiagnosticHeading(R.string.tv_playback_observed_audio)
        Text(if (diagnostics.audio == null) stringResource(R.string.tv_playback_unobserved)
            else audioDescription(diagnostics.audio), fontSize = 15.sp)
        Text(stringResource(R.string.playback_audio_output, audioOutputDescription(context, diagnostics.audioTrack)), fontSize = 15.sp)
        DiagnosticHeading(R.string.tv_playback_observed_quality)
        Text(stringResource(R.string.playback_first_frame, diagnostics.firstFrameMs?.toString()
            ?: stringResource(R.string.tv_playback_unobserved)), fontSize = 15.sp)
        Text(stringResource(R.string.playback_stalls, diagnostics.rebufferCount, diagnostics.rebufferMs, diagnostics.droppedFrames), fontSize = 15.sp)
        DiagnosticHeading(R.string.tv_playback_device_heading)
        Text(displayDescription(context, display), fontSize = 15.sp)
        DiagnosticHeading(R.string.tv_playback_unverified_heading)
        Text(stringResource(R.string.playback_hdr_unverified), fontSize = 15.sp)
    }
    LaunchedEffect(Unit) { closeFocus.requestFocus() }
    LaunchedEffect(diagnostics) {
        while (true) {
            diagnostics.refresh()
            delay(1_000)
        }
    }
}


@Composable
private fun ClosePlaybackPanel(close: () -> Unit, modifier: Modifier) {
    PlaybackIcon(rememberVectorPainter(Icons.Default.Close), stringResource(R.string.tv_playback_close), close, modifier)
}
@Composable
private fun DiagnosticHeading(@androidx.annotation.StringRes text: Int) {
    Text(stringResource(text), fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
}
