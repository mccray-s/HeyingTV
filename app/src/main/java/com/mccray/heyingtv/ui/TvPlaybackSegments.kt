package com.mccray.heyingtv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.mccray.heyingtv.PlaybackResolvedSegments
import com.mccray.heyingtv.PlaybackSegment
import com.mccray.heyingtv.PlaybackSegmentData
import com.mccray.heyingtv.PlaybackSegmentKind
import com.mccray.heyingtv.PlaybackSegmentMarks
import com.mccray.heyingtv.PlaybackSegmentRules
import com.mccray.heyingtv.PlaybackSegmentScope
import com.mccray.heyingtv.PlaybackSegmentSource
import com.mccray.heyingtv.PlaybackSegmentSourcePreferences
import com.mccray.heyingtv.PlaybackSegmentStatus
import com.mccray.heyingtv.R
import com.mccray.heyingtv.videoSegmentProviders
import kotlinx.coroutines.delay

private enum class SegmentPage { Root, Scope, Detail, Edit, Sources, Candidate }

private data class SegmentPanelAction(
    val id: String,
    val label: String,
    val detail: String? = null,
    val enabled: Boolean = true,
    val destructive: Boolean = false,
    val step: ((Int) -> Unit)? = null,
    val invoke: () -> Unit,
)

private data class SegmentPanelCandidate(
    val id: String,
    val source: String,
    val segment: PlaybackSegment,
    val status: String,
)

private data class SegmentPendingSave(val kind: PlaybackSegmentKind, val segment: PlaybackSegment)

