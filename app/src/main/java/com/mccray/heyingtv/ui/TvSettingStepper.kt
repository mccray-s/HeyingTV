package com.mccray.heyingtv.ui

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.*
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.LocalTextStyle
import androidx.tv.material3.Text
import com.mccray.heyingtv.R

internal val SettingsRowInset = 8.dp
private val SettingsStepSize = 48.dp
private val SettingsStepGap = 4.dp
// Read-only rows reserve the same trailing column as the increment control.
internal val SettingsStepperValueTail = SettingsStepSize + SettingsStepGap

@Composable
internal fun TvSettingStepper(
    label: String, value: String, previous: Boolean, next: Boolean, modifier: Modifier = Modifier,
    valueWidth: Dp = 80.dp, valueAlign: TextAlign = TextAlign.Center, onStep: (Int) -> Unit,
) {
    val remote = LocalTvInput.current.remote
    val theme = HeyingTheme.colors
    var focused by remember { mutableStateOf(false) }
    val highlighted = focused && remote
    Row(modifier.fillMaxWidth()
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
        .padding(horizontal = SettingsRowInset),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(SettingsStepGap)) {
        Text(label, Modifier.weight(1f), fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        SettingStep("−", stringResource(R.string.settings_decrease, label), previous) { onStep(-1) }
        Text(value, Modifier.width(valueWidth), color = if (highlighted) theme.primary else theme.onSurface,
            textAlign = valueAlign, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"))
        SettingStep("+", stringResource(R.string.settings_increase, label), next) { onStep(1) }
    }
}

@Composable
private fun SettingStep(symbol: String, label: String, enabled: Boolean, onClick: () -> Unit) {
    TvTarget(onClick, Modifier.size(SettingsStepSize).focusProperties { canFocus = false }.semantics { contentDescription = label },
        enabled = enabled, plain = true) {
        Text(symbol, fontSize = 21.sp)
    }
}
