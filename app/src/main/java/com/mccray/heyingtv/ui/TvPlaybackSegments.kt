package com.mccray.heyingtv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalTextStyle
import androidx.tv.material3.Text
import com.mccray.heyingtv.PlaybackResolvedSegments
import com.mccray.heyingtv.PlaybackSegment
import com.mccray.heyingtv.PlaybackSegmentKind
import com.mccray.heyingtv.PlaybackSegmentMarks
import com.mccray.heyingtv.PlaybackSegmentScope
import com.mccray.heyingtv.PlaybackSegmentSource
import com.mccray.heyingtv.PlaybackSegmentStatus
import com.mccray.heyingtv.R
import kotlinx.coroutines.delay

private val segmentCardShape = RoundedCornerShape(10.dp)

private data class SegmentAction(
    val id: String,
    val label: String,
    val groupTitle: Int? = null,
    val dividerBefore: Boolean = false,
    val secondary: List<String> = emptyList(),
    val warning: String? = null,
    val warningIsError: Boolean = true,
    val trailing: String? = null,
    val badge: Boolean? = null,
    val chevron: Boolean = false,
    val selected: Boolean = false,
    val destructive: Boolean = false,
    val step: ((Int) -> Unit)? = null,
    val invoke: () -> Unit,
)

private data class ResolvedSegmentSummary(
    val lines: List<String>,
    val warning: String? = null,
    val isError: Boolean = true,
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
        val backFocus = requester("back")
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
        fun action(
            id: String,
            label: String,
            groupTitle: Int? = null,
            dividerBefore: Boolean = false,
            secondary: List<String> = emptyList(),
            warning: String? = null,
            warningIsError: Boolean = true,
            trailing: String? = null,
            badge: Boolean? = null,
            chevron: Boolean = false,
            selected: Boolean = false,
            destructive: Boolean = false,
            step: ((Int) -> Unit)? = null,
            invoke: () -> Unit,
        ) {
            actions += SegmentAction(
                id, label, groupTitle, dividerBefore, secondary, warning, warningIsError,
                trailing, badge, chevron, selected, destructive, step, invoke,
            )
        }

        var hintText: String? = null
        var detailSummary: ResolvedSegmentSummary? = null
        var editableRangeText: String? = null
        when {
            pickingScope -> {
                scopes.forEach { scope ->
                    action(scope.name, segmentScopeLabel(scope), selected = scope == selectedScope) { onSelectScope(scope) }
                }
                hintText = stringResource(R.string.segments_scope_hint)
            }
            editing && detail != null -> {
                hintText = stringResource(R.string.segments_editor_hint)
                action(
                    id = "mode",
                    label = stringResource(R.string.segments_editor_mode),
                    groupTitle = R.string.segments_group_editor_mode,
                    trailing = stringResource(if (fixed) R.string.segments_editor_mode_fixed else R.string.segments_editor_mode_custom),
                ) {
                    fixed = !fixed
                    invalid = false
                }
                action(
                    id = "step",
                    label = stringResource(R.string.segments_editor_step_label),
                    trailing = stringResource(R.string.segments_editor_step_value, stepSeconds),
                ) {
                    stepSeconds = when (stepSeconds) { 1 -> 10; 10 -> 60; else -> 1 }
                }
                if (fixed) {
                    action(
                        id = "length",
                        label = stringResource(R.string.segments_editor_fixed_label),
                        groupTitle = R.string.segments_group_editor_time,
                        trailing = clock(length),
                        step = {
                            val updated = length + it * stepSeconds * 1_000L
                            if (updated > 0L) length = updated
                            invalid = false
                        },
                    ) { length += stepSeconds * 1_000L }
                } else {
                    action(
                        id = "start",
                        label = stringResource(R.string.segments_editor_start_label),
                        groupTitle = R.string.segments_group_editor_time,
                        trailing = clock(start),
                        step = {
                            val updated = start + it * stepSeconds * 1_000L
                            if (updated >= 0L) start = updated
                            invalid = false
                        },
                    ) { start += stepSeconds * 1_000L }
                    action(
                        id = "end",
                        label = stringResource(R.string.segments_editor_end_label),
                        trailing = clock(end),
                        step = {
                            val updated = end + it * stepSeconds * 1_000L
                            if (updated >= 0L) end = updated
                            invalid = false
                        },
                    ) { end += stepSeconds * 1_000L }
                }
                action(
                    id = "save",
                    label = stringResource(R.string.segments_save),
                    dividerBefore = true,
                    selected = true,
                ) {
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
                hintText = stringResource(R.string.segments_apply_hint)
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
                    action(
                        id = "primary",
                        label = stringResource(label, segmentKindLabel(suggested)),
                        groupTitle = R.string.segments_group_marking,
                        chevron = mark?.endMs != null,
                    ) {
                        val kind = marks.suggestedKind(currentPosition(), durationMs)
                        val current = marks.get(kind)
                        when {
                            current?.endMs != null -> onDetail(kind)
                            current != null -> onEnd(kind)
                            else -> onStart(kind)
                        }
                    }
                    if (scopes.size > 1) {
                        action(
                            id = "scope",
                            label = stringResource(R.string.segments_scope),
                            trailing = segmentScopeLabel(selectedScope),
                            chevron = true,
                            invoke = onOpenScope,
                        )
                    }
                }
                PlaybackSegmentKind.entries.forEachIndexed { index, kind ->
                    val summary = resolvedSegmentSummary(resolved, kind)
                    action(
                        id = kind.name,
                        label = segmentKindLabel(kind),
                        groupTitle = if (index == 0) R.string.segments_group_current else null,
                        secondary = summary.lines,
                        warning = summary.warning,
                        warningIsError = summary.isError,
                        chevron = true,
                    ) { onDetail(kind) }
                }
                action(
                    id = "autoIntro",
                    label = stringResource(R.string.segments_auto_skip_intro),
                    groupTitle = R.string.segments_group_auto_skip,
                    badge = autoSkipLocalIntro,
                    invoke = onToggleAutoSkipIntro,
                )
                action(
                    id = "autoCredits",
                    label = stringResource(R.string.segments_auto_skip_credits),
                    badge = autoSkipLocalCredits,
                    invoke = onToggleAutoSkipCredits,
                )
                action(
                    id = "autoNext",
                    label = stringResource(R.string.segments_auto_next_fixed_credits),
                    badge = autoNextAtFixedCredits,
                    invoke = onToggleAutoNextAtFixedCredits,
                )
            }
            else -> {
                detailSummary = resolvedSegmentSummary(resolved, detail)
                editableRangeText = segment?.let { stringResource(R.string.segments_editable_range, segmentTimeLabel(it)) }
                if (marks != null) {
                    action(
                        id = "start",
                        label = stringResource(if (segment == null) R.string.segments_set_start else R.string.segments_correct_start),
                        groupTitle = R.string.segments_group_time_edit,
                    ) { onStart(detail) }
                    if (segment != null) {
                        action(
                            id = "end",
                            label = stringResource(if (segment.endMs == null) R.string.segments_set_end else R.string.segments_correct_end),
                        ) { onEnd(detail) }
                    }
                    action(
                        id = "edit",
                        label = stringResource(R.string.segments_edit_times),
                        chevron = true,
                    ) { onEdit(detail) }
                    if (localRange != null && scopes.any { it != PlaybackSegmentScope.Episode }) {
                        action(
                            id = "apply",
                            label = stringResource(R.string.segments_apply),
                            chevron = true,
                        ) { onOpenApply(detail) }
                    }
                    if (segment != null) {
                        action(
                            id = "delete",
                            label = stringResource(if (confirmDelete) R.string.segments_confirm_delete else R.string.segments_delete),
                            destructive = true,
                        ) {
                            if (confirmDelete) {
                                confirmDelete = false
                                onDelete(detail)
                            } else confirmDelete = true
                        }
                    }
                }
                val disabled = detail in episodeDisabled
                action(
                    id = "disabled",
                    label = stringResource(R.string.segments_episode_disabled),
                    groupTitle = R.string.segments_group_episode_control,
                    badge = disabled,
                ) { onToggleEpisodeSkip(detail) }
            }
        }

        val headerTitle = when {
            pickingScope -> stringResource(R.string.segments_scope)
            editing && detail != null -> stringResource(R.string.segments_edit_times)
            applying && detail != null -> stringResource(R.string.segments_apply)
            detail != null -> segmentKindLabel(detail)
            else -> stringResource(R.string.segments_title)
        }
        val headerSubtitle = when {
            (editing || applying) && detail != null -> segmentKindLabel(detail) + " · " + segmentScopeLabel(selectedScope)
            detail != null -> segmentScopeLabel(selectedScope)
            else -> null
        }

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            PlaybackPanelIconButton(
                rememberVectorPainter(Icons.AutoMirrored.Filled.ArrowBack),
                stringResource(R.string.segments_back),
                onBack,
                Modifier.focusRequester(backFocus)
                    .focusProperties {
                        up = FocusRequester.Cancel
                        down = actions.firstOrNull()?.let { requester(it.id) } ?: FocusRequester.Cancel
                        left = FocusRequester.Cancel
                        right = FocusRequester.Cancel
                    }
                    .onFocusChanged { if (it.isFocused) focused = "back" }
                    .onKeyEvent { event ->
                        if (event.key == Key.DirectionLeft) {
                            if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) onBack()
                            true
                        } else false
                    },
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    headerTitle,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                headerSubtitle?.let {
                    Text(
                        it,
                        color = theme.muted,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        Spacer(Modifier.fillMaxWidth().height(1.dp).background(theme.hairline))

        Column(
            Modifier.weight(1f, fill = false).fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(top = 4.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            hintText?.let {
                Text(
                    it,
                    Modifier.fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 2.dp)
                        .clip(segmentCardShape)
                        .background(theme.controlSurface.copy(alpha = 0.55f))
                        .border(1.dp, theme.panelBorder, segmentCardShape)
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    color = theme.muted,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                )
            }
            detailSummary?.let { summary ->
                Column(
                    Modifier.fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 2.dp)
                        .clip(segmentCardShape)
                        .background(theme.controlSurface.copy(alpha = 0.55f))
                        .border(1.dp, theme.panelBorder, segmentCardShape)
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    summary.lines.forEachIndexed { idx, line ->
                        Text(
                            line,
                            color = if (idx == 0) theme.onSurface.copy(alpha = 0.90f) else theme.muted,
                            fontSize = if (idx == 0) 13.sp else 12.sp,
                            fontWeight = if (idx == 0) FontWeight.Medium else FontWeight.Normal,
                            lineHeight = 17.sp,
                            style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                        )
                    }
                    summary.warning?.let { warning ->
                        Text(
                            warning,
                            color = if (summary.isError) theme.error else theme.primary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            lineHeight = 16.sp,
                        )
                    }
                    editableRangeText?.let { editable ->
                        Spacer(Modifier.fillMaxWidth().padding(vertical = 2.dp).height(1.dp).background(theme.hairline))
                        Text(
                            editable,
                            color = theme.primary.copy(alpha = 0.90f),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            lineHeight = 16.sp,
                            style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                        )
                    }
                }
            }
            actions.forEachIndexed { index, action ->
                key(action.id) {
                    action.groupTitle?.let { headerRes ->
                        PlaybackMenuGroupHeader(
                            stringResource(headerRes),
                            topSpacing = if (index == 0 && hintText == null && detailSummary == null) 2.dp else 8.dp,
                        )
                    }
                    if (action.dividerBefore) {
                        Spacer(
                            Modifier.fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                                .height(1.dp)
                                .background(theme.hairline),
                        )
                    }
                    val badgeText = action.badge?.let {
                        stringResource(if (it) R.string.segments_enabled else R.string.segments_disabled)
                    }
                    PlaybackSurfaceRow(
                        onClick = action.invoke,
                        selected = action.selected.takeIf { it },
                        destructive = action.destructive,
                        minHeight = 44.dp,
                        modifier = Modifier.focusRequester(requester(action.id))
                            .focusProperties {
                                up = actions.getOrNull(index - 1)?.let { requester(it.id) } ?: backFocus
                                down = actions.getOrNull(index + 1)?.let { requester(it.id) } ?: FocusRequester.Cancel
                                left = FocusRequester.Cancel
                                right = FocusRequester.Cancel
                            }
                            .then(
                                if (badgeText != null) Modifier.semantics { stateDescription = badgeText }
                                else Modifier
                            )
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
                    ) { lit ->
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                action.label,
                                fontSize = 15.sp,
                                fontWeight = if (lit || action.selected) FontWeight.SemiBold else FontWeight.Medium,
                                lineHeight = 20.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            action.secondary.forEach { line ->
                                Text(
                                    line,
                                    color = if (lit) theme.onSurface.copy(alpha = 0.80f) else theme.muted,
                                    fontSize = 12.sp,
                                    lineHeight = 16.sp,
                                    style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                                )
                            }
                            action.warning?.let { warning ->
                                Text(
                                    warning,
                                    color = if (action.warningIsError) theme.error else theme.primary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    lineHeight = 16.sp,
                                )
                            }
                        }
                        if (action.step != null && action.trailing != null) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text("‹", color = if (lit) theme.primary else theme.muted, fontSize = 16.sp)
                                Text(
                                    action.trailing,
                                    color = if (lit) theme.onSurface else theme.primary,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                                )
                                Text("›", color = if (lit) theme.primary else theme.muted, fontSize = 16.sp)
                            }
                        } else if (action.badge != null && badgeText != null) {
                            SettingsBadge(
                                text = badgeText,
                                accent = if (action.badge) theme.primary else theme.muted,
                                dot = true,
                            )
                        } else {
                            action.trailing?.let { value ->
                                Text(
                                    value,
                                    Modifier.widthIn(max = 120.dp),
                                    color = if (lit) theme.onSurface.copy(alpha = 0.85f) else theme.muted,
                                    fontSize = 13.sp,
                                    fontWeight = if (lit) FontWeight.Medium else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.End,
                                    style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                                )
                            }
                            if (action.chevron) {
                                Icon(
                                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                    contentDescription = null,
                                    Modifier.size(18.dp),
                                    tint = if (lit) theme.primary else theme.muted.copy(alpha = 0.72f),
                                )
                            } else if (action.selected && pickingScope) {
                                Icon(
                                    Icons.Default.Check,
                                    contentDescription = null,
                                    Modifier.size(18.dp),
                                    tint = theme.primary,
                                )
                            }
                        }
                    }
                }
            }
        }

        if (invalid || saving || notice != null) {
            Spacer(Modifier.fillMaxWidth().height(1.dp).background(theme.hairline))
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (invalid) {
                    Text(
                        invalidText,
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(theme.dangerFill.copy(alpha = 0.58f))
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                            .semantics { liveRegion = LiveRegionMode.Polite },
                        color = theme.error,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                    )
                }
                if (saving) {
                    Text(
                        stringResource(R.string.segments_saving),
                        Modifier.padding(horizontal = 4.dp),
                        color = theme.muted,
                        fontSize = 12.sp,
                    )
                }
                notice?.let {
                    Text(
                        it,
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(theme.dangerFill.copy(alpha = 0.58f))
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                            .semantics { liveRegion = LiveRegionMode.Polite },
                        color = theme.error,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                    )
                }
            }
        }

        LaunchedEffect(windowFocused, actions.map { it.id }) {
            val validIds = actions.map { it.id } + "back"
            if (windowFocused && (!initialized || focused !in validIds)) {
                val preferred = when {
                    pickingScope -> selectedScope.name
                    editing -> "mode"
                    applying -> actions.firstOrNull()?.id
                    detail != null -> detailReturnTo ?: "start"
                    returnToScope -> "scope"
                    returnTo != null -> returnTo.name
                    else -> "primary"
                }
                val targetId = actions.firstOrNull { it.id == preferred }?.id ?: actions.firstOrNull()?.id ?: "back"
                initialized = requester(targetId).requestFocus() && (marks != null || detail != null)
            }
        }
    }
}

@Composable
private fun resolvedSegmentSummary(resolved: PlaybackResolvedSegments, kind: PlaybackSegmentKind): ResolvedSegmentSummary {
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
    val isError = status != PlaybackSegmentStatus.Loading && status != PlaybackSegmentStatus.NoData
    if (chosen == null) {
        return if (isError) ResolvedSegmentSummary(emptyList(), warning = statusText, isError = true)
        else ResolvedSegmentSummary(listOf(statusText))
    }
    val source = segmentSourceLabel(chosen.source)
    val scope = chosen.scope?.let { " · " + segmentScopeLabel(it) }.orEmpty()
    val ranges = if (chosen.candidate.noSegment) listOf(stringResource(R.string.segments_explicit_none))
    else chosen.candidate.segments.map { segmentTimeLabel(it) }
    val warning = statusText.takeIf { status != PlaybackSegmentStatus.NoData }
    return ResolvedSegmentSummary(listOf("$source$scope") + ranges, warning = warning, isError = isError)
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
