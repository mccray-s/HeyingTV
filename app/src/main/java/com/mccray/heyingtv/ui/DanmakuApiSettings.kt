package com.mccray.heyingtv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.mccray.heyingtv.DanmakuApi
import com.mccray.heyingtv.DanmakuException
import com.mccray.heyingtv.DanmakuSettings
import com.mccray.heyingtv.PhoneSetupForm
import com.mccray.heyingtv.R
import com.mccray.heyingtv.normalizeDanmakuUrl
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal class DanmakuApiEditorState {
    internal var editing by mutableStateOf(false)
        private set
    internal var api by mutableStateOf<DanmakuApi?>(null)
        private set
    internal var restoreFocus by mutableStateOf(false)
    internal var returnId: String? = null
        private set

    internal fun open(api: DanmakuApi?) {
        this.api = api
        returnId = api?.id
        restoreFocus = false
        editing = true
    }

    fun closeEditor(): Boolean {
        if (!editing) return false
        editing = false
        restoreFocus = true
        return true
    }

    internal fun finish(returnId: String?) {
        closeEditor()
        this.returnId = returnId
    }
}

@Composable
internal fun ColumnScope.DanmakuApiSettings(
    settings: DanmakuSettings,
    editor: DanmakuApiEditorState,
    entryFocus: FocusRequester,
) {
    val theme = HeyingTheme.colors
    val focus = rememberTvFocus()
    val add = control("danmaku-apis", "add")
    val list = rememberLazyListState()
    DisposableEffect(editor) {
        onDispose { editor.restoreFocus = false }
    }
    if (editor.editing) {
        DanmakuApiEditor(settings, editor.api, editor::finish)
    } else {
        SettingsInteractiveRow(
            onClick = { editor.open(null) },
            modifier = Modifier.focusRequester(entryFocus).anchor(focus, add),
            restingSurface = theme.primary.copy(alpha = 0.09f),
            restingBorder = theme.primary.copy(alpha = 0.28f),
        ) { lit ->
            Box(
                Modifier.size(34.dp).clip(CircleShape)
                    .background(if (lit) theme.primary else theme.primary.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Default.Add,
                    contentDescription = null,
                    Modifier.size(20.dp),
                    tint = if (lit) theme.onPrimary else theme.primary,
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    stringResource(R.string.danmaku_api_add),
                    color = if (lit) theme.onSurface else theme.primary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    stringResource(R.string.danmaku_api_supported),
                    color = theme.muted.copy(alpha = 0.82f),
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                Modifier.size(20.dp),
                tint = if (lit) theme.primary else theme.primary.copy(alpha = 0.72f),
            )
        }

        Spacer(Modifier.height(16.dp))

        if (settings.apis.isEmpty()) {
            Column(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(theme.panelSurface)
                    .border(1.dp, theme.panelBorder, RoundedCornerShape(14.dp))
                    .padding(horizontal = 18.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    stringResource(R.string.danmaku_no_api),
                    color = theme.onSurface.copy(alpha = 0.90f),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    stringResource(R.string.danmaku_api_help),
                    color = theme.muted.copy(alpha = 0.82f),
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                )
            }
        } else {
            SettingsSectionHeader(stringResource(R.string.tv_settings_danmaku_section_routes))
            LazyColumn(
                Modifier.fillMaxWidth().weight(1f),
                state = list,
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 8.dp),
            ) {
                items(settings.apis, key = { it.id }) { entry ->
                    val isDefault = settings.defaultId == entry.id
                    DanmakuApiRouteRow(
                        entry = entry,
                        isDefault = isDefault,
                        modifier = Modifier.anchor(focus, control("danmaku-apis", entry.id)),
                        onClick = { editor.open(entry) },
                    )
                }
            }
        }

        LaunchedEffect(editor.restoreFocus) {
            if (editor.restoreFocus) {
                val index = settings.apis.indexOfFirst { it.id == editor.returnId }
                if (index >= 0) {
                    list.reveal(index)
                    focus.request(control("danmaku-apis", settings.apis[index].id))
                } else {
                    focus.request(add)
                }
                editor.restoreFocus = false
            }
        }
    }
}

