package com.mccray.heyingtv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalTextStyle
import androidx.tv.material3.Text
import com.mccray.heyingtv.PlaybackSegmentKind
import com.mccray.heyingtv.PlaybackSegmentSource
import com.mccray.heyingtv.PlaybackSegmentSourceOrder
import com.mccray.heyingtv.PlaybackSettings
import com.mccray.heyingtv.R

private val SegmentHintShape = RoundedCornerShape(8.dp)
private val SegmentRankShape = RoundedCornerShape(7.dp)
private val SegmentControlShape = RoundedCornerShape(8.dp)
private val SegmentRankWidth = 28.dp
private val SegmentStatusWidth = 88.dp

@Composable
internal fun SegmentSourceSettings(
    settings: PlaybackSettings,
    requesters: List<FocusRequester>,
    previous: FocusRequester,
    next: FocusRequester,
) {
    val preferences = settings.value.segmentSources
    val sources = PlaybackSegmentKind.entries.flatMap { kind -> preferences[kind].order.map { kind to it } }
    fun focus(kind: PlaybackSegmentKind, source: PlaybackSegmentSource) =
        requesters[kind.ordinal * PlaybackSegmentSource.entries.size + source.ordinal]

    fun updateOrder(kind: PlaybackSegmentKind, transform: (PlaybackSegmentSourceOrder) -> PlaybackSegmentSourceOrder) {
        val current = settings.value
        settings.update(current.copy(segmentSources = current.segmentSources.withOrder(
            kind, transform(current.segmentSources[kind]),
        )))
    }

    PlaybackSegmentKind.entries.forEach { kind ->
        SegmentSourceGroup(
            kind = kind,
            order = preferences[kind],
            showControlsHint = kind == PlaybackSegmentKind.Intro,
            focusFor = { source -> focus(kind, source) },
            upTarget = { source ->
                sources.getOrNull(sources.indexOf(kind to source) - 1)?.let { focus(it.first, it.second) } ?: previous
            },
            downTarget = { source ->
                sources.getOrNull(sources.indexOf(kind to source) + 1)?.let { focus(it.first, it.second) } ?: next
            },
            onToggle = { source -> updateOrder(kind) { it.toggle(source) } },
            onMove = { source, delta -> updateOrder(kind) { it.move(source, delta) } },
        )
    }
}

@Composable
private fun SegmentSourceGroup(
    kind: PlaybackSegmentKind,
    order: PlaybackSegmentSourceOrder,
    showControlsHint: Boolean,
    focusFor: (PlaybackSegmentSource) -> FocusRequester,
    upTarget: (PlaybackSegmentSource) -> FocusRequester,
    downTarget: (PlaybackSegmentSource) -> FocusRequester,
    onToggle: (PlaybackSegmentSource) -> Unit,
    onMove: (PlaybackSegmentSource, Int) -> Unit,
) {
    val theme = HeyingTheme.colors
    val enabledCount = order.order.count { it !in order.disabled }
    Column(Modifier.fillMaxWidth()) {
        SettingsSectionHeader(
            title = stringResource(
                if (kind == PlaybackSegmentKind.Intro) R.string.segments_intro_sources else R.string.segments_credits_sources,
            ),
            trailing = stringResource(R.string.segments_sources_enabled_count, enabledCount, order.order.size),
        )
        if (showControlsHint) {
            Box(
                Modifier.fillMaxWidth()
                    .padding(horizontal = SettingsContentInset)
                    .padding(bottom = 8.dp)
                    .clip(SegmentHintShape)
                    .background(theme.controlSurface.copy(alpha = 0.65f))
                    .border(1.dp, theme.panelBorder, SegmentHintShape)
                    .padding(horizontal = 12.dp, vertical = 7.dp),
            ) {
                Text(
                    stringResource(R.string.segments_source_controls),
                    color = theme.muted,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                )
            }
        }
        order.order.forEachIndexed { index, source ->
            key(source) {
                SegmentSourceRow(
                    rank = index + 1,
                    source = source,
                    enabled = source !in order.disabled,
                    canRaise = index > 0,
                    canLower = index < order.order.lastIndex,
                    showDivider = index < order.order.lastIndex,
                    modifier = Modifier.focusRequester(focusFor(source)).focusProperties {
                        up = upTarget(source)
                        down = downTarget(source)
                        left = FocusRequester.Cancel
                        right = FocusRequester.Cancel
                    },
                    onToggle = { onToggle(source) },
                    onMove = { delta -> onMove(source, delta) },
                )
            }
        }
    }
}

