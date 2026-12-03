package com.mccray.heyingtv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Text
import com.mccray.heyingtv.EpisodeRangeSize
import com.mccray.heyingtv.R

@Composable
internal fun EpisodeRangePicker(
    totalCount: Int,
    activeStart: Int,
    onDismiss: () -> Unit,
    onSelect: (Int) -> Unit,
) {
    val rangeCount = (totalCount - 1) / EpisodeRangeSize + 1
    val activeIndex = activeStart / EpisodeRangeSize
    val gridState = rememberLazyGridState(initialFirstVisibleItemIndex = activeIndex)
    val activeFocusRequester = remember { FocusRequester() }
    val panelShape = RoundedCornerShape(20.dp)

    val theme = HeyingTheme.colors

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        val focused = LocalWindowInfo.current.isWindowFocused
        LaunchedEffect(activeIndex, focused) {
            if (focused) {
                gridState.reveal(activeIndex)
                withFrameNanos { }
                activeFocusRequester.requestFocus()
            }
        }
        Column(
            modifier = Modifier
                .padding(horizontal = 48.dp, vertical = 32.dp)
                .widthIn(min = 420.dp, max = 640.dp)
                .heightIn(max = 520.dp)
                .clip(panelShape)
                .background(theme.panelSurface)
                .border(1.dp, theme.panelBorder, panelShape)
                .padding(horizontal = 28.dp, vertical = 24.dp),
        ) {
            Text(
                text = stringResource(R.string.tv_detail_range_picker_title),
                color = theme.onSurface,
                fontSize = 24.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.tv_detail_range_picker_hint),
                color = theme.muted,
                fontSize = 15.sp,
                lineHeight = 20.sp,
            )
            Spacer(modifier = Modifier.height(18.dp))
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                state = gridState,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(2.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false),
            ) {
                items(rangeCount) { index ->
                    val start = index * EpisodeRangeSize
                    val end = minOf(start.toLong() + EpisodeRangeSize, totalCount.toLong()).toInt()
                    val isActive = index == activeIndex
                    TvTarget(
                        onClick = { onSelect(start) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(
                                if (isActive) {
                                    Modifier.focusRequester(activeFocusRequester)
                                } else {
                                    Modifier
                                },
                            ),
                        selected = isActive,
                        scaleOnFocus = false,
                        containerColor = theme.background,
                    ) {
                        Text(
                            text = stringResource(R.string.tv_detail_range_value, start + 1, end),
                            fontSize = 18.sp,
                            fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 14.dp),
                        )
                    }
                }
            }
        }
    }
}
