package com.mccray.heyingtv.ui

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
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
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.Text
import com.mccray.heyingtv.EmbyClient
import com.mccray.heyingtv.EmbyViewModel
import com.mccray.heyingtv.R

internal val SettingsCanvas = TvColors.background
internal val SettingsRailSurface = Color(0xFF141A23)
internal val SettingsPanelSurface = Color(0xFF171F2A)
internal val SettingsControlSurface = Color(0xFF1E2734)
internal val SettingsFocusFill = Color(0xFF1D2C38)
internal val SettingsDangerFill = Color(0xFF331D20)
internal val SettingsHairline = Color.White.copy(alpha = 0.08f)
internal val SettingsPanelBorder = Color.White.copy(alpha = 0.09f)
internal val SettingsContentInset = 14.dp
internal val SettingsRowShape = RoundedCornerShape(12.dp)
private val SettingsButtonShape = RoundedCornerShape(10.dp)
private val SettingsRailItemShape = RoundedCornerShape(12.dp)
private val SettingsFocusIvory = Color(0xFFF1F4F7)
private val SettingsFocusInk = Color(0xFF0D1217)
private val SettingsFocusInkMuted = Color(0xFF42505E)
private val SettingsRailActiveBar = Color(0xFF0E8A63)

internal enum class SettingsButtonTone { Primary, Neutral, Danger }

private enum class SettingsCategory(val label: Int, val title: Int, val summary: Int) {
    Account(R.string.tv_settings_account, R.string.tv_settings_account, R.string.tv_settings_account_summary),
    Playback(R.string.tv_settings_playback, R.string.playback_settings_title, R.string.tv_settings_playback_summary),
    Danmaku(R.string.danmaku, R.string.danmaku_apis, R.string.tv_settings_danmaku_summary),
    About(R.string.tv_settings_about, R.string.tv_settings_about, R.string.tv_settings_about_summary),
}