@Composable
private fun DanmakuApiRouteRow(
    entry: DanmakuApi,
    isDefault: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val theme = HeyingTheme.colors
    SettingsInteractiveRow(
        onClick = onClick,
        modifier = modifier,
        restingSurface = if (isDefault) theme.panelSurface else Color.White.copy(alpha = 0.025f),
        restingBorder = if (isDefault) theme.primary.copy(alpha = 0.24f) else theme.hairline,
    ) { lit ->
        Box(
            Modifier.size(9.dp).clip(CircleShape)
                .background(if (isDefault) theme.primary else theme.muted.copy(alpha = 0.35f))
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    entry.name,
                    Modifier.weight(1f, fill = false),
                    color = theme.onSurface,
                    fontSize = 16.sp,
                    fontWeight = if (lit || isDefault) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (isDefault) {
                    SettingsBadge(
                        text = stringResource(R.string.tv_settings_danmaku_default_badge),
                        accent = theme.primary,
                    )
                }
            }
            Text(
                entry.url,
                color = if (lit) theme.onSurface.copy(alpha = 0.86f) else theme.muted.copy(alpha = 0.88f),
                fontSize = 13.sp,
                lineHeight = 18.sp,
                fontFamily = FontFamily.Monospace,
                softWrap = true,
            )
        }
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            Modifier.size(20.dp),
            tint = if (lit) theme.primary else theme.muted.copy(alpha = 0.60f),
        )
    }
}

