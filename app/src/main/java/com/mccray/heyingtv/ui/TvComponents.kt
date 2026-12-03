package com.mccray.heyingtv.ui

import android.provider.Settings
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.memory.MemoryCache
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Scale
import com.mccray.heyingtv.EmbyArtworkRef
import com.mccray.heyingtv.EmbyClient
import com.mccray.heyingtv.EmbyItem
import com.mccray.heyingtv.EmbyKind
import com.mccray.heyingtv.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import java.io.IOException
import java.util.Locale
import kotlin.math.abs
import okhttp3.HttpUrl

internal val TvSafe = 48.dp
private val tileShape = RoundedCornerShape(9.dp)
private val LocalImages = staticCompositionLocalOf<ImageLoader> { error("TV artwork requires a session") }

private enum class ArtworkPhase { Loading, Ready, Failed }

@Composable
internal fun ArtworkScope(client: EmbyClient, content: @Composable () -> Unit) {
    val context = LocalContext.current.applicationContext
    val loader = remember(client, context) {
        ImageLoader.Builder(context).okHttpClient { client.artworkClient }
            .memoryCache { MemoryCache.Builder(context).maxSizePercent(0.12).build() }.diskCache(null).build()
    }
    DisposableEffect(loader) { onDispose { loader.shutdown() } }
    CompositionLocalProvider(LocalImages provides loader, content = content)
}

@Composable
internal fun Artwork(
    client: EmbyClient, ref: EmbyArtworkRef?, width: Int, modifier: Modifier = Modifier,
    scale: ContentScale = ContentScale.Crop, alignment: Alignment = Alignment.Center,
    showPlaceholder: Boolean = true,
    fallback: @Composable () -> Unit = {},
) {
    val theme = HeyingTheme.colors
    var phase by remember(client, ref, width) {
        mutableStateOf(if (ref == null) ArtworkPhase.Failed else ArtworkPhase.Loading)
    }
    Box(modifier, contentAlignment = alignment) {
        if (ref == null || phase == ArtworkPhase.Failed || (phase == ArtworkPhase.Loading && !showPlaceholder)) {
            fallback()
        } else if (phase == ArtworkPhase.Loading) {
            ArtworkPlaceholder(theme.skeletonBase, theme.skeletonHighlight, Modifier.fillMaxSize())
        }
        if (ref != null) {
            val url = rememberArtworkUrl(client, ref, width)
            AsyncImage(rememberArtworkRequest(url), null, LocalImages.current, Modifier.fillMaxSize(),
                onSuccess = { phase = ArtworkPhase.Ready }, onError = { phase = ArtworkPhase.Failed },
                contentScale = scale, alignment = alignment)
        }
    }
}

@Composable
private fun rememberArtworkUrl(client: EmbyClient, ref: EmbyArtworkRef, width: Int): HttpUrl =
    remember(client, ref, width) { client.artworkUrl(ref, width) }

@Composable
private fun rememberArtworkRequest(url: HttpUrl, key: MemoryCache.Key? = null): ImageRequest {
    val context = LocalContext.current
    return remember(url, key, context) { ImageRequest.Builder(context).data(url).memoryCacheKey(key).build() }
}

@Composable
private fun MediaCover(client: EmbyClient, ref: EmbyArtworkRef?, width: Int, modifier: Modifier) {
    if (ref == null) return
    val base = HeyingTheme.colors.skeletonBase
    val url = rememberArtworkUrl(client, ref, width)
    val key = remember(url) { MemoryCache.Key(url.toString()) }
    AsyncImage(rememberArtworkRequest(url, key), null, LocalImages.current, modifier,
        placeholder = remember(base) { ColorPainter(base) }, contentScale = ContentScale.Crop)
}

internal const val MaxCoverPrefetch = 8

internal data class AheadCover(val ref: EmbyArtworkRef, val wide: Boolean)

internal fun coverCandidates(items: List<EmbyItem>, start: Int, limit: Int, wide: Boolean): List<AheadCover> =
    buildList {
        for (i in start until minOf(items.size, start + limit.coerceAtMost(MaxCoverPrefetch))) {
            items[i].cardArtwork(wide)?.let { add(AheadCover(it, wide)) }
        }
    }

