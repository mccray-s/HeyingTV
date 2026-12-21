package com.mccray.heyingtv.ui

import android.os.SystemClock
import android.view.KeyEvent as AndroidKey
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.mccray.heyingtv.EmbyRoute
import com.mccray.heyingtv.EmbyViewModel
import com.mccray.heyingtv.PlaybackPrompt
import com.mccray.heyingtv.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

// TV's default pivot scrolls even fully visible controls; keep headers and artwork in view.
@OptIn(ExperimentalFoundationApi::class)
private object EdgeReveal : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = when {
        offset >= 0f && offset + size <= containerSize -> 0f
        offset < 0f && offset + size > containerSize -> 0f
        offset < 0f -> offset
        else -> offset + size - containerSize
    }
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
internal fun TvApp(model: EmbyViewModel, onExit: () -> Unit) {
    val input = remember { TvInput() }
    var exitRequested by rememberSaveable { mutableStateOf(false) }
    val palette = remember(model.appearance.theme) { tvThemePalette(model.appearance.theme) }
    val resumed = LocalLifecycleOwner.current.lifecycle.currentStateAsState().value == Lifecycle.State.RESUMED
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    ObserveKeyboardMode(input)
    LaunchedEffect(resumed, windowFocused) { if (!resumed || !windowFocused) input.reset() }
    MaterialTheme(colorScheme = palette.colorScheme) {
        CompositionLocalProvider(
            LocalTvTheme provides palette,
            LocalContentColor provides palette.onBackground,
            LocalTvInput provides input,
            LocalBringIntoViewSpec provides EdgeReveal,
        ) {
            val client = model.client
            val route = model.route
            val run = model.playback
            val opening = model.openingPlayback
            val canFocus = model.prompt == null && opening == null
            val ime = WindowInsets.ime.getBottom(LocalDensity.current) > 0
            val homeInteractive = canFocus && !exitRequested && resumed && windowFocused && !ime
            val menuEnabled = client != null && route is EmbyRoute.Home && run == null && homeInteractive
            LaunchedEffect(menuEnabled) {
                if (menuEnabled) {
                    delay(3_000)
                    model.updates.check(automatic = true)
                }
            }
            val menuDownTime = remember(menuEnabled) { mutableStateOf<Long?>(null) }
            Box(Modifier.fillMaxSize().background(palette.background).observeInput(input)
                .onPreviewKeyEvent { event ->
                    val key = event.nativeKeyEvent
                    if (!menuEnabled || model.route !== route || key.keyCode != AndroidKey.KEYCODE_MENU)
                        return@onPreviewKeyEvent false
                    when (key.action) {
                        AndroidKey.ACTION_DOWN -> if (key.repeatCount == 0) menuDownTime.value = key.downTime
                        AndroidKey.ACTION_UP -> {
                            val pressedHere = menuDownTime.value == key.downTime
                            menuDownTime.value = null
                            if (pressedHere && !key.isCanceled) {
                                input.keyboardMode()
                                model.openSettings()
                            }
                        }
                        else -> return@onPreviewKeyEvent false
                    }
                    true
                }) {
                BackHandler(enabled = canFocus && !exitRequested && !ime && run == null &&
                    (client == null || route is EmbyRoute.Home)) {
                    exitRequested = true
                }
                if (client == null) {
                    ConnectionScreen(model)
                } else key(client) {
                    val pages = rememberSaveableStateHolder()
                    val back: () -> Unit = { model.back()?.let { pages.removeState(it) } }
                    ArtworkScope(client) {
                        // 连接页与播放器共用同一次遥控手势，换集和取消后不继承。
                        val playbackItemId = run?.stream?.item?.id ?: opening?.id
                        val startupMs = remember(playbackItemId) { SystemClock.uptimeMillis() }
                        val seekPreview = remember(playbackItemId) {
                            PlaybackSeekPreview(touchStartMs = if (!input.remote) SystemClock.uptimeMillis() else null)
                        }
                        PlaybackSeekClock(seekPreview)
                        if (run != null) {
                            PlaybackSurface(client, run, model, resumed, windowFocused, seekPreview, startupMs)
                        } else if (opening != null) {
                            PlaybackOpeningScreen(opening, seekPreview, model.playbackSettings.value.seekStepSeconds, startupMs,
                                interactive = resumed && windowFocused,
                                onCancel = model::cancelOpeningPlayback)
                        } else {
                            BackHandler(enabled = route !is EmbyRoute.Home && canFocus && !ime, onBack = back)
                            pages.SaveableStateProvider(route.key) {
                                when (route) {
                                    is EmbyRoute.Home -> HomeScreen(client, route, model, canFocus, homeInteractive)
                                    is EmbyRoute.Browse -> BrowseScreen(client, route, model, canFocus, back)
                                    is EmbyRoute.Details -> DetailsScreen(client, route, model, canFocus, back)
                                    is EmbyRoute.Settings -> SettingsScreen(client, model, back)
                                }
                            }
                        }
                        model.prompt?.let { TranscodePrompt(it, model) }
                    }
                }
                if (exitRequested) ExitPrompt(onCancel = { exitRequested = false }, onConfirm = onExit)
            }
        }
    }
}

