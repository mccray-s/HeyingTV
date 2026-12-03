package com.mccray.heyingtv.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.mccray.heyingtv.PlaybackSegment
import com.mccray.heyingtv.PlaybackSegmentKind
import com.mccray.heyingtv.PlaybackSegmentMarks
import com.mccray.heyingtv.PlaybackSegmentScope
import com.mccray.heyingtv.PlaybackSegmentSource
import com.mccray.heyingtv.PlaybackSegmentStatus
import com.mccray.heyingtv.PlaybackResolvedSegments
import com.mccray.heyingtv.R
import kotlinx.coroutines.delay

private data class SegmentAction(
    val id: String,
    val label: String,
    val selected: Boolean = false,
    val step: ((Int) -> Unit)? = null,
    val invoke: () -> Unit,
)

@Composable
internal fun ColumnScope.PlaybackSegmentsMenuContent(
    marks: PlaybackSegmentMarks?,
    resolved: PlaybackResolvedSegments,
    scopes: List<PlaybackSegmentScope>,
    selectedScope: PlaybackSegmentScope,
    pickingScope: Boolean,
    returnToScope: Boolean,
    onOpenScope: () -> Unit,
    onSelectScope: (PlaybackSegmentScope) -> Unit,
    durationMs: Long,
    currentPosition: () -> Long,
    detail: PlaybackSegmentKind?,
    editing: Boolean,
    applying: Boolean,
    detailReturnTo: String?,
    onEdit: (PlaybackSegmentKind) -> Unit,
    onOpenApply: (PlaybackSegmentKind) -> Unit,
    onSave: (PlaybackSegmentKind, PlaybackSegment) -> Unit,
    onApply: (PlaybackSegmentKind, PlaybackSegmentScope) -> Unit,
    episodeDisabled: Set<PlaybackSegmentKind>,
    onToggleEpisodeSkip: (PlaybackSegmentKind) -> Unit,
    autoNextAtFixedCredits: Boolean,
    onToggleAutoNextAtFixedCredits: () -> Unit,
    returnTo: PlaybackSegmentKind?,
    saving: Boolean,
    notice: String?,
    autoSkipLocalIntro: Boolean,
    onToggleAutoSkipIntro: () -> Unit,
    autoSkipLocalCredits: Boolean,
    onToggleAutoSkipCredits: () -> Unit,
    onDetail: (PlaybackSegmentKind) -> Unit,
    onStart: (PlaybackSegmentKind) -> Unit,
    onEnd: (PlaybackSegmentKind) -> Unit,
    onDelete: (PlaybackSegmentKind) -> Unit,
    onBack: () -> Unit,
) {
    val theme = HeyingTheme.colors
    key(detail, pickingScope, editing, applying) {
        val requesters = remember { mutableMapOf<String, FocusRequester>() }
        fun requester(id: String) = requesters.getOrPut(id) { FocusRequester() }
        val windowFocused = LocalWindowInfo.current.isWindowFocused
        var focused by remember { mutableStateOf<String?>(null) }
        var initialized by remember { mutableStateOf(false) }
        val segment = detail?.let { marks?.get(it) }
        val chosen = detail?.let { resolved[it] }
        val localRange = segment?.takeIf { it.endMs != null }
            ?: chosen?.takeIf { it.source == PlaybackSegmentSource.Episode || it.source == PlaybackSegmentSource.Local }
                ?.candidate?.segments?.singleOrNull()?.takeIf { it.endMs != null }
        var confirmDelete by remember(segment) { mutableStateOf(false) }
        var sampledPosition by remember { mutableLongStateOf(currentPosition()) }
        val positionNow by rememberUpdatedState(currentPosition)
        LaunchedEffect(durationMs, detail, pickingScope) {
            if (detail == null && !pickingScope) {
                while (true) {
                    sampledPosition = positionNow()
                    delay(300)
                }
            }
        }
        var fixed by remember { mutableStateOf(false) }
        var start by remember { mutableLongStateOf(segment?.startMs ?: localRange?.startMs ?: currentPosition()) }
        var end by remember { mutableLongStateOf(segment?.endMs ?: localRange?.endMs ?: (start + 60_000L)) }
        var length by remember { mutableLongStateOf(if (detail == PlaybackSegmentKind.Credits) 180_000L else 120_000L) }
        var stepSeconds by remember { mutableIntStateOf(1) }
        var invalid by remember { mutableStateOf(false) }
        val invalidText = stringResource(R.string.segments_invalid_boundary)
        val actions = mutableListOf<SegmentAction>()
        fun action(id: String, label: String, selected: Boolean = false, step: ((Int) -> Unit)? = null, invoke: () -> Unit) {
            actions += SegmentAction(id, label, selected, step, invoke)
        }
        action("back", stringResource(R.string.segments_back), invoke = onBack)
        var description: String? = null
        when {
            pickingScope -> {
                scopes.forEach { scope ->
                    action(scope.name, segmentScopeLabel(scope), scope == selectedScope) { onSelectScope(scope) }
                }
                description = stringResource(R.string.segments_scope_hint)
            }
            editing && detail != null -> {
                description = stringResource(R.string.segments_editor_hint)
                action("mode", stringResource(if (fixed) R.string.segments_fixed_mode else R.string.segments_custom_mode)) {
                    fixed = !fixed
                    invalid = false
                }
                action("step", stringResource(R.string.segments_step, stepSeconds)) {
                    stepSeconds = when (stepSeconds) { 1 -> 10; 10 -> 60; else -> 1 }
                }
                if (fixed) {
                    action("length", stringResource(R.string.segments_fixed_length, clock(length)), step = {
                        val updated = length + it * stepSeconds * 1_000L
                        if (updated > 0L) length = updated
                        invalid = false
                    }) { length += stepSeconds * 1_000L }
                } else {
                    action("start", stringResource(R.string.segments_editor_start, clock(start)), step = {
                        val updated = start + it * stepSeconds * 1_000L
                        if (updated >= 0L) start = updated
                        invalid = false
                    }) { start += stepSeconds * 1_000L }
                    action("end", stringResource(R.string.segments_editor_end, clock(end)), step = {
                        val updated = end + it * stepSeconds * 1_000L
                        if (updated >= 0L) end = updated
                        invalid = false
                    }) { end += stepSeconds * 1_000L }
                }
                action("save", stringResource(R.string.segments_save)) {
                    val proposed = if (fixed) {
                        if (detail == PlaybackSegmentKind.Intro) PlaybackSegment(0L, length)
                        else PlaybackSegment(durationMs - length, durationMs)
                    } else PlaybackSegment(start, end)
                    val finish = proposed.endMs!!
                    val otherKind = if (detail == PlaybackSegmentKind.Intro) PlaybackSegmentKind.Credits else PlaybackSegmentKind.Intro
                    val other = marks?.get(otherKind)
                    val overlaps = other != null &&
                        proposed.startMs < (other.endMs ?: durationMs) && other.startMs < finish
                    if (durationMs <= 0 || proposed.startMs < 0 || finish <= proposed.startMs ||
                        finish > durationMs || overlaps) {
                        invalid = true
                    } else {
                        invalid = false
                        onSave(detail, proposed)
                    }
                }
            }
            applying && detail != null -> {
                description = stringResource(R.string.segments_apply_hint)
                if (localRange != null) {
                    scopes.filter { it != PlaybackSegmentScope.Episode }.forEach { scope ->
                        action(scope.name, stringResource(R.string.segments_apply_to, segmentScopeLabel(scope))) {
                            onApply(detail, scope)
                        }
                    }
                }
            }
            detail == null -> {
                if (marks != null) {
                    val suggested = marks.suggestedKind(sampledPosition, durationMs)
                    val mark = marks.get(suggested)
                    val label = when {
                        mark?.endMs != null -> R.string.segments_edit_kind
                        mark != null -> R.string.segments_end_kind
                        else -> R.string.segments_start_kind
                    }
                    action("primary", stringResource(label, segmentKindLabel(suggested))) {
                        val kind = marks.suggestedKind(currentPosition(), durationMs)
                        val current = marks.get(kind)
                        when {
                            current?.endMs != null -> onDetail(kind)
                            current != null -> onEnd(kind)
                            else -> onStart(kind)
                        }
                    }
                    if (scopes.size > 1) {
                        action("scope", stringResource(R.string.segments_scope) + " · " + segmentScopeLabel(selectedScope), invoke = onOpenScope)
                    }
                }
                PlaybackSegmentKind.entries.forEach { kind ->
                    action(kind.name, segmentKindLabel(kind) + "\n" + resolvedSegmentLabel(resolved, kind)) { onDetail(kind) }
                }
                action("autoIntro", toggleLabel(R.string.segments_auto_skip_intro, autoSkipLocalIntro), autoSkipLocalIntro, invoke = onToggleAutoSkipIntro)
                action("autoCredits", toggleLabel(R.string.segments_auto_skip_credits, autoSkipLocalCredits), autoSkipLocalCredits, invoke = onToggleAutoSkipCredits)
                action("autoNext", toggleLabel(R.string.segments_auto_next_fixed_credits, autoNextAtFixedCredits), autoNextAtFixedCredits, invoke = onToggleAutoNextAtFixedCredits)
            }
            else -> {
                description = resolvedSegmentLabel(resolved, detail) +
                    if (segment != null) "\n" + stringResource(R.string.segments_editable_range, segmentTimeLabel(segment)) else ""
                if (marks != null) {
                    action("start", stringResource(if (segment == null) R.string.segments_set_start else R.string.segments_correct_start)) { onStart(detail) }
                    if (segment != null) {
                        action("end", stringResource(if (segment.endMs == null) R.string.segments_set_end else R.string.segments_correct_end)) { onEnd(detail) }
                    }
                    action("edit", stringResource(R.string.segments_edit_times)) { onEdit(detail) }
                    if (localRange != null && scopes.any { it != PlaybackSegmentScope.Episode }) {
                        action("apply", stringResource(R.string.segments_apply)) { onOpenApply(detail) }
                    }
                    if (segment != null) {
                        action("delete", stringResource(if (confirmDelete) R.string.segments_confirm_delete else R.string.segments_delete)) {
                            if (confirmDelete) {
                                confirmDelete = false
                                onDelete(detail)
                            } else confirmDelete = true
                        }
                    }
                }
                val disabled = detail in episodeDisabled
                action("disabled", toggleLabel(R.string.segments_episode_disabled, disabled), disabled) { onToggleEpisodeSkip(detail) }
            }
        }

        Text(
            when {
                pickingScope -> stringResource(R.string.segments_scope)
                applying -> stringResource(R.string.segments_apply)
                detail != null -> segmentKindLabel(detail) + " · " + segmentScopeLabel(selectedScope)
                else -> stringResource(R.string.segments_title)
            },
            Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            fontSize = 17.sp,
        )
        Column(
            Modifier.weight(1f, fill = false).fillMaxWidth()
                .verticalScroll(rememberScrollState()).padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            description?.let {
                Text(it, Modifier.padding(10.dp), color = theme.muted, fontSize = 13.sp, lineHeight = 19.sp)
            }
            actions.forEachIndexed { index, action ->
                key(action.id) {
                    PlaybackSurfaceRow(
                        onClick = action.invoke,
                        selected = action.selected,
                        minHeight = 44.dp,
                        modifier = Modifier.focusRequester(requester(action.id))
                            .focusProperties {
                                up = actions.getOrNull(index - 1)?.let { requester(it.id) } ?: FocusRequester.Cancel
                                down = actions.getOrNull(index + 1)?.let { requester(it.id) } ?: FocusRequester.Cancel
                                left = FocusRequester.Cancel
                                right = FocusRequester.Cancel
                            }
                            .onFocusChanged {
                                if (it.isFocused) focused = action.id
                                if (action.id == "delete" && !it.isFocused) confirmDelete = false
                            }
                            .onKeyEvent { event ->
                                if (event.key == Key.DirectionLeft || event.key == Key.DirectionRight) {
                                    if (event.type == KeyEventType.KeyDown) {
                                        if (action.step != null) action.step.invoke(if (event.key == Key.DirectionLeft) -1 else 1)
                                        else if (event.nativeKeyEvent.repeatCount == 0) {
                                            if (event.key == Key.DirectionLeft) onBack() else action.invoke()
                                        }
                                    }
                                    true
                                } else false
                            },
                    ) {
                        Text(action.label, Modifier.weight(1f), fontSize = 14.sp, lineHeight = 20.sp)
                        if (action.step != null) Text("‹  ›", color = theme.primary, fontSize = 16.sp)
                    }
                }
            }
            if (invalid) Text(invalidText, Modifier.padding(10.dp).semantics { liveRegion = LiveRegionMode.Polite }, color = theme.error, fontSize = 13.sp)
            if (saving) Text(stringResource(R.string.segments_saving), Modifier.padding(10.dp), color = theme.muted, fontSize = 13.sp)
            notice?.let { Text(it, Modifier.padding(10.dp).semantics { liveRegion = LiveRegionMode.Polite }, color = theme.error, fontSize = 13.sp) }
        }
        LaunchedEffect(windowFocused, actions.map { it.id }) {
            if (windowFocused && (!initialized || focused !in actions.map { it.id })) {
                val preferred = when {
                    pickingScope -> selectedScope.name
                    editing -> "mode"
                    applying -> actions.getOrNull(1)?.id
                    detail != null -> detailReturnTo ?: "start"
                    returnToScope -> "scope"
                    returnTo != null -> returnTo.name
                    else -> "primary"
                }
                val target = actions.firstOrNull { it.id == preferred } ?: actions.first()
                initialized = requester(target.id).requestFocus() && (marks != null || detail != null)
            }
        }
    }
}