@Composable
internal fun rememberCoverPrefetcher(client: EmbyClient): CoverPrefetcher {
    val context = LocalContext.current.applicationContext
    val loader = LocalImages.current
    return remember(context, loader, client) { CoverPrefetcher(context, loader, client) }
}

internal class CoverPrefetcher(
    private val context: android.content.Context,
    private val loader: ImageLoader,
    private val client: EmbyClient,
) {
    suspend fun load(covers: List<AheadCover>) {
        if (covers.isEmpty()) return
        // Let the visible requests start first; a new gesture cancels this idle work.
        delay(160)
        for (cover in covers) {
            val width = if (cover.wide) 480 else 320
            val url = client.artworkUrl(cover.ref, width)
            val key = MemoryCache.Key(url.toString())
            if (loader.memoryCache?.get(key) != null) continue
            loader.execute(ImageRequest.Builder(context).data(url).memoryCacheKey(key)
                .size(width, if (cover.wide) 270 else 480)
                .scale(Scale.FILL).precision(Precision.INEXACT).build())
        }
    }
}

/** Once mounted, content does not disappear during a later scroll. */
@Composable
internal fun mountOnceIdle(defer: State<Boolean>): Boolean {
    var mounted by remember(defer) { mutableStateOf(Snapshot.withoutReadObservation { !defer.value }) }
    if (mounted) return true
    if (defer.value) return false
    SideEffect { mounted = true }
    return true
}

/** Keep the platform fling physics; callers defer mounting expensive items only during fast touch motion. */
@Composable
internal fun rememberFastTouchFling(
    fast: MutableState<Boolean>, isScrolling: () -> Boolean, viewportPixels: () -> Int,
): FlingBehavior {
    val input = LocalTvInput.current
    val platform = ScrollableDefaults.flingBehavior()
    val viewport by rememberUpdatedState(viewportPixels)
    val scrolling by rememberUpdatedState(isScrolling)
    LaunchedEffect(input, fast) {
        snapshotFlow { fast.value && (input.remote || !input.touched && !scrolling()) }.collectLatest { idle ->
            if (!idle) return@collectLatest
            // A touch can cancel the current fling to reverse it. Don't mount a batch between the two gestures.
            if (!input.remote) repeat(2) { withFrameNanos {} }
            if (input.remote || !input.touched && !scrolling()) fast.value = false
        }
    }
    return remember(platform, input, fast) {
        object : FlingBehavior {
            override suspend fun ScrollScope.performFling(initialVelocity: Float): Float {
                val height = viewport()
                if (!input.remote && height > 0 && abs(initialVelocity) >= height * 2f) fast.value = true
                val scroll = this
                return with(platform) { scroll.performFling(initialVelocity) }
            }
        }
    }
}

@Composable
private fun ArtworkPlaceholder(base: Color, highlight: Color, modifier: Modifier = Modifier) {
    Spacer(modifier.drawWithCache {
        val sheen = Brush.linearGradient(
            colors = listOf(base, highlight.copy(alpha = 0.42f), base),
            start = Offset.Zero,
            end = Offset(size.width, size.height),
        )
        onDrawBehind { drawRect(sheen) }
    })
}

@Composable
internal fun rememberTvAnimationsEnabled(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f
    }
}

@Composable
internal fun rememberLoadingPulse(): State<Float> {
    if (!rememberTvAnimationsEnabled()) return remember { mutableFloatStateOf(0.72f) }
    return rememberInfiniteTransition(label = "tv-loading").animateFloat(
        initialValue = 0.46f,
        targetValue = 0.94f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 950, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "pulse",
    )
}

