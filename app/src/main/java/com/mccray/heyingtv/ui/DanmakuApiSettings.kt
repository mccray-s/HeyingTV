package com.mccray.heyingtv.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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

@Composable
internal fun DanmakuApiSettings(settings: DanmakuSettings, onClose: () -> Unit) {
    var editing by remember { mutableStateOf(false) }
    var api by remember { mutableStateOf<DanmakuApi?>(null) }
    val close = { if (editing) editing = false else onClose() }
    Panel(close) {
        if (editing) {
            DanmakuApiEditor(settings, api, close)
        } else {
            val focus = rememberTvFocus()
            val add = control("danmaku-apis", "add")
            val count = settings.apis.size
            Text(stringResource(R.string.danmaku_apis), fontSize = 23.sp)
            if (count == 0) Text(stringResource(R.string.danmaku_no_api), color = TvMuted)
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 250.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(settings.apis, key = { it.id }) { entry ->
                    val isDefault = settings.defaultId == entry.id
                    Action(if (isDefault) stringResource(R.string.danmaku_default_label, entry.name) else entry.name,
                        { api = entry; editing = true }, Modifier.fillMaxWidth())
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Action(stringResource(R.string.danmaku_api_add), { api = null; editing = true }, Modifier.anchor(focus, add))
                Action(stringResource(R.string.tv_playback_close), onClose)
            }
            LaunchedEffect(Unit) { focus.request(add) }
        }
    }
}

@Composable
private fun DanmakuApiEditor(settings: DanmakuSettings, api: DanmakuApi?, onClose: () -> Unit) {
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
        if (makeDefault) settings.apis.firstOrNull { it.url == address }?.let { settings.selectDefault(it.id) }
        onClose()
    }
    Column(Modifier.imePadding(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(if (api == null) R.string.danmaku_api_add else R.string.danmaku_api_edit), fontSize = 23.sp)
        RemoteTextField(name, { name = it.take(40); confirmRemove = false }, stringResource(R.string.danmaku_api_name),
            Modifier.anchor(focus, nameAnchor), hint = "API-${settings.apis.size + 1}", action = ImeAction.Next,
            editing = field == 1, onEdit = { field = 1 }, onLeave = { if (field == 1) field = 0 },
            onSubmit = { field = 2; scope.launch { focus.request(urlAnchor) } })
        RemoteTextField(url, { url = it.take(2048); clearTest(); confirmRemove = false }, stringResource(R.string.danmaku_api_url),
            Modifier.anchor(focus, urlAnchor), hint = stringResource(R.string.danmaku_api_url_hint),
            type = KeyboardType.Password, action = ImeAction.Done,
            editing = field == 2, onEdit = { field = 2 }, onLeave = { if (field == 2) field = 0 },
            onSubmit = { leaveField(); scope.launch { focus.request(testAnchor) } })
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Action(stringResource(R.string.danmaku_api_test), {
                leaveField()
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
            Action(stringResource(R.string.emby_cancel), onClose)
        }
        if (api != null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (settings.defaultId != api.id) Action(stringResource(R.string.danmaku_make_default), { save(true) })
            Action(stringResource(if (confirmRemove) R.string.danmaku_remove_confirm else R.string.danmaku_remove), {
                if (confirmRemove) { settings.deleteApi(api.id); onClose() } else confirmRemove = true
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
