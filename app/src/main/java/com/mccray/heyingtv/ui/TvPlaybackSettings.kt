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
import com.mccray.heyingtv.PlaybackDiskCache
import com.mccray.heyingtv.PlaybackSettings
import com.mccray.heyingtv.R
import com.mccray.heyingtv.nextEpisodePreloadCacheSizes
import com.mccray.heyingtv.nextEpisodePreloadDurations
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
        List(8) { index -> if (index == 0) entryFocus else FocusRequester() }
    }
    val resetFocus = remember { FocusRequester() }
    val clearFocus = remember { FocusRequester() }

    fun rowFocus(index: Int) = Modifier.focusRequester(rows[index]).focusProperties {
        up = if (index == rows.lastIndex) clearFocus else rows.getOrNull(index - 1) ?: FocusRequester.Cancel
        down = when (index) {
            rows.lastIndex - 1 -> clearFocus
            rows.lastIndex -> resetFocus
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
                modifier = rowFocus(3),
                accentValue = preloadEnabled,
                mutedValue = !preloadEnabled,
                showDivider = true,
            ) { direction ->
                val current = settings.value
                settings.update(current.copy(nextEpisodePreload = current.nextEpisodePreload.copy(
                    thresholdPercent = stepPreloadThreshold(current.nextEpisodePreload.thresholdPercent, direction))))
            }
            PlaybackChoice(
                label = R.string.playback_settings_next_preload_duration,
                value = stringResource(R.string.playback_settings_seconds, preload.durationSeconds),
                index = nextEpisodePreloadDurations.indexOf(preload.durationSeconds)
                    .coerceIn(0, nextEpisodePreloadDurations.lastIndex),
                last = nextEpisodePreloadDurations.lastIndex,
                modifier = rowFocus(4),
                mutedValue = !preloadEnabled,
                showDivider = true,
            ) { index ->
                settings.update(
                    settings.value.copy(
                        nextEpisodePreload = settings.value.nextEpisodePreload.copy(
                            durationSeconds = nextEpisodePreloadDurations[index],
                        )
                    )
                )
            }
            PlaybackChoice(
                label = R.string.playback_settings_next_preload_capacity,
                value = stringResource(R.string.playback_settings_capacity_mb, preload.cacheMiB),
                index = nextEpisodePreloadCacheSizes.indexOf(preload.cacheMiB)
                    .coerceIn(0, nextEpisodePreloadCacheSizes.lastIndex),
                last = nextEpisodePreloadCacheSizes.lastIndex,
                modifier = rowFocus(5),
                mutedValue = !preloadEnabled,
            ) { index ->
                settings.update(
                    settings.value.copy(
                        nextEpisodePreload = settings.value.nextEpisodePreload.copy(
                            cacheMiB = nextEpisodePreloadCacheSizes[index],
                        )
                    )
                )
            }
            PlaybackSettingsNote(stringResource(R.string.playback_settings_next_preload_note))
        }

        // Section 4: Disk Cache + Utility Storage Strip
        Column(Modifier.fillMaxWidth()) {
            val size = preferences.cacheSize
            val cacheEnabled = size != PlaybackCacheSize.Off
            val capacity = when (size) {
                PlaybackCacheSize.Off -> stringResource(R.string.playback_settings_cache_off)
                PlaybackCacheSize.Half -> stringResource(R.string.playback_settings_capacity_mb, size.mib)
                else -> stringResource(R.string.playback_settings_capacity_gb, size.mib / 1024)
            }
            SettingsSectionHeader(stringResource(R.string.playback_settings_cache))
            PlaybackChoice(
                label = R.string.playback_settings_capacity,
                value = capacity,
                index = size.ordinal,
                last = PlaybackCacheSize.entries.lastIndex,
                modifier = rowFocus(6),
                accentValue = cacheEnabled,
                mutedValue = !cacheEnabled,
            ) { index ->
                settings.update(settings.value.copy(cacheSize = PlaybackCacheSize.entries[index]))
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
                        up = rows[rows.lastIndex - 1]
                        down = rows.last()
                        left = FocusRequester.Cancel
                        right = FocusRequester.Cancel
                    },
                    tone = SettingsButtonTone.Neutral,
                )
            }
        }

        Column(Modifier.fillMaxWidth()) {
            SettingsSectionHeader(stringResource(R.string.playback_settings_local_segments))
            val auto = preferences.autoSkipLocalIntro
            PlaybackChoice(
                label = R.string.playback_settings_auto_skip_local_intro,
                value = stringResource(if (auto) R.string.playback_settings_local_intro_on else R.string.playback_settings_local_intro_off),
                index = if (auto) 1 else 0,
                last = 1,
                modifier = rowFocus(7),
            ) { index -> settings.update(settings.value.copy(autoSkipLocalIntro = index == 1)) }
        }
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
                up = rows.last()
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
