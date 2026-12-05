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
import com.mccray.heyingtv.PlaybackPreferences
import com.mccray.heyingtv.PlaybackResolvedSegments
import com.mccray.heyingtv.PlaybackSegment
import com.mccray.heyingtv.PlaybackSegmentData
import com.mccray.heyingtv.PlaybackSegmentDraft
import com.mccray.heyingtv.PlaybackSegmentKind
import com.mccray.heyingtv.PlaybackSegmentMode
import com.mccray.heyingtv.PlaybackSegmentRules
import com.mccray.heyingtv.PlaybackSegmentScope
import com.mccray.heyingtv.PlaybackSegmentSource
import com.mccray.heyingtv.PlaybackSegmentSourcePreferences
import com.mccray.heyingtv.PlaybackSegmentStatus
import com.mccray.heyingtv.R
import com.mccray.heyingtv.segmentEditorDraft
import com.mccray.heyingtv.videoSegmentProviders

private enum class SegmentPage { Root, ManageKinds, Manage, Scope, Edit, Sources, Candidate }

private data class SegmentPanelAction(
    val id: String,
    val label: String,
    val detail: String? = null,
    val enabled: Boolean = true,
    val destructive: Boolean = false,
    val invoke: () -> Unit,
)

private data class SegmentPanelCandidate(
    val id: String,
    val source: String,
    val segment: PlaybackSegment,
    val status: String,
)

