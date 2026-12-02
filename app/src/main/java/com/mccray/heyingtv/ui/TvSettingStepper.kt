package com.mccray.heyingtv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalTextStyle
import androidx.tv.material3.Text
import com.mccray.heyingtv.R

internal val SettingsRowInset = 8.dp
private val SettingsStepSize = 36.dp
private val SettingsStepGap = 4.dp
private val StepperPillShape = RoundedCornerShape(8.dp)
// Read-only rows reserve the same trailing column as the increment control.
internal val SettingsStepperValueTail = SettingsStepSize + SettingsStepGap

@Composable
internal fun TvSettingStepper(
    label: String, value: String, previous: Boolean, next: Boolean, modifier: Modifier = Modifier,
    valueWidth: Dp = 82.dp, valueAlign: TextAlign = TextAlign.Center, onStep: (Int) -> Unit,
) {
    val remote = LocalTvInput.current.remote
    val theme = HeyingTheme.colors
    var focused by remember { mutableStateOf(false) }
    val highlighted = focused && remote

    Row(
        modifier.fillMaxWidth()
            .heightIn(min = 48.dp)
            .onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent {
                val direction = when (it.key) {
                    Key.DirectionLeft -> -1
                    Key.DirectionRight -> 1
                    else -> return@onPreviewKeyEvent false
                }
                if (it.type == KeyEventType.KeyDown && (if (direction < 0) previous else next)) onStep(direction)
                true
            }
            .semantics { contentDescription = label; stateDescription = value }
            .focusable()
            .playbackMenuFocus(highlighted)
            .padding(start = 8.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            Modifier.width(3.dp).height(20.dp).clip(CircleShape)
                .background(if (highlighted) theme.primary else Color.Transparent)
        )
        Text(
            label,
            Modifier.weight(1f),
            color = if (highlighted) theme.onSurface else theme.onSurface.copy(alpha = 0.90f),
            fontSize = 15.sp,
            fontWeight = if (highlighted) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(SettingsStepGap),
        ) {
            SettingStep(
                Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                stringResource(R.string.settings_decrease, label),
                previous,
                highlighted,
            ) { onStep(-1) }
            Box(
                Modifier.width(valueWidth).height(32.dp)
                    .clip(StepperPillShape)
                    .background(if (highlighted) theme.primary else Color.White.copy(alpha = 0.06f))
                    .padding(horizontal = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    value,
                    color = if (highlighted) theme.onPrimary else theme.onSurface,
                    textAlign = valueAlign,
                    fontSize = 14.sp,
                    fontWeight = if (highlighted) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                )
            }
            SettingStep(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                stringResource(R.string.settings_increase, label),
                next,
                highlighted,
            ) { onStep(1) }
        }
    }
}

@Composable
private fun SettingStep(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    highlighted: Boolean,
    onClick: () -> Unit,
) {
    val theme = HeyingTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val tint = when {
        !enabled -> theme.muted.copy(alpha = 0.24f)
        highlighted -> theme.onSurface
        else -> theme.muted.copy(alpha = 0.80f)
    }
    Box(
        Modifier.size(SettingsStepSize)
            .focusProperties { canFocus = false }
            .graphicsLayer { alpha = if (pressed && enabled) 0.55f else 1f }
            .clip(StepperPillShape)
            .semantics { contentDescription = label }
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, Modifier.size(20.dp), tint = tint)
    }
}
