package com.mccray.heyingtv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Warning
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.mccray.heyingtv.EmbyViewModel
import com.mccray.heyingtv.PhoneSetupUiState
import com.mccray.heyingtv.R
import com.mccray.heyingtv.SessionPhase

private val FieldShape = RoundedCornerShape(10.dp)
private val BrandMarkShape = RoundedCornerShape(16.dp)

private enum class LoginField { Host, Port, Path, Username, Password }

private class LoginAnchors {
    val host = control("login", "host")
    val port = control("login", "port")
    val https = control("login", "https")
    val pathToggle = control("login", "path-toggle")
    val pathField = control("login", "path")
    val username = control("login", "username")
    val password = control("login", "password")
    val submit = control("login", "submit")
    val phoneSetup = control("login", "phone-setup")
}

@Composable
internal fun ConnectionScreen(model: EmbyViewModel) {
    val theme = HeyingTheme.colors
    val ambientStage = theme.ambientStage
    val ambientPrimary = theme.ambientPrimary
    Box(
        Modifier.fillMaxSize().background(theme.background).drawWithCache {
            val stageGlow = Brush.radialGradient(
                colors = listOf(ambientStage.copy(alpha = 0.50f), ambientPrimary.copy(alpha = 0.08f), Color.Transparent),
                center = Offset(size.width * 0.24f, size.height * 0.18f),
                radius = size.width * 0.72f,
            )
            val topWash = Brush.radialGradient(
                colors = listOf(ambientPrimary.copy(alpha = 0.06f), Color.Transparent),
                center = Offset(size.width * 0.82f, size.height * 0.08f),
                radius = size.width * 0.52f,
            )
            onDrawBehind {
                drawRect(stageGlow)
                drawRect(topWash)
            }
        }
    ) {
        when (model.sessionPhase) {
            SessionPhase.Restoring -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    LoginBrandMark(size = 56.dp)
                    Text(stringResource(R.string.app_name), fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(2.dp))
                    TvLoadingInline(stringResource(R.string.tv_restoring))
                }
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
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Login(model: EmbyViewModel) {
    var host by rememberSaveable { mutableStateOf("") }
    var port by rememberSaveable { mutableStateOf("") }
    var useHttps by rememberSaveable { mutableStateOf(false) }
    var path by rememberSaveable { mutableStateOf("") }
    var pathExpanded by rememberSaveable { mutableStateOf(false) }
    var username by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var active by remember { mutableStateOf<LoginField?>(null) }
    var last by remember { mutableStateOf<FocusAnchor?>(null) }

    val anchors = remember { LoginAnchors() }
    var lastAccountAnchor by remember { mutableStateOf(anchors.username) }
    val focus = rememberTvFocus { anchor ->
        last = anchor
        if (anchor == anchors.username || anchor == anchors.password) lastAccountAnchor = anchor
    }
    val keyboard = LocalSoftwareKeyboardController.current
    val input = LocalTvInput.current
    val scrollState = rememberScrollState()
    val ime = WindowInsets.isImeVisible
    val theme = HeyingTheme.colors
    val phoneSetup = model.phoneSetup.state
    val phoneSetupOpen = phoneSetup !is PhoneSetupUiState.Closed
    var returnToPhoneSetup by remember { mutableStateOf(false) }

    fun dismissEditing() {
        active = null
        keyboard?.hide()
    }

    fun startEditing(field: LoginField) {
        if (!model.busy) active = field
    }

    fun leaveField(field: LoginField) {
        if (active == field) {
            active = null
            keyboard?.hide()
        }
    }

    fun advanceTo(field: LoginField, anchor: FocusAnchor) {
        if (model.busy) return
        active = field
        focus.requester(anchor)?.requestFocus()
    }

    val submit: () -> Unit = {
        if (!model.busy) {
            dismissEditing()
            model.connect(
                host = host,
                port = port,
                useHttps = useHttps,
                path = path,
                username = username,
                password = password,
            )
        }
    }

    val openPhoneSetup: () -> Unit = {
        if (!model.busy) {
            dismissEditing()
            returnToPhoneSetup = true
            model.openPhoneSetup()
        }
    }

    BackHandler(enabled = active != null) { dismissEditing() }

    LaunchedEffect(model.busy) {
        if (model.busy && active != null) dismissEditing()
    }
    LaunchedEffect(phoneSetupOpen) {
        if (phoneSetupOpen) {
            if (active != null) dismissEditing()
            returnToPhoneSetup = true
        } else if (returnToPhoneSetup) {
            returnToPhoneSetup = false
            last = anchors.phoneSetup
            if (input.remote) {
                withFrameNanos { }
                focus.requester(anchors.phoneSetup)?.requestFocus()
            }
        }
    }
    LaunchedEffect(model.error) {
        if (model.error != null) scrollState.animateScrollTo(scrollState.maxValue)
    }

    BoxWithConstraints(Modifier.fillMaxSize().imePadding()) {
        val wideStage = maxWidth >= 760.dp
        val twoColumnRows = maxWidth >= 520.dp
        val horizontalInset = when {
            maxWidth >= 900.dp -> TvSafe
            wideStage -> 28.dp
            else -> 24.dp
        }
        val verticalInset = if (ime) 12.dp else if (wideStage) 26.dp else 20.dp

        val availableHeight = maxHeight
        val brandWidth = if (maxWidth >= 900.dp) 264.dp else 220.dp
        val dividerGap = if (maxWidth >= 900.dp) 32.dp else 20.dp
        Row(
            Modifier
                .align(Alignment.Center)
                .widthIn(max = if (wideStage) 1040.dp else 588.dp)
                .fillMaxSize()
                .padding(horizontal = horizontalInset, vertical = verticalInset),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (wideStage) {
                LoginBrandPane(
                    host = host,
                    port = port,
                    useHttps = useHttps,
                    path = path,
                    compactHeight = ime && availableHeight < 340.dp,
                    showMark = availableHeight >= 220.dp,
                    modifier = Modifier.width(brandWidth),
                )
                Spacer(
                    Modifier
                        .padding(horizontal = dividerGap)
                        .width(1.dp)
                        .fillMaxHeight(0.76f)
                        .background(theme.hairline),
                )
            }
            Box(
                Modifier.weight(1f).fillMaxHeight(),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    Modifier
                        .widthIn(max = if (wideStage) 560.dp else 540.dp)
                        .fillMaxWidth()
                        .verticalScroll(scrollState)
                        .padding(vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (!wideStage) LoginCompactHeader(host, port, useHttps, path)
                    LoginForm(
                        host = host,
                        onHostChange = { host = it.replace("\n", "").replace("\r", "") },
                        port = port,
                        onPortChange = { port = it },
                        useHttps = useHttps,
                        onToggleHttps = {
                            if (!model.busy) {
                                dismissEditing()
                                useHttps = !useHttps
                            }
                        },
                        path = path,
                        onPathChange = { path = it.replace("\n", "").replace("\r", "") },
                        pathExpanded = pathExpanded,
                        onTogglePath = {
                            if (!model.busy) {
                                dismissEditing()
                                pathExpanded = !pathExpanded
                            }
                        },
                        username = username,
                        onUsernameChange = { username = it.replace("\n", "").replace("\r", "") },
                        password = password,
                        onPasswordChange = { password = it.replace("\n", "").replace("\r", "") },
                        active = active,
                        onEdit = ::startEditing,
                        onLeave = ::leaveField,
                        onAdvance = ::advanceTo,
                        busy = model.busy,
                        error = model.error,
                        onSubmit = submit,
                        onOpenPhoneSetup = openPhoneSetup,
                        twoColumnRows = twoColumnRows,
                        focus = focus,
                        anchors = anchors,
                        lastAccountAnchor = lastAccountAnchor,
                    )
                    if (!wideStage) {
                        Text(
                            stringResource(R.string.emby_login_privacy_note),
                            color = theme.muted.copy(alpha = 0.78f),
                            fontSize = 13.sp,
                            lineHeight = 19.sp,
                        )
                    }
                }
            }
        }
    }

    PhoneSetupDialog(
        state = phoneSetup,
        onRetry = { if (!model.busy) model.openPhoneSetup() },
        onClose = model.phoneSetup::close,
    )

    RestoreTvFocus(focus, enabled = !phoneSetupOpen) {
        val candidate = last
        if (candidate == anchors.pathField && !pathExpanded) anchors.pathToggle
        else candidate ?: anchors.host
    }
}

@Composable
private fun LoginForm(
    host: String,
    onHostChange: (String) -> Unit,
    port: String,
    onPortChange: (String) -> Unit,
    useHttps: Boolean,
    onToggleHttps: () -> Unit,
    path: String,
    onPathChange: (String) -> Unit,
    pathExpanded: Boolean,
    onTogglePath: () -> Unit,
    username: String,
    onUsernameChange: (String) -> Unit,
    password: String,
    onPasswordChange: (String) -> Unit,
    active: LoginField?,
    onEdit: (LoginField) -> Unit,
    onLeave: (LoginField) -> Unit,
    onAdvance: (LoginField, FocusAnchor) -> Unit,
    busy: Boolean,
    error: String?,
    onSubmit: () -> Unit,
    onOpenPhoneSetup: () -> Unit,
    twoColumnRows: Boolean,
    focus: TvFocus,
    anchors: LoginAnchors,
    lastAccountAnchor: FocusAnchor,
) {
    fun req(anchor: FocusAnchor): FocusRequester = focus.requester(anchor) ?: FocusRequester.Default

    // Server section
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SettingsSectionHeader(stringResource(R.string.emby_section_server))

        RemoteTextField(
            value = host,
            onChange = onHostChange,
            label = stringResource(R.string.emby_host),
            modifier = Modifier
                .anchor(focus, anchors.host)
                .focusProperties {
                    up = FocusRequester.Cancel
                    left = FocusRequester.Cancel
                    right = FocusRequester.Cancel
                    down = req(anchors.port)
                },
            hint = stringResource(R.string.emby_host_hint),
            type = KeyboardType.Uri,
            action = ImeAction.Next,
            editing = active == LoginField.Host,
            onEdit = { onEdit(LoginField.Host) },
            onLeave = { onLeave(LoginField.Host) },
            onSubmit = { onAdvance(LoginField.Port, anchors.port) },
            loginStyle = true,
        )

        val portHint = stringResource(
            if (useHttps) R.string.emby_port_hint_https else R.string.emby_port_hint_http,
        )
        val nextAfterServerRow = if (pathExpanded) anchors.pathField else anchors.username

        val portModifier = Modifier
            .anchor(focus, anchors.port)
            .focusProperties {
                up = req(anchors.host)
                left = FocusRequester.Cancel
                right = req(anchors.https)
                down = req(if (twoColumnRows) nextAfterServerRow else anchors.pathToggle)
            }
        val httpsModifier = Modifier
            .anchor(focus, anchors.https)
            .focusProperties {
                up = req(anchors.host)
                left = req(anchors.port)
                right = if (twoColumnRows) req(anchors.pathToggle) else FocusRequester.Cancel
                down = req(if (twoColumnRows) nextAfterServerRow else anchors.pathToggle)
            }
        val pathToggleModifier = Modifier
            .anchor(focus, anchors.pathToggle)
            .focusProperties {
                up = req(if (twoColumnRows) anchors.host else anchors.port)
                left = if (twoColumnRows) req(anchors.https) else FocusRequester.Cancel
                right = FocusRequester.Cancel
                down = req(nextAfterServerRow)
            }

        if (twoColumnRows) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                Box(Modifier.weight(0.30f)) {
                    RemoteTextField(
                        value = port,
                        onChange = onPortChange,
                        label = stringResource(R.string.emby_port),
                        modifier = portModifier,
                        hint = portHint,
                        type = KeyboardType.Number,
                        action = ImeAction.Next,
                        editing = active == LoginField.Port,
                        onEdit = { onEdit(LoginField.Port) },
                        onLeave = { onLeave(LoginField.Port) },
                        onSubmit = {
                            if (pathExpanded) onAdvance(LoginField.Path, anchors.pathField)
                            else onAdvance(LoginField.Username, anchors.username)
                        },
                        loginStyle = true,
                    )
                }
                Box(Modifier.weight(0.32f)) {
                    LoginHttpsToggle(
                        useHttps = useHttps,
                        onToggle = onToggleHttps,
                        modifier = httpsModifier,
                    )
                }
                Box(Modifier.weight(0.38f)) {
                    LoginPathToggle(
                        path = path,
                        expanded = pathExpanded,
                        onToggle = onTogglePath,
                        modifier = pathToggleModifier,
                    )
                }
            }
        } else {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                Box(Modifier.weight(1f)) {
                    RemoteTextField(
                        value = port,
                        onChange = onPortChange,
                        label = stringResource(R.string.emby_port),
                        modifier = portModifier,
                        hint = portHint,
                        type = KeyboardType.Number,
                        action = ImeAction.Next,
                        editing = active == LoginField.Port,
                        onEdit = { onEdit(LoginField.Port) },
                        onLeave = { onLeave(LoginField.Port) },
                        onSubmit = {
                            if (pathExpanded) onAdvance(LoginField.Path, anchors.pathField)
                            else onAdvance(LoginField.Username, anchors.username)
                        },
                        loginStyle = true,
                    )
                }
                Box(Modifier.weight(1f)) {
                    LoginHttpsToggle(
                        useHttps = useHttps,
                        onToggle = onToggleHttps,
                        modifier = httpsModifier,
                    )
                }
            }
            LoginPathToggle(
                path = path,
                expanded = pathExpanded,
                onToggle = onTogglePath,
                modifier = pathToggleModifier,
            )
        }

        if (pathExpanded) {
            RemoteTextField(
                value = path,
                onChange = onPathChange,
                label = stringResource(R.string.emby_proxy_path_field),
                modifier = Modifier
                    .anchor(focus, anchors.pathField)
                    .focusProperties {
                        up = req(anchors.pathToggle)
                        left = FocusRequester.Cancel
                        right = FocusRequester.Cancel
                        down = req(anchors.username)
                    },
                hint = stringResource(R.string.emby_proxy_path_hint),
                type = KeyboardType.Uri,
                action = ImeAction.Next,
                editing = active == LoginField.Path,
                onEdit = { onEdit(LoginField.Path) },
                onLeave = { onLeave(LoginField.Path) },
                onSubmit = { onAdvance(LoginField.Username, anchors.username) },
                loginStyle = true,
            )
        }

        LoginProtocolNotice(useHttps = useHttps)
    }

    Spacer(Modifier.height(4.dp))

    // Account section
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SettingsSectionHeader(stringResource(R.string.emby_section_account))

        val userModifier = Modifier
            .anchor(focus, anchors.username)
            .focusProperties {
                up = req(
                    when {
                        pathExpanded -> anchors.pathField
                        twoColumnRows -> anchors.port
                        else -> anchors.pathToggle
                    }
                )
                left = FocusRequester.Cancel
                right = if (twoColumnRows) req(anchors.password) else FocusRequester.Cancel
                down = req(if (twoColumnRows) anchors.submit else anchors.password)
            }
        val passModifier = Modifier
            .anchor(focus, anchors.password)
            .focusProperties {
                up = req(
                    when {
                        !twoColumnRows -> anchors.username
                        pathExpanded -> anchors.pathField
                        else -> anchors.https
                    }
                )
                left = if (twoColumnRows) req(anchors.username) else FocusRequester.Cancel
                right = FocusRequester.Cancel
                down = req(anchors.submit)
            }

        if (twoColumnRows) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(Modifier.weight(1f)) {
                    RemoteTextField(
                        value = username,
                        onChange = onUsernameChange,
                        label = stringResource(R.string.emby_username),
                        modifier = userModifier,
                        hint = stringResource(R.string.emby_username_hint),
                        action = ImeAction.Next,
                        editing = active == LoginField.Username,
                        onEdit = { onEdit(LoginField.Username) },
                        onLeave = { onLeave(LoginField.Username) },
                        onSubmit = { onAdvance(LoginField.Password, anchors.password) },
                        loginStyle = true,
                    )
                }
                Box(Modifier.weight(1f)) {
                    RemoteTextField(
                        value = password,
                        onChange = onPasswordChange,
                        label = stringResource(R.string.emby_password),
                        modifier = passModifier,
                        hint = stringResource(R.string.emby_password_hint),
                        type = KeyboardType.Password,
                        action = ImeAction.Done,
                        editing = active == LoginField.Password,
                        onEdit = { onEdit(LoginField.Password) },
                        onLeave = { onLeave(LoginField.Password) },
                        onSubmit = onSubmit,
                        loginStyle = true,
                    )
                }
            }
        } else {
            RemoteTextField(
                value = username,
                onChange = onUsernameChange,
                label = stringResource(R.string.emby_username),
                modifier = userModifier,
                hint = stringResource(R.string.emby_username_hint),
                action = ImeAction.Next,
                editing = active == LoginField.Username,
                onEdit = { onEdit(LoginField.Username) },
                onLeave = { onLeave(LoginField.Username) },
                onSubmit = { onAdvance(LoginField.Password, anchors.password) },
                loginStyle = true,
            )
            RemoteTextField(
                value = password,
                onChange = onPasswordChange,
                label = stringResource(R.string.emby_password),
                modifier = passModifier,
                hint = stringResource(R.string.emby_password_hint),
                type = KeyboardType.Password,
                action = ImeAction.Done,
                editing = active == LoginField.Password,
                onEdit = { onEdit(LoginField.Password) },
                onLeave = { onLeave(LoginField.Password) },
                onSubmit = onSubmit,
                loginStyle = true,
            )
        }
    }

    error?.let { message ->
        LoginErrorCallout(message)
    }

    Spacer(Modifier.height(2.dp))

    if (twoColumnRows) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            LoginSubmitButton(
                busy = busy,
                onClick = onSubmit,
                modifier = Modifier
                    .weight(1.3f)
                    .anchor(focus, anchors.submit)
                    .focusProperties {
                        up = req(lastAccountAnchor)
                        left = FocusRequester.Cancel
                        right = req(anchors.phoneSetup)
                        down = FocusRequester.Cancel
                    },
            )
            LoginPhoneSetupButton(
                busy = busy,
                onClick = onOpenPhoneSetup,
                modifier = Modifier
                    .weight(1f)
                    .anchor(focus, anchors.phoneSetup)
                    .focusProperties {
                        up = req(anchors.password)
                        left = req(anchors.submit)
                        right = FocusRequester.Cancel
                        down = FocusRequester.Cancel
                    },
            )
        }
    } else {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            LoginSubmitButton(
                busy = busy,
                onClick = onSubmit,
                modifier = Modifier
                    .fillMaxWidth()
                    .anchor(focus, anchors.submit)
                    .focusProperties {
                        up = req(anchors.password)
                        left = FocusRequester.Cancel
                        right = FocusRequester.Cancel
                        down = req(anchors.phoneSetup)
                    },
            )
            LoginPhoneSetupButton(
                busy = busy,
                onClick = onOpenPhoneSetup,
                modifier = Modifier
                    .fillMaxWidth()
                    .anchor(focus, anchors.phoneSetup)
                    .focusProperties {
                        up = req(anchors.submit)
                        left = FocusRequester.Cancel
                        right = FocusRequester.Cancel
                        down = FocusRequester.Cancel
                    },
            )
        }
    }
}

