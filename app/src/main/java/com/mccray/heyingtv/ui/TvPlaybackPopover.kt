package com.mccray.heyingtv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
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
    val groupHeadersBefore: Map<String, Int> = emptyMap(),
)

@Composable
internal fun PlaybackMenuGroupHeader(
    title: String,
    modifier: Modifier = Modifier,
    topSpacing: Dp = 8.dp,
) {
    val theme = HeyingTheme.colors
    Row(
        modifier.fillMaxWidth()
            .padding(start = 10.dp, end = 10.dp, top = topSpacing, bottom = 2.dp)
            .semantics { heading() },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            title,
            color = theme.primary.copy(alpha = 0.85f),
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.4.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.weight(1f).height(1.dp).background(theme.hairline))
    }
}

internal val playbackMenuShape = RoundedCornerShape(18.dp)
internal val playbackRowShape = RoundedCornerShape(10.dp)

@Composable
internal fun Modifier.playbackMenuFocus(highlighted: Boolean): Modifier {
    val theme = HeyingTheme.colors
    return if (highlighted) background(theme.focusFill, playbackRowShape)
        .border(2.dp, theme.primary, playbackRowShape)
    else this
}

@Composable
internal fun PlaybackSurfaceRow(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    selected: Boolean? = null,
    destructive: Boolean = false,
    minHeight: Dp = 46.dp,
    restingSurface: Color = Color.Transparent,
    restingBorder: Color = Color.Transparent,
    content: @Composable RowScope.(highlighted: Boolean) -> Unit,
) {
    val input = LocalTvInput.current
    val theme = HeyingTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val pressed by interaction.collectIsPressedAsState()
    val lit = focused && input.remote
    val accent = if (destructive) theme.error else theme.primary

    val bg = when {
        lit && destructive -> theme.dangerFill
        lit -> theme.focusFill
        selected == true -> theme.primary.copy(alpha = 0.13f)
        else -> restingSurface
    }
    val borderColor = when {
        lit -> accent
        selected == true -> theme.primary.copy(alpha = 0.30f)
        else -> restingBorder
    }
    val borderWidth = if (lit) 2.dp else 1.dp
    val contentColor = when {
        !enabled -> theme.muted.copy(alpha = 0.55f)
        destructive && lit -> Color(0xFFFFDCD5)
        destructive -> theme.error
        lit -> theme.onSurface
        selected == true -> theme.primary
        else -> theme.onSurface.copy(alpha = 0.92f)
    }

    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = minHeight)
            .graphicsLayer {
                alpha = when {
                    pressed -> 0.72f
                    !enabled -> 0.48f
                    else -> 1f
                }
            }
            .clip(playbackRowShape)
            .background(bg)
            .then(
                if (borderColor != Color.Transparent) Modifier.border(borderWidth, borderColor, playbackRowShape)
                else Modifier
            )
            .then(if (selected != null) Modifier.semantics { this.selected = selected } else Modifier)
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(start = 8.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier.width(3.dp).height(20.dp).clip(CircleShape)
                .background(if (lit) accent else Color.Transparent)
        )
        CompositionLocalProvider(LocalContentColor provides contentColor) {
            content(lit)
        }
    }
}

@Composable
internal fun PlaybackPanelIconButton(
    painter: Painter,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val input = LocalTvInput.current
    val theme = HeyingTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val pressed by interaction.collectIsPressedAsState()
    val lit = focused && input.remote

    Box(
        modifier
            .size(40.dp)
            .graphicsLayer {
                alpha = when {
                    pressed -> 0.68f
                    !enabled -> 0.45f
                    else -> 1f
                }
            }
            .clip(CircleShape)
            .background(if (lit) theme.focusIvory else Color.White.copy(alpha = 0.06f))
            .then(if (!lit) Modifier.border(1.dp, theme.hairline, CircleShape) else Modifier)
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter,
            contentDescription = label,
            Modifier.size(20.dp),
            tint = if (lit) theme.focusInk else theme.onSurface.copy(alpha = 0.88f),
        )
    }
}