private val ExitDialogShape = RoundedCornerShape(18.dp)
private val ExitLogoShape = RoundedCornerShape(14.dp)

@Composable
private fun ExitPrompt(onCancel: () -> Unit, onConfirm: () -> Unit) {
    val input = LocalTvInput.current
    val theme = HeyingTheme.colors
    Dialog(
        onDismissRequest = onCancel,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = true),
    ) {
        val focus = rememberTvFocus()
        val window = LocalWindowInfo.current
        val cancel = control("exit", "cancel")
        val confirm = control("exit", "confirm")
        Column(
            Modifier
                .observeInput(input)
                .width(356.dp)
                .clip(ExitDialogShape)
                .background(theme.panelSurface)
                .drawWithCache {
                    val glow = Brush.radialGradient(
                        colors = listOf(
                            theme.ambientPrimary.copy(alpha = 0.14f),
                            theme.ambientStage.copy(alpha = 0.09f),
                            Color.Transparent,
                        ),
                        center = Offset(size.width * 0.5f, 0f),
                        radius = size.width * 0.78f,
                    )
                    onDrawBehind { drawRect(glow) }
                }
                .border(1.dp, theme.panelBorder, ExitDialogShape)
                .padding(horizontal = 24.dp, vertical = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                Modifier
                    .size(52.dp)
                    .clip(ExitLogoShape)
                    .background(theme.controlSurface.copy(alpha = 0.86f))
                    .border(1.dp, theme.panelBorder, ExitLogoShape),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    painterResource(R.drawable.ic_launcher_foreground),
                    contentDescription = null,
                    Modifier.fillMaxSize().graphicsLayer { scaleX = 1.48f; scaleY = 1.48f },
                    contentScale = ContentScale.Fit,
                )
            }
            Spacer(Modifier.height(14.dp))
            Text(
                stringResource(R.string.emby_exit_title),
                color = theme.onSurface,
                fontSize = 21.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(18.dp))
            Box(Modifier.fillMaxWidth().height(1.dp).background(theme.hairline))
            Spacer(Modifier.height(18.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ExitPromptAction(
                    label = stringResource(R.string.emby_cancel),
                    onClick = onCancel,
                    modifier = Modifier
                        .weight(1f)
                        .anchor(focus, cancel)
                        .focusProperties {
                            left = FocusRequester.Cancel
                            right = focus.requester(confirm) ?: FocusRequester.Default
                            up = FocusRequester.Cancel
                            down = FocusRequester.Cancel
                        },
                )
                ExitPromptAction(
                    label = stringResource(R.string.emby_exit_confirm),
                    onClick = onConfirm,
                    primary = true,
                    modifier = Modifier
                        .weight(1f)
                        .anchor(focus, confirm)
                        .focusProperties {
                            left = focus.requester(cancel) ?: FocusRequester.Default
                            right = FocusRequester.Cancel
                            up = FocusRequester.Cancel
                            down = FocusRequester.Cancel
                        },
                )
            }
        }
        LaunchedEffect(window) {
            snapshotFlow { window.isWindowFocused }.first { it }
            focus.request(confirm)
        }
    }
}

@Composable
private fun ExitPromptAction(label: String, onClick: () -> Unit, modifier: Modifier, primary: Boolean = false) {
    TvTarget(onClick, modifier, primary = primary, scaleOnFocus = false,
        containerColor = HeyingTheme.colors.controlSurface) {
        Text(label, fontSize = 15.sp, fontWeight = if (primary) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun TranscodePrompt(prompt: PlaybackPrompt, model: EmbyViewModel) {
    val theme = HeyingTheme.colors
    Panel(model::dismissPrompt) {
        val focus = rememberTvFocus()
        val cancel = control("transcode", "cancel")
        Text(stringResource(R.string.emby_transcode_title), fontSize = 23.sp)
        Text(prompt.reason ?: stringResource(R.string.emby_transcode_reason))
        Text(stringResource(R.string.emby_transcode_notice), color = theme.muted)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Action(stringResource(R.string.emby_cancel), model::dismissPrompt, Modifier.anchor(focus, cancel))
            Action(stringResource(R.string.emby_transcode_allow), { model.confirmTranscode(prompt) })
        }
        LaunchedEffect(prompt) { focus.request(cancel) }
    }
}
