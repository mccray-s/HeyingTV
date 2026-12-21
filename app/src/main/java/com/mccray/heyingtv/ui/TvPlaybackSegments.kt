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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.mccray.heyingtv.PlaybackPreferences
import com.mccray.heyingtv.PlaybackResolvedSegments
import com.mccray.heyingtv.PlaybackSegment
import com.mccray.heyingtv.PlaybackSegmentData
import com.mccray.heyingtv.PlaybackSegmentDraft
import com.mccray.heyingtv.PlaybackSegmentKind
import com.mccray.heyingtv.segmentDelaySeconds
import com.mccray.heyingtv.PlaybackSegmentMode
import com.mccray.heyingtv.PlaybackSegmentRules
import com.mccray.heyingtv.PlaybackSegmentScope
import com.mccray.heyingtv.PlaybackSegmentSource
import com.mccray.heyingtv.PlaybackSegmentSourcePreferences
import com.mccray.heyingtv.PlaybackSegmentStatus
import com.mccray.heyingtv.R
import com.mccray.heyingtv.quickPlaybackSegment
import com.mccray.heyingtv.recommendedQuickSegmentKind
import com.mccray.heyingtv.segmentEditorDraft
import com.mccray.heyingtv.videoSegmentProviders

private enum class SegmentPage { Quick, QuickScope, Root, ManageKinds, Manage, Scope, Edit, Sources, Candidate }

private enum class SegmentPreviewMark(val id: String, val label: Int, val icon: Int) {
    Zero("zero", R.string.segments_from_zero, R.drawable.ic_segment_mark_zero),
    Start("start", R.string.segments_mark_start, R.drawable.ic_segment_mark_start),
    End("end", R.string.segments_mark_end, R.drawable.ic_segment_mark_end),
}

private data class SegmentPanelAction(
    val id: String,
    val label: String,
    val detail: String? = null,
    val enabled: Boolean = true,
    val destructive: Boolean = false,
    val invoke: () -> Unit,
)

