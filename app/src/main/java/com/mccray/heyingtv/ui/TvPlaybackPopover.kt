package com.mccray.heyingtv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.Text
import com.mccray.heyingtv.PlaybackOption
import com.mccray.heyingtv.R

internal data class CompactPlaybackMenu(
    val submenus: Set<String> = emptySet(),
    val showChecks: Boolean = false,
    val isSubmenu: Boolean = false,
)

internal val playbackMenuShape = RoundedCornerShape(16.dp)
private val playbackMenuFocusShape = RoundedCornerShape(8.dp)

@Composable
internal fun Modifier.playbackMenuFocus(highlighted: Boolean): Modifier {
    val primary = HeyingTheme.colors.primary
    return if (highlighted) background(primary.copy(alpha = .13f), playbackMenuFocusShape)
        .border(2.dp, primary, playbackMenuFocusShape)
    else this
}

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
    compact: CompactPlaybackMenu? = null,
    initialFocusId: String? = null,
) {
    val gap = with(LocalDensity.current) { (if (compact == null) 8.dp else 4.dp).roundToPx() }
    val placement = remember(preferAbove, gap) { PlaybackPopoverPlacement(preferAbove, gap) }
    val close by rememberUpdatedState(onDismiss)
    var dismissed by remember { mutableStateOf(false) }
    val dismiss = { if (!dismissed) { dismissed = true; close() } }
    Popup(popupPositionProvider = placement, onDismissRequest = dismiss,
        properties = PopupProperties(focusable = true, dismissOnBackPress = true, dismissOnClickOutside = true)) {
        val input = LocalTvInput.current
        val theme = HeyingTheme.colors
        val focusManager = LocalFocusManager.current
        val closeFocus = remember { FocusRequester() }
        val requesters = remember { mutableMapOf<String, FocusRequester>() }
        var focusedRow by remember { mutableStateOf<String?>(null) }
        var initialized by remember { mutableStateOf(false) }
        val available = remember(options) { options.filter { it.enabled }.map { it.id } }
        val configuration = LocalConfiguration.current
        val width = preferredWidth.coerceAtMost((configuration.screenWidthDp.dp - 24.dp).coerceAtLeast(1.dp))
        val height = (if (compact == null) 360.dp else 464.dp)
            .coerceAtMost((configuration.screenHeightDp.dp - 24.dp).coerceAtLeast(1.dp))
        val inset = if (compact == null) 12.dp else 8.dp
        Column(Modifier.width(width).heightIn(max = height).observeInput(input)
            .onKeyEvent {
                if (it.direction) {
                    if (it.type == KeyEventType.KeyDown) {
                        val id = focusedRow
                        when {
                            compact?.isSubmenu == true && it.key == Key.DirectionLeft ->
                                if (it.nativeKeyEvent.repeatCount == 0) dismiss()
                            compact != null && it.key == Key.DirectionRight && id != null && id in compact.submenus ->
                                if (id in available && !busy && !dismissed && it.nativeKeyEvent.repeatCount == 0) onSelect(id)
                            else -> focusManager.moveFocus(when (it.key) {
                                Key.DirectionUp -> FocusDirection.Up
                                Key.DirectionDown -> FocusDirection.Down
                                Key.DirectionLeft -> FocusDirection.Left
                                else -> FocusDirection.Right
                            })
                        }
                    }
                    true
                } else it.confirmation
            }
            .clip(if (compact == null) RoundedCornerShape(12.dp) else playbackMenuShape)
            .background(if (compact == null) theme.panelSurface.copy(alpha = .96f) else theme.playbackMenuTint)
            .border(1.dp, theme.panelBorder, if (compact == null) RoundedCornerShape(12.dp) else playbackMenuShape)
            .padding(horizontal = inset, vertical = if (compact == null) inset else 4.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact == null) 6.dp else 2.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(title, fontSize = 20.sp, maxLines = 1, modifier = Modifier.weight(1f).padding(start = if (compact == null) 8.dp else 10.dp))
                val back = compact?.isSubmenu == true
                PlaybackIcon(rememberVectorPainter(if (back) Icons.AutoMirrored.Filled.ArrowBack else Icons.Default.Close),
                    stringResource(if (back) R.string.tv_back else R.string.tv_playback_close),
                    dismiss, Modifier.focusRequester(closeFocus).onFocusChanged { if (it.isFocused) focusedRow = null })
            }
            Column(Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(if (compact == null) 4.dp else 0.dp)) {
                if (options.isEmpty()) emptyMessage?.let {
                    Text(it, color = theme.muted, fontSize = 15.sp, modifier = Modifier.padding(8.dp))
                }
                options.forEach { option ->
                    key(option.id) {
                        val requester = requesters.getOrPut(option.id) { FocusRequester() }
                        val select = { if (!busy && !dismissed && option.enabled) onSelect(option.id) }
                        val target = Modifier.fillMaxWidth().focusRequester(requester)
                            .onFocusChanged { if (it.isFocused) focusedRow = option.id }
                        if (compact != null) {
                            TvTarget(select, target.playbackMenuFocus(input.remote && focusedRow == option.id),
                                enabled = option.enabled, selected = option.selected.takeIf { compact.showChecks },
                                plain = true, scaleOnFocus = false) {
                                CompactPlaybackRow(option, compact)
                            }
                        } else {
                            PlaybackTarget(select, target, enabled = option.enabled, selected = option.selected) {
                                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Text(if (option.selected) "✓" else "", Modifier.width(18.dp), fontSize = 16.sp)
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        Text(option.label, fontSize = 16.sp)
                                        option.detail?.let { Text(it, color = theme.muted, fontSize = 13.sp) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (busy) Text(stringResource(R.string.tv_playback_switching), color = theme.muted, fontSize = 14.sp)
            val statusInset = if (compact == null) Modifier else Modifier.padding(horizontal = 10.dp)
            notice?.let { Text(it, statusInset, color = theme.error, fontSize = 14.sp,
                maxLines = if (compact == null) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis) }
            footer?.let { Text(it, statusInset.padding(bottom = if (compact == null) 0.dp else 6.dp),
                color = theme.muted, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        }
        LaunchedEffect(available) {
            // Actual track observations and busy changes never reclaim a valid focus target.
            if (!initialized || (focusedRow != null && focusedRow !in available)) {
                val id = initialFocusId?.takeIf { !initialized && it in available }
                    ?: options.firstOrNull { it.selected && it.enabled }?.id ?: available.firstOrNull()
                initialized = true
                if (id == null) closeFocus.requestFocus() else requesters.getValue(id).requestFocus()
            }
        }
    }
}

@Composable
private fun CompactPlaybackRow(option: PlaybackOption, compact: CompactPlaybackMenu) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(option.label, Modifier.weight(1f), fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        option.detail?.let {
            Text(it, Modifier.widthIn(max = 112.dp), color = LocalContentColor.current.copy(alpha = .78f),
                fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End)
        }
        if (option.id in compact.submenus) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, Modifier.size(22.dp))
        } else if (compact.showChecks) {
            Box(Modifier.width(22.dp), contentAlignment = Alignment.Center) {
                if (option.selected) Text("✓", fontSize = 16.sp)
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