@Composable
internal fun TvLoadingInline(label: String, modifier: Modifier = Modifier) {
    val theme = HeyingTheme.colors
    val pulse = rememberLoadingPulse()
    Row(
        modifier.fillMaxWidth().padding(vertical = 18.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.clip(CircleShape)
                .background(theme.panelSurface.copy(alpha = 0.86f))
                .border(1.dp, theme.panelBorder, CircleShape)
                .padding(horizontal = 16.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            repeat(3) { index ->
                Box(Modifier.size(6.dp).drawBehind {
                    val value = pulse.value
                    val opacity = when (index) {
                        0 -> value
                        1 -> (1.36f - value).coerceIn(0.35f, 1f)
                        else -> (value * 0.85f).coerceIn(0.30f, 0.95f)
                    }
                    drawCircle(theme.primary, alpha = opacity)
                })
            }
            Spacer(Modifier.width(2.dp))
            Text(label, color = theme.muted, fontSize = 14.sp)
        }
    }
}

@Composable
internal fun TvShelfSkeleton(
    wide: Boolean,
    count: Int = if (wide) 4 else 6,
    modifier: Modifier = Modifier,
    padding: PaddingValues = PaddingValues(horizontal = TvSafe, vertical = 8.dp),
) {
    val theme = HeyingTheme.colors
    val pulse = rememberLoadingPulse()
    val cardWidth = if (wide) 240.dp else 136.dp
    Row(
        modifier.fillMaxWidth().padding(padding).graphicsLayer { alpha = pulse.value },
        horizontalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        repeat(count) {
            Column(Modifier.width(cardWidth), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    Modifier.fillMaxWidth()
                        .aspectRatio(if (wide) 16f / 9f else 2f / 3f)
                        .clip(tileShape)
                        .background(theme.skeletonBase)
                        .border(1.dp, theme.hairline, tileShape)
                )
                Box(
                    Modifier.fillMaxWidth(0.72f).height(12.dp)
                        .clip(CircleShape)
                        .background(theme.skeletonHighlight.copy(alpha = 0.55f))
                )
                Box(
                    Modifier.fillMaxWidth(0.44f).height(10.dp)
                        .clip(CircleShape)
                        .background(theme.skeletonBase)
                )
            }
        }
    }
}