@Composable
private fun SegmentSourceRow(
    rank: Int,
    source: PlaybackSegmentSource,
    enabled: Boolean,
    canRaise: Boolean,
    canLower: Boolean,
    showDivider: Boolean,
    modifier: Modifier,
    onToggle: () -> Unit,
    onMove: (Int) -> Unit,
) {
    val theme = HeyingTheme.colors
    val bringIntoView = remember { BringIntoViewRequester() }
    Column(Modifier.fillMaxWidth()) {
        // The keyed row keeps focus when moved, so focus alone won't scroll to its new position.
        SettingsInteractiveRow(
            onClick = onToggle,
            modifier = modifier.bringIntoViewRequester(bringIntoView).onPreviewKeyEvent { event ->
                val delta = when (event.key) {
                    Key.DirectionLeft -> -1
                    Key.DirectionRight -> 1
                    else -> return@onPreviewKeyEvent false
                }
                if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0 &&
                    (delta < 0 && canRaise || delta > 0 && canLower)
                ) {
                    onMove(delta)
                }
                true
            },
        ) { focused ->
            LaunchedEffect(rank, focused) {
                if (focused) {
                    withFrameNanos {}
                    bringIntoView.bringIntoView()
                }
            }
            val rankFill = when {
                focused -> theme.primary.copy(alpha = 0.22f)
                enabled -> Color.White.copy(alpha = 0.07f)
                else -> Color.White.copy(alpha = 0.04f)
            }
            val rankText = when {
                focused -> theme.primary
                enabled -> theme.onSurface.copy(alpha = 0.85f)
                else -> theme.muted.copy(alpha = 0.65f)
            }
            val labelColor = when {
                focused && enabled -> theme.onSurface
                focused -> theme.onSurface.copy(alpha = 0.78f)
                enabled -> theme.onSurface.copy(alpha = 0.92f)
                else -> theme.muted
            }
            Box(
                Modifier.width(SegmentRankWidth).height(24.dp)
                    .clip(SegmentRankShape)
                    .background(rankFill),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    "$rank",
                    color = rankText,
                    fontSize = 13.sp,
                    fontWeight = if (focused) FontWeight.SemiBold else FontWeight.Medium,
                    textAlign = TextAlign.Center,
                    style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                )
            }
            Text(
                segmentSourceLabel(source),
                Modifier.weight(1f),
                color = labelColor,
                fontSize = 16.sp,
                fontWeight = if (focused) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                ReorderSegmentSource(
                    icon = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                    label = stringResource(R.string.segments_source_raise),
                    enabled = canRaise,
                    focused = focused,
                ) { onMove(-1) }
                Box(Modifier.width(SegmentStatusWidth), contentAlignment = Alignment.Center) {
                    SettingsBadge(
                        text = stringResource(if (enabled) R.string.segments_enabled else R.string.segments_disabled),
                        accent = if (enabled) theme.primary else theme.muted,
                        dot = true,
                    )
                }
                ReorderSegmentSource(
                    icon = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    label = stringResource(R.string.segments_source_lower),
                    enabled = canLower,
                    focused = focused,
                ) { onMove(1) }
            }
        }
        if (showDivider) {
            Spacer(
                Modifier.fillMaxWidth()
                    .padding(horizontal = SettingsContentInset)
                    .height(1.dp)
                    .background(theme.hairline),
            )
        }
    }
}

@Composable
private fun ReorderSegmentSource(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    focused: Boolean,
    onClick: () -> Unit,
) {
    val theme = HeyingTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val tint = when {
        !enabled -> theme.muted.copy(alpha = 0.24f)
        focused -> theme.onSurface
        else -> theme.muted.copy(alpha = 0.80f)
    }
    Box(
        Modifier.width(36.dp).height(32.dp)
            .focusProperties { canFocus = false }
            .graphicsLayer { alpha = if (pressed && enabled) 0.55f else 1f }
            .clip(SegmentControlShape)
            .semantics { contentDescription = label }
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, Modifier.size(20.dp), tint = tint)
    }
}

@Composable
internal fun segmentSourceLabel(source: PlaybackSegmentSource): String = stringResource(when (source) {
    PlaybackSegmentSource.Episode -> R.string.segments_source_episode
    PlaybackSegmentSource.Emby -> R.string.segments_source_emby
    PlaybackSegmentSource.TheIntroDb -> R.string.segments_source_theintrodb
    PlaybackSegmentSource.IntroDb -> R.string.segments_source_introdb
    PlaybackSegmentSource.Local -> R.string.segments_source_local
})