@Composable
internal fun PlaybackSegmentPopover(
    marks: PlaybackSegmentMarks?,
    rules: PlaybackSegmentRules?,
    resolved: PlaybackResolvedSegments,
    providers: Map<PlaybackSegmentSource, PlaybackSegmentData>,
    sourcePreferences: PlaybackSegmentSourcePreferences,
    scopes: List<PlaybackSegmentScope>,
    selectedScope: PlaybackSegmentScope,
    onSelectScope: (PlaybackSegmentScope) -> Unit,
    durationMs: Long,
    isEpisode: Boolean,
    currentPosition: () -> Long,
    saving: Boolean,
    notice: String?,
    onSave: (PlaybackSegmentKind, PlaybackSegment) -> Boolean,
    onDelete: (PlaybackSegmentKind) -> Unit,
    onToggleEpisodePrompt: (PlaybackSegmentKind) -> Unit,
    onOtherSources: (PlaybackSegmentKind?) -> Unit,
    onPreview: (Long?, Boolean) -> Unit,
    onUse: (PlaybackSegmentKind, PlaybackSegment, Boolean) -> Boolean,
    onDismiss: () -> Unit,
) {
    var page by remember { mutableStateOf(SegmentPage.Root) }
    var kind by remember { mutableStateOf(PlaybackSegmentKind.Intro) }
    var candidate by remember { mutableStateOf<SegmentPanelCandidate?>(null) }
    var pendingSave by remember { mutableStateOf<SegmentPendingSave?>(null) }
    var confirmCandidateSave by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var editStart by remember { mutableLongStateOf(0L) }
    var editEnd by remember { mutableStateOf<Long?>(null) }
    var editTerminal by remember { mutableStateOf(false) }
    var invalid by remember { mutableStateOf(false) }
    var previewing by remember { mutableStateOf(false) }
    var sampledPosition by remember { mutableLongStateOf(currentPosition()) }
    val positionNow by rememberUpdatedState(currentPosition)
    val focusHistory = remember { mutableMapOf<String, String>() }
    val scopeLabel = if (!isEpisode) stringResource(R.string.segments_scope_movie) else segmentScopeLabel(selectedScope)
    val terminal = isEpisode && kind == PlaybackSegmentKind.Credits

    LaunchedEffect(Unit) {
        while (true) {
            sampledPosition = positionNow()
            delay(300)
        }
    }

    fun restorePreview() {
        if (previewing) {
            previewing = false
            onPreview(null, false)
        }
    }

    fun back() {
        if (pendingSave != null || confirmDelete || confirmCandidateSave) {
            pendingSave = null
            confirmDelete = false
            confirmCandidateSave = false
            return
        }
        invalid = false
        restorePreview()
        when (page) {
            SegmentPage.Root -> {
                onOtherSources(null)
                onDismiss()
            }
            SegmentPage.Scope, SegmentPage.Detail -> page = SegmentPage.Root
            SegmentPage.Edit -> page = SegmentPage.Detail
            SegmentPage.Candidate -> page = SegmentPage.Sources
            SegmentPage.Sources -> {
                onOtherSources(null)
                page = SegmentPage.Root
            }
        }
    }

    fun saveNow(proposed: SegmentPendingSave) {
        if (!saving) {
            invalid = !onSave(proposed.kind, proposed.segment)
            if (!invalid) {
                pendingSave = null
                restorePreview()
                page = SegmentPage.Detail
            }
        }
    }

    fun save(segment: PlaybackSegment) {
        if (saving) return
        val previous = marks?.get(kind)
        if (previous != null && !previous.isDraft && previous != segment) {
            pendingSave = SegmentPendingSave(kind, segment)
        } else saveNow(SegmentPendingSave(kind, segment))
    }

    fun preview(position: Long, play: Boolean) {
        previewing = true
        onPreview(position, play)
    }

    val actions = mutableListOf<SegmentPanelAction>()
    fun action(
        id: String,
        label: String,
        detail: String? = null,
        enabled: Boolean = true,
        destructive: Boolean = false,
        step: ((Int) -> Unit)? = null,
        invoke: () -> Unit,
    ) {
        actions += SegmentPanelAction(id, label, detail, enabled && !saving, destructive, step, invoke)
    }

    val current = marks?.get(kind)
    val title = when (page) {
        SegmentPage.Root -> stringResource(R.string.segments_title)
        SegmentPage.Scope -> stringResource(R.string.segments_scope)
        SegmentPage.Detail -> segmentKindLabel(kind)
        SegmentPage.Edit -> stringResource(R.string.segments_edit_times)
        SegmentPage.Sources -> stringResource(R.string.segments_other_sources_kind, segmentKindLabel(kind))
        SegmentPage.Candidate -> candidate?.source.orEmpty()
    }
    when {
        pendingSave != null -> {
            val pending = pendingSave!!
            action("confirm", stringResource(R.string.segments_confirm_overwrite, scopeLabel, segmentKindLabel(pending.kind)),
                segmentTimeLabel(pending.segment)) { saveNow(pending) }
            action("cancel", stringResource(R.string.emby_cancel)) { pendingSave = null }
        }
        confirmDelete -> {
            action("confirmDelete", stringResource(R.string.segments_confirm_delete),
                destructive = true) {
                if (!saving) {
                    onDelete(kind)
                    confirmDelete = false
                }
            }
            action("cancel", stringResource(R.string.emby_cancel)) { confirmDelete = false }
        }
        confirmCandidateSave -> {
            action("confirmCandidate", stringResource(R.string.segments_confirm_overwrite,
                if (isEpisode) segmentScopeLabel(PlaybackSegmentScope.Episode) else scopeLabel,
                segmentKindLabel(kind)), candidate?.let { segmentTimeLabel(it.segment) }) {
                candidate?.let {
                    if (onUse(kind, it.segment, true)) {
                        confirmCandidateSave = false
                        restorePreview()
                        page = SegmentPage.Sources
                    }
                }
            }
            action("cancel", stringResource(R.string.emby_cancel)) { confirmCandidateSave = false }
        }
        page == SegmentPage.Root -> {
            action("scope", stringResource(R.string.segments_scope_value, scopeLabel), enabled = scopes.size > 1) {
                page = SegmentPage.Scope
            }
            PlaybackSegmentKind.entries.forEach { entry ->
                val label = segmentKindLabel(entry)
                val selected = resolved[entry]
                val chosen = selected?.candidate
                val summary = when {
                    chosen?.noSegment == true -> stringResource(R.string.segments_explicit_none)
                    chosen != null -> segmentSourceLabel(selected.source) + " · " +
                        chosen.segments.map { segmentTimeLabel(it) }.joinToString(" / ")
                    else -> segmentStatusLabel(
                        if (entry == PlaybackSegmentKind.Intro) resolved.introStatus else resolved.creditsStatus,
                    )
                }
                action(entry.name, label, summary) {
                    kind = entry
                    page = SegmentPage.Detail
                }
                action("sources${entry.name}", stringResource(R.string.segments_other_sources_kind, label)) {
                    kind = entry
                    onOtherSources(entry)
                    page = SegmentPage.Sources
                }
            }
        }
        page == SegmentPage.Scope -> {
            scopes.forEach { scope ->
                action(scope.name, segmentScopeLabel(scope) + if (scope == selectedScope) " ✓" else "") {
                    onSelectScope(scope)
                    page = SegmentPage.Root
                }
            }
        }
        page == SegmentPage.Detail -> {
            if (terminal) {
                action("terminal", stringResource(R.string.segments_save_terminal_scope, scopeLabel,
                    clock((durationMs - sampledPosition).coerceAtLeast(0L))),
                    stringResource(R.string.segments_current_terminal, clock(sampledPosition))) {
                    save(PlaybackSegment(currentPosition(), toEnd = true))
                }
            } else {
                action("start", stringResource(if (current == null) R.string.segments_set_start else R.string.segments_correct_start),
                    stringResource(R.string.segments_draft_position, clock(sampledPosition))) {
                    save(PlaybackSegment(currentPosition()))
                }
                if (kind == PlaybackSegmentKind.Intro) {
                    action("zero", stringResource(R.string.segments_from_zero)) {
                        save(PlaybackSegment(0L, current?.endMs))
                    }
                }
                action("end", stringResource(R.string.segments_save_scope_kind, scopeLabel, segmentKindLabel(kind)),
                    current?.let { stringResource(R.string.segments_start_value, clock(it.startMs)) }
                        ?: stringResource(R.string.segments_needs_start),
                    enabled = current != null && !current.toEnd) {
                    current?.let { save(PlaybackSegment(it.startMs, currentPosition())) }
                }
            }
            action("edit", stringResource(R.string.segments_edit_times), segmentTimeLabel(current)) {
                editStart = current?.startMs ?: currentPosition()
                editEnd = current?.endMs
                editTerminal = terminal
                page = SegmentPage.Edit
                preview(editStart, false)
            }
            if (current != null) {
                action("delete", stringResource(R.string.segments_delete), destructive = true) {
                    confirmDelete = true
                }
            }
            if (isEpisode) {
                val prompt = kind in rules?.episodeDisabled.orEmpty()
                action("prompt", stringResource(R.string.segments_episode_prompt_only) + " · " +
                    stringResource(if (prompt) R.string.segments_enabled else R.string.segments_disabled),
                    stringResource(R.string.segments_prompt_hint)) { onToggleEpisodePrompt(kind) }
            }
        }
        page == SegmentPage.Edit -> {
            action("start", stringResource(R.string.segments_editor_boundary,
                stringResource(R.string.segments_editor_start_label), clock(editStart)), step = { direction ->
                editStart += direction * 1_000L
                invalid = false
                if (editStart in 0 until durationMs) preview(editStart, false)
            }) { preview(editStart, false) }
            if (kind == PlaybackSegmentKind.Intro) {
                action("zero", stringResource(R.string.segments_from_zero)) {
                    editStart = 0L
                    preview(0L, false)
                }
            }
            if (!editTerminal) {
                action("end", stringResource(R.string.segments_editor_boundary,
                    stringResource(R.string.segments_editor_end_label),
                    editEnd?.let { clock(it) } ?: stringResource(R.string.segments_not_set)),
                    stringResource(R.string.segments_editor_record_hint), step = { direction ->
                        editEnd = (editEnd ?: currentPosition()) + direction * 1_000L
                        invalid = false
                        editEnd?.takeIf { it in 0..durationMs }?.let { preview(it, false) }
                    }) {
                    editEnd = currentPosition()
                    preview(editEnd!!, false)
                }
            }
            action("save", stringResource(R.string.segments_save_scope_kind, scopeLabel, segmentKindLabel(kind)),
                if (editTerminal) stringResource(R.string.segments_last_duration,
                    clock((durationMs - editStart).coerceAtLeast(0L))) else null,
                enabled = editTerminal || editEnd != null) {
                save(PlaybackSegment(editStart, if (editTerminal) null else editEnd, editTerminal))
            }
            action("cancel", stringResource(R.string.segments_cancel_edit)) { back() }
        }
        page == SegmentPage.Sources -> {
            val entries = mutableListOf<SegmentPanelCandidate>()
            listOf(PlaybackSegmentScope.Episode, PlaybackSegmentScope.Season, PlaybackSegmentScope.Series).forEach { scope ->
                val source = if (scope == PlaybackSegmentScope.Episode) PlaybackSegmentSource.Episode else PlaybackSegmentSource.Local
                if (source !in sourcePreferences[kind].disabled) {
                    rules?.at(scope)?.get(kind)?.takeUnless { it.isDraft }?.let { segment ->
                        entries += SegmentPanelCandidate("local${scope.name}", segmentScopeLabel(scope), segment,
                            stringResource(R.string.segments_local_confirmed))
                    }
                }
            }
            val localCount = entries.size
            for (source in videoSegmentProviders) {
                if (source in sourcePreferences[kind].disabled) continue
                val data = providers[source]
                val sourceLabel = segmentSourceLabel(source)
                val value = data?.get(kind)
                val status = when {
                    value?.noSegment == true -> stringResource(R.string.segments_explicit_none)
                    data == null -> stringResource(R.string.segments_waiting_query)
                    value?.allowsAutoSkip == true -> stringResource(R.string.segments_version_matched)
                    else -> segmentStatusLabel(data.status).let {
                        if (data.status == PlaybackSegmentStatus.NoData && value != null)
                            stringResource(R.string.segments_version_confirm) else it
                    }
                }
                if (value?.segments.isNullOrEmpty()) {
                    action("status${source.name}", sourceLabel, status, enabled = false) {}
                } else value!!.segments.forEachIndexed { index, segment ->
                    entries += SegmentPanelCandidate("${source.name}$index", sourceLabel, segment, status)
                }
            }
            entries.forEach { entry ->
                val end = entry.segment.endMs ?: durationMs.takeIf { entry.segment.toEnd }
                val length = end?.let { " · " + stringResource(R.string.segments_skip_duration,
                    clock((it - entry.segment.startMs).coerceAtLeast(0L))) }.orEmpty()
                action(entry.id, "${entry.source} · ${segmentTimeLabel(entry.segment)}",
                    entry.status + length) {
                    candidate = entry
                    page = SegmentPage.Candidate
                }
            }
            if (entries.isEmpty() && providers.isEmpty() && localCount == 0) {
                action("empty", stringResource(R.string.segments_no_data), enabled = false) {}
            }
        }
        page == SegmentPage.Candidate -> {
            candidate?.let { entry ->
                val segment = entry.segment
                val end = segment.endMs ?: durationMs.takeIf { segment.toEnd }
                val complete = segment.startMs in 0 until durationMs &&
                    end != null && end > segment.startMs && end <= durationMs &&
                    (!segment.toEnd || terminal)
                action("preview", stringResource(R.string.segments_preview_candidate),
                    "${segmentTimeLabel(segment)} · ${entry.status}",
                    enabled = segment.startMs in 0 until durationMs) { preview(segment.startMs, true) }
                action("once", stringResource(R.string.segments_use_once),
                    stringResource(R.string.segments_candidate_once_hint), enabled = complete) {
                    if (onUse(kind, segment, false)) {
                        restorePreview()
                        page = SegmentPage.Sources
                    }
                }
                action("episode", stringResource(if (isEpisode) R.string.segments_save_episode else R.string.segments_save_movie),
                    stringResource(if (isEpisode) R.string.segments_candidate_episode_hint else R.string.segments_local_confirmed),
                    enabled = complete) {
                    val previous = rules?.episode?.get(kind)
                    if (previous != null && !previous.isDraft && previous != segment) {
                        confirmCandidateSave = true
                    } else if (onUse(kind, segment, true)) {
                        restorePreview()
                        page = SegmentPage.Sources
                    }
                }
                if (!complete) {
                    action("incomplete", stringResource(R.string.segments_candidate_incomplete), enabled = false) {}
                }
            }
        }
    }

    PlaybackMenuPopup(
        preferredWidth = 408.dp,
        maxHeight = 468.dp,
        dockToEnd = true,
        onDismiss = ::back,
        onKeyEvent = { event ->
            if (event.direction) {
                if (event.key == Key.DirectionLeft && event.type == KeyEventType.KeyDown &&
                    event.nativeKeyEvent.repeatCount == 0) back()
                true
            } else event.confirmation
        },
    ) {
        val pageKey = "${page.name}:${if (page == SegmentPage.Root || page == SegmentPage.Scope) "" else kind.name}:" +
            "${if (page == SegmentPage.Candidate) candidate?.id else ""}:${pendingSave != null}:$confirmDelete:$confirmCandidateSave"
        key(pageKey) {
            PlaybackSegmentsMenuContent(
                title = title,
                subtitle = scopeLabel,
                actions = actions,
                initialFocus = focusHistory[pageKey],
                onFocus = { focusHistory[pageKey] = it },
                saving = saving,
                notice = notice ?: if (invalid) stringResource(R.string.segments_invalid_boundary) else null,
                onBack = ::back,
            )
        }
    }
}

