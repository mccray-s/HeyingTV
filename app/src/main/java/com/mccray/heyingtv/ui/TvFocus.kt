package com.mccray.heyingtv.ui

import android.view.KeyEvent as AndroidKey
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull

internal data class FocusAnchor(
    val sectionId: String,
    val itemId: String? = null,
    val controlId: String,
    val previousIndex: Int = 0,
) {
    val identity get() = FocusIdentity(sectionId, itemId, controlId)
}

internal data class FocusIdentity(val sectionId: String, val itemId: String?, val controlId: String)
internal fun control(section: String, name: String) = FocusAnchor(section, controlId = name)
internal fun mediaAnchor(section: String, id: String, index: Int) = FocusAnchor(section, id, "item", index)
internal fun nearestIndex(ids: List<String>, anchor: FocusAnchor): Int? = if (ids.isEmpty()) null else
    ids.indexOf(anchor.itemId).takeIf { it >= 0 } ?: anchor.previousIndex.coerceIn(ids.indices)

internal class TvInput {
    var remote by mutableStateOf(true)
        private set
    var touched by mutableStateOf(false)
        private set
    var held by mutableStateOf(false)
        private set
    var activity by mutableIntStateOf(0)
        private set
    var remoteResumed by mutableIntStateOf(0)
        private set
    private val down = mutableSetOf<Int>()
    private var resumeKey: Int? = null
    var preserveAnchor = false
        private set

    fun key(event: AndroidKey): Boolean {
        val code = event.keyCode
        val direction = code in AndroidKey.KEYCODE_DPAD_UP..AndroidKey.KEYCODE_DPAD_RIGHT
        if (!direction && !code.isConfirmKey()) return false
        when (event.action) {
            AndroidKey.ACTION_UP -> down.remove(code)
            AndroidKey.ACTION_DOWN -> down.add(code)
            else -> return false
        }
        held = down.isNotEmpty()
        activity++
        if (!remote && event.action == AndroidKey.ACTION_DOWN) {
            keyboardMode()
            if (direction) resumeKey = code
        }
        if (resumeKey != code) return false
        if (event.action == AndroidKey.ACTION_UP) resumeKey = null
        return true
    }

    fun keyboardMode() {
        if (!remote) {
            remote = true
            remoteResumed++
        }
    }

    fun restored() { preserveAnchor = false }

    fun pointer(pressed: Boolean, started: Boolean) {
        if (started) {
            remote = false
            preserveAnchor = true
        }
        if (started || pressed != touched) activity++
        touched = pressed
    }

    fun reset() {
        down.clear()
        resumeKey = null
        held = false
        touched = false
        activity++
    }
}

internal val KeyEvent.direction get() = key in directionKeys
internal val KeyEvent.confirmation get() = nativeKeyEvent.keyCode.isConfirmKey()
private fun Int.isConfirmKey() = when (this) {
    AndroidKey.KEYCODE_DPAD_CENTER, AndroidKey.KEYCODE_ENTER, AndroidKey.KEYCODE_NUMPAD_ENTER,
    AndroidKey.KEYCODE_BUTTON_A, AndroidKey.KEYCODE_SPACE -> true
    else -> false
}
private val directionKeys = setOf(Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight)

internal val LocalTvInput = staticCompositionLocalOf<TvInput> { error("TV input scope required") }

internal fun Modifier.observeInput(input: TvInput): Modifier =
    onPreviewKeyEvent { input.key(it.nativeKeyEvent) }.pointerInput(input) {
    awaitPointerEventScope {
        try {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                input.pointer(event.changes.any { it.pressed }, event.changes.any { it.pressed && !it.previousPressed })
            }
        } finally {
            input.pointer(pressed = false, started = false)
        }
    }
}

/** One registry per visible route or window. Measurements, not timing, gate lazy focus restoration. */
internal class TvFocus(private val rememberAnchor: (FocusAnchor) -> Unit) {
    // Lazy cards register on the UI thread. Only a pending restoration observes changes.
    private val targets = mutableMapOf<FocusIdentity, FocusRequester>()
    private val registrations = MutableStateFlow(0)
    private var waiting = 0
    private var current: FocusIdentity? = null