@Composable
private fun ColumnScope.DanmakuApiEditor(
    settings: DanmakuSettings,
    api: DanmakuApi?,
    onClose: (String?) -> Unit,
) {
    val theme = HeyingTheme.colors
    var name by rememberSaveable(api?.id) { mutableStateOf(api?.name.orEmpty()) }
    var url by remember(api?.id) { mutableStateOf(api?.url.orEmpty()) }
    var field by remember { mutableIntStateOf(0) }
    var status by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var probe by remember { mutableStateOf<Job?>(null) }
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = rememberTvFocus()
    val nameAnchor = control("danmaku-api", "name")
    val urlAnchor = control("danmaku-api", "url")
    val testAnchor = control("danmaku-api", "test")
    val invalid = stringResource(R.string.danmaku_api_invalid)
    val duplicate = stringResource(R.string.danmaku_api_duplicate)
    val reachable = stringResource(R.string.danmaku_api_reachable)
    val failedMessage = stringResource(R.string.danmaku_failed)
    val isCurrentDefault = api != null && settings.defaultId == api.id

    fun clearTest() {
        probe?.cancel()
        testing = false
        status = null
        failed = false
    }

    fun leaveField() {
        keyboard?.hide()
        field = 0
    }

    fun address(): String? = normalizeDanmakuUrl(url) ?: run {
        failed = true
        status = invalid
        null
    }

    fun save(makeDefault: Boolean = false) {
        leaveField()
        val address = address() ?: return
        if (settings.apis.any { it.id != api?.id && it.url == address }) {
            failed = true
            status = duplicate
            return
        }
        settings.saveApi(api?.id, name.trim().ifBlank { stringResourceFallback(settings) }, address)
        val saved = settings.apis.first { it.url == address }
        if (makeDefault) settings.selectDefault(saved.id)
        onClose(if (api == null) null else saved.id)
    }

    Column(
        Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Editor title strip
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                stringResource(if (api == null) R.string.danmaku_api_add else R.string.danmaku_api_edit),
                fontSize = 20.sp,
                fontWeight = FontWeight.SemiBold,
            )
            if (isCurrentDefault) {
                SettingsBadge(
                    text = stringResource(R.string.tv_settings_danmaku_default_badge),
                    accent = theme.primary,
                    dot = true,
                )
            }
        }

        // Form fields
        RemoteTextField(
            value = name,
            onChange = { name = it.take(40); confirmRemove = false },
            label = stringResource(R.string.danmaku_api_name),
            modifier = Modifier.anchor(focus, nameAnchor),
            hint = "API-${settings.apis.size + 1}",
            action = ImeAction.Next,
            editing = field == 1,
            onEdit = { field = 1 },
            onLeave = { if (field == 1) field = 0 },
            onSubmit = { field = 2; scope.launch { focus.request(urlAnchor) } },
        )

        RemoteTextField(
            value = url,
            onChange = { url = it.take(2048); clearTest(); confirmRemove = false },
            label = stringResource(R.string.danmaku_api_url),
            modifier = Modifier.anchor(focus, urlAnchor),
            hint = stringResource(R.string.danmaku_api_url_hint),
            type = KeyboardType.Uri,
            action = ImeAction.Done,
            editing = field == 2,
            onEdit = { field = 2 },
            onLeave = { if (field == 2) field = 0 },
            onSubmit = { leaveField(); scope.launch { focus.request(testAnchor) } },
        )

        PhoneSetupDraftAction(PhoneSetupForm.Danmaku, onOpen = ::leaveField) { fields ->
            name = fields.name
            url = fields.url
            clearTest()
            confirmRemove = false
        }

        // Full URL readout so long proxy/token URLs are always completely visible during edit & test
        if (url.isNotBlank()) {
            Column(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(theme.panelSurface)
                    .border(1.dp, theme.hairline, RoundedCornerShape(10.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    stringResource(R.string.tv_settings_danmaku_url_preview),
                    color = theme.muted.copy(alpha = 0.72f),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    url,
                    color = theme.onSurface.copy(alpha = 0.92f),
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    fontFamily = FontFamily.Monospace,
                    softWrap = true,
                )
            }
        }

        // Connectivity & validation status strip
        val statusText = if (testing) stringResource(R.string.danmaku_testing)
        else status ?: stringResource(R.string.danmaku_api_help)
        val statusSuccess = !testing && !failed && status != null
        val statusError = !testing && failed && status != null
        val statusBg = when {
            statusError -> theme.dangerFill.copy(alpha = 0.65f)
            statusSuccess -> theme.primary.copy(alpha = 0.12f)
            else -> Color.White.copy(alpha = 0.03f)
        }
        val statusBorder = when {
            statusError -> theme.error.copy(alpha = 0.34f)
            statusSuccess -> theme.primary.copy(alpha = 0.32f)
            else -> theme.hairline
        }
        val statusColor = when {
            statusError -> theme.error
            statusSuccess -> theme.primary
            testing -> theme.onSurface
            else -> theme.muted
        }
        Row(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(statusBg)
                .border(1.dp, statusBorder, RoundedCornerShape(10.dp))
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (statusSuccess) {
                Icon(Icons.Default.Check, contentDescription = null, Modifier.size(16.dp), tint = theme.primary)
            }
            Text(
                statusText,
                color = statusColor,
                fontSize = 13.sp,
                lineHeight = 18.sp,
            )
        }

        // Primary actions: Test / Save / Cancel
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SettingsActionButton(
                label = stringResource(if (testing) R.string.danmaku_testing else R.string.danmaku_api_test),
                onClick = {
                    if (!testing) {
                        leaveField()
                        clearTest()
                        val address = address()
                        if (address != null) {
                            testing = true
                            failed = false
                            status = null
                            probe = scope.launch {
                                try {
                                    settings.client.probe(DanmakuApi(api?.id.orEmpty(), name, address))
                                    status = reachable
                                } catch (error: DanmakuException) {
                                    failed = true
                                    status = error.message ?: failedMessage
                                } finally {
                                    testing = false
                                }
                            }
                        }
                    }
                },
                modifier = Modifier.anchor(focus, testAnchor),
                enabled = !testing,
                tone = SettingsButtonTone.Neutral,
            )
            SettingsActionButton(
                label = stringResource(R.string.danmaku_save),
                onClick = { save() },
                tone = SettingsButtonTone.Primary,
            )
            SettingsActionButton(
                label = stringResource(R.string.emby_cancel),
                onClick = { onClose(api?.id) },
                tone = SettingsButtonTone.Neutral,
            )
        }

        // Secondary management actions when editing an existing route
        if (api != null) {
            Spacer(Modifier.height(2.dp))
            SettingsSectionHeader(stringResource(R.string.tv_settings_danmaku_section_manage))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!isCurrentDefault) {
                    SettingsActionButton(
                        label = stringResource(R.string.danmaku_make_default),
                        onClick = { save(true) },
                        tone = SettingsButtonTone.Neutral,
                    )
                }
                SettingsActionButton(
                    label = stringResource(if (confirmRemove) R.string.danmaku_remove_confirm else R.string.danmaku_remove),
                    onClick = {
                        if (confirmRemove) {
                            settings.deleteApi(api.id)
                            onClose(null)
                        } else {
                            confirmRemove = true
                        }
                    },
                    tone = SettingsButtonTone.Danger,
                )
            }
        }
    }

    LaunchedEffect(Unit) { focus.request(nameAnchor) }
}

private fun stringResourceFallback(settings: DanmakuSettings): String {
    var number = 1
    while (settings.apis.any { it.name == "API-$number" }) number++
    return "API-$number"
}
