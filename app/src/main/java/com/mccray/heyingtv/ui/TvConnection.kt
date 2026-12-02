package com.mccray.heyingtv.ui

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.mccray.heyingtv.EmbyRoute
import com.mccray.heyingtv.EmbyViewModel
import com.mccray.heyingtv.R
import com.mccray.heyingtv.SessionPhase

@Composable
internal fun ConnectionScreen(model: EmbyViewModel) {
    when (model.sessionPhase) {
        SessionPhase.Restoring -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            TvStatus(stringResource(R.string.tv_restoring))
        }
        SessionPhase.RestoreFailed -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            val focus = rememberTvFocus()
            val retry = control("restore", "retry")
            TvStatus(model.error ?: stringResource(R.string.tv_restore_failed)) {
                Action(stringResource(R.string.emby_retry), model::retryRestore, Modifier.anchor(focus, retry))
            }
            RestoreTvFocus(focus, true) { retry }
        }
        SessionPhase.SignedOut -> Login(model)
        SessionPhase.SignedIn -> Unit
    }
}

@Composable
private fun Login(model: EmbyViewModel) {
    var address by rememberSaveable { mutableStateOf("") }
    var username by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var active by remember { mutableIntStateOf(-1) }
    var last by remember { mutableStateOf<FocusAnchor?>(null) }
    val focus = rememberTvFocus { last = it }
    val keyboard = LocalSoftwareKeyboardController.current
    val addressAnchor = control("login", "address")
    val userAnchor = control("login", "username")
    val passAnchor = control("login", "password")
    val loginAnchor = control("login", "submit")
    val submit: () -> Unit = {
        if (!model.busy) {
            active = -1
            keyboard?.hide()
            model.connect(address, username, password)
        }
    }
    Box(Modifier.fillMaxSize().imePadding().padding(horizontal = TvSafe), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 460.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.tv_connect), fontSize = 34.sp)
            RemoteTextField(address, { address = it }, stringResource(R.string.emby_address), Modifier.anchor(focus, addressAnchor),
                stringResource(R.string.emby_address_hint), KeyboardType.Uri, ImeAction.Next, active == 0,
                { active = 0 }, { if (active == 0) active = -1 }) {
                focus.requester(userAnchor)?.requestFocus()
                active = 1
            }
            RemoteTextField(username, { username = it }, stringResource(R.string.emby_username), Modifier.anchor(focus, userAnchor),
                action = ImeAction.Next, editing = active == 1, onEdit = { active = 1 }, onLeave = { if (active == 1) active = -1 }) {
                focus.requester(passAnchor)?.requestFocus()
                active = 2
            }
            RemoteTextField(password, { password = it }, stringResource(R.string.emby_password), Modifier.anchor(focus, passAnchor),
                type = KeyboardType.Password, action = ImeAction.Done, editing = active == 2,
                onEdit = { active = 2 }, onLeave = { if (active == 2) active = -1 }, onSubmit = submit)
            Text(stringResource(R.string.emby_http_notice), color = TvMuted, fontSize = 14.sp)
            model.error?.let { Text(it, color = TvColors.error, fontSize = 15.sp) }
            Action(stringResource(if (model.busy) R.string.emby_connecting else R.string.emby_login), submit,
                Modifier.anchor(focus, loginAnchor), primary = true)
        }
    }
    RestoreTvFocus(focus, true) { last ?: addressAnchor }
}