    fun attach(anchor: FocusAnchor, requester: FocusRequester) {
        targets[anchor.identity] = requester
        if (waiting > 0) registrations.value++
    }
    fun detach(anchor: FocusAnchor, requester: FocusRequester) {
        if (targets[anchor.identity] === requester) targets.remove(anchor.identity)
    }
    fun focused(anchor: FocusAnchor) {
        current = anchor.identity
        rememberAnchor(anchor)
    }
    fun unfocused(anchor: FocusAnchor) { if (current == anchor.identity) current = null }
    fun requester(anchor: FocusAnchor): FocusRequester? = targets[anchor.identity]
    suspend fun request(anchor: FocusAnchor) {
        val key = anchor.identity
        val target = targets[key] ?: run {
            waiting++
            try {
                registrations.mapNotNull { targets[key] }.first()
            } finally {
                waiting--
            }
        }
        if (current != key) target.requestFocus()
    }
}

@Composable
internal fun rememberTvFocus(onAnchor: (FocusAnchor) -> Unit = {}): TvFocus {
    val input = LocalTvInput.current
    val current = androidx.compose.runtime.rememberUpdatedState(onAnchor)
    return remember(input) { TvFocus { if (input.remote && !input.preserveAnchor) current.value(it) } }
}

@Composable
internal fun Modifier.anchor(focus: TvFocus, anchor: FocusAnchor): Modifier {
    val requester = remember(focus, anchor.identity) { FocusRequester() }
    DisposableEffect(focus, anchor.identity, requester) {
        focus.attach(anchor, requester)
        onDispose { focus.detach(anchor, requester) }
    }
    return focusRequester(requester).onFocusChanged { if (it.isFocused) focus.focused(anchor) else focus.unfocused(anchor) }
}

@Composable
internal fun RestoreTvFocus(focus: TvFocus, enabled: Boolean, revision: Any? = Unit, resolve: suspend () -> FocusAnchor) {
    val input = LocalTvInput.current
    val mode = LocalInputModeManager.current
    LaunchedEffect(focus, enabled, revision, input.remoteResumed) {
        if (enabled && input.remote) {
            if (input.preserveAnchor) snapshotFlow { mode.inputMode }.first { it == InputMode.Keyboard }
            val anchor = resolve()
            input.restored()
            focus.request(anchor)
        }
    }
}

@Composable
internal fun ObserveKeyboardMode(input: TvInput) {
    val mode = LocalInputModeManager.current
    LaunchedEffect(mode, input) {
        snapshotFlow { mode.inputMode }.collect { if (it == InputMode.Keyboard) input.keyboardMode() }
    }
}

internal suspend fun LazyListState.reveal(index: Int) {
    snapshotFlow { layoutInfo.totalItemsCount }.first { it > index }
    if (layoutInfo.visibleItemsInfo.none { it.index == index }) scrollToItem(index)
    snapshotFlow { layoutInfo.visibleItemsInfo.any { it.index == index } }.first { it }
}

internal suspend fun LazyGridState.reveal(index: Int) {
    snapshotFlow { layoutInfo.totalItemsCount }.first { it > index }
    if (layoutInfo.visibleItemsInfo.none { it.index == index }) scrollToItem(index)
    snapshotFlow { layoutInfo.visibleItemsInfo.any { it.index == index } }.first { it }
}

internal fun Modifier.horizontalBoundary(first: Boolean, last: Boolean): Modifier = onPreviewKeyEvent {
    (first && it.key == Key.DirectionLeft) || (last && it.key == Key.DirectionRight)
}

internal fun Modifier.upTo(request: () -> Boolean): Modifier = onPreviewKeyEvent {
    it.key == Key.DirectionUp && (it.type == KeyEventType.KeyUp || request())
}