@Composable
internal fun PlaybackSegmentPopover(
    rules: PlaybackSegmentRules?,
    resolved: PlaybackResolvedSegments,
    providers: Map<PlaybackSegmentSource, PlaybackSegmentData>,
    sourcePreferences: PlaybackSegmentSourcePreferences,
    preferences: PlaybackPreferences,
    scopes: List<PlaybackSegmentScope>,
    defaultScope: PlaybackSegmentScope,
    durationMs: Long,
    isEpisode: Boolean,
    currentPosition: () -> Long,
    saving: Boolean,
    notice: String?,
    onSave: (PlaybackSegmentKind, PlaybackSegment, PlaybackSegmentScope, () -> Unit) -> Boolean,
    onSaveDraft: (PlaybackSegmentKind, PlaybackSegmentDraft, () -> Unit) -> Boolean,
    onDiscardDraft: (PlaybackSegmentKind) -> Unit,
    onDelete: (PlaybackSegmentKind, PlaybackSegmentScope) -> Unit,
    onToggleEpisodePrompt: (PlaybackSegmentKind) -> Unit,
    onOtherSources: (PlaybackSegmentKind?) -> Unit,
    onPreview: (Long?, Boolean) -> Unit,
    onUse: (PlaybackSegmentKind, PlaybackSegment, Boolean) -> Boolean,
    onDismiss: () -> Unit,
) {
    var page by remember { mutableStateOf(SegmentPage.Root) }
    var kind by remember { mutableStateOf(PlaybackSegmentKind.Intro) }
    var candidate by remember { mutableStateOf<SegmentPanelCandidate?>(null) }
    var draft by remember { mutableStateOf(PlaybackSegmentDraft()) }
    var cursor by remember { mutableLongStateOf(0L) }
    var saveScope by remember { mutableStateOf(defaultScope) }
    var deleteScope by remember { mutableStateOf<PlaybackSegmentScope?>(null) }
    var confirmDiscardDraft by remember { mutableStateOf(false) }
    var confirmSave by remember { mutableStateOf(false) }
    var confirmCandidate by remember { mutableStateOf<Boolean?>(null) }
    var invalid by remember { mutableStateOf(false) }
    var previewing by remember { mutableStateOf(false) }
    val focusHistory = remember { mutableMapOf<String, String>() }
    val terminalAllowed = isEpisode && kind == PlaybackSegmentKind.Credits
    val complete = draft.complete(kind, durationMs, isEpisode)

    fun dismiss() {
        onOtherSources(null)
        onDismiss()
    }

    fun restorePreview() {
        if (previewing) {
            previewing = false
            onPreview(null, false)
        }
    }

    fun back() {
        if (saving) return
        when {
            confirmSave -> confirmSave = false
            deleteScope != null -> deleteScope = null
            confirmDiscardDraft -> confirmDiscardDraft = false
            confirmCandidate != null -> confirmCandidate = null
            page == SegmentPage.Edit || page == SegmentPage.Root -> dismiss()
            page == SegmentPage.Scope -> page = SegmentPage.Edit
            page == SegmentPage.Candidate -> {
                restorePreview()
                page = SegmentPage.Sources
            }
            page == SegmentPage.Sources -> {
                restorePreview()
                onOtherSources(null)
                page = SegmentPage.Manage
            }
            page == SegmentPage.Manage -> page = SegmentPage.ManageKinds
            else -> page = SegmentPage.Root
        }
        invalid = false
    }

    fun openEditor(entry: PlaybackSegmentKind) {
        kind = entry
        draft = segmentEditorDraft(rules, resolved, entry)
        cursor = currentPosition().coerceIn(0L, durationMs.coerceAtLeast(0L))
        invalid = false
        page = SegmentPage.Edit
    }

    fun moveCursor(position: Long) {
        if (saving) return
        cursor = position.coerceIn(0L, durationMs.coerceAtLeast(0L))
        previewing = true
        onPreview(cursor, false)
    }

    fun overlaps(segment: PlaybackSegment, scope: PlaybackSegmentScope): Boolean {
        val otherKind = if (kind == PlaybackSegmentKind.Intro) PlaybackSegmentKind.Credits else PlaybackSegmentKind.Intro
        val other = rules?.at(scope)?.get(otherKind)?.takeUnless { it.isDraft } ?: return false
        val end = if (segment.toEnd) durationMs else segment.endMs ?: return false
        val otherEnd = if (other.toEnd) durationMs else other.endMs ?: return false
        return segment.startMs < otherEnd && other.startMs < end
    }

    fun saveNow() {
        val segment = complete ?: return
        if (saving || overlaps(segment, saveScope)) return
        invalid = !onSave(kind, segment, saveScope, ::dismiss)
    }

    fun useCandidate(remember: Boolean) {
        candidate?.let {
            invalid = !onUse(kind, it.segment, remember)
            if (!invalid) {
                confirmCandidate = null
                restorePreview()
                page = SegmentPage.Sources
            }
        }
    }

    val actions = mutableListOf<SegmentPanelAction>()
    fun action(
        id: String,
        label: String,
        detail: String? = null,
        enabled: Boolean = true,
        destructive: Boolean = false,
        invoke: () -> Unit,
    ) {
        actions += SegmentPanelAction(id, label, detail, enabled && !saving, destructive, invoke)
    }

    val scopeLabel = if (isEpisode) segmentScopeLabel(saveScope) else stringResource(R.string.segments_scope_movie)
    val title = when (page) {
        SegmentPage.Root -> stringResource(R.string.segments_title)
        SegmentPage.ManageKinds -> stringResource(R.string.segments_manage)
        SegmentPage.Manage -> stringResource(R.string.segments_manage_kind, segmentKindLabel(kind))
        SegmentPage.Scope -> stringResource(R.string.segments_save_scope)
        SegmentPage.Edit -> stringResource(R.string.segments_edit_kind, segmentKindLabel(kind))
        SegmentPage.Sources -> stringResource(R.string.segments_other_sources_kind, segmentKindLabel(kind))
        SegmentPage.Candidate -> candidate?.source.orEmpty()
    }
    val missing = when {
        draft.startMs == null && draft.endMs == null && !draft.toEnd -> stringResource(R.string.segments_missing_both)
        draft.startMs == null -> stringResource(R.string.segments_missing_start)
        draft.endMs == null && !draft.toEnd -> stringResource(
            if (terminalAllowed) R.string.segments_missing_end_terminal else R.string.segments_missing_end,
        )
        complete == null -> stringResource(R.string.segments_invalid_boundary)
        else -> null
    }
    when {
        confirmSave -> {
            action("confirm", stringResource(R.string.segments_confirm_overwrite, scopeLabel, segmentKindLabel(kind)),
                segmentTimeLabel(complete)) { saveNow() }
            action("cancel", stringResource(R.string.emby_cancel)) { confirmSave = false }
        }
        deleteScope != null -> {
            val scope = deleteScope!!
            action("confirmDelete", stringResource(R.string.segments_confirm_delete),
                segmentScopeLabel(scope), destructive = true) {
                onDelete(kind, scope)
                deleteScope = null
            }
            action("cancel", stringResource(R.string.emby_cancel)) { deleteScope = null }
        }
        confirmDiscardDraft -> {
            action("discardDraft", stringResource(R.string.segments_confirm_discard_draft), destructive = true) {
                onDiscardDraft(kind)
                confirmDiscardDraft = false
            }
            action("cancel", stringResource(R.string.emby_cancel)) { confirmDiscardDraft = false }
        }
        confirmCandidate != null -> {
            action("confirmCandidate", stringResource(R.string.segments_confirm_adoption),
                candidate?.let { "${it.source} · ${segmentTimeLabel(it.segment)}" }) {
                useCandidate(confirmCandidate!!)
            }
            action("cancel", stringResource(R.string.emby_cancel)) { confirmCandidate = null }
        }
        page == SegmentPage.Root -> {
            PlaybackSegmentKind.entries.forEach { entry ->
                val selected = resolved[entry]
                val chosen = selected?.candidate
                val status = if (entry == PlaybackSegmentKind.Intro) resolved.introStatus else resolved.creditsStatus
                val effectiveMode = when {
                    entry == PlaybackSegmentKind.Intro -> preferences.introMode
                    isEpisode -> preferences.episodeCreditsMode
                    preferences.movieCreditsPrompt -> PlaybackSegmentMode.Prompt
                    else -> PlaybackSegmentMode.Off
                }
                val selectedSummary = when {
                    chosen?.noSegment == true -> stringResource(R.string.segments_explicit_none)
                    selected != null && chosen?.allowsPrompt == true -> {
                        val source = selected.scope?.let { segmentScopeLabel(it) } ?: segmentSourceLabel(selected.source)
                        val mode = when {
                            effectiveMode == PlaybackSegmentMode.Off -> stringResource(R.string.segments_mode_off)
                            effectiveMode == PlaybackSegmentMode.Auto && chosen.allowsAutoSkip &&
                                entry !in rules?.episodeDisabled.orEmpty() -> stringResource(R.string.segments_mode_auto)
                            else -> stringResource(R.string.segments_mode_prompt)
                        }
                        source + " · " + chosen.segments.map { segmentTimeLabel(it) }.joinToString(" / ") + " · " + mode
                    }
                    status == PlaybackSegmentStatus.NoData -> segmentStatusLabel(status)
                    else -> stringResource(R.string.segments_no_adopted_mark, segmentStatusLabel(status))
                }
                val savedDraft = rules?.draft(entry)
                val draftSummary = if (savedDraft == null) stringResource(R.string.segments_no_draft)
                    else segmentDraftLabel(savedDraft)
                action(entry.name, stringResource(R.string.segments_edit_kind, segmentKindLabel(entry)),
                    stringResource(R.string.segments_overview, selectedSummary, draftSummary)) { openEditor(entry) }
            }
            action("manage", stringResource(R.string.segments_manage), stringResource(R.string.segments_manage_hint)) {
                page = SegmentPage.ManageKinds
            }
        }
        page == SegmentPage.ManageKinds -> {
            PlaybackSegmentKind.entries.forEach { entry ->
                action(entry.name, stringResource(R.string.segments_manage_kind, segmentKindLabel(entry))) {
                    kind = entry
                    page = SegmentPage.Manage
                }
            }
        }
        page == SegmentPage.Manage -> {
            action("sources", stringResource(R.string.segments_other_sources_kind, segmentKindLabel(kind))) {
                onOtherSources(kind)
                page = SegmentPage.Sources
            }
            if (isEpisode) {
                val prompt = kind in rules?.episodeDisabled.orEmpty()
                action("prompt", stringResource(R.string.segments_episode_prompt_only) + " · " +
                    stringResource(if (prompt) R.string.segments_enabled else R.string.segments_disabled),
                    stringResource(R.string.segments_prompt_hint)) { onToggleEpisodePrompt(kind) }
            }
            rules?.draft(kind)?.let {
                action("discardDraft", stringResource(R.string.segments_discard_draft), segmentDraftLabel(it),
                    destructive = true) { confirmDiscardDraft = true }
            }
            scopes.forEach { scope ->
                rules?.at(scope)?.get(kind)?.let { segment ->
                    action("delete${scope.name}", stringResource(R.string.segments_delete_scope,
                        if (isEpisode) segmentScopeLabel(scope) else stringResource(R.string.segments_scope_movie)),
                        segmentTimeLabel(segment), destructive = true) { deleteScope = scope }
                }
            }
        }
        page == SegmentPage.Edit -> {
            action("start", stringResource(R.string.segments_mark_start),
                draft.startMs?.let { clock(it) } ?: stringResource(R.string.segments_not_set)) {
                draft = draft.copy(startMs = cursor)
                invalid = false
            }
            action("end", stringResource(R.string.segments_mark_end),
                if (draft.toEnd) stringResource(R.string.segments_until_end)
                else draft.endMs?.let { clock(it) } ?: stringResource(R.string.segments_not_set)) {
                draft = draft.copy(endMs = cursor, toEnd = false)
                invalid = false
            }
            action("zero", stringResource(R.string.segments_from_zero)) {
                draft = draft.copy(startMs = 0L)
                invalid = false
            }
            if (terminalAllowed) {
                action("terminal", stringResource(R.string.segments_until_end) + if (draft.toEnd) " ✓" else "",
                    stringResource(R.string.segments_until_end_hint)) {
                    draft = draft.copy(endMs = null, toEnd = true)
                    invalid = false
                }
            }
            action("save", stringResource(R.string.segments_save_complete),
                missing ?: segmentTimeLabel(complete), enabled = complete != null) {
                saveScope = defaultScope
                confirmSave = false
                page = SegmentPage.Scope
            }
            action("draft", stringResource(R.string.segments_keep_draft), stringResource(R.string.segments_draft_hint),
                enabled = draft.startMs != null || draft.endMs != null || draft.toEnd) {
                invalid = !onSaveDraft(kind, draft, ::dismiss)
            }
            action("cancel", stringResource(R.string.segments_cancel_edit)) { dismiss() }
        }
        page == SegmentPage.Scope -> {
            scopes.forEach { scope ->
                action(scope.name,
                    (if (isEpisode) segmentScopeLabel(scope) else stringResource(R.string.segments_scope_movie)) +
                        if (scope == saveScope) " ✓" else "") {
                    saveScope = scope
                    invalid = false
                }
            }
            val overlap = complete?.let { overlaps(it, saveScope) } == true
            action("save", stringResource(R.string.segments_save_scope_kind, scopeLabel, segmentKindLabel(kind)),
                if (overlap) stringResource(R.string.segments_invalid_boundary) else segmentTimeLabel(complete),
                enabled = complete != null && !overlap) {
                val previous = rules?.at(saveScope)?.get(kind)
                if (previous != null && !previous.isDraft && previous != complete) confirmSave = true
                else saveNow()
            }
            action("edit", stringResource(R.string.segments_continue_edit)) { page = SegmentPage.Edit }
        }
        page == SegmentPage.Sources -> {
            val entries = mutableListOf<SegmentPanelCandidate>()
            scopes.forEach { scope ->
                val source = if (scope == PlaybackSegmentScope.Episode) PlaybackSegmentSource.Episode else PlaybackSegmentSource.Local
                if (source !in sourcePreferences[kind].disabled) {
                    rules?.at(scope)?.get(kind)?.takeUnless { it.isDraft }?.let { segment ->
                        entries += SegmentPanelCandidate("local${scope.name}", segmentScopeLabel(scope), segment,
                            stringResource(R.string.segments_local_confirmed))
                    }
                }
            }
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
                action(entry.id, "${entry.source} · ${segmentTimeLabel(entry.segment)}", entry.status + length) {
                    candidate = entry
                    page = SegmentPage.Candidate
                }
            }
        }
        page == SegmentPage.Candidate -> {
            candidate?.let { entry ->
                val segment = entry.segment
                val valid = PlaybackSegmentDraft(segment.startMs, segment.endMs.takeUnless { segment.toEnd },
                    segment.toEnd).complete(kind, durationMs, isEpisode) != null
                action("preview", stringResource(R.string.segments_preview_candidate),
                    "${segmentTimeLabel(segment)} · ${entry.status}",
                    enabled = segment.startMs in 0 until durationMs) {
                    previewing = true
                    onPreview(segment.startMs, true)
                }
                action("once", stringResource(R.string.segments_use_once),
                    stringResource(R.string.segments_candidate_once_hint), enabled = valid) {
                    if (resolved[kind] != null) confirmCandidate = false else useCandidate(false)
                }
                action("episode", stringResource(if (isEpisode) R.string.segments_save_episode else R.string.segments_save_movie),
                    stringResource(if (isEpisode) R.string.segments_candidate_episode_hint else R.string.segments_local_confirmed),
                    enabled = valid) {
                    if (resolved[kind] != null || rules?.episode?.get(kind)?.isDraft == false)
                        confirmCandidate = true else useCandidate(true)
                }
                if (!valid) {
                    action("incomplete", stringResource(R.string.segments_candidate_incomplete), enabled = false) {}
                }
            }
        }
    }

    val editing = page == SegmentPage.Edit
    PlaybackMenuPopup(
        preferredWidth = if (editing) 480.dp else 408.dp,
        maxHeight = if (editing) 520.dp else 468.dp,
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
        val pageKey = "${page.name}:${kind.name}:${candidate?.id}:$confirmSave:$deleteScope:$confirmDiscardDraft:$confirmCandidate"
        key(pageKey) {
            PlaybackSegmentsMenuContent(
                title = title,
                subtitle = if (editing) stringResource(R.string.segments_editor_record_hint)
                    else if (page == SegmentPage.Scope) segmentTimeLabel(complete)
                    else stringResource(R.string.segments_management_hint),
                actions = actions,
                initialFocus = focusHistory[pageKey] ?: if (editing) "timeline" else
                    if (page == SegmentPage.Scope) saveScope.name else null,
                onFocus = { focusHistory[pageKey] = it },
                saving = saving,
                notice = notice ?: if (invalid) stringResource(R.string.segments_invalid_boundary) else null,
                onBack = ::back,
                editor = if (editing) { modifier ->
                    SegmentPreviewTimeline(durationMs, cursor, draft, ::moveCursor, modifier)
                } else null,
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
    editor: (@Composable (Modifier) -> Unit)? = null,
) {
    val theme = HeyingTheme.colors
    val requesters = remember { mutableMapOf<String, FocusRequester>() }
    fun requester(id: String) = requesters.getOrPut(id) { FocusRequester() }
    val enabled = actions.filter { it.enabled }
    val focusIds = (if (editor != null && !saving) listOf("timeline") else emptyList()) + enabled.map { it.id }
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
                down = focusIds.firstOrNull()?.let { requester(it) } ?: FocusRequester.Cancel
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
        editor?.invoke(Modifier.fillMaxWidth().focusRequester(requester("timeline")).focusProperties {
            canFocus = !saving
            up = requester("back")
            down = enabled.firstOrNull()?.let { requester(it.id) } ?: FocusRequester.Cancel
            left = FocusRequester.Cancel
            right = FocusRequester.Cancel
        }.onFocusChanged {
            if (it.isFocused) {
                focused = "timeline"
                onFocus("timeline")
            }
        })
        actions.forEach { action ->
            key(action.id) {
                val index = focusIds.indexOf(action.id)
                PlaybackSurfaceRow(
                    onClick = action.invoke,
                    enabled = action.enabled,
                    destructive = action.destructive,
                    minHeight = 44.dp,
                    modifier = Modifier.focusRequester(requester(action.id)).focusProperties {
                        canFocus = action.enabled
                        up = focusIds.getOrNull(index - 1)?.let { requester(it) } ?: requester("back")
                        down = focusIds.getOrNull(index + 1)?.let { requester(it) } ?: FocusRequester.Cancel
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
                                if (event.nativeKeyEvent.repeatCount == 0) {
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
    LaunchedEffect(windowFocused, focusIds) {
        if (windowFocused && (!initialized || focused != "back" && focused !in focusIds)) {
            val target = focused?.takeIf { it == "back" || it in focusIds }
                ?: focusIds.firstOrNull() ?: "back"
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

@Composable
private fun segmentDraftLabel(draft: PlaybackSegmentDraft): String {
    val start = draft.startMs?.let { clock(it) } ?: stringResource(R.string.segments_not_set)
    val end = if (draft.toEnd) stringResource(R.string.segments_until_end)
        else draft.endMs?.let { clock(it) } ?: stringResource(R.string.segments_not_set)
    return stringResource(R.string.segments_draft_summary, start, end)
}
