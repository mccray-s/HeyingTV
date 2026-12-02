package com.mccray.heyingtv.ui

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.mccray.heyingtv.EmbyClient
import com.mccray.heyingtv.EmbyViewModel
import com.mccray.heyingtv.R

private val SettingsFrameWidth = 960.dp
private val SettingsIconColumn = 48.dp
private val SettingsLabelGap = 8.dp

private enum class SettingsCategory(val label: Int, val title: Int, val summary: Int) {
    Account(R.string.tv_settings_account, R.string.tv_settings_account, R.string.tv_settings_account_summary),
    Playback(R.string.tv_settings_playback, R.string.playback_settings_title, R.string.tv_settings_playback_summary),
    Danmaku(R.string.danmaku, R.string.danmaku_apis, R.string.tv_settings_danmaku_summary),
    About(R.string.tv_settings_about, R.string.tv_settings_about, R.string.tv_settings_about_summary),
}

@Composable
internal fun SettingsScreen(client: EmbyClient, model: EmbyViewModel, onBack: () -> Unit) {
    val input = LocalTvInput.current
    val ime = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    var selected by rememberSaveable { mutableStateOf(SettingsCategory.Account) }
    var inPane by remember { mutableStateOf(false) }
    var pendingEntry by remember { mutableStateOf<SettingsCategory?>(null) }
    val editor = remember { DanmakuApiEditorState() }
    val rail = remember { SettingsCategory.entries.associateWith { FocusRequester() } }
    val header = remember { FocusRequester() }
    val entry = remember(selected) { FocusRequester() }

    fun select(category: SettingsCategory) {
        if (selected != category) {
            editor.closeEditor()
            selected = category
            inPane = false
            pendingEntry = null
        }
    }

    fun enter(category: SettingsCategory) {
        select(category)
        pendingEntry = category
    }

    fun back() {
        if (selected == SettingsCategory.Danmaku && editor.closeEditor()) return
        if (inPane) {
            inPane = false
            pendingEntry = null
            rail.getValue(selected).requestFocus()
        } else onBack()
    }

    BackHandler(enabled = inPane && !ime, onBack = ::back)
    LaunchedEffect(input.remoteResumed, ime) {
        if (input.remote && !ime && !inPane) {
            input.restored()
            rail.getValue(selected).requestFocus()
        }
    }
    LaunchedEffect(pendingEntry, entry) {
        if (pendingEntry == selected) {
            if (entry.requestFocus()) inPane = true
            pendingEntry = null
        }
    }

    val frame = Modifier.padding(horizontal = TvSafe).widthIn(max = SettingsFrameWidth).fillMaxWidth()
    Column(Modifier.fillMaxSize().imePadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(frame.height(64.dp), verticalAlignment = Alignment.CenterVertically) {
            BackIcon(::back, Modifier.focusRequester(header)
                .onFocusChanged { if (it.isFocused) inPane = false }
                .focusProperties { down = rail.getValue(selected) })
            Spacer(Modifier.width(SettingsLabelGap))
            Text(stringResource(R.string.tv_home_settings), Modifier.weight(1f), fontSize = 25.sp)
            if (!ime) Text(stringResource(when {
                !inPane -> R.string.tv_settings_rail_hint
                selected == SettingsCategory.Playback -> R.string.playback_settings_hint
                else -> R.string.tv_settings_pane_hint
            }), Modifier.padding(end = SettingsRowInset), color = TvMuted, fontSize = 13.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        BoxWithConstraints(frame.weight(1f).padding(top = 8.dp, bottom = 20.dp)) {
            val railWidth = (maxWidth * .27f).coerceIn(162.dp, 238.dp)
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                Column(Modifier.width(railWidth).fillMaxHeight().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box(Modifier.height(40.dp).padding(start = SettingsIconColumn + SettingsLabelGap),
                        contentAlignment = Alignment.CenterStart) {
                        Text(stringResource(R.string.tv_settings_categories), color = TvMuted, fontSize = 14.sp)
                    }
                    SettingsCategory.entries.forEachIndexed { index, category ->
                        val modifier = Modifier.fillMaxWidth().focusRequester(rail.getValue(category))
                            .onFocusChanged {
                                if (it.isFocused) {
                                    select(category)
                                    inPane = false
                                }
                            }
                            .focusProperties {
                                up = SettingsCategory.entries.getOrNull(index - 1)?.let(rail::getValue) ?: header
                                down = SettingsCategory.entries.getOrNull(index + 1)?.let(rail::getValue) ?: FocusRequester.Cancel
                                left = FocusRequester.Cancel
                                right = FocusRequester.Cancel
                            }
                            .onPreviewKeyEvent { event ->
                                if (event.key != Key.DirectionRight) return@onPreviewKeyEvent false
                                if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) enter(category)
                                true
                            }
                        SettingsRailItem(category, selected == category, modifier) {
                            if (input.remote) enter(category) else select(category)
                        }
                    }
                }
                Spacer(Modifier.fillMaxHeight().width(1.dp).background(TvMuted.copy(alpha = .25f)))
                Column(Modifier.weight(1f).fillMaxHeight()
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                if (event.changes.any { it.changedToDownIgnoreConsumed() }) inPane = true
                            }
                        }
                    }
                    .onFocusChanged { if (it.hasFocus) inPane = true }
                    .focusProperties {
                        // Leave an editor only by saving, cancelling or backing out explicitly.
                        onExit = {
                            val direction = requestedFocusDirection
                            if (direction == FocusDirection.Left ||
                                editor.editing && direction != FocusDirection.Enter && direction != FocusDirection.Exit) {
                                cancelFocusChange()
                            }
                        }
                    }.focusGroup(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.height(40.dp).padding(start = SettingsRowInset), contentAlignment = Alignment.CenterStart) {
                        Text(stringResource(selected.title), fontSize = 24.sp)
                    }
                    key(selected) {
                        when (selected) {
                            SettingsCategory.Playback -> PlaybackSettingsContent(model.playbackSettings, model.playbackDiskCache,
                                canClear = true, entryFocus = entry)
                            SettingsCategory.Danmaku -> DanmakuApiSettings(model.danmaku, editor, entry)
                            SettingsCategory.Account -> AccountSettings(client, model, entry)
                            SettingsCategory.About -> AboutSettings(entry)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsRailItem(category: SettingsCategory, selected: Boolean, modifier: Modifier, onSelect: () -> Unit) {
    val icon = when (category) {
        SettingsCategory.Playback -> rememberVectorPainter(Icons.Default.PlayArrow)
        SettingsCategory.Danmaku -> painterResource(R.drawable.ic_playback_danmaku)
        SettingsCategory.Account -> rememberVectorPainter(Icons.Default.Person)
        SettingsCategory.About -> rememberVectorPainter(Icons.Default.Info)
    }
    val input = LocalTvInput.current
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(8.dp)
    val selectedTint = if (selected) Modifier.background(TvColors.primary.copy(alpha = .08f), shape) else Modifier
    TvTarget(onSelect, modifier.onFocusChanged { focused = it.isFocused }.then(selectedTint)
        .playbackMenuFocus(focused && input.remote), selected = selected, plain = true, scaleOnFocus = false) {
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(SettingsLabelGap), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(SettingsIconColumn), contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, Modifier.size(22.dp))
            }
            Column(Modifier.weight(1f).padding(end = SettingsRowInset)) {
                Text(stringResource(category.label), fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(stringResource(category.summary), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
internal fun SettingsListAction(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, detail: String? = null) {
    val input = LocalTvInput.current
    var focused by remember { mutableStateOf(false) }
    TvTarget(onClick, modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }
        .playbackMenuFocus(focused && input.remote), plain = true, scaleOnFocus = false) {
        Column(Modifier.fillMaxWidth().padding(horizontal = SettingsRowInset, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (detail != null) Text(detail, color = TvMuted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun AccountSettings(client: EmbyClient, model: EmbyViewModel, entry: FocusRequester) {
    var confirm by remember { mutableStateOf(false) }
    val focus = rememberTvFocus()
    val cancel = control("logout", "cancel")
    SettingsDetailRow(stringResource(R.string.tv_settings_connection), stringResource(R.string.tv_settings_connected),
        valueColor = TvColors.primary)
    SettingsDetailRow(stringResource(R.string.tv_settings_server), client.serverHost)
    Spacer(Modifier.height(8.dp))
    SettingsListAction(stringResource(R.string.emby_sign_out), { if (!model.busy) confirm = true }, Modifier.focusRequester(entry))
    model.error?.let { Text(it, Modifier.padding(start = SettingsRowInset), color = TvColors.error) }
    if (confirm) Panel({ confirm = false }) {
        Text(stringResource(R.string.tv_logout_title), fontSize = 23.sp)
        Text(stringResource(R.string.tv_logout_notice), color = TvMuted)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Action(stringResource(R.string.emby_cancel), { confirm = false }, Modifier.anchor(focus, cancel))
            Action(stringResource(R.string.emby_sign_out), { confirm = false; model.disconnect() })
        }
        LaunchedEffect(Unit) { focus.request(cancel) }
    }
}

@Composable
private fun AboutSettings(entry: FocusRequester) {
    val context = LocalContext.current
    @Suppress("DEPRECATION")
    val versionName = remember(context) { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() }
    val input = LocalTvInput.current
    var focused by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().focusRequester(entry).onFocusChanged { focused = it.isFocused }.focusable()
        .playbackMenuFocus(focused && input.remote).verticalScroll(rememberScrollState())) {
        SettingsDetailRow(stringResource(R.string.tv_settings_app_version), versionName)
        SettingsDetailRow(stringResource(R.string.device_model), Build.MODEL)
        SettingsDetailRow(stringResource(R.string.device_android),
            stringResource(R.string.tv_settings_android_value, Build.VERSION.RELEASE, Build.VERSION.SDK_INT))
        SettingsDetailRow(stringResource(R.string.device_abis), remember { Build.SUPPORTED_ABIS.joinToString() })
    }
}

@Composable
private fun SettingsDetailRow(label: String, value: String, valueColor: Color = TvMuted) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
        .padding(start = SettingsRowInset, end = SettingsRowInset + SettingsStepperValueTail),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(label, Modifier.weight(1f), fontSize = 16.sp)
        Text(value, Modifier.weight(1.4f), color = valueColor, fontSize = 16.sp, textAlign = TextAlign.End,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}