@Composable
private fun LoginBrandMark(size: Dp) {
    val theme = HeyingTheme.colors
    Box(
        Modifier
            .size(size)
            .clip(BrandMarkShape)
            .background(theme.panelSurface)
            .border(1.dp, theme.panelBorder, BrandMarkShape),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painterResource(R.drawable.ic_launcher_foreground),
            contentDescription = null,
            Modifier.fillMaxSize().graphicsLayer { scaleX = 1.48f; scaleY = 1.48f },
            contentScale = ContentScale.Fit,
        )
    }
}

@Composable
private fun LoginBrandPane(
    host: String,
    port: String,
    useHttps: Boolean,
    path: String,
    compactHeight: Boolean,
    showMark: Boolean,
    modifier: Modifier = Modifier,
) {
    val theme = HeyingTheme.colors
    Column(
        modifier,
        verticalArrangement = Arrangement.spacedBy(if (compactHeight) 10.dp else 14.dp),
    ) {
        if (showMark) {
            LoginBrandMark(size = if (compactHeight) 48.dp else 60.dp)
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                stringResource(R.string.app_name),
                color = theme.onBackground,
                fontSize = if (compactHeight) 26.sp else 32.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
            Text(
                stringResource(R.string.tv_connect),
                color = theme.onSurface.copy(alpha = 0.84f),
                fontSize = if (compactHeight) 15.sp else 18.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
        }
        Box(Modifier.width(34.dp).height(2.5.dp).clip(CircleShape).background(theme.primary))
        if (host.isNotBlank()) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    stringResource(R.string.emby_login_target),
                    color = theme.muted,
                    fontSize = 13.sp,
                )
                Text(
                    loginTargetPreview(host, port, useHttps, path),
                    color = theme.onSurface,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    lineHeight = 21.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        } else if (!compactHeight) {
            Text(
                stringResource(R.string.emby_login_subtitle),
                color = theme.muted,
                fontSize = 15.sp,
                lineHeight = 22.sp,
            )
        }
        if (!compactHeight) {
            Spacer(Modifier.height(2.dp))
            Text(
                stringResource(R.string.emby_login_privacy_note),
                color = theme.muted.copy(alpha = 0.78f),
                fontSize = 13.sp,
                lineHeight = 19.sp,
            )
        }
    }
}