@Composable
private fun ColumnScope.PlaybackSegmentsMenuContent(
    title: String,
    subtitle: String,
    actions: List<SegmentPanelAction>,
    initialFocus: String?,
    onFocus: (String) -> Unit,
    saving: Boolean,
    notice: String?,
    onBack: () -> Unit,
) {
    val theme = HeyingTheme.colors
    val requesters = remember { mutableMapOf<String, FocusRequester>() }
    fun requester(id: String) = requesters.getOrPut(id) { FocusRequester() }
    val enabled = actions.filter { it.enabled }
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    var initialized by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(initialFocus) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        PlaybackPanelIconButton(
            rememberVectorPainter(Icons.AutoMirrored.Filled.ArrowBack),
            stringResource(R.string.segments_back),
            onBack,
            Modifier.focusRequester(requester("back")).focusProperties {
                up = FocusRequester.Cancel
                down = enabled.firstOrNull()?.let { requester(it.id) } ?: FocusRequester.Cancel
                left = FocusRequester.Cancel
                right = FocusRequester.Cancel
            }.onFocusChanged {
                if (it.isFocused) {
                    focused = "back"
                    onFocus("back")
                }
            },
        )
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = theme.muted, fontSize = 12.sp)
        }
    }
    Spacer(Modifier.fillMaxWidth().height(1.dp).background(theme.hairline))
    Column(
        Modifier.weight(1f, fill = false).fillMaxWidth()
            .verticalScroll(rememberScrollState()).padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        actions.forEach { action ->
            key(action.id) {
                val index = enabled.indexOfFirst { it.id == action.id }
                PlaybackSurfaceRow(
                    onClick = action.invoke,
                    enabled = action.enabled,
                    destructive = action.destructive,
                    minHeight = 44.dp,
                    modifier = Modifier.focusRequester(requester(action.id)).focusProperties {
                        canFocus = action.enabled
                        up = enabled.getOrNull(index - 1)?.let { requester(it.id) } ?: requester("back")
                        down = enabled.getOrNull(index + 1)?.let { requester(it.id) } ?: FocusRequester.Cancel
                        left = FocusRequester.Cancel
                        right = FocusRequester.Cancel
                    }.onFocusChanged {
                        if (it.isFocused) {
                            focused = action.id
                            onFocus(action.id)
                        }
                    }.onKeyEvent { event ->
                        if (event.key == Key.DirectionLeft || event.key == Key.DirectionRight) {
                            if (event.type == KeyEventType.KeyDown) {
                                val step = action.step
                                if (step != null) step(if (event.key == Key.DirectionLeft) -1 else 1)
                                else if (event.nativeKeyEvent.repeatCount == 0) {
                                    if (event.key == Key.DirectionLeft) onBack() else action.invoke()
                                }
                            }
                            true
                        } else false
                    },
                ) { lit ->
                    Column(Modifier.weight(1f)) {
                        Text(action.label, fontSize = 15.sp,
                            fontWeight = if (lit) FontWeight.SemiBold else FontWeight.Medium)
                        action.detail?.let { Text(it, color = theme.muted, fontSize = 12.sp) }
                    }
                }
            }
        }
    }
    if (saving) Text(stringResource(R.string.segments_saving), color = theme.muted, fontSize = 12.sp)
    notice?.let {
        Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            color = theme.error, fontSize = 12.sp)
    }
    LaunchedEffect(windowFocused, enabled.map { it.id }) {
        if (windowFocused && (!initialized || focused != "back" && enabled.none { it.id == focused })) {
            val target = focused?.takeIf { id -> id == "back" || enabled.any { it.id == id } }
                ?: enabled.firstOrNull()?.id ?: "back"
            initialized = requester(target).requestFocus()
        }
    }
}

