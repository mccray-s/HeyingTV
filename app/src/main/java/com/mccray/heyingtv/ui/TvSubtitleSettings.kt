package com.mccray.heyingtv.ui

import android.view.accessibility.CaptioningManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.text.Cue
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.SubtitleView
import androidx.tv.material3.Text
import com.mccray.heyingtv.PlaybackCaptionColor
import com.mccray.heyingtv.PlaybackCaptionEdge
import com.mccray.heyingtv.PlaybackCaptionFont
import com.mccray.heyingtv.PlaybackCaptionOpacity
import com.mccray.heyingtv.PlaybackCaptionPosition
import com.mccray.heyingtv.PlaybackCaptionPreferences
import com.mccray.heyingtv.PlaybackCaptionSize
import com.mccray.heyingtv.PlaybackCaptionTheme
import com.mccray.heyingtv.PlaybackSettings
import com.mccray.heyingtv.R

@Composable
internal fun ColumnScope.SubtitleSettingsContent(settings: PlaybackSettings, entryFocus: FocusRequester) {
    var draft by remember(settings) { mutableStateOf(settings.value.captions) }
    var applied by remember { mutableStateOf(false) }
    var bright by remember { mutableStateOf(false) }
    val accessibility = captionAccessibilityEnabled()

    BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
        val previewWidth = minOf(maxWidth, maxHeight * 0.62f, 400.dp)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SubtitleSample(
                draft, bright, accessibility,
                Modifier.align(Alignment.CenterHorizontally).width(previewWidth),
            )
            Column(
                Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SettingsSectionHeader(stringResource(R.string.subtitle_settings_style))
                SubtitleNote(stringResource(R.string.subtitle_settings_draft_note))
                CaptionAccessibilityNote(accessibility)
                SubtitleExampleChoice(bright) { bright = it }
                PlaybackHudToggleRow(
                    stringResource(R.string.subtitle_settings_override), draft.overrideStyledText, false,
                    modifier = Modifier.focusRequester(entryFocus),
                ) { draft = draft.copy(overrideStyledText = !draft.overrideStyledText); applied = false }
                SubtitleNote(stringResource(R.string.subtitle_settings_override_note))
                SubtitleAppearanceControls(draft) { draft = it; applied = false }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SettingsActionButton(
                        stringResource(R.string.subtitle_settings_apply),
                        {
                            settings.update(settings.value.copy(captions = draft))
                            applied = true
                        },
                        tone = SettingsButtonTone.Primary,
                    )
                    SettingsActionButton(stringResource(R.string.subtitle_settings_reset), {
                        draft = PlaybackCaptionPreferences()
                        applied = false
                    })
                }
                if (applied) SubtitleNote(stringResource(R.string.subtitle_settings_applied))
                SettingsSectionHeader(stringResource(R.string.subtitle_settings_online), Modifier.padding(top = 12.dp))
                SubtitleNote(stringResource(R.string.subtitle_settings_online_note))
                PlaybackHudToggleRow(
                    stringResource(R.string.subtitle_settings_online_enabled), settings.value.onlineSubtitles, true,
                ) { settings.update(settings.value.copy(onlineSubtitles = !settings.value.onlineSubtitles)) }
                PlaybackHudToggleRow(
                    stringResource(R.string.subtitle_settings_assrt), settings.value.onlineSubtitleSources.assrt, true,
                ) {
                    val current = settings.value
                    settings.update(current.copy(onlineSubtitleSources = current.onlineSubtitleSources.copy(
                        assrt = !current.onlineSubtitleSources.assrt,
                    )))
                }
                PlaybackHudToggleRow(
                    stringResource(R.string.subtitle_settings_opensubtitles), settings.value.onlineSubtitleSources.openSubtitles, false,
                ) {
                    val current = settings.value
                    settings.update(current.copy(onlineSubtitleSources = current.onlineSubtitleSources.copy(
                        openSubtitles = !current.onlineSubtitleSources.openSubtitles,
                    )))
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }
}

