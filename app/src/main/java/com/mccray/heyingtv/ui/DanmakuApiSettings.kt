package com.mccray.heyingtv.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.mccray.heyingtv.DanmakuApi
import com.mccray.heyingtv.DanmakuException
import com.mccray.heyingtv.DanmakuSettings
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
    val focus = rememberTvFocus()
    val add = control("danmaku-apis", "add")
    val list = rememberLazyListState()
    DisposableEffect(editor) {
        onDispose { editor.restoreFocus = false }
    }
    if (editor.editing) {
        DanmakuApiEditor(settings, editor.api, editor::finish)
    } else {
        SettingsListAction(stringResource(R.string.danmaku_api_add), { editor.open(null) },
            Modifier.focusRequester(entryFocus).anchor(focus, add))
        if (settings.apis.isEmpty()) Text(stringResource(R.string.danmaku_no_api),
            Modifier.padding(horizontal = SettingsRowInset), color = TvMuted)
        LazyColumn(Modifier.fillMaxWidth().weight(1f), state = list,
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(settings.apis, key = { it.id }) { entry ->
                val isDefault = settings.defaultId == entry.id
                SettingsListAction(if (isDefault) stringResource(R.string.danmaku_default_label, entry.name) else entry.name,
                    { editor.open(entry) }, Modifier.anchor(focus, control("danmaku-apis", entry.id)), detail = entry.url)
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
private fun ColumnScope.DanmakuApiEditor(settings: DanmakuSettings, api: DanmakuApi?, onClose: (String?) -> Unit) {
    var name by remember { mutableStateOf(api?.name.orEmpty()) }
    var url by remember { mutableStateOf(api?.url.orEmpty()) }
    var field by remember { mutableStateOf(0) }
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
    fun clearTest() { probe?.cancel(); testing = false; status = null; failed = false }
    fun leaveField() { keyboard?.hide(); field = 0 }
    fun address(): String? = normalizeDanmakuUrl(url) ?: run { failed = true; status = invalid; null }
    fun save(makeDefault: Boolean = false) {
        leaveField()
        val address = address() ?: return
        if (settings.apis.any { it.id != api?.id && it.url == address }) {
            failed = true; status = duplicate; return
        }
        settings.saveApi(api?.id, name.trim().ifBlank { stringResourceFallback(settings) }, address)
        val saved = settings.apis.first { it.url == address }
        if (makeDefault) settings.selectDefault(saved.id)
        onClose(if (api == null) null else saved.id)
    }
    Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = SettingsRowInset),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(if (api == null) R.string.danmaku_api_add else R.string.danmaku_api_edit), fontSize = 23.sp)
        RemoteTextField(name, { name = it.take(40); confirmRemove = false }, stringResource(R.string.danmaku_api_name),
            Modifier.anchor(focus, nameAnchor), hint = "API-${settings.apis.size + 1}", action = ImeAction.Next,
            editing = field == 1, onEdit = { field = 1 }, onLeave = { if (field == 1) field = 0 },
            onSubmit = { field = 2; scope.launch { focus.request(urlAnchor) } })
        RemoteTextField(url, { url = it.take(2048); clearTest(); confirmRemove = false }, stringResource(R.string.danmaku_api_url),
            Modifier.anchor(focus, urlAnchor), hint = stringResource(R.string.danmaku_api_url_hint),
            type = KeyboardType.Uri, action = ImeAction.Done,
            editing = field == 2, onEdit = { field = 2 }, onLeave = { if (field == 2) field = 0 },
            onSubmit = { leaveField(); scope.launch { focus.request(testAnchor) } })
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            Action(stringResource(R.string.danmaku_api_test), {
                leaveField()
                clearTest()
                val address = address()
                if (address != null) {
                    testing = true; failed = false; status = null
                    probe = scope.launch {
                        try {
                            settings.client.probe(DanmakuApi(api?.id.orEmpty(), name, address))
                            status = reachable
                        } catch (error: DanmakuException) {
                            failed = true; status = error.message ?: failedMessage
                        } finally { testing = false }
                    }
                }
            }, Modifier.anchor(focus, testAnchor), enabled = !testing)
            Action(stringResource(R.string.danmaku_save), { save() })
            Action(stringResource(R.string.emby_cancel), { onClose(api?.id) })
        }
        if (api != null) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically) {
            if (settings.defaultId != api.id) Action(stringResource(R.string.danmaku_make_default), { save(true) })
            Action(stringResource(if (confirmRemove) R.string.danmaku_remove_confirm else R.string.danmaku_remove), {
                if (confirmRemove) { settings.deleteApi(api.id); onClose(null) } else confirmRemove = true
            })
        }
        Text(if (testing) stringResource(R.string.danmaku_testing) else status ?: stringResource(R.string.danmaku_api_help),
            color = if (failed) TvColors.error else TvMuted, fontSize = 14.sp, maxLines = 2,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
    }
    LaunchedEffect(Unit) { focus.request(nameAnchor) }
}

private fun stringResourceFallback(settings: DanmakuSettings): String {
    var number = 1
    while (settings.apis.any { it.name == "API-$number" }) number++
    return "API-$number"
}
