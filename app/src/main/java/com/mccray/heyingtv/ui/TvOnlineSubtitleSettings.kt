package com.mccray.heyingtv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.tv.material3.Text
import com.mccray.heyingtv.OnlineSubtitleFailure
import com.mccray.heyingtv.OnlineSubtitleProvider
import com.mccray.heyingtv.OnlineSubtitleProviders
import com.mccray.heyingtv.OnlineSubtitleServiceException
import com.mccray.heyingtv.OnlineSubtitleSettings
import com.mccray.heyingtv.PhoneSetupForm
import com.mccray.heyingtv.PlaybackSettings
import com.mccray.heyingtv.R
import com.mccray.heyingtv.normalizeSubtitleCredential
import java.io.IOException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@Composable
internal fun OnlineSubtitleSettingsSection(
    playback: PlaybackSettings,
    settings: OnlineSubtitleSettings,
    entryFocus: FocusRequester,
) {
    val focus = remember { OnlineSubtitleProvider.entries.associateWith { FocusRequester() } }
    val providers = settings.providers
    var editor by remember { mutableStateOf<OnlineSubtitleProvider?>(null) }
    var restore by remember { mutableStateOf<OnlineSubtitleProvider?>(null) }
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(editor, restore, windowFocused) {
        if (editor == null && restore != null && windowFocused) {
            withFrameNanos { }
            if (focus.getValue(checkNotNull(restore)).requestFocus()) restore = null
        }
    }

    SettingsSectionHeader(stringResource(R.string.subtitle_settings_online))
    PlaybackHudToggleRow(
        stringResource(R.string.subtitle_settings_online_enabled), playback.value.onlineSubtitles, false,
        modifier = Modifier.focusRequester(entryFocus),
    ) { playback.update(playback.value.copy(onlineSubtitles = !playback.value.onlineSubtitles)) }
    Text(stringResource(R.string.subtitle_settings_online_note), color = HeyingTheme.colors.muted, fontSize = 13.sp)
    if (providers == null) {
        Text(stringResource(R.string.subtitle_settings_credentials_loading), color = HeyingTheme.colors.muted, fontSize = 14.sp)
        return
    }
    for (provider in OnlineSubtitleProvider.entries) {
        if (settings.hasBuildCredential(provider)) {
            PlaybackHudToggleRow(
                label = stringResource(R.string.subtitle_settings_source_build_configured, stringResource(provider.labelRes)),
                enabled = playback.value.onlineSubtitleSources.enabled(provider),
                showDivider = false,
            ) { playback.toggleOnlineSubtitleSource(provider) }
            continue
        }
        val credential = providers.credentialFor(provider)
        val status = when {
            provider in settings.unreadable -> R.string.subtitle_settings_credential_unreadable
            credential.isEmpty() -> R.string.subtitle_settings_credential_missing
            !playback.value.onlineSubtitleSources.enabled(provider) -> R.string.subtitle_settings_source_disabled
            !playback.value.onlineSubtitles -> R.string.subtitle_settings_source_paused
            else -> R.string.subtitle_settings_source_enabled
        }
        val suffix = credential.takeIf { it.isNotEmpty() }?.let { " · ••••" + if (it.length > 4) it.takeLast(4) else "" }.orEmpty()
        SettingsListAction(
            label = stringResource(provider.labelRes),
            onClick = { editor = provider },
            modifier = Modifier.focusRequester(focus.getValue(provider)),
            detail = stringResource(status) + suffix,
        )
    }
    editor?.let { provider ->
        SubtitleCredentialDialog(provider, providers, playback, settings) {
            restore = provider
            editor = null
        }
    }
}