@Composable
internal fun PlaybackSubtitleStylePanel(
    initial: PlaybackCaptionPreferences,
    trackStyle: PlaybackCaptionTrackStyle,
    onPreview: (PlaybackCaptionPreferences?) -> Unit,
    onSave: (PlaybackCaptionPreferences) -> Unit,
    onDismiss: () -> Unit,
) {
    var draft by remember { mutableStateOf(initial) }
    var bright by remember { mutableStateOf(false) }
    val entry = remember { FocusRequester() }
    val preview by rememberUpdatedState(onPreview)
    val accessibility = captionAccessibilityEnabled()
    val authored = trackStyle == PlaybackCaptionTrackStyle.StyledText
    LaunchedEffect(draft) { preview(draft) }
    DisposableEffect(Unit) { onDispose { preview(null) } }
    val close = { preview(null); onDismiss() }
    DanmakuPanel(close, side = true) {
        Text(stringResource(R.string.subtitle_settings_style), color = HeyingTheme.colors.onSurface, fontSize = 20.sp)
        val note = when {
            trackStyle.usesCustomStyle(draft.overrideStyledText) -> R.string.subtitle_settings_video_preview
            authored -> R.string.subtitle_settings_authored_preview
            else -> R.string.subtitle_settings_sample_preview
        }
        SubtitleNote(stringResource(note))
        SubtitleSample(draft, bright, accessibility, Modifier.width(220.dp).align(Alignment.CenterHorizontally))
        Column(
            Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (authored) {
                PlaybackHudToggleRow(
                    stringResource(R.string.subtitle_settings_override_in_player), draft.overrideStyledText, false,
                    modifier = Modifier.focusRequester(entry),
                ) { draft = draft.copy(overrideStyledText = !draft.overrideStyledText) }
            }
            CaptionAccessibilityNote(accessibility)
            SubtitleExampleChoice(bright) { bright = it }
            SubtitleAppearanceControls(draft, if (authored) Modifier else Modifier.focusRequester(entry)) {
                draft = trackStyle.previewAppearanceEdit(it)
            }
            SettingsActionButton(stringResource(R.string.subtitle_settings_reset), { draft = PlaybackCaptionPreferences() })
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SettingsActionButton(stringResource(R.string.subtitle_settings_cancel), close, Modifier.weight(1f))
            SettingsActionButton(
                stringResource(R.string.subtitle_settings_save),
                { onSave(draft); close() },
                Modifier.weight(1f),
                tone = SettingsButtonTone.Primary,
            )
        }
        LaunchedEffect(Unit) { entry.requestFocus() }
    }
}

/** A single control list keeps the settings page and in-player draft behavior identical. */
@Composable
private fun SubtitleAppearanceControls(
    preferences: PlaybackCaptionPreferences,
    themeModifier: Modifier = Modifier,
    onChange: (PlaybackCaptionPreferences) -> Unit,
) {
    val style = preferences.effectiveStyle
    SubtitleChoice(
        R.string.subtitle_settings_theme, PlaybackCaptionTheme.entries, preferences.theme,
        R.array.subtitle_settings_themes, themeModifier,
    ) { onChange(preferences.copy(theme = it)) }
    SubtitleChoice(R.string.subtitle_settings_size, PlaybackCaptionSize.entries, style.size, R.array.subtitle_settings_sizes) {
        onChange(preferences.withStyle(style.copy(size = it)))
    }
    SubtitleChoice(R.string.subtitle_settings_font, PlaybackCaptionFont.entries, style.font, R.array.subtitle_settings_fonts) {
        onChange(preferences.withStyle(style.copy(font = it)))
    }
    SubtitleChoice(R.string.subtitle_settings_color, PlaybackCaptionColor.entries, style.color, R.array.subtitle_settings_colors) {
        onChange(preferences.withStyle(style.copy(color = it)))
    }
    SubtitleChoice(R.string.subtitle_settings_background, PlaybackCaptionColor.entries, style.background, R.array.subtitle_settings_colors) {
        onChange(preferences.withStyle(style.copy(background = it)))
    }
    SubtitleChoice(R.string.subtitle_settings_opacity, PlaybackCaptionOpacity.entries, style.opacity, R.array.subtitle_settings_opacities) {
        onChange(preferences.withStyle(style.copy(opacity = it)))
    }
    SubtitleChoice(R.string.subtitle_settings_edge, PlaybackCaptionEdge.entries, style.edge, R.array.subtitle_settings_edges) {
        onChange(preferences.withStyle(style.copy(edge = it)))
    }
    SubtitleChoice(R.string.subtitle_settings_edge_color, PlaybackCaptionColor.entries, style.edgeColor, R.array.subtitle_settings_colors) {
        onChange(preferences.withStyle(style.copy(edgeColor = it)))
    }
    SubtitleChoice(R.string.subtitle_settings_position, PlaybackCaptionPosition.entries, style.position, R.array.subtitle_settings_positions) {
        onChange(preferences.withStyle(style.copy(position = it)))
    }
}