/** Shared floating menu window docked to the right edge or anchored near a HUD button. */
@Composable
internal fun PlaybackMenuPopup(
    preferredWidth: Dp = 328.dp,
    maxHeight: Dp = 468.dp,
    preferAbove: Boolean = true,
    dockToEnd: Boolean = true,
    onDismiss: () -> Unit,
    onKeyEvent: (KeyEvent) -> Boolean,
    content: @Composable ColumnScope.() -> Unit,
) {
    val density = LocalDensity.current
    val gap = with(density) { 8.dp.roundToPx() }
    val edge = with(density) { (if (dockToEnd) playbackSideInset else 12.dp).roundToPx() }
    val viewport = LocalWindowInfo.current.containerSize
    val placement = remember(preferAbove, gap, edge, dockToEnd) {
        PlaybackPopoverPlacement(preferAbove, gap, edge, dockToEnd)
    }
    val width = preferredWidth.coerceAtMost(with(density) { (viewport.width - edge * 2).toDp() }.coerceAtLeast(1.dp))
    val height = maxHeight.coerceAtMost(with(density) { (viewport.height - edge * 2).toDp() }.coerceAtLeast(1.dp))

    Popup(
        popupPositionProvider = placement,
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true, dismissOnBackPress = true, dismissOnClickOutside = true),
    ) {
        val input = LocalTvInput.current
        val focus = LocalFocusManager.current
        val theme = HeyingTheme.colors
        Column(
            Modifier
                .width(width)
                .heightIn(max = height)
                .observeInput(input)
                .onKeyEvent { event ->
                    when (event.key) {
                        Key.DirectionUp, Key.DirectionDown -> {
                            if (event.type == KeyEventType.KeyDown) {
                                focus.moveFocus(if (event.key == Key.DirectionUp) FocusDirection.Up else FocusDirection.Down)
                            }
                            true
                        }
                        else -> onKeyEvent(event)
                    }
                }
                .clip(playbackMenuShape)
                .background(theme.panelSurface)
                .border(1.dp, theme.panelBorder, playbackMenuShape)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            content = content,
        )
    }
}

