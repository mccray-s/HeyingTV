package com.mccray.heyingtv.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.mccray.heyingtv.PhoneSetupForm
import com.mccray.heyingtv.PhoneSetupResult
import com.mccray.heyingtv.PhoneSetupSession
import com.mccray.heyingtv.PhoneSetupUiState
import com.mccray.heyingtv.R
import kotlinx.coroutines.flow.first

private val PhoneSetupDialogShape = RoundedCornerShape(18.dp)
private val PhoneSetupButtonShape = RoundedCornerShape(10.dp)

@Composable
internal fun LoginPhoneSetupButton(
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

    val background = if (lit) theme.focusIvory else theme.controlSurface
    val foreground = when {
        lit -> theme.focusInk
        busy -> theme.muted
        else -> theme.onSurface
    }
    val border = if (lit) Color.Transparent else theme.panelBorder

    Box(
        modifier
            .heightIn(min = 50.dp)
            .graphicsLayer {
                val scale = if (lit) 1.015f else 1f
                scaleX = scale
                scaleY = scale
                alpha = when {
                    pressed && !busy -> 0.72f
                    busy -> 0.55f
                    else -> 1f
                }
            }
            .clip(PhoneSetupButtonShape)
            .background(background)
            .then(if (border != Color.Transparent) Modifier.border(1.dp, border, PhoneSetupButtonShape) else Modifier)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = { if (!busy) onClick() },
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            stringResource(R.string.emby_phone_setup_action),
            color = foreground,
            fontSize = 15.sp,
            fontWeight = if (lit) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun <T : Any> PhoneSetupDraftAction(
    form: PhoneSetupForm<T>,
    enabled: Boolean = true,
    onOpen: () -> Unit,
    onFill: (T) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val session = remember(context, scope, form) { PhoneSetupSession(context, scope, form) }
    val fill by rememberUpdatedState(onFill)
    val focus = remember { FocusRequester() }
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val remote = LocalTvInput.current.remote
    var restoreFocus by remember { mutableStateOf(false) }
    LaunchedEffect(lifecycle) {
        if (!lifecycle.isAtLeast(Lifecycle.State.STARTED)) session.close()
    }
    LaunchedEffect(session.state, windowFocused) {
        if (session.state == PhoneSetupUiState.Closed && windowFocused && restoreFocus) {
            withFrameNanos { }
            if (remote) focus.requestFocus()
            restoreFocus = false
        }
    }
    fun open() {
        onOpen()
        restoreFocus = true
        session.open { fields ->
            fill(fields)
            PhoneSetupResult.Accepted("内容已回填到电视，请检查后保存。")
        }
    }
    SettingsActionButton(
        label = stringResource(R.string.phone_setup_fill),
        onClick = ::open,
        modifier = Modifier.focusRequester(focus),
        enabled = enabled,
    )
    PhoneSetupDialog(
        state = session.state,
        onRetry = ::open,
        onClose = session::close,
        title = R.string.phone_setup_fill,
        guide = R.string.phone_setup_fill_guide,
    )
}

@Composable
internal fun PhoneSetupDialog(
    state: PhoneSetupUiState,
    onRetry: () -> Unit,
    onClose: () -> Unit,
    title: Int = R.string.emby_phone_setup_title,
    guide: Int = R.string.emby_phone_setup_guide,
) {
    if (state is PhoneSetupUiState.Closed) return
    val input = LocalTvInput.current
    val theme = HeyingTheme.colors

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = true),
    ) {
        val focus = rememberTvFocus()
        val window = LocalWindowInfo.current
        val closeAnchor = remember { control("phone-setup", "close") }
        val retryAnchor = remember { control("phone-setup", "retry") }
        fun req(anchor: FocusAnchor): FocusRequester = focus.requester(anchor) ?: FocusRequester.Default

        BoxWithConstraints(
            Modifier.padding(horizontal = 24.dp, vertical = 20.dp),
            contentAlignment = Alignment.Center,
        ) {
            val wideReady = maxWidth >= 560.dp && maxHeight >= 340.dp
            val dialogMaxWidth = when (state) {
                is PhoneSetupUiState.Ready -> if (wideReady) 620.dp else 420.dp
                else -> 420.dp
            }
            val qrSize = if (wideReady) 204.dp else 176.dp

            Column(
                Modifier
                    .observeInput(input)
                    .widthIn(max = dialogMaxWidth)
                    .fillMaxWidth()
                    .clip(PhoneSetupDialogShape)
                    .background(theme.panelSurface)
                    .drawWithCache {
                        val glow = Brush.radialGradient(
                            colors = listOf(
                                theme.ambientPrimary.copy(alpha = 0.13f),
                                theme.ambientStage.copy(alpha = 0.08f),
                                Color.Transparent,
                            ),
                            center = Offset(size.width * 0.35f, 0f),
                            radius = size.width * 0.85f,
                        )
                        onDrawBehind { drawRect(glow) }
                    }
                    .border(1.dp, theme.panelBorder, PhoneSetupDialogShape)
                    .padding(horizontal = 26.dp, vertical = 24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                when (state) {
                    PhoneSetupUiState.Closed -> Unit
                    PhoneSetupUiState.Starting -> {
                        Text(
                            stringResource(title),
                            color = theme.onSurface,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        TvLoadingInline(stringResource(R.string.emby_phone_setup_starting))
                        Text(
                            stringResource(R.string.emby_phone_setup_lan_hint),
                            color = theme.muted,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                        )
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            SettingsActionButton(
                                label = stringResource(R.string.emby_cancel),
                                onClick = onClose,
                                modifier = Modifier
                                    .anchor(focus, closeAnchor)
                                    .focusProperties {
                                        up = FocusRequester.Cancel
                                        down = FocusRequester.Cancel
                                        left = FocusRequester.Cancel
                                        right = FocusRequester.Cancel
                                    },
                                tone = SettingsButtonTone.Neutral,
                            )
                        }
                    }

                    is PhoneSetupUiState.Ready -> {
                        val qrBitmap = remember(state.qr) { state.qr.asImageBitmap() }
                        val refreshBtnModifier = Modifier
                            .anchor(focus, retryAnchor)
                            .focusProperties {
                                up = FocusRequester.Cancel
                                down = FocusRequester.Cancel
                                left = FocusRequester.Cancel
                                right = req(closeAnchor)
                            }
                        val closeBtnModifier = Modifier
                            .anchor(focus, closeAnchor)
                            .focusProperties {
                                up = FocusRequester.Cancel
                                down = FocusRequester.Cancel
                                left = req(retryAnchor)
                                right = FocusRequester.Cancel
                            }

                        if (wideReady) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(26.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                PhoneSetupQrBox(qrBitmap = qrBitmap, size = qrSize)
                                Column(
                                    Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Text(
                                        stringResource(title),
                                        color = theme.onSurface,
                                        fontSize = 22.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Text(
                                        stringResource(guide),
                                        color = theme.onSurface.copy(alpha = 0.84f),
                                        fontSize = 15.sp,
                                        lineHeight = 22.sp,
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    PhoneSetupHintLine(stringResource(R.string.emby_phone_setup_lan_hint))
                                    PhoneSetupHintLine(stringResource(R.string.emby_phone_setup_expire_hint))
                                    Spacer(Modifier.height(6.dp))
                                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                        SettingsActionButton(
                                            label = stringResource(R.string.emby_phone_setup_refresh),
                                            onClick = onRetry,
                                            modifier = refreshBtnModifier,
                                            tone = SettingsButtonTone.Neutral,
                                        )
                                        SettingsActionButton(
                                            label = stringResource(R.string.emby_phone_setup_close),
                                            onClick = onClose,
                                            modifier = closeBtnModifier,
                                            tone = SettingsButtonTone.Primary,
                                        )
                                    }
                                }
                            }
                        } else {
                            Column(
                                Modifier.fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Text(
                                    stringResource(title),
                                    color = theme.onSurface,
                                    fontSize = 21.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                PhoneSetupQrBox(qrBitmap = qrBitmap, size = qrSize)
                                Text(
                                    stringResource(guide),
                                    color = theme.onSurface.copy(alpha = 0.84f),
                                    fontSize = 14.sp,
                                    lineHeight = 20.sp,
                                )
                                Column(
                                    Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    PhoneSetupHintLine(stringResource(R.string.emby_phone_setup_lan_hint))
                                    PhoneSetupHintLine(stringResource(R.string.emby_phone_setup_expire_hint))
                                }
                                Row(
                                    Modifier.fillMaxWidth().padding(top = 4.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
                                ) {
                                    SettingsActionButton(
                                        label = stringResource(R.string.emby_phone_setup_refresh),
                                        onClick = onRetry,
                                        modifier = refreshBtnModifier,
                                        tone = SettingsButtonTone.Neutral,
                                    )
                                    SettingsActionButton(
                                        label = stringResource(R.string.emby_phone_setup_close),
                                        onClick = onClose,
                                        modifier = closeBtnModifier,
                                        tone = SettingsButtonTone.Primary,
                                    )
                                }
                            }
                        }
                    }

                    is PhoneSetupUiState.Unavailable -> {
                        Text(
                            stringResource(R.string.emby_phone_setup_unavailable_title),
                            color = theme.onSurface,
                            fontSize = 21.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(PhoneSetupButtonShape)
                                .background(theme.dangerFill)
                                .border(1.dp, theme.error.copy(alpha = 0.42f), PhoneSetupButtonShape)
                                .padding(horizontal = 14.dp, vertical = 11.dp),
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
                                state.message,
                                color = theme.error,
                                fontSize = 15.sp,
                                lineHeight = 21.sp,
                            )
                        }
                        Row(
                            Modifier.fillMaxWidth().padding(top = 2.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
                        ) {
                            SettingsActionButton(
                                label = stringResource(R.string.emby_phone_setup_close),
                                onClick = onClose,
                                modifier = Modifier
                                    .anchor(focus, closeAnchor)
                                    .focusProperties {
                                        up = FocusRequester.Cancel
                                        down = FocusRequester.Cancel
                                        left = FocusRequester.Cancel
                                        right = req(retryAnchor)
                                    },
                                tone = SettingsButtonTone.Neutral,
                            )
                            SettingsActionButton(
                                label = stringResource(R.string.emby_retry),
                                onClick = onRetry,
                                modifier = Modifier
                                    .anchor(focus, retryAnchor)
                                    .focusProperties {
                                        up = FocusRequester.Cancel
                                        down = FocusRequester.Cancel
                                        left = req(closeAnchor)
                                        right = FocusRequester.Cancel
                                    },
                                tone = SettingsButtonTone.Primary,
                            )
                        }
                    }
                }
            }
        }

        LaunchedEffect(window, state::class) {
            snapshotFlow { window.isWindowFocused }.first { it }
            val target = when (state) {
                is PhoneSetupUiState.Unavailable -> retryAnchor
                else -> closeAnchor
            }
            focus.request(target)
        }
    }
}

@Composable
private fun PhoneSetupQrBox(qrBitmap: androidx.compose.ui.graphics.ImageBitmap, size: Dp) {
    // Pure white quiet zone with crisp unclipped corners for reliable phone scanning under dark themes.
    Box(
        Modifier
            .background(Color.White)
            .padding(16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            bitmap = qrBitmap,
            contentDescription = stringResource(R.string.emby_phone_setup_qr_desc),
            modifier = Modifier.size(size),
            contentScale = ContentScale.Fit,
            filterQuality = FilterQuality.None,
        )
    }
}

@Composable
private fun PhoneSetupHintLine(text: String) {
    val theme = HeyingTheme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(theme.primary.copy(alpha = 0.85f)))
        Text(
            text,
            color = theme.muted,
            fontSize = 14.sp,
            lineHeight = 20.sp,
        )
    }
}
