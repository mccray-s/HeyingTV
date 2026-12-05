package com.mccray.heyingtv.ui

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.mccray.heyingtv.PlaybackSegmentKind
import com.mccray.heyingtv.PlaybackSegmentSource
import com.mccray.heyingtv.PlaybackSettings
import com.mccray.heyingtv.R
import com.mccray.heyingtv.videoSegmentProviders

internal val segmentSettingsSources = listOf(PlaybackSegmentSource.Episode, PlaybackSegmentSource.Local) + videoSegmentProviders

@Composable
internal fun SegmentSourceSettings(
    settings: PlaybackSettings,
    requesters: List<FocusRequester>,
    previous: FocusRequester,
    next: FocusRequester,
    expandedSource: PlaybackSegmentSource?,
    onExpand: (PlaybackSegmentSource?) -> Unit,
) {
    val theme = HeyingTheme.colors
    val preferences = settings.value.segmentSources
    fun header(index: Int) = requesters[index * 3]
    fun last(index: Int) = requesters[index * 3 + if (expandedSource == segmentSettingsSources[index]) 2 else 0]
    fun following(index: Int) = if (index == segmentSettingsSources.lastIndex) next else header(index + 1)

    Column(Modifier.fillMaxWidth()) {
        SettingsSectionHeader(stringResource(R.string.playback_settings_segment_sources))
        Text(
            stringResource(R.string.playback_settings_segment_sources_note),
            Modifier.padding(horizontal = SettingsContentInset).padding(bottom = 8.dp),
            color = theme.muted,
            fontSize = 13.sp,
            lineHeight = 18.sp,
        )
        segmentSettingsSources.forEachIndexed { index, source ->
            val expanded = expandedSource == source
            SettingsInteractiveRow(
                onClick = { onExpand(if (expanded) null else source) },
                modifier = Modifier.focusRequester(header(index)).focusProperties {
                    up = if (index == 0) previous else last(index - 1)
                    down = if (expanded) requesters[index * 3 + 1] else following(index)
                    left = FocusRequester.Cancel
                    right = FocusRequester.Cancel
                }.onPreviewKeyEvent { event ->
                    when (event.key) {
                        Key.DirectionLeft, Key.DirectionRight -> {
                            if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) {
                                onExpand(if (event.key == Key.DirectionRight) source else null)
                            }
                            true
                        }
                        else -> false
                    }
                },
            ) { focused ->
                Text(
                    segmentSourceLabel(source),
                    Modifier.weight(1f),
                    color = theme.onSurface,
                    fontSize = 16.sp,
                    fontWeight = if (focused) FontWeight.SemiBold else FontWeight.Normal,
                )
                SettingsBadge(
                    text = stringResource(if (expanded) R.string.playback_settings_source_expanded
                        else R.string.playback_settings_source_collapsed),
                    accent = theme.muted,
                )
            }
            if (expanded) {
                PlaybackSegmentKind.entries.forEachIndexed { kindIndex, kind ->
                    val enabled = source !in preferences[kind].disabled
                    fun toggle() {
                        val current = settings.value
                        settings.update(current.copy(segmentSources = current.segmentSources.withSourceSettings(
                            kind, current.segmentSources[kind].toggle(source),
                        )))
                    }
                    SettingsInteractiveRow(
                        onClick = ::toggle,
                        modifier = Modifier.focusRequester(requesters[index * 3 + kindIndex + 1]).focusProperties {
                            up = if (kindIndex == 0) header(index) else requesters[index * 3 + 1]
                            down = if (kindIndex == 0) requesters[index * 3 + 2] else following(index)
                            left = header(index)
                            right = FocusRequester.Cancel
                        }.onPreviewKeyEvent { event ->
                            if (event.key != Key.DirectionLeft) return@onPreviewKeyEvent false
                            if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) {
                                header(index).requestFocus()
                                onExpand(null)
                            }
                            true
                        },
                    ) { focused ->
                        Text(
                            stringResource(if (kind == PlaybackSegmentKind.Intro) R.string.playback_settings_source_intro
                                else R.string.playback_settings_source_credits),
                            Modifier.weight(1f).padding(start = 20.dp),
                            color = if (enabled || focused) theme.onSurface else theme.muted,
                            fontSize = 15.sp,
                        )
                        SettingsBadge(
                            text = stringResource(if (enabled) R.string.playback_settings_enabled
                                else R.string.playback_settings_disabled),
                            accent = if (enabled) theme.primary else theme.muted,
                            dot = true,
                        )
                    }
                }
            }
        }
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
