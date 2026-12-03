package com.mccray.heyingtv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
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
import androidx.tv.material3.LocalTextStyle
import androidx.tv.material3.Text
import com.mccray.heyingtv.PlaybackSegment
import com.mccray.heyingtv.PlaybackSegmentKind
import com.mccray.heyingtv.PlaybackSegmentMarks
import com.mccray.heyingtv.PlaybackSegmentScope
import com.mccray.heyingtv.R
import kotlinx.coroutines.delay

private enum class SegmentTarget {
    Back, Primary, Scope, Episode, Season, Series, Intro, Credits, AutoSkipIntro, AutoSkipCredits, Start, End, Delete,
}

private val PlaybackSegmentScope.target: SegmentTarget
    get() = when (this) {
        PlaybackSegmentScope.Episode -> SegmentTarget.Episode
        PlaybackSegmentScope.Season -> SegmentTarget.Season
        PlaybackSegmentScope.Series -> SegmentTarget.Series
    }

private val segmentCheckBoxShape = RoundedCornerShape(4.dp)

/** Compact right-side submenu content shared by the segments overview (level 2) and kind editor (level 3). */
@Composable
internal fun ColumnScope.PlaybackSegmentsMenuContent(
    marks: PlaybackSegmentMarks?,
    effectiveMarks: PlaybackSegmentMarks?,
    scopes: List<PlaybackSegmentScope>,
    selectedScope: PlaybackSegmentScope,
    pickingScope: Boolean,
    returnToScope: Boolean,
    onOpenScope: () -> Unit,
    onSelectScope: (PlaybackSegmentScope) -> Unit,
    durationMs: Long,
    currentPosition: () -> Long,
    detail: PlaybackSegmentKind?,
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
    key(detail, pickingScope) {
        val windowFocused = LocalWindowInfo.current.isWindowFocused
        val requesters = remember { SegmentTarget.entries.associateWith { FocusRequester() } }
        var focused by remember { mutableStateOf<SegmentTarget?>(null) }
        var initialized by remember { mutableStateOf(false) }
        val segment = detail?.let { marks?.get(it) }
        var confirmDelete by remember(segment) { mutableStateOf(false) }
        val loaded = marks != null
        val hasStart = segment != null
        val eligible = remember(detail, loaded, hasStart, pickingScope, scopes) {
            buildList {
                add(SegmentTarget.Back)
                if (pickingScope) {
                    scopes.forEach { add(it.target) }
                } else if (detail == null) {
                    if (loaded) {
                        add(SegmentTarget.Primary)
                        if (scopes.size > 1) add(SegmentTarget.Scope)
                        add(SegmentTarget.Intro)
                        add(SegmentTarget.Credits)
                    }
                    add(SegmentTarget.AutoSkipIntro)
                    add(SegmentTarget.AutoSkipCredits)
                } else if (loaded) {
                    add(SegmentTarget.Start)
                    if (hasStart) {
                        add(SegmentTarget.End)
                        add(SegmentTarget.Delete)
                    }
                }
            }
        }
        fun targetModifier(target: SegmentTarget, onRight: (() -> Unit)? = null): Modifier {
            val index = eligible.indexOf(target)
            return Modifier
                .focusRequester(requesters.getValue(target))
                .focusProperties {
                    canFocus = index >= 0
                    up = eligible.getOrNull(index - 1)?.let(requesters::getValue) ?: FocusRequester.Cancel
                    down = eligible.getOrNull(index + 1)?.let(requesters::getValue) ?: FocusRequester.Cancel
                    left = FocusRequester.Cancel
                    right = FocusRequester.Cancel
                }
                .onFocusChanged {
                    if (it.isFocused) focused = target
                    if (target == SegmentTarget.Delete && !it.isFocused) confirmDelete = false
                }
                .onKeyEvent { event ->
                    when (event.key) {
                        Key.DirectionLeft -> {
                            if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) onBack()
                            true
                        }
                        Key.DirectionRight -> {
                            if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) onRight?.invoke()
                            true
                        }
                        else -> false
                    }
                }
        }

        // Top back header inside the same right-side menu frame
        PlaybackSurfaceRow(
            onClick = onBack,
            modifier = targetModifier(SegmentTarget.Back),
            minHeight = 42.dp,
        ) { lit ->
            if (detail == null && !pickingScope) {
                Icon(
                    painterResource(R.drawable.ic_playback_segments),
                    contentDescription = null,
                    Modifier.size(20.dp),
                    tint = if (lit) theme.primary else theme.onSurface.copy(alpha = 0.88f),
                )
                Text(
                    stringResource(R.string.segments_title),
                    Modifier.weight(1f),
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Icon(
                    Icons.Default.KeyboardArrowDown,
                    contentDescription = stringResource(R.string.segments_back),
                    Modifier.size(20.dp),
                    tint = if (lit) theme.primary else theme.muted,
                )
            } else {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.segments_back),
                    Modifier.size(20.dp),
                    tint = if (lit) theme.primary else theme.onSurface.copy(alpha = 0.88f),
                )
                Text(
                    if (detail != null) segmentKindLabel(detail) else stringResource(R.string.segments_scope),
                    Modifier.weight(1f),
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (detail != null && scopes.size > 1) {
                    Text(segmentScopeLabel(selectedScope), color = theme.primary, fontSize = 13.sp)
                }
            }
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
            if (pickingScope) {
                scopes.forEach { scope ->
                    val selected = scope == selectedScope
                    PlaybackSurfaceRow(
                        onClick = { onSelectScope(scope) },
                        modifier = targetModifier(scope.target),
                        selected = selected,
                        minHeight = 44.dp,
                    ) { lit ->
                        Text(
                            segmentScopeLabel(scope), Modifier.weight(1f), fontSize = 15.sp,
                            fontWeight = if (lit || selected) FontWeight.SemiBold else FontWeight.Medium,
                        )
                        if (selected) Icon(Icons.Default.Check, null, Modifier.size(18.dp), tint = theme.primary)
                    }
                }
                Text(
                    stringResource(R.string.segments_scope_hint),
                    Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    fontSize = 12.sp, lineHeight = 17.sp, color = theme.muted,
                )
            } else if (detail == null) {
                if (marks == null) {
                    Text(
                        stringResource(R.string.segments_loading),
                        color = theme.muted,
                        fontSize = 14.sp,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                    )
                } else {
                    var sampledPosition by remember { mutableLongStateOf(currentPosition()) }
                    val positionNow by rememberUpdatedState(currentPosition)
                    LaunchedEffect(durationMs) {
                        while (true) {
                            sampledPosition = positionNow()
                            delay(300)
                        }
                    }
                    val suggested = marks.suggestedKind(sampledPosition, durationMs)
                    val suggestedSegment = marks.get(suggested)
                    val primaryLabel = when {
                        suggestedSegment?.endMs != null -> R.string.segments_edit_kind
                        suggestedSegment != null -> R.string.segments_end_kind
                        else -> R.string.segments_start_kind
                    }
                    // Keep this node and its requester stable when the playback clock changes its label.
                    PlaybackSurfaceRow(
                        onClick = {
                            // Resolve from the actual click time, not the last sampled playback position.
                            val kind = marks.suggestedKind(currentPosition(), durationMs)
                            val mark = marks.get(kind)
                            when {
                                mark?.endMs != null -> onDetail(kind)
                                mark != null -> onEnd(kind)
                                else -> onStart(kind)
                            }
                        },
                        modifier = targetModifier(SegmentTarget.Primary) {
                            val kind = marks.suggestedKind(currentPosition(), durationMs)
                            if (marks.get(kind)?.endMs != null) onDetail(kind)
                        },
                        minHeight = 46.dp,
                        restingSurface = theme.primary.copy(alpha = 0.11f),
                        restingBorder = theme.primary.copy(alpha = 0.30f),
                    ) { lit ->
                        Text(
                            stringResource(primaryLabel, segmentKindLabel(suggested)),
                            Modifier.weight(1f),
                            color = if (lit) theme.onSurface else theme.primary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (suggestedSegment?.endMs != null) {
                            Icon(
                                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                contentDescription = null,
                                Modifier.size(19.dp),
                                tint = if (lit) theme.primary else theme.primary.copy(alpha = 0.78f),
                            )
                        }
                    }

                    if (scopes.size > 1) {
                        PlaybackSurfaceRow(
                            onClick = onOpenScope,
                            modifier = targetModifier(SegmentTarget.Scope, onOpenScope),
                            minHeight = 44.dp,
                        ) { lit ->
                            Text(stringResource(R.string.segments_scope), Modifier.weight(1f), fontSize = 15.sp)
                            Text(segmentScopeLabel(selectedScope), color = theme.primary, fontSize = 13.sp)
                            Icon(
                                Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(18.dp),
                                tint = if (lit) theme.primary else theme.muted,
                            )
                        }
                    }

                    Spacer(
                        Modifier.fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                            .height(1.dp)
                            .background(theme.hairline)
                    )

                    PlaybackSegmentKind.entries.forEach { kind ->
                        val currentMark = marks.get(kind)
                        val playbackMark = effectiveMarks?.get(kind)
                        val marked = currentMark != null || playbackMark != null
                        val target = if (kind == PlaybackSegmentKind.Intro) SegmentTarget.Intro else SegmentTarget.Credits
                        PlaybackSurfaceRow(
                            onClick = { onDetail(kind) },
                            modifier = targetModifier(target) { onDetail(kind) },
                            minHeight = 52.dp,
                        ) { lit ->
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    segmentKindLabel(kind),
                                    fontSize = 15.sp,
                                    fontWeight = if (lit) FontWeight.SemiBold else FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    if (currentMark != playbackMark && playbackMark != null)
                                        stringResource(R.string.segments_effective_range, segmentTimeLabel(playbackMark))
                                    else segmentTimeLabel(currentMark),
                                    color = if (marked) theme.primary else theme.muted,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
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

                Spacer(
                    Modifier.fillMaxWidth()
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                        .height(1.dp)
                        .background(theme.hairline)
                )

                SegmentToggle(
                    R.string.segments_auto_skip_intro, autoSkipLocalIntro, onToggleAutoSkipIntro,
                    targetModifier(SegmentTarget.AutoSkipIntro),
                )
                SegmentToggle(
                    R.string.segments_auto_skip_credits, autoSkipLocalCredits, onToggleAutoSkipCredits,
                    targetModifier(SegmentTarget.AutoSkipCredits),
                )
            } else if (marks == null) {
                Text(
                    stringResource(R.string.segments_loading),
                    color = theme.muted,
                    fontSize = 14.sp,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                )
            } else {
                // Current segment range readout banner
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 2.dp, vertical = 2.dp)
                        .clip(playbackRowShape)
                        .background(theme.controlSurface)
                        .border(1.dp, theme.panelBorder, playbackRowShape)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(9.dp),
                ) {
                    Box(
                        Modifier.size(8.dp).clip(CircleShape)
                            .background(if (segment != null) theme.primary else theme.muted.copy(alpha = 0.40f))
                    )
                    Text(
                        segmentTimeLabel(segment),
                        color = if (segment != null) theme.onSurface else theme.muted,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                    )
                }

                PlaybackSurfaceRow(
                    onClick = { confirmDelete = false; onStart(detail) },
                    modifier = targetModifier(SegmentTarget.Start),
                    minHeight = 46.dp,
                    restingSurface = theme.controlSurface,
                    restingBorder = theme.panelBorder,
                ) { lit ->
                    Text(
                        stringResource(if (segment == null) R.string.segments_set_start else R.string.segments_correct_start),
                        Modifier.weight(1f),
                        fontSize = 15.sp,
                        fontWeight = if (lit) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                if (segment != null) {
                    PlaybackSurfaceRow(
                        onClick = { confirmDelete = false; onEnd(detail) },
                        modifier = targetModifier(SegmentTarget.End),
                        minHeight = 46.dp,
                        restingSurface = theme.controlSurface,
                        restingBorder = theme.panelBorder,
                    ) { lit ->
                        Text(
                            stringResource(if (segment.endMs == null) R.string.segments_set_end else R.string.segments_correct_end),
                            Modifier.weight(1f),
                            fontSize = 15.sp,
                            fontWeight = if (lit) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    Spacer(
                        Modifier.fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                            .height(1.dp)
                            .background(theme.hairline)
                    )

                    PlaybackSurfaceRow(
                        onClick = {
                            if (confirmDelete) {
                                confirmDelete = false
                                onDelete(detail)
                            } else confirmDelete = true
                        },
                        modifier = targetModifier(SegmentTarget.Delete),
                        destructive = true,
                        minHeight = 46.dp,
                        restingSurface = if (confirmDelete) theme.dangerFill else theme.dangerFill.copy(alpha = 0.42f),
                        restingBorder = theme.error.copy(alpha = if (confirmDelete) 0.55f else 0.25f),
                    ) { lit ->
                        Text(
                            stringResource(if (confirmDelete) R.string.segments_confirm_delete else R.string.segments_delete),
                            Modifier.weight(1f),
                            fontSize = 15.sp,
                            fontWeight = if (lit || confirmDelete) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    if (confirmDelete) {
                        Text(
                            stringResource(R.string.segments_delete_confirmation),
                            color = theme.error.copy(alpha = 0.90f),
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            modifier = Modifier.padding(horizontal = 6.dp).semantics { liveRegion = LiveRegionMode.Polite },
                        )
                    }
                } else {
                    Text(
                        stringResource(R.string.segments_needs_start),
                        Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        color = theme.muted,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                    )
                }
            }
        }

        if (saving || notice != null) {
            Spacer(Modifier.fillMaxWidth().height(1.dp).background(theme.hairline))
            if (saving) {
                Text(
                    stringResource(R.string.segments_saving),
                    color = theme.muted,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 6.dp),
                )
            }
            notice?.let {
                Text(
                    it,
                    color = theme.error,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    modifier = Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(theme.dangerFill.copy(alpha = 0.58f))
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        }

        LaunchedEffect(windowFocused, eligible) {
            if (!initialized || (focused != null && focused !in eligible)) {
                val initial = when {
                    pickingScope -> selectedScope.target
                    !loaded -> SegmentTarget.Back
                    detail != null -> SegmentTarget.Start
                    returnToScope && scopes.size > 1 -> SegmentTarget.Scope
                    returnTo == PlaybackSegmentKind.Intro -> SegmentTarget.Intro
                    returnTo == PlaybackSegmentKind.Credits -> SegmentTarget.Credits
                    else -> SegmentTarget.Primary
                }
                if (requesters.getValue(initial).requestFocus()) {
                    // Loading can temporarily focus Back, then select the meaningful loaded action.
                    initialized = loaded
                }
            }
        }
    }
}

@Composable
private fun SegmentToggle(label: Int, checked: Boolean, onToggle: () -> Unit, modifier: Modifier) {
    val theme = HeyingTheme.colors
    PlaybackSurfaceRow(onClick = onToggle, modifier = modifier, selected = checked, minHeight = 44.dp) { lit ->
        Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
            if (checked) Icon(Icons.Default.Check, null, Modifier.size(18.dp), tint = theme.primary)
            else Box(
                Modifier.size(15.dp).border(
                    1.5.dp,
                    if (lit) theme.onSurface.copy(alpha = 0.68f) else theme.muted.copy(alpha = 0.48f),
                    segmentCheckBoxShape,
                )
            )
        }
        Text(
            stringResource(label), Modifier.weight(1f), fontSize = 15.sp,
            fontWeight = if (lit || checked) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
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