@Composable
private fun LoginCompactHeader(host: String, port: String, useHttps: Boolean, path: String) {
    val theme = HeyingTheme.colors
    Row(
        Modifier.fillMaxWidth().padding(bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        LoginBrandMark(size = 46.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    stringResource(R.string.app_name),
                    color = theme.onBackground,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
                Text(
                    stringResource(R.string.tv_connect),
                    color = theme.muted,
                    fontSize = 16.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (host.isNotBlank()) {
                Text(
                    loginTargetPreview(host, port, useHttps, path),
                    color = theme.primary,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun LoginHttpsToggle(
    useHttps: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val input = LocalTvInput.current
    val theme = HeyingTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val pressed by interaction.collectIsPressedAsState()
    val lit = focused && input.remote

    val label = stringResource(R.string.emby_https_label)
    val stateText = stringResource(if (useHttps) R.string.emby_https_on else R.string.emby_https_off)

    val container = when {
        lit -> theme.focusIvory
        useHttps -> theme.primary.copy(alpha = 0.14f)
        else -> theme.panelSurface
    }
    val border = when {
        lit -> Color.Transparent
        useHttps -> theme.primary.copy(alpha = 0.42f)
        else -> theme.panelBorder
    }
    val foreground = when {
        lit -> theme.focusInk
        useHttps -> theme.primary
        else -> theme.onSurface.copy(alpha = 0.86f)
    }
    val trackColor = when {
        lit && useHttps -> theme.railActiveBar
        lit -> theme.focusInkMuted.copy(alpha = 0.30f)
        useHttps -> theme.primary
        else -> theme.muted.copy(alpha = 0.30f)
    }
    val thumbColor = when {
        lit -> Color.White
        useHttps -> theme.onPrimary
        else -> theme.onSurface.copy(alpha = 0.85f)
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            label,
            fontSize = 14.sp,
            color = if (lit) theme.primary else theme.muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Row(
            modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .graphicsLayer { alpha = if (pressed) 0.72f else 1f }
                .clip(FieldShape)
                .background(container)
                .then(if (border != Color.Transparent) Modifier.border(1.dp, border, FieldShape) else Modifier)
                .semantics {
                    contentDescription = label
                    stateDescription = stateText
                    selected = useHttps
                }
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    role = Role.Switch,
                    onClick = onToggle,
                )
                .padding(horizontal = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                stringResource(R.string.emby_https),
                color = foreground,
                fontSize = 16.sp,
                fontWeight = if (lit || useHttps) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
            )
            Box(
                Modifier
                    .width(34.dp)
                    .height(20.dp)
                    .clip(CircleShape)
                    .background(trackColor)
                    .padding(3.dp),
                contentAlignment = if (useHttps) Alignment.CenterEnd else Alignment.CenterStart,
            ) {
                Box(Modifier.size(14.dp).clip(CircleShape).background(thumbColor))
            }
        }
    }
}

@Composable
private fun LoginPathToggle(
    path: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val input = LocalTvInput.current
    val theme = HeyingTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val pressed by interaction.collectIsPressedAsState()
    val lit = focused && input.remote

    val normalizedPath = remember(path) { normalizedProxyDisplay(path) }
    val configured = normalizedPath.isNotEmpty()
    val label = stringResource(R.string.emby_proxy_path)
    val summary = if (configured) {
        stringResource(R.string.emby_proxy_configured, normalizedPath)
    } else {
        stringResource(R.string.emby_proxy_unconfigured)
    }

    val container = when {
        lit -> theme.focusIvory
        configured || expanded -> theme.primary.copy(alpha = 0.14f)
        else -> theme.panelSurface
    }
    val border = when {
        lit -> Color.Transparent
        configured || expanded -> theme.primary.copy(alpha = 0.42f)
        else -> theme.panelBorder
    }
    val foreground = when {
        lit -> theme.focusInk
        configured || expanded -> theme.primary
        else -> theme.muted
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            label,
            fontSize = 14.sp,
            color = if (lit || expanded) theme.primary else theme.muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Row(
            modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .graphicsLayer { alpha = if (pressed) 0.72f else 1f }
                .clip(FieldShape)
                .background(container)
                .then(if (border != Color.Transparent) Modifier.border(1.dp, border, FieldShape) else Modifier)
                .semantics {
                    contentDescription = label
                    stateDescription = summary
                }
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    role = Role.Button,
                    onClick = onToggle,
                )
                .padding(horizontal = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (configured) {
                Box(
                    Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(if (lit) theme.railActiveBar else theme.primary),
                )
            }
            Text(
                summary,
                Modifier.weight(1f),
                color = foreground,
                fontSize = 15.sp,
                fontWeight = if (lit || configured) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(
                if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                contentDescription = null,
                Modifier.size(20.dp),
                tint = foreground,
            )
        }
    }
}

@Composable
private fun LoginProtocolNotice(useHttps: Boolean) {
    val theme = HeyingTheme.colors
    val tint = if (useHttps) theme.primary else theme.ratingRibbonText
    val textColor = if (useHttps) theme.muted else theme.ratingRibbonText
    Row(
        Modifier.fillMaxWidth().padding(top = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            if (useHttps) Icons.Default.Lock else Icons.Default.Warning,
            contentDescription = null,
            Modifier.size(16.dp),
            tint = tint,
        )
        Text(
            stringResource(if (useHttps) R.string.emby_https_notice else R.string.emby_http_notice),
            color = textColor,
            fontSize = 14.sp,
            lineHeight = 19.sp,
        )
    }
}

@Composable
private fun LoginErrorCallout(message: String) {
    val theme = HeyingTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .clip(FieldShape)
            .background(theme.dangerFill)
            .border(1.dp, theme.error.copy(alpha = 0.45f), FieldShape)
            .padding(horizontal = 14.dp, vertical = 11.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            Icons.Default.Warning,
            contentDescription = null,
            Modifier.size(18.dp),
            tint = theme.error,
        )
        Text(
            message,
            color = theme.error,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            lineHeight = 21.sp,
        )
    }
}

@Composable
private fun LoginSubmitButton(
    busy: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val input = LocalTvInput.current
    val theme = HeyingTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val pressed by interaction.collectIsPressedAsState()
    val lit = focused && input.remote

    val background = when {
        lit -> theme.focusIvory
        busy -> theme.controlSurface
        else -> theme.primary
    }
    val foreground = when {
        lit -> theme.focusInk
        busy -> theme.onSurface
        else -> theme.onPrimary
    }
    val border = if (!lit && busy) theme.panelBorder else Color.Transparent

    Box(
        modifier
            .heightIn(min = 50.dp)
            .graphicsLayer {
                val scale = if (lit) 1.015f else 1f
                scaleX = scale
                scaleY = scale
                alpha = if (pressed && !busy) 0.72f else 1f
            }
            .clip(FieldShape)
            .background(background)
            .then(if (border != Color.Transparent) Modifier.border(1.dp, border, FieldShape) else Modifier)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = { if (!busy) onClick() },
            )
            .padding(horizontal = 20.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (busy) {
            val pulse = rememberLoadingPulse()
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                repeat(3) { index ->
                    Box(
                        Modifier.size(6.dp).drawBehind {
                            val value = pulse.value
                            val opacity = when (index) {
                                0 -> value
                                1 -> (1.36f - value).coerceIn(0.35f, 1f)
                                else -> (value * 0.85f).coerceIn(0.30f, 0.95f)
                            }
                            drawCircle(if (lit) theme.focusInk else theme.primary, alpha = opacity)
                        }
                    )
                }
                Spacer(Modifier.width(2.dp))
                Text(
                    stringResource(R.string.emby_connecting),
                    color = foreground,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
        } else {
            Text(
                stringResource(R.string.emby_login),
                color = foreground,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
    }
}

private fun normalizedProxyDisplay(path: String): String {
    val trimmed = path.trim().removePrefix("/")
    return if (trimmed.isEmpty()) "" else "/$trimmed"
}

private fun loginTargetPreview(host: String, port: String, useHttps: Boolean, path: String): String {
    val trimmedHost = host.trim()
    val authority = when {
        trimmedHost.startsWith('[') && trimmedHost.endsWith(']') -> trimmedHost
        ':' in trimmedHost && trimmedHost.indexOf(':') != trimmedHost.lastIndexOf(':') -> "[$trimmedHost]"
        else -> trimmedHost
    }
    val scheme = if (useHttps) "https" else "http"
    val effectivePort = port.trim().ifEmpty { if (useHttps) "443" else "8096" }
    val normalizedPath = normalizedProxyDisplay(path)
    return "$scheme://$authority:$effectivePort$normalizedPath"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RemoteTextField(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    hint: String? = null,
    type: KeyboardType = KeyboardType.Text,
    action: ImeAction,
    editing: Boolean,
    onEdit: () -> Unit,
    onLeave: () -> Unit,
    onSubmit: () -> Unit,
    loginStyle: Boolean = false,
    maskPassword: Boolean = true,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val input = LocalTvInput.current
    val edit = rememberUpdatedState(onEdit)
    var focused by remember { mutableStateOf(false) }
    var sawIme by remember { mutableStateOf(false) }
    val ime = if (loginStyle) WindowInsets.isImeVisible else WindowInsets.ime.getBottom(LocalDensity.current) > 0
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
    val theme = HeyingTheme.colors
    val highlight = focused && input.remote
    val shape = if (loginStyle) FieldShape else RoundedCornerShape(7.dp)
    val activeBorder = if (loginStyle) {
        when {
            highlight -> theme.primary
            editing -> theme.primary.copy(alpha = 0.78f)
            else -> theme.panelBorder
        }
    } else {
        if (highlight) theme.primary else theme.muted.copy(alpha = 0.36f)
    }
    val borderWidth = if (loginStyle) {
        when {
            highlight -> 2.dp
            editing -> 1.5.dp
            else -> 1.dp
        }
    } else {
        if (highlight) 2.dp else 1.dp
    }
    val surface = if (loginStyle) {
        when {
            highlight -> theme.focusFill
            editing -> theme.controlSurface
            else -> theme.panelSurface
        }
    } else {
        if (highlight) theme.controlSurface else theme.panelSurface
    }
    Column(verticalArrangement = Arrangement.spacedBy(if (loginStyle) 4.dp else 3.dp)) {
        if (loginStyle) {
            Text(
                label,
                fontSize = 14.sp,
                color = if (highlight || editing) theme.primary else theme.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        } else {
            Text(label, fontSize = 14.sp, color = theme.muted)
        }
        BasicTextField(
            value = value,
            onValueChange = onChange,
            modifier = modifier
                .fillMaxWidth()
                .onFocusChanged {
                    if (focused && !it.isFocused && editing) onLeave()
                    focused = it.isFocused
                }
                .onPreviewKeyEvent { event ->
                    if (event.confirmation) {
                        if (event.type == KeyEventType.KeyUp) {
                            if (editing) keyboard?.show() else onEdit()
                        }
                        true
                    } else if (event.direction && (!editing || event.key == Key.DirectionUp || event.key == Key.DirectionDown)) {
                        if (event.type == KeyEventType.KeyDown) focusManager.moveFocus(
                            when (event.key) {
                                Key.DirectionUp -> FocusDirection.Up
                                Key.DirectionDown -> FocusDirection.Down
                                Key.DirectionLeft -> FocusDirection.Left
                                else -> FocusDirection.Right
                            }
                        )
                        true
                    } else false
                }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        edit.value()
                    }
                }
                .semantics { contentDescription = label }
                .then(if (loginStyle) Modifier.clip(shape) else Modifier)
                .background(surface, shape)
                .border(borderWidth, activeBorder, shape),
            singleLine = true,
            readOnly = !editing,
            textStyle = TextStyle(color = theme.onSurface, fontSize = if (loginStyle) 16.sp else 17.sp),
            cursorBrush = SolidColor(theme.primary),
            visualTransformation = if (type == KeyboardType.Password && maskPassword) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(keyboardType = type, imeAction = action, autoCorrectEnabled = false),
            keyboardActions = KeyboardActions(onNext = { onSubmit() }, onDone = { onSubmit() }, onSearch = { onSubmit() }),
            decorationBox = { field ->
                Box(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .padding(horizontal = if (loginStyle) 14.dp else 13.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (value.isEmpty() && hint != null) {
                        if (loginStyle) {
                            Text(
                                hint,
                                color = theme.muted.copy(alpha = 0.62f),
                                fontSize = 16.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        } else {
                            Text(hint, color = theme.muted)
                        }
                    }
                    field()
                }
            },
        )
    }
}
