package com.mccray.heyingtv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
            Box(Modifier.fillMaxSize().background(palette.background).observeInput(input)) {
                val client = model.client
                val route = model.route
                val run = model.playback
                val canFocus = model.prompt == null
                val ime = WindowInsets.ime.getBottom(LocalDensity.current) > 0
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
                        if (run != null) {
                            PlaybackSurface(client, run, model, resumed, windowFocused)
                        } else {
                            BackHandler(enabled = route !is EmbyRoute.Home && canFocus && !ime, onBack = back)
                            pages.SaveableStateProvider(route.key) {
                                when (route) {
                                    is EmbyRoute.Home -> HomeScreen(client, route, model, canFocus,
                                        canFocus && !exitRequested && resumed && windowFocused && !ime)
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

@Composable
private fun ExitPrompt(onCancel: () -> Unit, onConfirm: () -> Unit) {
    Panel(onCancel) {
        val focus = rememberTvFocus()
        val confirm = control("exit", "confirm")
        Text(stringResource(R.string.emby_exit_title), fontSize = 23.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Action(stringResource(R.string.emby_cancel), onCancel)
            Action(stringResource(R.string.emby_exit_confirm), onConfirm, Modifier.anchor(focus, confirm), primary = true)
        }
        LaunchedEffect(Unit) { focus.request(confirm) }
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