/** Composed directly inside the control's anchor Box; owns a separate modal focus window. */
@Composable
internal fun PlaybackPopover(
    title: String,
    options: List<PlaybackOption>,
    preferAbove: Boolean = true,
    busy: Boolean = false,
    notice: String? = null,
    emptyMessage: String? = null,
    preferredWidth: Dp = 336.dp,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
    footer: String? = null,
    compact: CompactPlaybackMenu? = null,
    initialFocusId: String? = null,
    optionIcons: Map<String, Painter> = emptyMap(),
    dockToEnd: Boolean = false,
    busyLabel: String? = null,
) {
    val density = LocalDensity.current
    val gap = with(density) { 8.dp.roundToPx() }
    val edge = with(density) { (if (dockToEnd) playbackSideInset else 12.dp).roundToPx() }
    val viewport = LocalWindowInfo.current.containerSize
    val placement = remember(preferAbove, gap, edge, dockToEnd) {
        PlaybackPopoverPlacement(preferAbove, gap, edge, dockToEnd)
    }
    val width = preferredWidth.coerceAtMost(with(density) { (viewport.width - edge * 2).toDp() }.coerceAtLeast(1.dp))
    val height = (if (compact == null) 384.dp else 468.dp)
        .coerceAtMost(with(density) { (viewport.height - edge * 2).toDp() }.coerceAtLeast(1.dp))
    val close by rememberUpdatedState(onDismiss)
    var dismissed by remember { mutableStateOf(false) }
    val dismiss = { if (!dismissed) { dismissed = true; close() } }

    Popup(
        popupPositionProvider = placement,
        onDismissRequest = dismiss,
        properties = PopupProperties(focusable = true, dismissOnBackPress = true, dismissOnClickOutside = true),
    ) {
        val input = LocalTvInput.current
        val theme = HeyingTheme.colors
        val focusManager = LocalFocusManager.current
        val closeFocus = remember { FocusRequester() }
        val requesters = remember { mutableMapOf<String, FocusRequester>() }
        val scrollState = rememberScrollState()
        var focusedRow by remember { mutableStateOf<String?>(null) }
        var initialized by remember { mutableStateOf(false) }
        val available = remember(options) { options.filter { it.enabled }.map { it.id } }
        val showChecks = compact?.showChecks ?: true

        Column(
            Modifier.width(width).heightIn(max = height).observeInput(input)
                .onKeyEvent {
                    if (it.direction) {
                        if (it.type == KeyEventType.KeyDown) {
                            val id = focusedRow
                            when {
                                compact?.isSubmenu == true && it.key == Key.DirectionLeft ->
                                    if (it.nativeKeyEvent.repeatCount == 0) dismiss()
                                compact != null && it.key == Key.DirectionRight && id != null && id in compact.submenus ->
                                    if (id in available && !busy && !dismissed && it.nativeKeyEvent.repeatCount == 0) onSelect(id)
                                else -> focusManager.moveFocus(
                                    when (it.key) {
                                        Key.DirectionUp -> FocusDirection.Up
                                        Key.DirectionDown -> FocusDirection.Down
                                        Key.DirectionLeft -> FocusDirection.Left
                                        else -> FocusDirection.Right
                                    }
                                )
                            }
                        }
                        true
                    } else it.confirmation
                }
                .clip(playbackMenuShape)
                .background(theme.panelSurface)
                .border(1.dp, theme.panelBorder, playbackMenuShape)
                .padding(horizontal = 12.dp, vertical = if (compact == null) 12.dp else 8.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact == null) 8.dp else 6.dp),
        ) {
            // Persistent header outside scroll viewport
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val back = compact?.isSubmenu == true
                if (back) {
                    PlaybackPanelIconButton(
                        rememberVectorPainter(Icons.AutoMirrored.Filled.ArrowBack),
                        stringResource(R.string.tv_back),
                        dismiss,
                        Modifier.focusRequester(closeFocus).onFocusChanged { if (it.isFocused) focusedRow = null },
                    )
                }
                Text(
                    title,
                    Modifier.weight(1f),
                    fontSize = 19.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!back) {
                    PlaybackPanelIconButton(
                        rememberVectorPainter(Icons.Default.Close),
                        stringResource(R.string.tv_playback_close),
                        dismiss,
                        Modifier.focusRequester(closeFocus).onFocusChanged { if (it.isFocused) focusedRow = null },
                    )
                }
            }

            Spacer(Modifier.fillMaxWidth().height(1.dp).background(theme.hairline))

            // Focus uses the measured row, so the in-bounds outline scrolls into view with it.
            Column(
                Modifier.weight(1f, fill = false)
                    .fillMaxWidth()
                    .verticalScroll(scrollState)
                    .padding(top = 4.dp, bottom = when {
                        compact == null -> 10.dp
                        compact.groupHeadersBefore.isNotEmpty() -> 12.dp
                        else -> 8.dp
                    }),
                verticalArrangement = Arrangement.spacedBy(if (compact == null) 4.dp else 2.dp),
            ) {
                if (options.isEmpty()) {
                    emptyMessage?.let {
                        Text(it, color = theme.muted, fontSize = 15.sp, modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp))
                    }
                }
                options.forEachIndexed { index, option ->
                    key(option.id) {
                        val groupHeader = compact?.groupHeadersBefore?.get(option.id)
                        if (groupHeader != null) {
                            PlaybackMenuGroupHeader(
                                stringResource(groupHeader),
                                topSpacing = if (index == 0) 2.dp else 10.dp,
                            )
                        }
                        val requester = requesters.getOrPut(option.id) { FocusRequester() }
                        val select = { if (!busy && !dismissed && option.enabled) onSelect(option.id) }
                        val isSubmenu = compact != null && option.id in compact.submenus
                        val icon = optionIcons[option.id]
                        val rowModifier = Modifier.focusRequester(requester)
                            .onFocusChanged { if (it.isFocused) focusedRow = option.id }
                            .focusProperties {
                                left = FocusRequester.Cancel
                                right = FocusRequester.Cancel
                            }

                        PlaybackSurfaceRow(
                            onClick = select,
                            modifier = rowModifier,
                            enabled = option.enabled,
                            selected = option.selected.takeIf { showChecks },
                            minHeight = if (compact != null) 42.dp else 48.dp,
                        ) { lit ->
                            if (icon != null) {
                                Icon(
                                    icon,
                                    contentDescription = null,
                                    Modifier.size(20.dp),
                                    tint = when {
                                        !option.enabled -> theme.muted.copy(alpha = 0.45f)
                                        lit || (showChecks && option.selected) -> theme.primary
                                        else -> theme.muted
                                    },
                                )
                            }
                            if (compact != null) {
                                Text(
                                    option.label,
                                    Modifier.weight(1f),
                                    fontSize = 15.sp,
                                    fontWeight = if (lit || (showChecks && option.selected)) FontWeight.SemiBold else FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                option.detail?.let {
                                    Text(
                                        it,
                                        Modifier.widthIn(max = 126.dp),
                                        color = if (lit) theme.onSurface.copy(alpha = 0.82f) else theme.muted,
                                        fontSize = 13.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        textAlign = TextAlign.End,
                                    )
                                }
                                if (isSubmenu) {
                                    Icon(
                                        Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                        contentDescription = null,
                                        Modifier.size(20.dp),
                                        tint = if (lit) theme.primary else theme.muted.copy(alpha = 0.72f),
                                    )
                                } else if (showChecks) {
                                    Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
                                        if (option.selected) Icon(Icons.Default.Check, null, Modifier.size(18.dp), tint = theme.primary)
                                    }
                                }
                            } else {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        option.label,
                                        fontSize = 15.sp,
                                        fontWeight = if (lit || option.selected) FontWeight.SemiBold else FontWeight.Medium,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    option.detail?.let {
                                        Text(
                                            it,
                                            color = if (lit) theme.onSurface.copy(alpha = 0.78f) else theme.muted,
                                            fontSize = 12.sp,
                                            lineHeight = 16.sp,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
                                    if (option.selected) Icon(Icons.Default.Check, null, Modifier.size(18.dp), tint = theme.primary)
                                }
                            }
                        }
                    }
                }
            }

            // Persistent status / error / footer zone outside scroll viewport
            val hasStatus = busy || notice != null || footer != null
            if (hasStatus) {
                Spacer(Modifier.fillMaxWidth().height(1.dp).background(theme.hairline))
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (busy) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Box(Modifier.size(7.dp).clip(CircleShape).background(theme.primary))
                            Text(busyLabel ?: stringResource(R.string.tv_playback_switching), color = theme.muted, fontSize = 13.sp)
                        }
                    }
                    notice?.let {
                        Text(
                            it,
                            Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(theme.dangerFill.copy(alpha = 0.58f))
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            color = theme.error,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                            maxLines = if (compact == null) 3 else 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    footer?.let {
                        Text(
                            it,
                            color = theme.muted,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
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

private class PlaybackPopoverPlacement(
    private val preferAbove: Boolean,
    private val gap: Int,
    private val edge: Int,
    private val dockToEnd: Boolean,
) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val above = anchorBounds.top - gap - popupContentSize.height
        val below = anchorBounds.bottom + gap
        val maxX = (windowSize.width - popupContentSize.width).coerceAtLeast(0)
        val maxY = (windowSize.height - popupContentSize.height).coerceAtLeast(0)
        val insetX = edge.coerceAtMost(maxX / 2)
        val insetY = edge.coerceAtMost(maxY / 2)
        if (dockToEnd) {
            val x = if (layoutDirection == LayoutDirection.Ltr) maxX - insetX else insetX
            return IntOffset(x, maxY / 2)
        }
        val fitsAbove = above >= insetY
        val fitsBelow = below <= maxY - insetY
        val y = when {
            preferAbove && fitsAbove -> above
            !preferAbove && fitsBelow -> below
            fitsAbove -> above
            fitsBelow -> below
            anchorBounds.top > windowSize.height - anchorBounds.bottom -> above
            else -> below
        }
        val x = if (layoutDirection == LayoutDirection.Ltr) anchorBounds.right - popupContentSize.width else anchorBounds.left
        return IntOffset(
            x.coerceIn(insetX, maxX - insetX),
            y.coerceIn(insetY, maxY - insetY),
        )
    }
}