@Composable
internal fun SettingsScreen(client: EmbyClient, model: EmbyViewModel, onBack: () -> Unit) {
    val input = LocalTvInput.current
    val ime = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val context = LocalContext.current
    @Suppress("DEPRECATION")
    val appVersion = remember(context) {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
    }
    var selected by rememberSaveable { mutableStateOf(SettingsCategory.Account) }
    var inPane by remember { mutableStateOf(false) }
    var pendingEntry by remember { mutableStateOf<SettingsCategory?>(null) }
    val editor = remember { DanmakuApiEditorState() }
    val rail = remember { SettingsCategory.entries.associateWith { FocusRequester() } }
    val header = remember { FocusRequester() }
    val entry = remember(selected) { FocusRequester() }

    fun select(category: SettingsCategory) {
        if (selected != category) {
            editor.closeEditor()
            selected = category
            inPane = false
            pendingEntry = null
        }
    }

    fun enter(category: SettingsCategory) {
        select(category)
        pendingEntry = category
    }

    fun back() {
        if (selected == SettingsCategory.Danmaku && editor.closeEditor()) return
        if (inPane) {
            inPane = false
            pendingEntry = null
            rail.getValue(selected).requestFocus()
        } else onBack()
    }

    BackHandler(enabled = (inPane || editor.editing) && !ime, onBack = ::back)
    LaunchedEffect(input.remoteResumed, ime) {
        if (input.remote && !ime && !inPane && !editor.editing) {
            input.restored()
            rail.getValue(selected).requestFocus()
        }
    }
    LaunchedEffect(pendingEntry, entry) {
        if (pendingEntry == selected) {
            if (entry.requestFocus()) inPane = true
            pendingEntry = null
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(SettingsCanvas).imePadding()) {
        val compact = maxWidth < 760.dp
        val outerInset = if (compact) 24.dp else TvSafe
        val railWidth = (maxWidth * if (compact) 0.34f else 0.315f).coerceIn(220.dp, 336.dp)
        val topSafe = if (ime) 12.dp else 26.dp
        val bottomSafe = if (ime) 12.dp else 24.dp
        val stageStart = if (compact) 20.dp else 36.dp
        val headerHeight = 52.dp

        Row(Modifier.fillMaxSize()) {
            // Left dedicated navigation plane
            Column(
                Modifier.width(railWidth).fillMaxHeight()
                    .background(SettingsRailSurface)
                    .drawWithCache {
                        val glow = Brush.radialGradient(
                            colors = listOf(TvColors.primary.copy(alpha = 0.08f), Color.Transparent),
                            center = Offset(size.width * 0.12f, 0f),
                            radius = (size.width * 1.15f).coerceAtLeast(1f),
                        )
                        onDrawBehind { drawRect(glow) }
                    }
                    .padding(start = outerInset, end = 18.dp, top = topSafe, bottom = bottomSafe),
            ) {
                Row(
                    Modifier.fillMaxWidth().height(headerHeight),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    NavIcon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        stringResource(R.string.tv_back),
                        ::back,
                        Modifier.focusRequester(header)
                            .onFocusChanged { if (it.isFocused) inPane = false }
                            .focusProperties {
                                down = rail.getValue(selected)
                                up = FocusRequester.Cancel
                                left = FocusRequester.Cancel
                                right = FocusRequester.Cancel
                            },
                        focusCircle = true,
                    )
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(
                            stringResource(R.string.tv_home_settings),
                            fontSize = 22.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            stringResource(R.string.app_name),
                            color = TvMuted.copy(alpha = 0.72f),
                            fontSize = 12.sp,
                            maxLines = 1,
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
                Text(
                    stringResource(R.string.tv_settings_categories),
                    Modifier.padding(start = 12.dp, bottom = 8.dp),
                    color = TvMuted.copy(alpha = 0.68f),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = 0.5.sp,
                )
                Column(
                    Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    SettingsCategory.entries.forEachIndexed { index, category ->
                        val modifier = Modifier.fillMaxWidth().focusRequester(rail.getValue(category))
                            .onFocusChanged {
                                if (it.isFocused) {
                                    select(category)
                                    inPane = false
                                }
                            }
                            .focusProperties {
                                up = SettingsCategory.entries.getOrNull(index - 1)?.let(rail::getValue) ?: header
                                down = SettingsCategory.entries.getOrNull(index + 1)?.let(rail::getValue) ?: FocusRequester.Cancel
                                left = FocusRequester.Cancel
                                right = FocusRequester.Cancel
                            }
                            .onPreviewKeyEvent { event ->
                                if (event.key != Key.DirectionRight) return@onPreviewKeyEvent false
                                if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) enter(category)
                                true
                            }
                        SettingsRailItem(category, selected == category, modifier) {
                            if (input.remote) enter(category) else select(category)
                        }
                    }
                }
                if (!ime) {
                    Spacer(Modifier.height(12.dp))
                    Spacer(Modifier.fillMaxWidth().height(1.dp).background(SettingsHairline))
                    Spacer(Modifier.height(10.dp))
                    Text(
                        stringResource(
                            when {
                                !inPane -> R.string.tv_settings_rail_hint
                                selected == SettingsCategory.Playback -> R.string.playback_settings_hint
                                else -> R.string.tv_settings_pane_hint
                            }
                        ),
                        Modifier.padding(horizontal = 4.dp),
                        color = TvMuted.copy(alpha = 0.78f),
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // Crisp architectural partition between rail and stage
            Spacer(Modifier.fillMaxHeight().width(1.dp).background(SettingsHairline))

            // Right content stage
            Box(
                Modifier.weight(1f).fillMaxHeight()
                    .drawWithCache {
                        val glow = Brush.radialGradient(
                            colors = listOf(Color(0xFF1B2B39).copy(alpha = 0.30f), Color.Transparent),
                            center = Offset(size.width * 0.85f, 0f),
                            radius = (size.width * 0.95f).coerceAtLeast(1f),
                        )
                        onDrawBehind { drawRect(glow) }
                    }
                    .padding(start = stageStart, end = outerInset, top = topSafe, bottom = bottomSafe),
                contentAlignment = Alignment.TopStart,
            ) {
                Column(
                    Modifier.widthIn(max = 780.dp).fillMaxSize()
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    if (event.changes.any { it.changedToDownIgnoreConsumed() }) inPane = true
                                }
                            }
                        }
                        .onFocusChanged { if (it.hasFocus) inPane = true }
                        .focusProperties {
                            // Leave an editor only by saving, cancelling or backing out explicitly.
                            onExit = {
                                val direction = requestedFocusDirection
                                if (direction == FocusDirection.Left ||
                                    editor.editing && direction != FocusDirection.Enter && direction != FocusDirection.Exit) {
                                    cancelFocusChange()
                                }
                            }
                        }
                        .focusGroup(),
                ) {
                    // Unified masthead aligned with the rail header baseline
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = headerHeight),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                stringResource(selected.title),
                                fontSize = 26.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                stringResource(selected.summary),
                                color = TvMuted.copy(alpha = 0.82f),
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        when (selected) {
                            SettingsCategory.Account -> SettingsBadge(
                                stringResource(R.string.tv_settings_connected),
                                accent = TvColors.primary,
                                dot = true,
                            )
                            SettingsCategory.Danmaku -> if (!editor.editing) {
                                val count = model.danmaku.apis.size
                                SettingsBadge(
                                    if (count > 0) stringResource(R.string.tv_settings_danmaku_count, count)
                                    else stringResource(R.string.danmaku_not_configured),
                                    accent = if (count > 0) TvColors.primary else TvMuted,
                                    dot = count > 0,
                                )
                            }
                            SettingsCategory.About, SettingsCategory.Playback -> Unit
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Spacer(Modifier.fillMaxWidth().height(1.dp).background(SettingsHairline))
                    Spacer(Modifier.height(16.dp))

                    key(selected) {
                        when (selected) {
                            SettingsCategory.Account -> AccountSettings(client, model, entry)
                            SettingsCategory.Playback -> PlaybackSettingsContent(
                                model.playbackSettings,
                                model.playbackDiskCache,
                                entryFocus = entry,
                            )
                            SettingsCategory.Danmaku -> DanmakuApiSettings(model.danmaku, editor, entry)
                            SettingsCategory.About -> AboutSettings(appVersion, entry)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsRailItem(
    category: SettingsCategory,
    selected: Boolean,
    modifier: Modifier,
    onSelect: () -> Unit,
) {
    val icon = when (category) {
        SettingsCategory.Playback -> rememberVectorPainter(Icons.Default.PlayArrow)
        SettingsCategory.Danmaku -> painterResource(R.drawable.ic_playback_danmaku)
        SettingsCategory.Account -> rememberVectorPainter(Icons.Default.Person)
        SettingsCategory.About -> rememberVectorPainter(Icons.Default.Info)
    }
    val input = LocalTvInput.current
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val pressed by interaction.collectIsPressedAsState()
    val lit = focused && input.remote

    val containerColor = when {
        lit -> SettingsFocusIvory
        selected -> TvColors.primary.copy(alpha = 0.13f)
        else -> Color.Transparent
    }
    val barColor = when {
        lit -> SettingsRailActiveBar
        selected -> TvColors.primary
        else -> Color.Transparent
    }
    val iconTint = when {
        lit -> SettingsFocusInk
        selected -> TvColors.primary
        else -> TvMuted
    }
    val titleColor = when {
        lit -> SettingsFocusInk
        selected -> TvColors.onSurface
        else -> TvColors.onSurface.copy(alpha = 0.84f)
    }
    val summaryColor = when {
        lit -> SettingsFocusInkMuted
        selected -> TvColors.primary.copy(alpha = 0.84f)
        else -> TvMuted.copy(alpha = 0.64f)
    }

    Row(
        modifier
            .heightIn(min = 58.dp)
            .graphicsLayer { alpha = if (pressed) 0.72f else 1f }
            .clip(SettingsRailItemShape)
            .background(containerColor)
            .semantics { this.selected = selected }
            .clickable(interactionSource = interaction, indication = null, role = Role.Tab, onClick = onSelect)
            .padding(start = 8.dp, end = 12.dp, top = 9.dp, bottom = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.width(3.5.dp).height(24.dp).clip(CircleShape).background(barColor))
        Icon(icon, contentDescription = null, Modifier.size(21.dp), tint = iconTint)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                stringResource(category.label),
                color = titleColor,
                fontSize = 16.sp,
                fontWeight = if (lit || selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                stringResource(category.summary),
                color = summaryColor,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun SettingsSectionHeader(title: String) {
    Row(
        Modifier.fillMaxWidth().padding(bottom = 8.dp).semantics { heading() },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            title,
            color = TvColors.primary.copy(alpha = 0.90f),
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.6.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.weight(1f).height(1.dp).background(SettingsHairline))
    }
}

@Composable
internal fun SettingsBadge(
    text: String,
    accent: Color = TvColors.primary,
    dot: Boolean = false,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .clip(CircleShape)
            .background(accent.copy(alpha = 0.14f))
            .border(1.dp, accent.copy(alpha = 0.28f), CircleShape)
            .padding(horizontal = 11.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (dot) Box(Modifier.size(7.dp).clip(CircleShape).background(accent))
        Text(
            text,
            color = accent,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SettingsBannerCard(content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(SettingsPanelSurface)
            .drawWithCache {
                val glow = Brush.horizontalGradient(
                    colors = listOf(TvColors.primary.copy(alpha = 0.11f), Color.Transparent),
                    startX = 0f,
                    endX = (size.width * 0.55f).coerceAtLeast(1f),
                )
                onDrawBehind { drawRect(glow) }
            }
            .border(1.dp, SettingsPanelBorder, RoundedCornerShape(14.dp))
            .padding(horizontal = 18.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        content = content,
    )
}

@Composable
internal fun SettingsActionButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tone: SettingsButtonTone = SettingsButtonTone.Neutral,
) {
    val input = LocalTvInput.current
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val pressed by interaction.collectIsPressedAsState()
    val lit = focused && input.remote

    val background = when (tone) {
        SettingsButtonTone.Primary -> if (lit) SettingsFocusIvory else TvColors.primary
        SettingsButtonTone.Neutral -> if (lit) SettingsFocusIvory else SettingsControlSurface
        SettingsButtonTone.Danger -> if (lit) TvColors.error else SettingsDangerFill
    }
    val foreground = when {
        !enabled -> TvMuted
        tone == SettingsButtonTone.Primary -> if (lit) SettingsFocusInk else TvColors.onPrimary
        tone == SettingsButtonTone.Neutral -> if (lit) SettingsFocusInk else TvColors.onSurface
        else -> if (lit) Color(0xFF2B0E0B) else TvColors.error
    }
    val borderColor = when {
        lit && tone == SettingsButtonTone.Danger -> SettingsFocusIvory.copy(alpha = 0.65f)
        lit -> Color.Transparent
        tone == SettingsButtonTone.Danger -> TvColors.error.copy(alpha = 0.32f)
        tone == SettingsButtonTone.Neutral -> SettingsPanelBorder
        else -> Color.Transparent
    }

    Box(
        modifier
            .heightIn(min = 44.dp)
            .graphicsLayer {
                alpha = when {
                    pressed -> 0.68f
                    !enabled -> 0.50f
                    else -> 1f
                }
            }
            .clip(SettingsButtonShape)
            .background(background)
            .then(if (borderColor != Color.Transparent) Modifier.border(1.dp, borderColor, SettingsButtonShape) else Modifier)
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides foreground) {
            Text(
                label,
                color = foreground,
                fontSize = 15.sp,
                fontWeight = if (lit || tone == SettingsButtonTone.Primary) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun SettingsInteractiveRow(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    destructive: Boolean = false,
    restingSurface: Color = Color.Transparent,
    restingBorder: Color = Color.Transparent,
    content: @Composable RowScope.(focused: Boolean) -> Unit,
) {
    val input = LocalTvInput.current
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val pressed by interaction.collectIsPressedAsState()
    val lit = focused && input.remote

    val accent = if (destructive) TvColors.error else TvColors.primary
    val container = when {
        lit && destructive -> SettingsDangerFill
        lit -> SettingsFocusFill
        else -> restingSurface
    }
    val border = when {
        lit -> accent
        else -> restingBorder
    }

    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .graphicsLayer {
                alpha = when {
                    pressed -> 0.72f
                    !enabled -> 0.50f
                    else -> 1f
                }
            }
            .clip(SettingsRowShape)
            .background(container)
            .then(
                if (lit) Modifier.border(2.dp, border, SettingsRowShape)
                else if (restingBorder != Color.Transparent) Modifier.border(1.dp, restingBorder, SettingsRowShape)
                else Modifier
            )
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(start = 10.dp, end = SettingsContentInset, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier.width(3.dp).height(24.dp).clip(CircleShape)
                .background(if (lit) accent else Color.Transparent)
        )
        content(lit)
    }
}

@Composable
internal fun SettingsListAction(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    detail: String? = null,
    destructive: Boolean = false,
) {
    SettingsInteractiveRow(
        onClick = onClick,
        modifier = modifier,
        destructive = destructive,
        restingSurface = if (destructive) SettingsDangerFill.copy(alpha = 0.42f) else SettingsPanelSurface.copy(alpha = 0.65f),
        restingBorder = if (destructive) TvColors.error.copy(alpha = 0.24f) else SettingsPanelBorder,
    ) { lit ->
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                label,
                color = when {
                    destructive && lit -> Color(0xFFFFD8D0)
                    destructive -> TvColors.error
                    else -> TvColors.onSurface
                },
                fontSize = 16.sp,
                fontWeight = if (lit) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (detail != null) {
                Text(
                    detail,
                    color = if (destructive && lit) Color(0xFFFFD8D0).copy(alpha = 0.80f) else TvMuted,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            Modifier.size(20.dp),
            tint = when {
                destructive && lit -> TvColors.error
                lit -> TvColors.primary
                else -> TvMuted.copy(alpha = 0.65f)
            },
        )
    }
}

@Composable
private fun ColumnScope.AccountSettings(client: EmbyClient, model: EmbyViewModel, entry: FocusRequester) {
    var confirm by remember { mutableStateOf(false) }
    var returnToSignOut by remember { mutableStateOf(false) }
    val focus = rememberTvFocus()
    val cancel = control("logout", "cancel")

    LaunchedEffect(confirm) {
        if (!confirm && returnToSignOut) {
            returnToSignOut = false
            entry.requestFocus()
        }
    }

    Column(
        Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Column(Modifier.fillMaxWidth()) {
            SettingsSectionHeader(stringResource(R.string.tv_settings_account_section_connection))
            SettingsBannerCard {
                Box(
                    Modifier.size(48.dp).clip(CircleShape)
                        .background(TvColors.primary.copy(alpha = 0.14f))
                        .border(1.dp, TvColors.primary.copy(alpha = 0.30f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Default.Person, contentDescription = null, Modifier.size(24.dp), tint = TvColors.primary)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.tv_settings_server), color = TvMuted, fontSize = 13.sp)
                    Text(
                        client.serverHost,
                        color = TvColors.onSurface,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        // Destructive action band
        Column(Modifier.fillMaxWidth()) {
            SettingsSectionHeader(stringResource(R.string.tv_settings_account_section_actions))
            SettingsListAction(
                label = stringResource(R.string.emby_sign_out),
                onClick = {
                    if (!model.busy) {
                        returnToSignOut = true
                        confirm = true
                    }
                },
                modifier = Modifier.focusRequester(entry).focusProperties {
                    up = FocusRequester.Cancel
                    down = FocusRequester.Cancel
                    left = FocusRequester.Cancel
                    right = FocusRequester.Cancel
                },
                detail = stringResource(R.string.tv_settings_account_sign_out_detail),
                destructive = true,
            )
            model.error?.let {
                Text(
                    it,
                    Modifier.padding(start = SettingsContentInset, top = 10.dp),
                    color = TvColors.error,
                    fontSize = 14.sp,
                )
            }
        }
    }

    if (confirm) Panel({ confirm = false }) {
        Text(stringResource(R.string.tv_logout_title), fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
        Text(stringResource(R.string.tv_logout_notice), color = TvMuted, fontSize = 15.sp, lineHeight = 21.sp)
        Row(
            Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
        ) {
            SettingsActionButton(
                stringResource(R.string.emby_cancel),
                { confirm = false },
                Modifier.anchor(focus, cancel),
                tone = SettingsButtonTone.Neutral,
            )
            SettingsActionButton(
                stringResource(R.string.emby_sign_out),
                {
                    confirm = false
                    returnToSignOut = false
                    model.disconnect()
                },
                tone = SettingsButtonTone.Danger,
            )
        }
        LaunchedEffect(Unit) { focus.request(cancel) }
    }
}

@Composable
private fun ColumnScope.AboutSettings(versionName: String, entry: FocusRequester) {
    val input = LocalTvInput.current
    var focused by remember { mutableStateOf(false) }
    val lit = focused && input.remote
    val abis = remember { Build.SUPPORTED_ABIS.joinToString() }

    Column(
        Modifier.fillMaxWidth().weight(1f)
            .focusRequester(entry)
            .onFocusChanged { focused = it.isFocused }
            .focusProperties {
                left = FocusRequester.Cancel
                right = FocusRequester.Cancel
            }
            .focusable()
            .clip(SettingsRowShape)
            .background(if (lit) SettingsFocusFill.copy(alpha = 0.42f) else Color.Transparent)
            .border(2.dp, if (lit) TvColors.primary else Color.Transparent, SettingsRowShape)
            .verticalScroll(rememberScrollState())
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        SettingsBannerCard {
            Box(
                Modifier.size(48.dp).clip(RoundedCornerShape(12.dp))
                    .background(TvColors.primary.copy(alpha = 0.14f))
                    .border(1.dp, TvColors.primary.copy(alpha = 0.30f), RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Default.Info, contentDescription = null, Modifier.size(24.dp), tint = TvColors.primary)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    stringResource(R.string.app_name),
                    color = TvColors.onSurface,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    stringResource(R.string.tv_settings_about_tagline),
                    color = TvMuted,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Column(Modifier.fillMaxWidth()) {
            SettingsSectionHeader(stringResource(R.string.tv_settings_about_section_device))
            SettingsDetailRow(stringResource(R.string.tv_settings_app_version), versionName)
            SettingsDetailRow(stringResource(R.string.device_model), Build.MODEL)
            SettingsDetailRow(
                stringResource(R.string.device_android),
                stringResource(R.string.tv_settings_android_value, Build.VERSION.RELEASE, Build.VERSION.SDK_INT),
            )
            SettingsDetailRow(stringResource(R.string.device_abis), abis, showDivider = false)
        }
    }
}

@Composable
private fun SettingsDetailRow(label: String, value: String, showDivider: Boolean = true) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 50.dp)
                .padding(horizontal = SettingsContentInset, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                label,
                Modifier.weight(1f),
                color = TvMuted,
                fontSize = 15.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                value,
                Modifier.weight(1.4f),
                color = TvColors.onSurface.copy(alpha = 0.90f),
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.End,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (showDivider) {
            Spacer(
                Modifier.fillMaxWidth()
                    .padding(horizontal = SettingsContentInset)
                    .height(1.dp)
                    .background(SettingsHairline)
            )
        }
    }
}
