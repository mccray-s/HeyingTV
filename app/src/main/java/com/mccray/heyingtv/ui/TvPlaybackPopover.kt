package com.mccray.heyingtv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.tv.material3.Text
import com.mccray.heyingtv.PlaybackOption
import com.mccray.heyingtv.R

/** Composed directly inside the control's anchor Box; owns a separate modal focus window. */
@Composable
internal fun PlaybackPopover(
    title: String,
    options: List<PlaybackOption>,
    preferAbove: Boolean,
    busy: Boolean = false,
    notice: String? = null,
    emptyMessage: String? = null,
    preferredWidth: Dp = 320.dp,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
    footer: String? = null,
) {
    val gap = with(LocalDensity.current) { 8.dp.roundToPx() }
    val placement = remember(preferAbove, gap) { PlaybackPopoverPlacement(preferAbove, gap) }
    val close by rememberUpdatedState(onDismiss)
    var dismissed by remember { mutableStateOf(false) }
    val dismiss = { if (!dismissed) { dismissed = true; close() } }
    Popup(popupPositionProvider = placement, onDismissRequest = dismiss,
        properties = PopupProperties(focusable = true, dismissOnBackPress = true, dismissOnClickOutside = true)) {
        val input = LocalTvInput.current
        val focusManager = LocalFocusManager.current
        val closeFocus = remember { FocusRequester() }
        val requesters = remember { mutableMapOf<String, FocusRequester>() }
        var focusedRow by remember { mutableStateOf<String?>(null) }
        var initialized by remember { mutableStateOf(false) }
        val available = remember(options) { options.filter { it.enabled }.map { it.id } }
        val configuration = LocalConfiguration.current
        val width = preferredWidth.coerceAtMost((configuration.screenWidthDp.dp - 24.dp).coerceAtLeast(1.dp))
        val height = 360.dp.coerceAtMost((configuration.screenHeightDp.dp - 24.dp).coerceAtLeast(1.dp))
        Column(Modifier.width(width).heightIn(max = height).observeInput(input)
            .onKeyEvent {
                if (it.direction) {
                    if (it.type == KeyEventType.KeyDown) {
                        focusManager.moveFocus(when (it.key) {
                            Key.DirectionUp -> FocusDirection.Up
                            Key.DirectionDown -> FocusDirection.Down
                            Key.DirectionLeft -> FocusDirection.Left
                            else -> FocusDirection.Right
                        })
                    }
                    true
                } else it.confirmation
            }
            .clip(RoundedCornerShape(12.dp)).background(TvColors.surface.copy(alpha = .96f))
            .padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(title, fontSize = 20.sp, maxLines = 1, modifier = Modifier.weight(1f).padding(start = 8.dp))
                PlaybackIcon(rememberVectorPainter(Icons.Default.Close), stringResource(R.string.tv_playback_close),
                    dismiss, Modifier.focusRequester(closeFocus).onFocusChanged { if (it.isFocused) focusedRow = null })
            }
            Column(Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (options.isEmpty()) emptyMessage?.let {
                    Text(it, color = TvMuted, fontSize = 15.sp, modifier = Modifier.padding(8.dp))
                }
                options.forEach { option ->
                    key(option.id) {
                        val requester = requesters.getOrPut(option.id) { FocusRequester() }
                        PlaybackTarget(onClick = {
                            if (!busy && !dismissed && option.enabled) onSelect(option.id)
                        }, modifier = Modifier.fillMaxWidth().focusRequester(requester)
                            .onFocusChanged { if (it.isFocused) focusedRow = option.id },
                            enabled = option.enabled, selected = option.selected) {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text(if (option.selected) "✓" else "", Modifier.width(18.dp), fontSize = 16.sp)
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(option.label, fontSize = 16.sp)
                                    option.detail?.let { Text(it, color = TvMuted, fontSize = 13.sp) }
                                }
                            }
                        }
                    }
                }
            }
            if (busy) Text(stringResource(R.string.tv_playback_switching), color = TvMuted, fontSize = 14.sp)
            notice?.let { Text(it, color = TvColors.error, fontSize = 14.sp) }
            footer?.let { Text(it, color = TvMuted, fontSize = 14.sp, maxLines = 2) }
        }
        LaunchedEffect(available) {
            // Actual track observations and busy changes never reclaim a valid focus target.
            if (!initialized || (focusedRow != null && focusedRow !in available)) {
                initialized = true
                val id = options.firstOrNull { it.selected && it.enabled }?.id ?: available.firstOrNull()
                if (id == null) closeFocus.requestFocus() else requesters.getValue(id).requestFocus()
            }
        }
    }
}

private class PlaybackPopoverPlacement(private val preferAbove: Boolean, private val gap: Int) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection,
        popupContentSize: IntSize): IntOffset {
        val above = anchorBounds.top - gap - popupContentSize.height
        val below = anchorBounds.bottom + gap
        val fitsAbove = above >= 0
        val fitsBelow = below + popupContentSize.height <= windowSize.height
        val y = when {
            preferAbove && fitsAbove -> above
            !preferAbove && fitsBelow -> below
            fitsAbove -> above
            fitsBelow -> below
            anchorBounds.top > windowSize.height - anchorBounds.bottom -> above
            else -> below
        }
        val x = if (layoutDirection == LayoutDirection.Ltr) anchorBounds.right - popupContentSize.width else anchorBounds.left
        return IntOffset(x.coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0)),
            y.coerceIn(0, (windowSize.height - popupContentSize.height).coerceAtLeast(0)))
    }
}