private data class SegmentPanelFooter(
    val primary: SegmentPanelAction,
    val secondary: SegmentPanelAction,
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
    panelPositionMs: Long,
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
    val lockedPositionMs = remember { panelPositionMs }
    var page by remember { mutableStateOf(SegmentPage.Quick) }
    var quickKind by remember { mutableStateOf(recommendedQuickSegmentKind(lockedPositionMs, durationMs)) }
    var kind by remember { mutableStateOf(quickKind) }
    var candidate by remember { mutableStateOf<SegmentPanelCandidate?>(null) }
    var draft by remember { mutableStateOf(PlaybackSegmentDraft()) }
    var cursor by remember { mutableLongStateOf(0L) }
    var saveScope by remember(defaultScope) { mutableStateOf(defaultScope) }
    var deleteScope by remember { mutableStateOf<PlaybackSegmentScope?>(null) }
    var confirmDiscardDraft by remember { mutableStateOf(false) }
    var confirmSave by remember(defaultScope) { mutableStateOf(false) }
    var confirmCandidate by remember { mutableStateOf<Boolean?>(null) }
    var invalid by remember { mutableStateOf(false) }
    var previewing by remember { mutableStateOf(false) }
    val focusHistory = remember { mutableMapOf<String, String>() }
    val terminalAllowed = isEpisode && kind == PlaybackSegmentKind.Credits
    val quickSegment = quickPlaybackSegment(quickKind, lockedPositionMs, durationMs, isEpisode)
    val quick = page == SegmentPage.Quick || page == SegmentPage.QuickScope
    val complete = if (quick) quickSegment else draft.complete(kind, durationMs, isEpisode)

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
            page == SegmentPage.Edit || page == SegmentPage.Quick -> dismiss()
            page == SegmentPage.Root || page == SegmentPage.QuickScope -> {
                kind = quickKind
                page = SegmentPage.Quick
            }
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
        cursor = lockedPositionMs.coerceIn(0L, durationMs.coerceAtLeast(0L))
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
        if (saving || rules == null || overlaps(segment, saveScope)) return
        if (!confirmSave && rules.requiresOverwrite(saveScope, kind, segment)) {
            confirmSave = true
            return
        }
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

    var footer: SegmentPanelFooter? = null
    fun saveFooter(
        label: String,
        alternateLabel: String,
        alternate: () -> Unit,
        detail: String? = null,
        enabled: Boolean = true,
        save: () -> Unit,
    ) {
        footer = SegmentPanelFooter(
            SegmentPanelAction("save", label, detail, enabled && !saving, invoke = save),
            SegmentPanelAction("cancel", alternateLabel, enabled = !saving, invoke = alternate),
        )
    }

    val scopeLabel = if (isEpisode) segmentScopeLabel(saveScope) else stringResource(R.string.segments_scope_movie)
    val title = if (confirmSave) {
        stringResource(R.string.segments_confirm_overwrite, scopeLabel, segmentKindLabel(kind))
    } else when (page) {
        SegmentPage.Quick -> stringResource(R.string.segments_title)
        SegmentPage.Root -> stringResource(R.string.segments_title)
        SegmentPage.ManageKinds -> stringResource(R.string.segments_manage)
        SegmentPage.Manage -> stringResource(R.string.segments_manage_kind, segmentKindLabel(kind))
        SegmentPage.Scope, SegmentPage.QuickScope -> stringResource(R.string.segments_save_scope)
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
            saveFooter(stringResource(R.string.segments_confirm_save), stringResource(R.string.emby_cancel),
                alternate = { confirmSave = false }, enabled = rules != null, save = ::saveNow)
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
        page == SegmentPage.Quick -> {
            val overlap = quickSegment?.let { overlaps(it, saveScope) } == true
            val range = quickSegment?.let { segmentTimeLabel(it) }
                ?: stringResource(R.string.segments_invalid_boundary)
            action("quickSave", stringResource(
                if (quickKind == PlaybackSegmentKind.Intro) R.string.segments_quick_intro
                else R.string.segments_quick_credits,
            ), if (overlap) stringResource(R.string.segments_invalid_boundary)
                else stringResource(R.string.segments_quick_locked, clock(lockedPositionMs), range),
                enabled = rules != null && quickSegment != null && !overlap, invoke = ::saveNow)
            if (scopes.size > 1) {
                action("quickScope", stringResource(R.string.segments_scope), scopeLabel) {
                    page = SegmentPage.QuickScope
                }
            }
            action("quickToggle", stringResource(R.string.segments_quick_switch,
                segmentKindLabel(if (quickKind == PlaybackSegmentKind.Intro) PlaybackSegmentKind.Credits
                    else PlaybackSegmentKind.Intro))) {
                quickKind = if (quickKind == PlaybackSegmentKind.Intro) PlaybackSegmentKind.Credits
                    else PlaybackSegmentKind.Intro
                kind = quickKind
                invalid = false
            }
            action("advanced", stringResource(R.string.segments_advanced)) { page = SegmentPage.Root }
        }
        page == SegmentPage.Root -> {
            PlaybackSegmentKind.entries.forEach { entry ->
                val selected = resolved[entry]
                val chosen = selected?.candidate
                val status = if (entry == PlaybackSegmentKind.Intro) resolved.introStatus else resolved.creditsStatus
                val effectiveMode = when {
                    entry == PlaybackSegmentKind.Intro -> preferences.introMode
                    isEpisode -> preferences.episodeCreditsMode
                    else -> preferences.movieCreditsMode
                }
                val selectedSummary = when {
                    chosen?.noSegment == true -> stringResource(R.string.segments_explicit_none)
                    selected != null && chosen?.allowsPrompt == true -> {
                        val source = selected.scope?.let { segmentScopeLabel(it) } ?: segmentSourceLabel(selected.source)
                        val mode = when {
                            effectiveMode == PlaybackSegmentMode.Off -> stringResource(R.string.segments_mode_off)
                            effectiveMode == PlaybackSegmentMode.Auto && chosen.allowsAutoSkip &&
                                entry !in rules?.episodeDisabled.orEmpty() -> {
                                val seconds = preferences.segmentDelaySeconds(entry, isEpisode)
                                if (seconds > 0) stringResource(R.string.segments_mode_delayed, seconds)
                                else stringResource(R.string.segments_mode_auto)
                            }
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
            if (terminalAllowed) {
                action("terminal", stringResource(R.string.segments_until_end) + if (draft.toEnd) " ✓" else "",
                    stringResource(R.string.segments_until_end_hint)) {
                    draft = draft.copy(endMs = null, toEnd = true)
                    invalid = false
                }
            }
            saveFooter(
                stringResource(R.string.segments_save_complete), stringResource(R.string.segments_cancel_edit),
                alternate = ::dismiss, detail = missing ?: segmentTimeLabel(complete), enabled = complete != null,
            ) {
                saveScope = defaultScope
                confirmSave = false
                page = SegmentPage.Scope
            }
            action("draft", stringResource(R.string.segments_keep_draft), stringResource(R.string.segments_draft_hint),
                enabled = draft.startMs != null || draft.endMs != null || draft.toEnd) {
                invalid = !onSaveDraft(kind, draft, ::dismiss)
            }
        }
        page == SegmentPage.Scope || page == SegmentPage.QuickScope -> {
            scopes.forEach { scope ->
                action(scope.name,
                    (if (isEpisode) segmentScopeLabel(scope) else stringResource(R.string.segments_scope_movie)) +
                        if (scope == saveScope) " ✓" else "") {
                    saveScope = scope
                    if (quick) page = SegmentPage.Quick
                    invalid = false
                }
            }
            val overlap = complete?.let { overlaps(it, saveScope) } == true
            if (!quick) saveFooter(
                stringResource(R.string.segments_save_scope_kind, scopeLabel, segmentKindLabel(kind)),
                stringResource(R.string.segments_continue_edit),
                alternate = { page = SegmentPage.Edit },
                detail = stringResource(R.string.segments_invalid_boundary).takeIf { overlap },
                enabled = rules != null && complete != null && !overlap,
                save = ::saveNow,
            )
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

    val editing = page == SegmentPage.Edit && !confirmSave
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
        val quickReady = page == SegmentPage.Quick && actions.firstOrNull()?.enabled == true
        val pageKey = "${page.name}:${kind.name}:${candidate?.id}:$confirmSave:$deleteScope:$confirmDiscardDraft:$confirmCandidate:$quickReady"
        key(pageKey) {
            PlaybackSegmentsMenuContent(
                title = title,
                subtitle = if (editing) stringResource(R.string.segments_editor_record_hint)
                    else if (page == SegmentPage.Scope || page == SegmentPage.QuickScope || confirmSave) segmentTimeLabel(complete)
                    else if (page == SegmentPage.Quick) stringResource(
                        if (rules == null) R.string.segments_loading else R.string.segments_quick_hint,
                    ) else stringResource(R.string.segments_management_hint),
                actions = actions,
                footer = footer,
                initialFocus = if (page == SegmentPage.Quick && !confirmSave) "quickSave"
                    else focusHistory[pageKey] ?: if (editing) "timeline" else
                        if (page == SegmentPage.Scope || page == SegmentPage.QuickScope) saveScope.name else null,
                onFocus = { focusHistory[pageKey] = it },
                saving = saving,
                notice = notice ?: if (invalid) stringResource(R.string.segments_invalid_boundary) else null,
                onBack = ::back,
                previewSummary = if (editing) segmentDraftLabel(draft) else null,
                onPreviewMark = { mark ->
                    draft = when (mark) {
                        SegmentPreviewMark.Zero -> draft.copy(startMs = 0L)
                        SegmentPreviewMark.Start -> draft.copy(startMs = cursor)
                        SegmentPreviewMark.End -> draft.copy(endMs = cursor, toEnd = false)
                    }
                    invalid = false
                },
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
    footer: SegmentPanelFooter?,
    initialFocus: String?,
    onFocus: (String) -> Unit,
    saving: Boolean,
    notice: String?,
    onBack: () -> Unit,
    previewSummary: String?,
    onPreviewMark: (SegmentPreviewMark) -> Unit,
    editor: (@Composable (Modifier) -> Unit)? = null,
) {
    val theme = HeyingTheme.colors
    val requesters = remember { mutableMapOf<String, FocusRequester>() }
    fun requester(id: String) = requesters.getOrPut(id) { FocusRequester() }
    val previewEnabled = editor != null && !saving
    val markEntry = SegmentPreviewMark.Start.id
    val rowIds = (if (previewEnabled) listOf("timeline", markEntry) else emptyList()) +
        actions.filter { it.enabled }.map { it.id }
    val focusIds = rowIds + listOfNotNull(
        footer?.primary?.takeIf { it.enabled }?.id,
        footer?.secondary?.takeIf { it.enabled }?.id,
    )
    val validFocusIds = if (previewEnabled) {
        focusIds + listOf(SegmentPreviewMark.Zero.id, SegmentPreviewMark.End.id)
    } else focusIds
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
            canFocus = previewEnabled
            up = requester("back")
            down = if (previewEnabled) requester(markEntry) else FocusRequester.Cancel
            left = FocusRequester.Cancel
            right = FocusRequester.Cancel
        }.onFocusChanged {
            if (it.isFocused) {
                focused = "timeline"
                onFocus("timeline")
            }
        })
        if (editor != null) {
            val marks = SegmentPreviewMark.entries
            val next = focusIds.getOrNull(focusIds.indexOf(markEntry) + 1)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                marks.forEachIndexed { index, mark ->
                    PlaybackSurfaceRow(
                        onClick = { onPreviewMark(mark) },
                        enabled = previewEnabled,
                        minHeight = 54.dp,
                        restingSurface = theme.controlSurface,
                        restingBorder = theme.panelBorder,
                        modifier = Modifier.weight(1f).focusRequester(requester(mark.id)).focusProperties {
                            canFocus = previewEnabled
                            up = requester("timeline")
                            down = next?.let { requester(it) } ?: FocusRequester.Cancel
                        }.onFocusChanged {
                            if (it.isFocused) {
                                focused = mark.id
                                onFocus(mark.id)
                            }
                        }.onKeyEvent { event ->
                            when (event.key) {
                                Key.DirectionLeft, Key.DirectionRight -> {
                                    if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) {
                                        val offset = if (event.key == Key.DirectionLeft) -1 else 1
                                        marks.getOrNull(index + offset)?.let { requester(it.id).requestFocus() }
                                    }
                                    true
                                }
                                else -> false
                            }
                        },
                    ) { lit ->
                        Column(
                            Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Icon(painterResource(mark.icon), contentDescription = null, modifier = Modifier.size(18.dp))
                            Text(stringResource(mark.label), fontSize = 14.sp,
                                fontWeight = if (lit) FontWeight.SemiBold else FontWeight.Medium,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            previewSummary?.let { Text(it, color = theme.muted, fontSize = 12.sp) }
        }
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
    footer?.let {
        Spacer(Modifier.fillMaxWidth().height(1.dp).background(theme.hairline))
        it.primary.detail?.let { detail ->
            Text(detail, color = theme.muted, fontSize = 12.sp)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val above = requester(rowIds.lastOrNull() ?: "back")
            @Composable
            fun Button(action: SegmentPanelAction, adjacent: SegmentPanelAction, primary: Boolean) {
                SettingsActionButton(
                    action.label, action.invoke,
                    Modifier.weight(1f).focusRequester(requester(action.id)).focusProperties {
                        canFocus = action.enabled
                        up = above
                        down = FocusRequester.Cancel
                    }.onFocusChanged {
                        if (it.isFocused) {
                            focused = action.id
                            onFocus(action.id)
                        }
                    }.onKeyEvent { event ->
                        if (event.key == Key.DirectionLeft || event.key == Key.DirectionRight) {
                            val towardAdjacent = event.key == if (primary) Key.DirectionLeft else Key.DirectionRight
                            if (towardAdjacent && adjacent.enabled && event.type == KeyEventType.KeyDown &&
                                event.nativeKeyEvent.repeatCount == 0) requester(adjacent.id).requestFocus()
                            true
                        } else false
                    },
                    enabled = action.enabled,
                    tone = if (primary) SettingsButtonTone.Primary else SettingsButtonTone.Neutral,
                )
            }
            Button(it.secondary, it.primary, primary = false)
            Button(it.primary, it.secondary, primary = true)
        }
    }
    LaunchedEffect(windowFocused, validFocusIds) {
        if (windowFocused && (!initialized || focused != "back" && focused !in validFocusIds)) {
            val target = focused?.takeIf { it == "back" || it in validFocusIds }
                ?: validFocusIds.firstOrNull() ?: "back"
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