@Composable
internal fun TvHeroSkeleton(height: Dp = 420.dp, modifier: Modifier = Modifier) {
    val theme = HeyingTheme.colors
    val pulse = rememberLoadingPulse()
    val stageColor = theme.ambientStage
    val bgColor = theme.background
    Box(
        modifier.fillMaxWidth().height(height)
            .drawWithCache {
                val glow = Brush.radialGradient(
                    colors = listOf(stageColor.copy(alpha = 0.50f), bgColor),
                    center = Offset(size.width * 0.72f, size.height * 0.28f),
                    radius = size.width * 0.75f,
                )
                onDrawBehind { drawRect(glow) }
            }
            .graphicsLayer { alpha = pulse.value }
    ) {
        Column(
            Modifier.align(Alignment.BottomStart).fillMaxWidth(0.55f)
                .padding(start = TvSafe, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(Modifier.width(260.dp).height(34.dp).clip(RoundedCornerShape(8.dp)).background(theme.skeletonHighlight.copy(alpha = 0.65f)))
            Box(Modifier.width(180.dp).height(14.dp).clip(CircleShape).background(theme.skeletonBase))
            Box(Modifier.fillMaxWidth(0.9f).height(14.dp).clip(CircleShape).background(theme.skeletonBase))
            Box(Modifier.fillMaxWidth(0.65f).height(14.dp).clip(CircleShape).background(theme.skeletonBase))
            Spacer(Modifier.height(4.dp))
            Box(Modifier.width(132.dp).height(44.dp).clip(RoundedCornerShape(10.dp)).background(theme.skeletonHighlight.copy(alpha = 0.65f)))
        }
    }
}

@Composable
internal fun TvTarget(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    selected: Boolean? = null, plain: Boolean = false, primary: Boolean = false, role: Role = Role.Button,
    scaleOnFocus: Boolean = true, containerColor: Color = MaterialTheme.colorScheme.surface,
    focusBorder: Color? = null,
    content: @Composable () -> Unit,
) {
    val input = LocalTvInput.current
    val theme = HeyingTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val pressed by interaction.collectIsPressedAsState()
    val lit = focused && input.remote
    val scheme = MaterialTheme.colorScheme
    val filledFocus = lit && !plain && focusBorder == null
    val foreground = when {
        !enabled -> theme.muted
        plain && selected == true -> scheme.primary
        filledFocus -> theme.focusInk
        primary -> scheme.onPrimary
        selected == true -> scheme.primary
        else -> scheme.onSurface
    }
    val background = when {
        plain -> Color.Transparent
        filledFocus -> theme.focusIvory
        primary -> scheme.primary
        else -> containerColor
    }
    Box(modifier.heightIn(min = 48.dp)
        .graphicsLayer {
            shape = tileShape
            clip = true
            val scale = if (lit && scaleOnFocus) if (plain) 1.13f else 1.045f else 1f
            scaleX = scale
            scaleY = scale
            alpha = when { pressed -> 0.68f; !enabled -> 0.55f; plain && !lit -> 0.82f; else -> 1f }
        }
        .then(if (background != Color.Transparent) Modifier.background(background) else Modifier)
        .then(if (lit && focusBorder != null) Modifier.border(2.dp, focusBorder, tileShape) else Modifier)
        .then(if (selected != null) Modifier.semantics { this.selected = selected } else Modifier)
        .clickable(interactionSource = interaction, indication = null, enabled = enabled, role = role, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides foreground, content = content)
    }
}

@Composable
internal fun Action(label: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    enabled: Boolean = true, selected: Boolean? = null, primary: Boolean = false) {
    TvTarget(onClick, modifier, enabled, selected, primary = primary) {
        Text(label, Modifier.padding(horizontal = 18.dp, vertical = 9.dp), fontSize = 16.sp)
    }
}

@Composable
internal fun NavIcon(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    selected: Boolean? = null, focusCircle: Boolean = false) {
    val theme = HeyingTheme.colors
    var focused by remember { mutableStateOf(false) }
    val target = modifier.size(48.dp)
        .then(if (focusCircle) Modifier.onFocusChanged { focused = it.isFocused } else Modifier)
    TvTarget(onClick, target, selected = selected, plain = true, scaleOnFocus = !focusCircle) {
        if (focused && LocalTvInput.current.remote) {
            Box(Modifier.fillMaxSize().background(theme.focusIvory, CircleShape), contentAlignment = Alignment.Center) {
                Icon(icon, label, Modifier.size(26.dp), tint = theme.focusInk)
            }
        } else {
            Icon(icon, label, Modifier.size(26.dp))
        }
    }
}

@Composable
internal fun BackIcon(onBack: () -> Unit, modifier: Modifier = Modifier, focusCircle: Boolean = false) =
    NavIcon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.tv_back), onBack, modifier, focusCircle = focusCircle)

