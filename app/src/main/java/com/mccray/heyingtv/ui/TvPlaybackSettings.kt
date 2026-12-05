package com.mccray.heyingtv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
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
import com.mccray.heyingtv.MaxPreloadThreshold
import com.mccray.heyingtv.PlaybackCacheSize
import com.mccray.heyingtv.PlaybackCaptionBrightness
import com.mccray.heyingtv.PlaybackCaptionPosition
import com.mccray.heyingtv.PlaybackCaptionSize
import com.mccray.heyingtv.PlaybackDiskCache
import com.mccray.heyingtv.PlaybackHudPreferences
import com.mccray.heyingtv.PlaybackSettings
import com.mccray.heyingtv.PlaybackSegmentSource
import com.mccray.heyingtv.PlaybackSegmentMode
import com.mccray.heyingtv.R
import com.mccray.heyingtv.playbackHideDelays
import com.mccray.heyingtv.playbackSeekSteps
import com.mccray.heyingtv.stepPreloadThreshold
import java.io.IOException
import kotlinx.coroutines.launch

private val StepperValueWidth = 106.dp
private val StepperValueShape = RoundedCornerShape(8.dp)
private val StepperButtonSize = 40.dp

@Composable
internal fun ColumnScope.PlaybackSettingsContent(
    settings: PlaybackSettings,
    cache: PlaybackDiskCache,
    entryFocus: FocusRequester,
) {
    val theme = HeyingTheme.colors
    val preferences = settings.value
    val scope = rememberCoroutineScope()
    var usage by remember(cache) { mutableStateOf<Long?>(null) }
    var measured by remember(cache) { mutableStateOf(false) }
    var confirming by remember { mutableStateOf(false) }
    var returnToClear by remember { mutableStateOf(false) }
    var clearing by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<Int?>(null) }
    val rows = remember(entryFocus) {
        List(10) { index -> if (index == 0) entryFocus else FocusRequester() }
    }
    val resetFocus = remember { FocusRequester() }
    val clearFocus = remember { FocusRequester() }
    val hudFocus = remember { List(6) { FocusRequester() } }
    val captionFocus = remember { List(3) { FocusRequester() } }
    val onlineSubtitleFocus = remember { FocusRequester() }
    val assrtFocus = remember { FocusRequester() }
    val openSubtitlesFocus = remember { FocusRequester() }
    val sourceFocus = remember { List(segmentSettingsSources.size * 3) { FocusRequester() } }
    var expandedSource by remember { mutableStateOf<PlaybackSegmentSource?>(null) }
    val firstSourceFocus = sourceFocus.first()
    val lastSourceFocus = sourceFocus[if (expandedSource == segmentSettingsSources.last()) sourceFocus.lastIndex else sourceFocus.lastIndex - 2]

    fun rowFocus(index: Int) = Modifier.focusRequester(rows[index]).focusProperties {
        up = if (index == 6) clearFocus else rows.getOrNull(index - 1) ?: FocusRequester.Cancel
        down = when (index) {
            5 -> clearFocus
            rows.lastIndex -> captionFocus.first()
            else -> rows[index + 1]
        }
    }

    LaunchedEffect(cache) {
        usage = cache.usageBytes()
        measured = true
    }
    LaunchedEffect(confirming) {
        if (!confirming && returnToClear) {
            returnToClear = false
            clearFocus.requestFocus()
        }
    }

    fun clearCache() {
        confirming = false
        clearing = true
        message = null
        scope.launch {
            try {
                cache.clear()
                usage = cache.usageBytes()
                message = R.string.playback_settings_cleared
            } catch (_: IOException) {
                message = R.string.playback_settings_clear_failed
            } finally {
                clearing = false
            }
        }
    }

    Column(
        Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        // Section 1: Remote & Controls
        Column(Modifier.fillMaxWidth()) {
            SettingsSectionHeader(stringResource(R.string.playback_settings_remote))
            val seekIndex = playbackSeekSteps.indexOf(preferences.seekStepSeconds).coerceIn(0, playbackSeekSteps.lastIndex)
            PlaybackChoice(
                label = R.string.playback_settings_seek,
                value = stringResource(R.string.playback_settings_seconds, preferences.seekStepSeconds),
                index = seekIndex,
                last = playbackSeekSteps.lastIndex,
                modifier = rowFocus(0),
                showDivider = true,
            ) { index ->
                settings.update(settings.value.copy(seekStepSeconds = playbackSeekSteps[index]))
            }
            val hideIndex = playbackHideDelays.indexOf(preferences.hideAfterSeconds).coerceIn(0, playbackHideDelays.lastIndex)
            val hideLabel = if (preferences.hideAfterSeconds == 0) stringResource(R.string.playback_settings_never_hide)
            else stringResource(R.string.playback_settings_seconds, preferences.hideAfterSeconds)
            PlaybackChoice(
                label = R.string.playback_settings_hide_controls,
                value = hideLabel,
                index = hideIndex,
                last = playbackHideDelays.lastIndex,
                modifier = rowFocus(1),
                mutedValue = preferences.hideAfterSeconds == 0,
            ) { index ->
                settings.update(settings.value.copy(hideAfterSeconds = playbackHideDelays[index]))
            }
            PlaybackSettingsNote(stringResource(R.string.playback_settings_remote_shortcuts))
        }

        // Section 2: Timeline
        Column(Modifier.fillMaxWidth()) {
            SettingsSectionHeader(stringResource(R.string.playback_settings_timeline))
            val remaining = preferences.showRemainingTime
            val clockLabel = stringResource(if (remaining) R.string.playback_settings_remaining else R.string.playback_settings_total)
            PlaybackChoice(
                label = R.string.playback_settings_clock,
                value = clockLabel,
                index = if (remaining) 1 else 0,
                last = 1,
                modifier = rowFocus(2),
            ) { index ->
                settings.update(settings.value.copy(showRemainingTime = index == 1))
            }
        }

        Column(Modifier.fillMaxWidth()) {
            SettingsSectionHeader(stringResource(R.string.playback_settings_display))
            val match = preferences.allowDisplayModeSwitch
            PlaybackChoice(
                label = R.string.playback_settings_frame_matching,
                value = stringResource(if (match) R.string.playback_settings_frame_change_allowed
                    else R.string.playback_settings_frame_seamless),
                index = if (match) 1 else 0,
                last = 1,
                modifier = rowFocus(3),
            ) { index -> settings.update(settings.value.copy(allowDisplayModeSwitch = index == 1)) }
            PlaybackSettingsNote(stringResource(R.string.playback_settings_frame_matching_note))
        }

        // Section 3: Next-episode Preload
        Column(Modifier.fillMaxWidth()) {
            val preload = preferences.nextEpisodePreload
            val preloadEnabled = preload.thresholdPercent > 0
            val thresholdLabel = if (!preloadEnabled) stringResource(R.string.playback_settings_cache_off)
            else stringResource(R.string.playback_settings_next_preload_percent, preload.thresholdPercent)
            SettingsSectionHeader(stringResource(R.string.playback_settings_next_preload))
            SettingsStepperRow(
                label = stringResource(R.string.playback_settings_next_preload_threshold),
                value = thresholdLabel,
                previous = true,
                next = preload.thresholdPercent < MaxPreloadThreshold,
                modifier = rowFocus(4),
                accentValue = preloadEnabled,
                mutedValue = !preloadEnabled,
            ) { direction ->
                val current = settings.value
                settings.update(current.copy(nextEpisodePreload = current.nextEpisodePreload.copy(
                    thresholdPercent = stepPreloadThreshold(current.nextEpisodePreload.thresholdPercent, direction))))
            }
            PlaybackSettingsNote(stringResource(R.string.playback_settings_next_preload_note))
        }

        // Section 4: Disk Cache + Utility Storage Strip
        Column(Modifier.fillMaxWidth()) {
            val size = preferences.cacheSize
            val cacheEnabled = size != PlaybackCacheSize.Off
            val capacity = when {
                !cacheEnabled -> stringResource(R.string.playback_settings_cache_off)
                size.mib % 1024 == 0 -> stringResource(R.string.playback_settings_capacity_gb, size.mib / 1024)
                else -> stringResource(R.string.playback_settings_capacity_mb, size.mib)
            }
            SettingsSectionHeader(stringResource(R.string.playback_settings_cache))
            PlaybackChoice(
                label = R.string.playback_settings_capacity,
                value = capacity,
                index = size.index,
                last = PlaybackCacheSize.LastIndex,
                modifier = rowFocus(5),
                accentValue = cacheEnabled,
                mutedValue = !cacheEnabled,
            ) { index ->
                settings.update(settings.value.copy(cacheSize = PlaybackCacheSize.fromIndex(index)))
            }
            Spacer(Modifier.height(10.dp))
            val used = usage
            Row(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(theme.panelSurface)
                    .border(1.dp, theme.panelBorder, RoundedCornerShape(12.dp))
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (measured) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                if (used == null) stringResource(R.string.playback_settings_cache_usage_unavailable)
                                else stringResource(R.string.playback_settings_cache_usage, cacheUsageLabel(used)),
                                color = if (used == null) theme.muted else theme.onSurface,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                            )
                            if (cacheEnabled && used != null) {
                                Text(
                                    capacity,
                                    color = theme.muted,
                                    fontSize = 13.sp,
                                    style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                                )
                            }
                        }
                        if (cacheEnabled && used != null && size.bytes > 0L) {
                            val ratio = (used.toDouble() / size.bytes.toDouble()).toFloat().coerceIn(0f, 1f)
                            Box(
                                Modifier.fillMaxWidth().height(4.dp)
                                    .clip(CircleShape)
                                    .background(Color.White.copy(alpha = 0.08f))
                            ) {
                                if (ratio > 0f) {
                                    Box(
                                        Modifier.fillMaxWidth(ratio).fillMaxHeight()
                                            .clip(CircleShape)
                                            .background(if (ratio >= 0.9f) theme.error else theme.primary)
                                    )
                                }
                            }
                        }
                    }
                    Text(
                        stringResource(R.string.playback_settings_cache_note),
                        color = theme.muted.copy(alpha = 0.82f),
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                    )
                    message?.let {
                        Text(
                            stringResource(it),
                            color = if (it == R.string.playback_settings_clear_failed) theme.error else theme.primary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
                SettingsActionButton(
                    label = stringResource(if (clearing) R.string.playback_settings_clearing else R.string.playback_settings_clear),
                    onClick = {
                        if (!clearing) {
                            returnToClear = true
                            confirming = true
                        }
                    },
                    modifier = Modifier.focusRequester(clearFocus).focusProperties {
                        up = rows[5]
                        down = rows[6]
                        left = FocusRequester.Cancel
                        right = FocusRequester.Cancel
                    },
                    tone = SettingsButtonTone.Neutral,
                )
            }
        }

        Column(Modifier.fillMaxWidth()) {
            SettingsSectionHeader(stringResource(R.string.playback_settings_local_segments))
            val modeLabels = listOf(R.string.playback_settings_segment_off,
                R.string.playback_settings_segment_prompt, R.string.playback_settings_segment_auto)
            PlaybackChoice(
                label = R.string.playback_settings_intro_mode,
                value = stringResource(modeLabels[preferences.introMode.ordinal]),
                index = preferences.introMode.ordinal,
                last = PlaybackSegmentMode.entries.lastIndex,
                modifier = rowFocus(6),
                showDivider = true,
            ) { index -> settings.update(settings.value.copy(introMode = PlaybackSegmentMode.entries[index])) }
            PlaybackChoice(
                label = R.string.playback_settings_episode_credits_mode,
                value = stringResource(modeLabels[preferences.episodeCreditsMode.ordinal]),
                index = preferences.episodeCreditsMode.ordinal,
                last = PlaybackSegmentMode.entries.lastIndex,
                modifier = rowFocus(7),
                showDivider = true,
            ) { index -> settings.update(settings.value.copy(episodeCreditsMode = PlaybackSegmentMode.entries[index])) }
            PlaybackChoice(
                label = R.string.playback_settings_autoplay_next,
                value = stringResource(if (preferences.autoplayNextEpisode) R.string.playback_settings_enabled
                    else R.string.playback_settings_disabled),
                index = if (preferences.autoplayNextEpisode) 1 else 0,
                last = 1,
                modifier = rowFocus(8),
                showDivider = true,
            ) { index -> settings.update(settings.value.copy(autoplayNextEpisode = index == 1)) }
            PlaybackChoice(
                label = R.string.playback_settings_movie_credits,
                value = stringResource(if (preferences.movieCreditsPrompt) R.string.playback_settings_segment_prompt
                    else R.string.playback_settings_movie_credits_keep),
                index = if (preferences.movieCreditsPrompt) 1 else 0,
                last = 1,
                modifier = rowFocus(9),
            ) { index -> settings.update(settings.value.copy(movieCreditsPrompt = index == 1)) }
            PlaybackSettingsNote(stringResource(R.string.playback_settings_segment_note))
        }
        Column(Modifier.fillMaxWidth()) {
            SettingsSectionHeader(stringResource(R.string.playback_settings_captions))
            val captions = preferences.captions
            val labels = listOf(
                R.string.playback_settings_caption_size,
                R.string.playback_settings_caption_position,
                R.string.playback_settings_caption_brightness,
            )
            val values = listOf(
                listOf(R.string.playback_caption_small, R.string.playback_caption_default,
                    R.string.playback_caption_large, R.string.playback_caption_extra_large),
                listOf(R.string.playback_caption_default, R.string.playback_caption_lower),
                listOf(R.string.playback_caption_dim, R.string.playback_caption_soft, R.string.playback_caption_white),
            )
            val selected = listOf(captions.size.ordinal, captions.position.ordinal, captions.brightness.ordinal)
            labels.forEachIndexed { index, label ->
                PlaybackChoice(
                    label = label,
                    value = stringResource(values[index][selected[index]]),
                    index = selected[index],
                    last = values[index].lastIndex,
                    showDivider = index < labels.lastIndex,
                    modifier = Modifier.focusRequester(captionFocus[index]).focusProperties {
                        up = captionFocus.getOrNull(index - 1) ?: rows.last()
                        down = captionFocus.getOrNull(index + 1) ?: onlineSubtitleFocus
                    },
                ) { choice ->
                    val current = settings.value
                    val next = when (index) {
                        0 -> current.captions.copy(size = PlaybackCaptionSize.entries[choice])
                        1 -> current.captions.copy(position = PlaybackCaptionPosition.entries[choice])
                        else -> current.captions.copy(brightness = PlaybackCaptionBrightness.entries[choice])
                    }
                    settings.update(current.copy(captions = next))
                }
            }
            PlaybackSettingsNote(stringResource(R.string.playback_settings_caption_note))
            PlaybackHudToggleRow(
                label = stringResource(R.string.playback_settings_online_subtitles),
                enabled = preferences.onlineSubtitles,
                showDivider = true,
                modifier = Modifier.focusRequester(onlineSubtitleFocus).focusProperties {
                    up = captionFocus.last()
                    down = assrtFocus
                    left = FocusRequester.Cancel
                    right = FocusRequester.Cancel
                },
            ) {
                settings.update(settings.value.copy(onlineSubtitles = !settings.value.onlineSubtitles))
            }
            PlaybackHudToggleRow(
                label = stringResource(R.string.playback_settings_assrt_subtitles),
                enabled = preferences.onlineSubtitleSources.assrt,
                showDivider = true,
                modifier = Modifier.focusRequester(assrtFocus).focusProperties {
                    up = onlineSubtitleFocus
                    down = openSubtitlesFocus
                    left = FocusRequester.Cancel
                    right = FocusRequester.Cancel
                },
            ) {
                val current = settings.value
                settings.update(current.copy(onlineSubtitleSources = current.onlineSubtitleSources.copy(
                    assrt = !current.onlineSubtitleSources.assrt,
                )))
            }
            PlaybackHudToggleRow(
                label = stringResource(R.string.playback_settings_opensubtitles),
                enabled = preferences.onlineSubtitleSources.openSubtitles,
                showDivider = false,
                modifier = Modifier.focusRequester(openSubtitlesFocus).focusProperties {
                    up = assrtFocus
                    down = hudFocus.first()
                    left = FocusRequester.Cancel
                    right = FocusRequester.Cancel
                },
            ) {
                val current = settings.value
                settings.update(current.copy(onlineSubtitleSources = current.onlineSubtitleSources.copy(
                    openSubtitles = !current.onlineSubtitleSources.openSubtitles,
                )))
            }
            PlaybackSettingsNote(stringResource(R.string.playback_settings_online_subtitles_note))
        }
        Column(Modifier.fillMaxWidth()) {
            val hud = preferences.hud
            val hudItems = listOf(
                Triple(R.string.playback_hud_resolution, hud.resolution) { p: PlaybackHudPreferences -> p.copy(resolution = !p.resolution) },
                Triple(R.string.playback_hud_dynamic_range, hud.dynamicRange) { p: PlaybackHudPreferences -> p.copy(dynamicRange = !p.dynamicRange) },
                Triple(R.string.playback_hud_cpu, hud.cpu) { p: PlaybackHudPreferences -> p.copy(cpu = !p.cpu) },
                Triple(R.string.playback_hud_rate, hud.playbackRate) { p: PlaybackHudPreferences -> p.copy(playbackRate = !p.playbackRate) },
                Triple(R.string.playback_hud_clock, hud.clock) { p: PlaybackHudPreferences -> p.copy(clock = !p.clock) },
                Triple(R.string.playback_hud_network, hud.network) { p: PlaybackHudPreferences -> p.copy(network = !p.network) },
            )
            SettingsSectionHeader(
                title = stringResource(R.string.playback_hud_settings_section),
                trailing = stringResource(R.string.playback_hud_enabled_count, hudItems.count { it.second }, hudItems.size),
            )
            hudItems.forEachIndexed { index, (labelRes, enabled, toggle) ->
                PlaybackHudToggleRow(
                    label = stringResource(labelRes),
                    enabled = enabled,
                    showDivider = index < hudItems.lastIndex,
                    modifier = Modifier.focusRequester(hudFocus[index]).focusProperties {
                        up = hudFocus.getOrNull(index - 1) ?: openSubtitlesFocus
                        down = hudFocus.getOrNull(index + 1) ?: firstSourceFocus
                        left = FocusRequester.Cancel
                        right = FocusRequester.Cancel
                    },
                ) {
                    val current = settings.value
                    settings.update(current.copy(hud = toggle(current.hud)))
                }
            }
            PlaybackSettingsNote(stringResource(R.string.playback_hud_settings_note))
        }
        SegmentSourceSettings(settings, sourceFocus, hudFocus.last(), resetFocus, expandedSource) { expandedSource = it }
        Spacer(Modifier.height(4.dp))
    }

    // Footer bar for reset action
    Spacer(Modifier.fillMaxWidth().height(1.dp).background(theme.hairline))
    Row(
        Modifier.fillMaxWidth().padding(top = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.End,
    ) {
        SettingsActionButton(
            label = stringResource(R.string.playback_settings_defaults),
            onClick = settings::reset,
            modifier = Modifier.focusRequester(resetFocus).focusProperties {
                up = lastSourceFocus
                down = FocusRequester.Cancel
                left = FocusRequester.Cancel
                right = FocusRequester.Cancel
            },
            tone = SettingsButtonTone.Neutral,
        )
    }

    if (confirming) Panel({ confirming = false }) {
        val cancel = remember { FocusRequester() }
        Text(stringResource(R.string.playback_settings_clear_confirm), fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
        Text(stringResource(R.string.playback_settings_clear_notice), color = theme.muted, fontSize = 15.sp, lineHeight = 21.sp)
        Row(
            Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
        ) {
            SettingsActionButton(
                stringResource(R.string.emby_cancel),
                { confirming = false },
                Modifier.focusRequester(cancel),
                tone = SettingsButtonTone.Neutral,
            )
            SettingsActionButton(
                stringResource(R.string.playback_settings_clear),
                ::clearCache,
                tone = SettingsButtonTone.Danger,
            )
        }
        LaunchedEffect(Unit) { cancel.requestFocus() }
    }
}

@Composable
private fun PlaybackHudToggleRow(
    label: String,
    enabled: Boolean,
    showDivider: Boolean,
    modifier: Modifier = Modifier,
    onToggle: () -> Unit,
) {
    val theme = HeyingTheme.colors
    val stateLabel = stringResource(if (enabled) R.string.playback_hud_on else R.string.playback_hud_off)
    Column(Modifier.fillMaxWidth()) {
        SettingsInteractiveRow(
            onClick = onToggle,
            modifier = modifier.semantics { stateDescription = stateLabel },
        ) { focused ->
            Text(
                label,
                Modifier.weight(1f),
                color = if (focused) theme.onSurface else theme.onSurface.copy(alpha = 0.92f),
                fontSize = 16.sp,
                fontWeight = if (focused) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            SettingsBadge(
                text = stateLabel,
                accent = if (enabled) theme.primary else theme.muted,
                dot = true,
            )
        }
        if (showDivider) {
            Spacer(
                Modifier.fillMaxWidth()
                    .padding(horizontal = SettingsContentInset)
                    .height(1.dp)
                    .background(theme.hairline),
            )
        }
    }
}

@Composable
private fun PlaybackSettingsNote(text: String, color: Color = HeyingTheme.colors.muted.copy(alpha = 0.78f)) {
    Text(
        text,
        Modifier.padding(start = SettingsContentInset, end = SettingsContentInset, top = 8.dp),
        color = color,
        fontSize = 13.sp,
        lineHeight = 18.sp,
    )
}

@Composable
private fun PlaybackChoice(
    label: Int,
    value: String,
    index: Int,
    last: Int,
    modifier: Modifier,
    accentValue: Boolean = false,
    mutedValue: Boolean = false,
    showDivider: Boolean = false,
    select: (Int) -> Unit,
) {
    SettingsStepperRow(
        label = stringResource(label),
        value = value,
        previous = index > 0,
        next = index < last,
        modifier = modifier,
        accentValue = accentValue,
        mutedValue = mutedValue,
        showDivider = showDivider,
    ) { select((index + it).coerceIn(0, last)) }
}

@Composable
private fun SettingsStepperRow(
    label: String,
    value: String,
    previous: Boolean,
    next: Boolean,
    modifier: Modifier = Modifier,
    accentValue: Boolean = false,
    mutedValue: Boolean = false,
    showDivider: Boolean = false,
    onStep: (Int) -> Unit,
) {
    val remote = LocalTvInput.current.remote
    val theme = HeyingTheme.colors
    var focused by remember { mutableStateOf(false) }
    val highlighted = focused && remote

    val valueFill = when {
        highlighted -> theme.primary
        accentValue -> theme.primary.copy(alpha = 0.13f)
        else -> Color.White.copy(alpha = 0.055f)
    }
    val valueTextColor = when {
        highlighted -> theme.onPrimary
        accentValue -> theme.primary
        mutedValue -> theme.muted
        else -> theme.onSurface
    }

    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier.fillMaxWidth()
                .heightIn(min = 54.dp)
                .onFocusChanged { focused = it.isFocused }
                .onPreviewKeyEvent {
                    val direction = when (it.key) {
                        Key.DirectionLeft -> -1
                        Key.DirectionRight -> 1
                        else -> return@onPreviewKeyEvent false
                    }
                    if (it.type == KeyEventType.KeyDown && (if (direction < 0) previous else next)) onStep(direction)
                    true
                }
                .semantics { contentDescription = label; stateDescription = value }
                .focusable()
                .clip(SettingsRowShape)
                .background(if (highlighted) theme.focusFill else Color.Transparent)
                .border(2.dp, if (highlighted) theme.primary else Color.Transparent, SettingsRowShape)
                .padding(start = 10.dp, end = 8.dp, top = 7.dp, bottom = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                Modifier.width(3.dp).height(22.dp).clip(CircleShape)
                    .background(if (highlighted) theme.primary else Color.Transparent)
            )
            Text(
                label,
                Modifier.weight(1f),
                color = if (highlighted) theme.onSurface else theme.onSurface.copy(alpha = 0.92f),
                fontSize = 16.sp,
                fontWeight = if (highlighted) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                StepperArrowButton(
                    icon = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                    description = stringResource(R.string.settings_decrease, label),
                    enabled = previous,
                    highlighted = highlighted,
                ) { onStep(-1) }
                Box(
                    Modifier.width(StepperValueWidth).height(34.dp)
                        .clip(StepperValueShape)
                        .background(valueFill)
                        .padding(horizontal = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        value,
                        color = valueTextColor,
                        textAlign = TextAlign.Center,
                        fontSize = 15.sp,
                        fontWeight = if (highlighted || accentValue) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                    )
                }
                StepperArrowButton(
                    icon = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    description = stringResource(R.string.settings_increase, label),
                    enabled = next,
                    highlighted = highlighted,
                ) { onStep(1) }
            }
        }
        if (showDivider) {
            Spacer(
                Modifier.fillMaxWidth()
                    .padding(horizontal = SettingsContentInset)
                    .height(1.dp)
                    .background(if (highlighted) Color.Transparent else theme.hairline)
            )
        }
    }
}

@Composable
private fun StepperArrowButton(
    icon: ImageVector,
    description: String,
    enabled: Boolean,
    highlighted: Boolean,
    onClick: () -> Unit,
) {
    val theme = HeyingTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val tint = when {
        !enabled -> theme.muted.copy(alpha = 0.24f)
        highlighted -> theme.onSurface
        else -> theme.muted.copy(alpha = 0.80f)
    }
    Box(
        Modifier.size(StepperButtonSize)
            .focusProperties { canFocus = false }
            .graphicsLayer { alpha = if (pressed && enabled) 0.55f else 1f }
            .clip(RoundedCornerShape(8.dp))
            .semantics { contentDescription = description }
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, Modifier.size(22.dp), tint = tint)
    }
}

@Composable
private fun cacheUsageLabel(bytes: Long): String = when {
    bytes >= 1_073_741_824L -> stringResource(R.string.playback_settings_used_gb, bytes / 1_073_741_824.0)
    bytes >= 1_048_576L -> stringResource(R.string.playback_settings_used_mb, bytes / 1_048_576.0)
    bytes >= 1024L -> stringResource(R.string.playback_settings_used_kb, bytes / 1024.0)
    else -> stringResource(R.string.playback_settings_used_bytes, bytes)
}
