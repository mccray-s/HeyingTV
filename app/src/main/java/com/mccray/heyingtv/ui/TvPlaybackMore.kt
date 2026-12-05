package com.mccray.heyingtv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.mccray.heyingtv.PlaybackOption
import com.mccray.heyingtv.R

internal const val MoreOptionVersions = "versions"

@Composable
internal fun PlaybackMorePopover(
    selectedVersion: String?,
    onVersions: () -> Unit,
    onDismiss: () -> Unit,
) {
    PlaybackMenuPopup(
        preferredWidth = 328.dp,
        maxHeight = 468.dp,
        dockToEnd = true,
        onDismiss = onDismiss,
        onKeyEvent = { event ->
            if (event.direction) {
                if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0 &&
                    event.key == Key.DirectionLeft) onDismiss()
                true
            } else event.confirmation
        },
    ) {
        MoreRootContent(
            options = listOf(PlaybackOption(
                MoreOptionVersions,
                stringResource(R.string.tv_playback_versions),
                detail = selectedVersion,
            )),
            icons = mapOf(MoreOptionVersions to painterResource(R.drawable.ic_playback_versions)),
            initialFocusId = MoreOptionVersions,
            onSelect = { onVersions() },
            onClose = onDismiss,
        )
    }
}

@Composable
private fun ColumnScope.MoreRootContent(
    options: List<PlaybackOption>,
    icons: Map<String, Painter>,
    initialFocusId: String?,
    onSelect: (String) -> Unit,
    onClose: () -> Unit,
) {
    val theme = HeyingTheme.colors
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    val closeFocus = remember { FocusRequester() }
    val requesters = remember { mutableMapOf<String, FocusRequester>() }
    var focusedRow by remember { mutableStateOf<String?>(null) }
    var initialized by remember { mutableStateOf(false) }
    val available = remember(options) { options.filter { it.enabled }.map { it.id } }

    Row(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            stringResource(R.string.tv_playback_more),
            Modifier.weight(1f),
            fontSize = 18.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        PlaybackPanelIconButton(
            rememberVectorPainter(Icons.Default.Close),
            stringResource(R.string.tv_playback_close),
            onClose,
            Modifier
                .focusRequester(closeFocus)
                .focusProperties {
                    up = FocusRequester.Cancel
                    down = available.firstOrNull()?.let { requesters.getOrPut(it) { FocusRequester() } }
                        ?: FocusRequester.Cancel
                    left = FocusRequester.Cancel
                    right = FocusRequester.Cancel
                }
                .onFocusChanged { if (it.isFocused) focusedRow = null },
        )
    }

    Spacer(Modifier.fillMaxWidth().height(1.dp).background(theme.hairline))

    Column(
        Modifier
            .weight(1f, fill = false)
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(top = 2.dp, bottom = 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        options.forEachIndexed { index, option ->
            key(option.id) {
                if (index > 0 && option.id == MoreOptionVersions) {
                    Spacer(
                        Modifier.fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                            .height(1.dp)
                            .background(theme.hairline)
                    )
                }
                val requester = requesters.getOrPut(option.id) { FocusRequester() }
                val navIndex = available.indexOf(option.id)
                val icon = icons[option.id]
                PlaybackSurfaceRow(
                    onClick = { if (option.enabled) onSelect(option.id) },
                    modifier = Modifier
                        .focusRequester(requester)
                        .focusProperties {
                            canFocus = navIndex >= 0
                            up = available.getOrNull(navIndex - 1)?.let { requesters.getOrPut(it) { FocusRequester() } }
                                ?: closeFocus
                            down = available.getOrNull(navIndex + 1)?.let { requesters.getOrPut(it) { FocusRequester() } }
                                ?: FocusRequester.Cancel
                            left = FocusRequester.Cancel
                            right = FocusRequester.Cancel
                        }
                        .onFocusChanged { if (it.isFocused) focusedRow = option.id }
                        .onKeyEvent { event ->
                            when (event.key) {
                                Key.DirectionRight -> {
                                    if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0 && option.enabled) {
                                        onSelect(option.id)
                                    }
                                    true
                                }
                                Key.DirectionLeft -> {
                                    if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) {
                                        onClose()
                                    }
                                    true
                                }
                                else -> false
                            }
                        },
                    enabled = option.enabled,
                    minHeight = 46.dp,
                ) { lit ->
                    if (icon != null) {
                        Icon(
                            icon,
                            contentDescription = null,
                            Modifier.size(20.dp),
                            tint = if (lit) theme.primary else theme.onSurface.copy(alpha = 0.84f),
                        )
                    }
                    Text(
                        option.label,
                        Modifier.weight(1f),
                        fontSize = 15.sp,
                        fontWeight = if (lit) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    option.detail?.let {
                        Text(
                            it,
                            Modifier.widthIn(max = 122.dp),
                            color = if (lit) theme.onSurface.copy(alpha = 0.82f) else theme.muted,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.End,
                        )
                    }
                    Icon(
                        Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = null,
                        Modifier.size(20.dp),
                        tint = if (lit) theme.primary else theme.muted.copy(alpha = 0.72f),
                    )
                }
            }
        }
    }

    LaunchedEffect(windowFocused, available) {
        if (!initialized || (focusedRow != null && focusedRow !in available)) {
            val id = initialFocusId?.takeIf { !initialized && it in available } ?: available.firstOrNull()
            val target = if (id == null) closeFocus else requesters.getValue(id)
            if (target.requestFocus()) initialized = true
        }
    }
}