@Composable
private fun segmentStatusLabel(status: PlaybackSegmentStatus): String = stringResource(when (status) {
    PlaybackSegmentStatus.NoData -> R.string.segments_no_data
    PlaybackSegmentStatus.Loading -> R.string.segments_loading
    PlaybackSegmentStatus.MissingIdentity -> R.string.segments_missing_identity
    PlaybackSegmentStatus.Unavailable -> R.string.segments_unavailable
    PlaybackSegmentStatus.Unverified -> R.string.segments_unverified
    PlaybackSegmentStatus.Conflict -> R.string.segments_conflict
})

@Composable
private fun segmentScopeLabel(scope: PlaybackSegmentScope): String = stringResource(when (scope) {
    PlaybackSegmentScope.Episode -> R.string.segments_scope_episode
    PlaybackSegmentScope.Season -> R.string.segments_scope_season
    PlaybackSegmentScope.Series -> R.string.segments_scope_series
})

@Composable
internal fun segmentKindLabel(kind: PlaybackSegmentKind): String = stringResource(
    if (kind == PlaybackSegmentKind.Intro) R.string.segments_intro else R.string.segments_credits,
)

@Composable
internal fun segmentTimeLabel(segment: PlaybackSegment?): String = when {
    segment == null -> stringResource(R.string.segments_not_set)
    segment.toEnd -> stringResource(R.string.segments_terminal_range, clock(segment.startMs))
    segment.endMs == null -> stringResource(R.string.segments_start_only, clock(segment.startMs))
    else -> stringResource(R.string.segments_range, clock(segment.startMs), clock(segment.endMs))
}