@Composable
private fun <T> SubtitleChoice(
    label: Int,
    values: List<T>,
    value: T,
    labels: Int,
    modifier: Modifier = Modifier,
    onChange: (T) -> Unit,
) {
    val index = values.indexOf(value)
    val names = stringArrayResource(labels)
    TvSettingStepper(
        stringResource(label), names[index], index > 0, index < values.lastIndex,
        modifier = modifier, valueWidth = 88.dp,
    ) { onChange(values[(index + it).coerceIn(0, values.lastIndex)]) }
}

@Composable
private fun SubtitleExampleChoice(bright: Boolean, onChange: (Boolean) -> Unit) {
    TvSettingStepper(
        stringResource(R.string.subtitle_settings_example),
        stringResource(if (bright) R.string.subtitle_settings_bright else R.string.subtitle_settings_dark),
        bright, !bright, valueWidth = 88.dp,
    ) { onChange(it > 0) }
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun SubtitleSample(
    preferences: PlaybackCaptionPreferences,
    bright: Boolean,
    accessibility: Boolean,
    modifier: Modifier = Modifier,
) {
    val sample = stringResource(R.string.subtitle_settings_sample)
    val cues = remember(sample) { listOf(Cue.Builder().setText(sample).build()) }
    val layout = remember { PlaybackCaptionLayout {} }
    // Recreate on accessibility changes so the renderer also refreshes its system style.
    key(accessibility, sample) {
        AndroidView(
            factory = { context -> SubtitleView(context).apply { isFocusable = false; setCues(cues) } },
            modifier = modifier.aspectRatio(16f / 9f).background(if (bright) Color(0xFFE4E8EB) else Color(0xFF17232E)),
            onRelease = { layout.release(it) },
            update = { layout.update(it, PlaybackCaptionTrackStyle.PlainText, emptyList(), null, preferences) },
        )
    }
}

@Composable
private fun CaptionAccessibilityNote(enabled: Boolean) {
    SubtitleNote(stringResource(
        if (enabled) R.string.subtitle_settings_accessibility_enabled else R.string.subtitle_settings_accessibility_note,
    ))
}

@Composable
private fun captionAccessibilityEnabled(): Boolean {
    val context = LocalContext.current
    val manager = remember(context) { context.getSystemService(CaptioningManager::class.java) }
    var enabled by remember(manager) { mutableStateOf(manager?.isEnabled == true) }
    DisposableEffect(manager) {
        val listener = object : CaptioningManager.CaptioningChangeListener() {
            override fun onEnabledChanged(value: Boolean) { enabled = value }
        }
        manager?.addCaptioningChangeListener(listener)
        onDispose { manager?.removeCaptioningChangeListener(listener) }
    }
    return enabled
}

@Composable
private fun SubtitleNote(text: String) {
    Text(text, Modifier.padding(horizontal = SettingsRowInset), color = HeyingTheme.colors.muted, fontSize = 13.sp, lineHeight = 18.sp)
}