@Composable
internal fun TvHeader(title: String, onBack: () -> Unit, modifier: Modifier = Modifier,
    backModifier: Modifier = Modifier, trailing: @Composable RowScope.() -> Unit = {}) {
    Row(modifier.fillMaxWidth().height(64.dp).padding(horizontal = TvSafe),
        horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        BackIcon(onBack, backModifier, focusCircle = true)
        Text(title, Modifier.weight(1f), fontSize = 25.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        trailing()
    }
}

@Composable
internal fun TvStatus(message: String, modifier: Modifier = Modifier, action: @Composable () -> Unit = {}) {
    val theme = HeyingTheme.colors
    Column(modifier.fillMaxWidth().padding(vertical = 18.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Text(message, color = theme.muted, fontSize = 16.sp, textAlign = TextAlign.Center)
        action()
    }
}

@Composable
internal fun Panel(onClose: () -> Unit, content: @Composable () -> Unit) {
    val input = LocalTvInput.current
    val theme = HeyingTheme.colors
    Dialog(onClose, properties = DialogProperties(dismissOnClickOutside = true)) {
        Column(Modifier.observeInput(input).fillMaxWidth().clip(tileShape)
            .background(theme.panelSurface)
            .border(1.dp, theme.panelBorder, tileShape)
            .padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) { content() }
    }
}

/** A light replica while the real card waits for the fast fling to finish. Its cover never waits. */
@Composable
internal fun MediaTilePreview(
    client: EmbyClient, item: EmbyItem, modifier: Modifier = Modifier, wide: Boolean = false, folderFrame: Boolean = false,
) {
    val theme = HeyingTheme.colors
    Box(modifier.aspectRatio(if (wide) 16f / 9f else 2f / 3f)
        .clip(if (folderFrame) FolderArtworkShape else tileShape)
        .background(if (folderFrame) theme.onSurface.copy(alpha = .18f) else theme.skeletonBase)) {
        val cover = if (folderFrame) Modifier.fillMaxSize()
            .padding(start = 5.dp, top = 13.dp, end = 5.dp, bottom = 5.dp).clip(FolderCoverShape)
            else Modifier.fillMaxSize()
        MediaCover(client, item.cardArtwork(wide), if (wide) 480 else 320, cover)
    }
}

private val FolderArtworkShape = GenericShape { size, _ ->
    val w = size.width
    val h = size.height
    val r = w * .035f
    val tab = w * .065f
    moveTo(r, 0f)
    lineTo(w * .31f, 0f)
    lineTo(w * .38f, tab)
    lineTo(w - r, tab)
    quadraticTo(w, tab, w, tab + r)
    lineTo(w, h - r)
    quadraticTo(w, h, w - r, h)
    lineTo(r, h)
    quadraticTo(0f, h, 0f, h - r)
    lineTo(0f, r)
    quadraticTo(0f, 0f, r, 0f)
    close()
}

private val FolderCoverShape = RoundedCornerShape(5.dp)

@Composable
internal fun MediaTile(client: EmbyClient, item: EmbyItem, modifier: Modifier = Modifier,
    wide: Boolean = false, resume: Boolean = false, episode: Boolean = false, folderFrame: Boolean = false,
    librarySummary: Boolean = false,
    selected: Boolean? = null, enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val theme = HeyingTheme.colors
    val title = if (resume) item.seriesTitle ?: item.title else item.title
    val numbering = episodeLabel(item)
    val metadata = when {
        resume -> numbering.orEmpty()
        episode -> listOfNotNull(numbering, if (item.played) stringResource(R.string.tv_watched) else null)
            .joinToString(" · ")
        item.kind == EmbyKind.LIBRARY -> ""
        else -> item.year?.let { start ->
            val end = item.seriesEndYear
            when {
                item.seriesContinuing -> stringResource(R.string.tv_card_year_ongoing, start)
                end != null && end > start -> stringResource(R.string.tv_card_year_range, start, end)
                else -> start.toString()
            }
        }.orEmpty()
    }
    val artwork = item.cardArtwork(wide, episode)
    val showProgress = resume || episode
    val progress = if (showProgress) item.progress else 0f
    TvTarget(onClick, modifier, enabled = enabled, selected = selected,
        scaleOnFocus = false, containerColor = Color.Transparent, focusBorder = theme.primary) {
        val foreground = LocalContentColor.current
        val secondary = foreground.copy(alpha = .68f)
        Column(Modifier.fillMaxWidth()) {
            Box(Modifier.fillMaxWidth().aspectRatio(if (wide) 16f / 9f else 2f / 3f)
                .clip(if (folderFrame) FolderArtworkShape else tileShape)
                .background(if (folderFrame) theme.onSurface.copy(alpha = .18f) else theme.surface)) {
                val coverModifier = if (folderFrame) Modifier.fillMaxSize()
                    .padding(start = 5.dp, top = 13.dp, end = 5.dp, bottom = 5.dp).clip(FolderCoverShape)
                    else Modifier.fillMaxSize()
                val width = if (wide) 480 else 320
                if (artwork != null || item.kind != EmbyKind.LIBRARY) {
                    MediaCover(client, artwork, width, coverModifier)
                } else {
                    val childCover by produceState<Result<EmbyArtworkRef?>?>(null, client, item.id) {
                        value = try { Result.success(client.folderArtwork(item.id)) }
                        catch (e: IOException) { Result.failure(e) }
                    }
                    val result = childCover
                    if (result == null) ArtworkPlaceholder(theme.skeletonBase, theme.skeletonHighlight, coverModifier)
                    else MediaCover(client, result.getOrNull(), width, coverModifier)
                }
                val count = if (librarySummary) {
                    val total by produceState<Int?>(null, client, item.id, item.collectionType) {
                        value = try { client.libraryMediaCount(item.id, item.collectionType) }
                        catch (_: IOException) { null }
                    }
                    total
                } else item.childCount ?: item.unplayedEpisodeCount
                if (count != null) {
                    val label = stringResource(if (librarySummary || item.childCount != null) R.string.tv_card_item_count
                        else R.string.tv_card_unplayed_episodes, count)
                    Text(count.toString(), Modifier.align(Alignment.TopEnd)
                        .padding(top = if (folderFrame) 16.dp else 5.dp, end = if (folderFrame) 8.dp else 5.dp)
                        .widthIn(min = 24.dp).background(theme.badgeCountBg, CircleShape)
                        .padding(horizontal = 5.dp, vertical = 3.dp)
                        .clearAndSetSemantics { contentDescription = label },
                        color = Color.White, fontSize = 12.sp, maxLines = 1, textAlign = TextAlign.Center)
                }
                item.rating?.let { RatingRibbon(it, theme.ratingRibbonBg, theme.ratingRibbonText, Modifier.align(Alignment.BottomEnd)) }
                if (selected == true) {
                    Icon(Icons.Default.Check, contentDescription = null,
                        Modifier.align(Alignment.TopStart).padding(6.dp).size(26.dp)
                            .background(theme.primary, CircleShape).padding(4.dp),
                        tint = MaterialTheme.colorScheme.onPrimary)
                }
            }
            if (showProgress) {
                Box(Modifier.fillMaxWidth().padding(start = 2.dp, top = 3.dp, end = 2.dp).height(3.dp)
                    .clip(CircleShape).background(if (progress > 0f) foreground.copy(alpha = .20f) else Color.Transparent)) {
                    if (progress > 0f) Box(Modifier.fillMaxWidth(progress).height(3.dp).background(theme.primary))
                }
            }
            Column(Modifier.fillMaxWidth().padding(horizontal = 5.dp, vertical = 6.dp)) {
                Text(title, Modifier.fillMaxWidth(), color = foreground, fontSize = 15.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                if (item.kind != EmbyKind.LIBRARY) {
                    Text(metadata, Modifier.fillMaxWidth(), color = secondary, fontSize = 12.sp, minLines = 1, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                }
                if (episode) Text(item.overview.orEmpty(), Modifier.fillMaxWidth(), color = secondary,
                    fontSize = 12.sp, minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
            }
        }
    }
}

private fun EmbyItem.cardArtwork(wide: Boolean, episode: Boolean = false): EmbyArtworkRef? = if (wide) {
    thumb?.takeIf { it.itemId == id } ?: poster?.takeIf { episode && it.itemId == id } ?: thumb ?: backdrop ?: poster
} else poster ?: thumb ?: backdrop

@Composable
private fun RatingRibbon(score: Float, ribbonColor: Color, textColor: Color, modifier: Modifier) {
    Box(modifier.size(52.dp).drawWithCache {
        val corner = Path().apply {
            moveTo(0f, size.height)
            lineTo(size.width, 0f)
            lineTo(size.width, size.height)
            close()
        }
        onDrawBehind { drawPath(corner, ribbonColor) }
    }, contentAlignment = Alignment.Center) {
        Text("★ ${rating(score)}", Modifier.offset(x = 8.dp, y = 8.dp).rotate(-45f),
            color = textColor, fontSize = 12.sp, maxLines = 1, textAlign = TextAlign.Center)
    }
}

internal fun rating(value: Float): String = String.format(Locale.ROOT, "%.1f", value)
internal fun clock(ms: Long): String {
    val seconds = ms.coerceAtLeast(0) / 1_000
    return if (seconds >= 3_600) String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3_600, seconds / 60 % 60, seconds % 60)
    else String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)
}
internal fun episodeLabel(item: EmbyItem): String? = when {
    item.kind != EmbyKind.EPISODE -> null
    item.seasonNumber != null && item.episodeNumber != null -> "S${item.seasonNumber} · E${item.episodeNumber}"
    item.episodeNumber != null -> "E${item.episodeNumber}"
    else -> null
}
