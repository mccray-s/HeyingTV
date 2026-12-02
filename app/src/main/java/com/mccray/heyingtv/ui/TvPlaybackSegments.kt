package com.mccray.heyingtv.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.vector.rememberVectorPainter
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
import com.mccray.heyingtv.R
import kotlinx.coroutines.delay

private enum class SegmentTarget { Back, Primary, Intro, Credits, Start, End, Delete }

/** Content only: the playback dialog owns dismissal and the editor's page stack. */
@Composable
internal fun ColumnScope.PlaybackSegmentsPanel(
    marks: PlaybackSegmentMarks?,
    durationMs: Long,
    currentPosition: () -> Long,
    detail: PlaybackSegmentKind?,
    returnTo: PlaybackSegmentKind?,
    saving: Boolean,
    notice: String?,
    onDetail: (PlaybackSegmentKind) -> Unit,
    onStart: (PlaybackSegmentKind) -> Unit,
    onEnd: (PlaybackSegmentKind) -> Unit,
    onDelete: (PlaybackSegmentKind) -> Unit,
    onClose: () -> Unit,
) {
    key(detail) {
        val windowFocused = LocalWindowInfo.current.isWindowFocused
        val requesters = remember { SegmentTarget.entries.associateWith { FocusRequester() } }
        var focused by remember { mutableStateOf<SegmentTarget?>(null) }
        var initialized by remember { mutableStateOf(false) }
        val segment = detail?.let { marks?.get(it) }
        var confirmDelete by remember(segment) { mutableStateOf(false) }
        val loaded = marks != null
        val editable = loaded
        val hasStart = segment != null
        val eligible = remember(detail, loaded, hasStart) {
            buildList {
                add(SegmentTarget.Back)
                if (editable) {
                    if (detail == null) {
                        add(SegmentTarget.Primary)
                        add(SegmentTarget.Intro)
                        add(SegmentTarget.Credits)
                    } else {
                        add(SegmentTarget.Start)
                        if (hasStart) {
                            add(SegmentTarget.End)
                            add(SegmentTarget.Delete)
                        }
                    }
                }
            }
        }
        fun targetModifier(target: SegmentTarget): Modifier {
            val index = eligible.indexOf(target)
            return Modifier.focusRequester(requesters.getValue(target))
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
        }

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PlaybackIcon(rememberVectorPainter(Icons.AutoMirrored.Filled.ArrowBack),
                stringResource(R.string.segments_back), onClose, targetModifier(SegmentTarget.Back))
            Text(if (detail == null) stringResource(R.string.segments_title) else segmentKindLabel(detail),
                fontSize = 25.sp)
        }
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (marks == null) {
                Text(stringResource(R.string.segments_loading), color = TvMuted, fontSize = 16.sp)
            } else if (detail == null) {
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
                PlaybackAction(stringResource(primaryLabel, segmentKindLabel(suggested)), {
                    // Resolve from the actual click time, not the last sampled playback position.
                    val kind = marks.suggestedKind(currentPosition(), durationMs)
                    val mark = marks.get(kind)
                    when {
                        mark?.endMs != null -> onDetail(kind)
                        mark != null -> onEnd(kind)
                        else -> onStart(kind)
                    }
                }, targetModifier(SegmentTarget.Primary).fillMaxWidth(), enabled = editable)
                PlaybackSegmentKind.entries.forEach { kind ->
                    PlaybackTarget({ onDetail(kind) },
                        targetModifier(if (kind == PlaybackSegmentKind.Intro) SegmentTarget.Intro else SegmentTarget.Credits)
                            .fillMaxWidth(), enabled = editable, scaleOnFocus = false) {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(segmentKindLabel(kind), fontSize = 17.sp)
                            Text(segmentTimeLabel(marks.get(kind)), fontSize = 14.sp)
                        }
                    }
                }
                Text(stringResource(R.string.segments_local_only), color = TvMuted, fontSize = 13.sp)
            } else {
                Text(segmentTimeLabel(segment), color = TvMuted, fontSize = 16.sp)
                PlaybackAction(stringResource(if (segment == null) R.string.segments_set_start else R.string.segments_correct_start),
                    { confirmDelete = false; onStart(detail) },
                    targetModifier(SegmentTarget.Start).fillMaxWidth(), enabled = editable)
                if (segment != null) {
                    PlaybackAction(stringResource(if (segment.endMs == null) R.string.segments_set_end else R.string.segments_correct_end),
                        { confirmDelete = false; onEnd(detail) },
                        targetModifier(SegmentTarget.End).fillMaxWidth(), enabled = editable)
                    PlaybackAction(stringResource(if (confirmDelete) R.string.segments_confirm_delete else R.string.segments_delete), {
                        if (confirmDelete) {
                            confirmDelete = false
                            onDelete(detail)
                        } else confirmDelete = true
                    }, targetModifier(SegmentTarget.Delete).fillMaxWidth(), enabled = editable)
                    if (confirmDelete) {
                        Text(stringResource(R.string.segments_delete_confirmation), color = TvMuted, fontSize = 14.sp,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    }
                } else {
                    Text(stringResource(R.string.segments_needs_start), color = TvMuted, fontSize = 14.sp)
                }
            }
        }
        if (saving) Text(stringResource(R.string.segments_saving), color = TvMuted, fontSize = 14.sp)
        notice?.let {
            Text(it, color = TvColors.error, fontSize = 14.sp,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
        LaunchedEffect(windowFocused, eligible) {
            if (windowFocused && (!initialized || focused !in eligible)) {
                val initial = when {
                    !editable -> SegmentTarget.Back
                    detail != null -> SegmentTarget.Start
                    returnTo == PlaybackSegmentKind.Intro -> SegmentTarget.Intro
                    returnTo == PlaybackSegmentKind.Credits -> SegmentTarget.Credits
                    else -> SegmentTarget.Primary
                }
                requesters.getValue(initial).requestFocus()
                // Loading can temporarily focus Back, then select the meaningful loaded action.
                initialized = loaded
            }
        }
    }
}

@Composable
private fun segmentKindLabel(kind: PlaybackSegmentKind): String = stringResource(
    if (kind == PlaybackSegmentKind.Intro) R.string.segments_intro else R.string.segments_credits,
)

@Composable
private fun segmentTimeLabel(segment: PlaybackSegment?): String = when {
    segment == null -> stringResource(R.string.segments_not_set)
    segment.endMs == null -> stringResource(R.string.segments_start_only, clock(segment.startMs))
    else -> stringResource(R.string.segments_range, clock(segment.startMs), clock(segment.endMs))
}
