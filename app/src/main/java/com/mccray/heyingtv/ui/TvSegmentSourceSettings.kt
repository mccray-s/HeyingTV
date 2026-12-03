package com.mccray.heyingtv.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.mccray.heyingtv.PlaybackSegmentKind
import com.mccray.heyingtv.PlaybackSegmentSource
import com.mccray.heyingtv.PlaybackSettings
import com.mccray.heyingtv.R

@Composable
internal fun SegmentSourceSettings(
    settings: PlaybackSettings,
    requesters: List<FocusRequester>,
    previous: FocusRequester,
    next: FocusRequester,
) {
    val preferences = settings.value.segmentSources
    val sources = PlaybackSegmentKind.entries.flatMap { kind -> preferences[kind].order.map { kind to it } }
    fun focus(kind: PlaybackSegmentKind, source: PlaybackSegmentSource) =
        requesters[kind.ordinal * PlaybackSegmentSource.entries.size + source.ordinal]
    PlaybackSegmentKind.entries.forEach { kind ->
        Column(Modifier.fillMaxWidth()) {
            SettingsSectionHeader(stringResource(
                if (kind == PlaybackSegmentKind.Intro) R.string.segments_intro_sources else R.string.segments_credits_sources,
            ))
            Text(
                stringResource(R.string.segments_source_controls),
                Modifier.padding(horizontal = SettingsContentInset, vertical = 8.dp),
                color = HeyingTheme.colors.muted, fontSize = 13.sp,
            )
            val order = preferences[kind]
            order.order.forEachIndexed { index, source ->
                key(source) {
                    val position = sources.indexOf(kind to source)
                    val enabled = source !in order.disabled
                    fun move(delta: Int) {
                        val current = settings.value
                        settings.update(current.copy(segmentSources = current.segmentSources.withOrder(
                            kind, current.segmentSources[kind].move(source, delta),
                        )))
                    }
                    SettingsInteractiveRow(
                        onClick = {
                            val current = settings.value
                            settings.update(current.copy(segmentSources = current.segmentSources.withOrder(
                                kind, current.segmentSources[kind].toggle(source),
                            )))
                        },
                        modifier = Modifier.focusRequester(focus(kind, source)).focusProperties {
                            up = sources.getOrNull(position - 1)?.let { focus(it.first, it.second) } ?: previous
                            down = sources.getOrNull(position + 1)?.let { focus(it.first, it.second) } ?: next
                            left = FocusRequester.Cancel
                            right = FocusRequester.Cancel
                        }.onPreviewKeyEvent { event ->
                            val delta = when (event.key) {
                                Key.DirectionLeft -> -1
                                Key.DirectionRight -> 1
                                else -> return@onPreviewKeyEvent false
                            }
                            if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) move(delta)
                            true
                        },
                    ) {
                        Text("${index + 1}", color = HeyingTheme.colors.muted, fontSize = 14.sp)
                        Text(segmentSourceLabel(source), Modifier.weight(1f), fontSize = 16.sp)
                        Text(
                            stringResource(if (enabled) R.string.segments_enabled else R.string.segments_disabled),
                            color = if (enabled) HeyingTheme.colors.primary else HeyingTheme.colors.muted,
                            fontSize = 14.sp,
                        )
                        ReorderSegmentSource("↑", stringResource(R.string.segments_source_raise), index > 0) { move(-1) }
                        ReorderSegmentSource("↓", stringResource(R.string.segments_source_lower), index < order.order.lastIndex) { move(1) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReorderSegmentSource(glyph: String, label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(40.dp).focusProperties { canFocus = false }
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Text(glyph, color = HeyingTheme.colors.muted.copy(alpha = if (enabled) 1f else .35f), fontSize = 17.sp)
    }
}

@Composable
internal fun segmentSourceLabel(source: PlaybackSegmentSource): String = stringResource(when (source) {
    PlaybackSegmentSource.Episode -> R.string.segments_source_episode
    PlaybackSegmentSource.Emby -> R.string.segments_source_emby
    PlaybackSegmentSource.TheIntroDb -> R.string.segments_source_theintrodb
    PlaybackSegmentSource.IntroDb -> R.string.segments_source_introdb
    PlaybackSegmentSource.Local -> R.string.segments_source_local
})
