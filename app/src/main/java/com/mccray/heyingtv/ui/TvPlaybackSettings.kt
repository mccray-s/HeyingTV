package com.mccray.heyingtv.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.mccray.heyingtv.PlaybackCacheSize
import com.mccray.heyingtv.PlaybackDiskCache
import com.mccray.heyingtv.PlaybackSettings
import com.mccray.heyingtv.R
import com.mccray.heyingtv.playbackHideDelays
import com.mccray.heyingtv.playbackSeekSteps
import java.io.IOException
import kotlinx.coroutines.launch

@Composable
internal fun ColumnScope.PlaybackSettingsContent(
    settings: PlaybackSettings,
    cache: PlaybackDiskCache,
    canClear: Boolean,
    onClose: (() -> Unit)? = null,
    entryFocus: FocusRequester? = null,
    onOpenVersions: (() -> Unit)? = null,
    restoreVersionFocus: Boolean = false,
) {
    val preferences = settings.value
    val scope = rememberCoroutineScope()
    var usage by remember(cache) { mutableStateOf<Long?>(null) }
    var measured by remember(cache) { mutableStateOf(false) }
    var confirming by remember { mutableStateOf(false) }
    var returnToClear by remember { mutableStateOf(false) }
    var clearing by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<Int?>(null) }
    val closeFocus = remember { FocusRequester() }
    val versionFocus = remember { FocusRequester() }
    val rows = remember(entryFocus) {
        List(4) { index -> if (index == 0 && entryFocus != null) entryFocus else FocusRequester() }
    }
    val resetFocus = remember { FocusRequester() }
    val clearFocus = remember { FocusRequester() }

    fun rowFocus(index: Int) = Modifier.focusRequester(rows[index]).focusProperties {
        up = rows.getOrNull(index - 1) ?: when {
            onOpenVersions != null -> versionFocus
            onClose != null -> closeFocus
            else -> FocusRequester.Default
        }
        down = rows.getOrNull(index + 1) ?: resetFocus
    }
    LaunchedEffect(cache) {
        usage = cache.usageBytes()
        measured = true
    }
    LaunchedEffect(onClose != null) {
        if (onClose != null) (if (restoreVersionFocus && onOpenVersions != null) versionFocus else rows.first()).requestFocus()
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

    if (onClose != null) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.playback_settings_title), Modifier.weight(1f), fontSize = 23.sp)
            ClosePlaybackPanel(onClose, Modifier.focusRequester(closeFocus).focusProperties {
                down = if (onOpenVersions != null) versionFocus else rows.first()
            })
        }
    }
    onOpenVersions?.let { open ->
        Action(stringResource(R.string.tv_playback_versions), open,
            Modifier.fillMaxWidth().focusRequester(versionFocus).focusProperties { up = closeFocus; down = rows.first() })
    }
    if (onClose != null) Text(stringResource(R.string.playback_settings_hint), color = TvMuted, fontSize = 14.sp)
    val valueAlign = if (onClose == null) TextAlign.End else TextAlign.Center
    val textInset = if (onClose == null) Modifier.padding(horizontal = SettingsRowInset) else Modifier
    Column(Modifier.fillMaxWidth().weight(1f, fill = onClose == null).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(if (onClose == null) 2.dp else 4.dp)) {
        PlaybackSettingsHeader(R.string.playback_settings_remote)
        val seekIndex = playbackSeekSteps.indexOf(preferences.seekStepSeconds)
        PlaybackChoice(R.string.playback_settings_seek, stringResource(R.string.playback_settings_seconds, preferences.seekStepSeconds),
            seekIndex, playbackSeekSteps.lastIndex, rowFocus(0), valueAlign) { index ->
            settings.update(settings.value.copy(seekStepSeconds = playbackSeekSteps[index]))
        }
        val hideIndex = playbackHideDelays.indexOf(preferences.hideAfterSeconds)
        val hideLabel = if (preferences.hideAfterSeconds == 0) stringResource(R.string.playback_settings_never_hide)
            else stringResource(R.string.playback_settings_seconds, preferences.hideAfterSeconds)
        PlaybackChoice(R.string.playback_settings_hide_controls, hideLabel, hideIndex, playbackHideDelays.lastIndex, rowFocus(1), valueAlign) { index ->
            settings.update(settings.value.copy(hideAfterSeconds = playbackHideDelays[index]))
        }
        PlaybackSettingsHeader(R.string.playback_settings_timeline)
        val remaining = preferences.showRemainingTime
        val clockLabel = stringResource(if (remaining) R.string.playback_settings_remaining else R.string.playback_settings_total)
        PlaybackChoice(R.string.playback_settings_clock, clockLabel, if (remaining) 1 else 0, 1, rowFocus(2), valueAlign) { index ->
            settings.update(settings.value.copy(showRemainingTime = index == 1))
        }
        PlaybackSettingsHeader(R.string.playback_settings_cache)
        val size = preferences.cacheSize
        val capacity = when (size) {
            PlaybackCacheSize.Off -> stringResource(R.string.playback_settings_cache_off)
            PlaybackCacheSize.Half -> stringResource(R.string.playback_settings_capacity_mb, size.mib)
            else -> stringResource(R.string.playback_settings_capacity_gb, size.mib / 1024)
        }
        PlaybackChoice(R.string.playback_settings_capacity, capacity, size.ordinal, PlaybackCacheSize.entries.lastIndex, rowFocus(3), valueAlign) { index ->
            settings.update(settings.value.copy(cacheSize = PlaybackCacheSize.entries[index]))
        }
        val used = usage
        if (measured) Text(if (used == null) stringResource(R.string.playback_settings_cache_usage_unavailable)
            else stringResource(R.string.playback_settings_cache_usage, cacheUsageLabel(used)),
            textInset, color = TvMuted, fontSize = 14.sp)
        Text(stringResource(R.string.playback_settings_cache_note), textInset, color = TvMuted, fontSize = 14.sp)
        if (!canClear) Text(stringResource(R.string.playback_settings_clear_later), color = TvMuted, fontSize = 14.sp)
        message?.let { Text(stringResource(it), textInset, fontSize = 14.sp,
            color = if (it == R.string.playback_settings_clear_failed) TvColors.error else TvMuted) }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
        Action(stringResource(R.string.playback_settings_defaults), settings::reset,
            Modifier.focusRequester(resetFocus).focusProperties { up = rows.last() })
        if (canClear) {
            Action(stringResource(if (clearing) R.string.playback_settings_clearing else R.string.playback_settings_clear), {
                if (!clearing) { returnToClear = true; confirming = true }
            }, Modifier.focusRequester(clearFocus).focusProperties { up = rows.last() })
        }
    }
    if (confirming) Panel({ confirming = false }) {
        val cancel = remember { FocusRequester() }
        Text(stringResource(R.string.playback_settings_clear_confirm), fontSize = 20.sp)
        Text(stringResource(R.string.playback_settings_clear_notice), color = TvMuted)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Action(stringResource(R.string.emby_cancel), { confirming = false }, Modifier.focusRequester(cancel))
            Action(stringResource(R.string.playback_settings_clear), ::clearCache)
        }
        LaunchedEffect(Unit) { cancel.requestFocus() }
    }
}

@Composable
private fun PlaybackSettingsHeader(label: Int) {
    Text(stringResource(label), Modifier.padding(top = 4.dp, start = SettingsRowInset), color = TvMuted, fontSize = 14.sp)
}

@Composable
private fun PlaybackChoice(
    label: Int, value: String, index: Int, last: Int, modifier: Modifier, valueAlign: TextAlign, select: (Int) -> Unit,
) {
    TvSettingStepper(stringResource(label), value, index > 0, index < last, modifier,
        valueWidth = 96.dp, valueAlign = valueAlign) { select(index + it) }
}

@Composable
private fun cacheUsageLabel(bytes: Long): String = when {
    bytes >= 1_073_741_824L -> stringResource(R.string.playback_settings_used_gb, bytes / 1_073_741_824.0)
    bytes >= 1_048_576L -> stringResource(R.string.playback_settings_used_mb, bytes / 1_048_576.0)
    bytes >= 1024L -> stringResource(R.string.playback_settings_used_kb, bytes / 1024.0)
    else -> stringResource(R.string.playback_settings_used_bytes, bytes)
}