@Composable
private fun SubtitleCredentialDialog(
    provider: OnlineSubtitleProvider,
    providers: OnlineSubtitleProviders,
    playback: PlaybackSettings,
    settings: OnlineSubtitleSettings,
    onClose: () -> Unit,
) {
    val saved = providers.credentialFor(provider)
    var draft by remember { mutableStateOf(saved) }
    var revealed by remember { mutableStateOf(false) }
    var focusedOnce by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var confirmRemoval by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<Int?>(null) }
    var test by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    val input = LocalTvInput.current
    val keyboard = LocalSoftwareKeyboardController.current
    val uriHandler = LocalUriHandler.current
    val fieldFocus = remember { FocusRequester() }
    val theme = HeyingTheme.colors
    val url = when (provider) {
        OnlineSubtitleProvider.Assrt -> "https://assrt.net/usercp.php"
        OnlineSubtitleProvider.OpenSubtitles -> "https://www.opensubtitles.com/en/consumers"
    }
    val value = normalizeSubtitleCredential(draft)
    val dismiss: () -> Unit = {
        if (!saving) {
            if (confirmRemoval) confirmRemoval = false else onClose()
        }
    }
    fun replaceDraft(next: String) {
        if (saving || next == draft) return
        test?.cancel()
        test = null
        notice = null
        confirmRemoval = false
        draft = next
    }

    fun save(credential: String) {
        editing = false
        revealed = false
        keyboard?.hide()
        saving = true
        scope.launch {
            try {
                settings.update(provider, credential)
                onClose()
            } catch (_: IOException) {
                notice = R.string.subtitle_settings_credential_save_failed
            } finally {
                saving = false
            }
        }
    }

    Dialog(
        onDismissRequest = dismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnClickOutside = false,
            securePolicy = if (revealed) SecureFlagPolicy.SecureOn else SecureFlagPolicy.Inherit,
        ),
    ) {
        val focused = LocalWindowInfo.current.isWindowFocused
        LaunchedEffect(focused) {
            if (!focused) {
                revealed = false
            } else if (!focusedOnce) {
                withFrameNanos { }
                focusedOnce = fieldFocus.requestFocus()
            }
        }
        BoxWithConstraints(Modifier.fillMaxSize().imePadding().observeInput(input), contentAlignment = Alignment.Center) {
            Column(
                Modifier.width(minOf(620.dp, (maxWidth - 24.dp).coerceAtLeast(1.dp)))
                    .heightIn(max = (maxHeight - 24.dp).coerceAtLeast(1.dp))
                    .clip(SettingsRowShape).background(theme.panelSurface).border(1.dp, theme.panelBorder, SettingsRowShape)
                    .verticalScroll(rememberScrollState()).padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(stringResource(provider.labelRes), color = theme.onSurface, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                RemoteTextField(
                    value = draft,
                    onChange = ::replaceDraft,
                    label = stringResource(if (provider == OnlineSubtitleProvider.Assrt) R.string.subtitle_settings_assrt_token
                        else R.string.subtitle_settings_opensubtitles_key),
                    modifier = Modifier.focusRequester(fieldFocus),
                    type = KeyboardType.Password,
                    action = ImeAction.Done,
                    editing = editing && !saving,
                    onEdit = { if (!saving) editing = true },
                    onLeave = { editing = false },
                    onSubmit = { editing = false; keyboard?.hide() },
                    maskPassword = !revealed,
                )
                PhoneSetupDraftAction(
                    form = if (provider == OnlineSubtitleProvider.Assrt) PhoneSetupForm.Assrt else PhoneSetupForm.OpenSubtitles,
                    enabled = !saving,
                    onOpen = {
                        editing = false
                        revealed = false
                        keyboard?.hide()
                    },
                    onFill = ::replaceDraft,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SettingsActionButton(
                        stringResource(if (revealed) R.string.subtitle_settings_hide_credential else R.string.subtitle_settings_show_credential),
                        { revealed = !revealed }, enabled = draft.isNotEmpty() && !saving,
                    )
                    SettingsActionButton(stringResource(R.string.subtitle_settings_test_connection), {
                        if (test == null) {
                            notice = R.string.subtitle_settings_testing_connection
                            test = scope.launch {
                                notice = try {
                                    providers.testConnection(provider, value)
                                    R.string.subtitle_settings_connection_ok
                                } catch (error: IOException) {
                                    error.subtitleFailureRes(R.string.subtitle_settings_connection_failed)
                                }
                                test = null
                            }
                        }
                    }, enabled = value.isNotEmpty() && !saving)
                }
                val enabled = playback.value.onlineSubtitleSources.enabled(provider)
                PlaybackHudToggleRow(stringResource(R.string.subtitle_settings_enable_source), enabled, provider == OnlineSubtitleProvider.Assrt) {
                    if (!saving) playback.toggleOnlineSubtitleSource(provider)
                }
                SettingsListAction(stringResource(R.string.subtitle_settings_get_credential), onClick = {
                    revealed = false
                    try { uriHandler.openUri(url) } catch (_: IllegalArgumentException) {
                        notice = R.string.subtitle_settings_open_link_failed
                    }
                }, detail = url.removePrefix("https://"))
                if (confirmRemoval) {
                    Text(stringResource(R.string.subtitle_settings_remove_confirmation), color = theme.error, fontSize = 14.sp)
                }
                notice?.let { Text(stringResource(it), color = theme.muted, fontSize = 14.sp) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SettingsActionButton(stringResource(R.string.subtitle_settings_save), { save(value) },
                        enabled = value.isNotEmpty() && value != saved && !saving && test == null, tone = SettingsButtonTone.Primary)
                    SettingsActionButton(stringResource(R.string.subtitle_settings_cancel), dismiss, enabled = !saving)
                    if (saved.isNotEmpty() || provider in settings.unreadable) {
                        SettingsActionButton(
                            stringResource(if (confirmRemoval) R.string.subtitle_settings_confirm_remove else R.string.subtitle_settings_remove),
                            { if (confirmRemoval) save("") else confirmRemoval = true },
                            enabled = !saving && test == null,
                            tone = SettingsButtonTone.Danger,
                        )
                    }
                }
                if (draft.isNotBlank() && value.isEmpty()) {
                    Text(stringResource(R.string.subtitle_settings_credential_format), color = theme.error, fontSize = 14.sp)
                }
            }
        }
    }
}

private fun PlaybackSettings.toggleOnlineSubtitleSource(provider: OnlineSubtitleProvider) {
    val current = value
    val sources = current.onlineSubtitleSources
    update(current.copy(onlineSubtitleSources = sources.withEnabled(provider, !sources.enabled(provider))))
}

internal fun IOException.subtitleFailureRes(fallback: Int): Int = when ((this as? OnlineSubtitleServiceException)?.failure) {
    OnlineSubtitleFailure.CredentialsRejected -> R.string.subtitle_settings_credentials_rejected
    OnlineSubtitleFailure.Limited -> R.string.subtitle_settings_service_limited
    OnlineSubtitleFailure.Network -> R.string.subtitle_settings_service_network
    OnlineSubtitleFailure.Service, null -> fallback
}

private val OnlineSubtitleProvider.labelRes: Int
    get() = when (this) {
        OnlineSubtitleProvider.Assrt -> R.string.subtitle_settings_assrt
        OnlineSubtitleProvider.OpenSubtitles -> R.string.subtitle_settings_opensubtitles
    }