@Composable
internal fun RemoteTextField(
    value: String, onChange: (String) -> Unit, label: String, modifier: Modifier = Modifier,
    hint: String? = null, type: KeyboardType = KeyboardType.Text, action: ImeAction,
    editing: Boolean, onEdit: () -> Unit, onLeave: () -> Unit, onSubmit: () -> Unit,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val input = LocalTvInput.current
    val edit = rememberUpdatedState(onEdit)
    var focused by remember { mutableStateOf(false) }
    var sawIme by remember { mutableStateOf(false) }
    val ime = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    LaunchedEffect(editing, focused) {
        if (editing && focused) {
            withFrameNanos { }
            keyboard?.show()
        }
    }
    LaunchedEffect(editing, focused, ime) {
        if (!editing || !focused) sawIme = false
        else if (ime) sawIme = true
        else if (sawIme) onLeave()
    }
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(label, fontSize = 14.sp, color = TvMuted)
        val highlight = focused && input.remote
        BasicTextField(value, onChange, modifier.fillMaxWidth()
            .onFocusChanged {
                if (focused && !it.isFocused && editing) onLeave()
                focused = it.isFocused
            }.onPreviewKeyEvent { event ->
                if (event.confirmation) {
                    if (event.type == KeyEventType.KeyUp) {
                        if (editing) keyboard?.show() else onEdit()
                    }
                    true
                } else if (event.direction && (!editing || event.key == Key.DirectionUp || event.key == Key.DirectionDown)) {
                    if (event.type == KeyEventType.KeyDown) focusManager.moveFocus(when (event.key) {
                        Key.DirectionUp -> FocusDirection.Up
                        Key.DirectionDown -> FocusDirection.Down
                        Key.DirectionLeft -> FocusDirection.Left
                        else -> FocusDirection.Right
                    })
                    true
                } else false
            }.pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    edit.value()
                }
            }.semantics { contentDescription = label }
            .background(if (highlight) TvColors.surface.copy(alpha = 0.95f) else TvColors.surface, RoundedCornerShape(7.dp))
            .border(if (highlight) 2.dp else 1.dp, if (highlight) TvColors.primary else TvMuted.copy(alpha = 0.36f), RoundedCornerShape(7.dp)),
            singleLine = true, readOnly = !editing,
            textStyle = TextStyle(color = TvColors.onSurface, fontSize = 17.sp), cursorBrush = SolidColor(TvColors.primary),
            visualTransformation = if (type == KeyboardType.Password) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(keyboardType = type, imeAction = action, autoCorrectEnabled = false),
            keyboardActions = KeyboardActions(onNext = { onSubmit() }, onDone = { onSubmit() }, onSearch = { onSubmit() }),
            decorationBox = { field ->
                Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 13.dp), contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty() && hint != null) Text(hint, color = TvMuted)
                    field()
                }
            })
    }
}

@Composable
internal fun SettingsScreen(model: EmbyViewModel, route: EmbyRoute.Settings, onBack: () -> Unit) {
    var confirm by rememberSaveable { mutableStateOf(false) }
    var danmaku by remember { mutableStateOf(false) }
    val focus = rememberTvFocus { route.focusAnchor = it }
    val back = control("settings", "back")
    val logout = control("settings", "logout")
    val danmakuItem = control("settings", "danmaku")
    Column(Modifier.fillMaxSize()) {
        TvHeader(stringResource(R.string.emby_settings_title), onBack, backModifier = Modifier.anchor(focus, back))
        Column(Modifier.padding(horizontal = TvSafe, vertical = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(stringResource(R.string.device_model, Build.MODEL), fontSize = 20.sp)
            Text(stringResource(R.string.device_android, Build.VERSION.RELEASE, Build.VERSION.SDK_INT), color = TvMuted, fontSize = 18.sp)
            Text(stringResource(R.string.device_abis, remember { Build.SUPPORTED_ABIS.joinToString() }), color = TvMuted, fontSize = 18.sp)
            Action(stringResource(R.string.danmaku_apis), { route.focusAnchor = danmakuItem; danmaku = true },
                Modifier.anchor(focus, danmakuItem))
            Action(stringResource(R.string.emby_sign_out), { if (!model.busy) { route.focusAnchor = logout; confirm = true } },
                Modifier.anchor(focus, logout))
            model.error?.let { Text(it, color = TvColors.error) }
        }
    }
    RestoreTvFocus(focus, !confirm && !danmaku) { route.focusAnchor ?: back }
    if (danmaku) DanmakuApiSettings(model.danmaku) { danmaku = false }
    if (confirm) Panel({ confirm = false }) {
        val panelFocus = rememberTvFocus()
        val cancel = control("logout", "cancel")
        Text(stringResource(R.string.tv_logout_title), fontSize = 23.sp)
        Text(stringResource(R.string.tv_logout_notice), color = TvMuted)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Action(stringResource(R.string.emby_cancel), { confirm = false }, Modifier.anchor(panelFocus, cancel))
            Action(stringResource(R.string.emby_sign_out), { confirm = false; model.disconnect() })
        }
        LaunchedEffect(Unit) { panelFocus.request(cancel) }
    }
}