@Composable
private fun toggleLabel(label: Int, checked: Boolean): String =
    stringResource(label) + " · " + stringResource(if (checked) R.string.segments_enabled else R.string.segments_disabled)

@Composable
private fun resolvedSegmentLabel(resolved: PlaybackResolvedSegments, kind: PlaybackSegmentKind): String {
    val chosen = resolved[kind]
    val status = if (kind == PlaybackSegmentKind.Intro) resolved.introStatus else resolved.creditsStatus
    val statusText = when (status) {
        PlaybackSegmentStatus.NoData -> stringResource(R.string.segments_no_data)
        PlaybackSegmentStatus.Loading -> stringResource(R.string.segments_loading)
        PlaybackSegmentStatus.MissingIdentity -> stringResource(R.string.segments_missing_identity)
        PlaybackSegmentStatus.Unavailable -> stringResource(R.string.segments_unavailable)
        PlaybackSegmentStatus.Unverified -> stringResource(R.string.segments_unverified)
        PlaybackSegmentStatus.Conflict -> stringResource(R.string.segments_conflict)
    }
    if (chosen == null) return statusText
    val source = segmentSourceLabel(chosen.source)
    val scope = chosen.scope?.let { " · " + segmentScopeLabel(it) }.orEmpty()
    val ranges = if (chosen.candidate.noSegment) stringResource(R.string.segments_explicit_none)
        else chosen.candidate.segments.map { segmentTimeLabel(it) }.joinToString("\n")
    val warning = if (status != PlaybackSegmentStatus.NoData) "\n$statusText" else ""
    return "$source$scope\n$ranges$warning"
}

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
    segment.endMs == null -> stringResource(R.string.segments_start_only, clock(segment.startMs))
    else -> stringResource(R.string.segments_range, clock(segment.startMs), clock(segment.endMs))
}
