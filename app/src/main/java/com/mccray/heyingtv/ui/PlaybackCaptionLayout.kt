package com.mccray.heyingtv.ui

import android.graphics.Color
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.View
import android.view.accessibility.CaptioningManager
import androidx.media3.common.MimeTypes
import androidx.media3.common.text.Cue
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.SubtitleView
import com.mccray.heyingtv.PlaybackCaptionEdge
import com.mccray.heyingtv.PlaybackCaptionFont
import com.mccray.heyingtv.PlaybackCaptionPreferences
import com.mccray.heyingtv.PlaybackCaptionStyle
import kotlin.math.ceil
import kotlin.math.roundToInt

internal enum class PlaybackCaptionTrackStyle {
    None, PlainText, StyledText, GraphicOrOther;

    fun usesCustomStyle(overrideStyledText: Boolean) =
        this == PlainText || this == StyledText && overrideStyledText

    fun previewAppearanceEdit(draft: PlaybackCaptionPreferences): PlaybackCaptionPreferences =
        if (this == StyledText && !draft.overrideStyledText) draft.copy(overrideStyledText = true) else draft
}

@androidx.annotation.OptIn(UnstableApi::class)
internal fun playbackCaptionTrackStyle(mime: String?) = when (mime) {
    null -> PlaybackCaptionTrackStyle.None
    MimeTypes.APPLICATION_SUBRIP, MimeTypes.TEXT_VTT, MimeTypes.APPLICATION_MP4VTT -> PlaybackCaptionTrackStyle.PlainText
    MimeTypes.TEXT_SSA, MimeTypes.APPLICATION_TTML, MimeTypes.APPLICATION_TX3G -> PlaybackCaptionTrackStyle.StyledText
    else -> PlaybackCaptionTrackStyle.GraphicOrOther
}

/** Window-coordinate geometry, evaluated only on cue, preference, dock or viewport changes. */
internal fun captionDockOffset(viewportTop: Int, viewportHeight: Int, dockCeiling: Int?): Int =
    if (viewportHeight <= 0 || dockCeiling == null) 0
    else -(viewportTop + viewportHeight - dockCeiling).coerceIn(0, viewportHeight / 2)

internal fun captionProtectedTop(viewportTop: Int, viewportHeight: Int, bottomPadding: Float, cueHeight: Int): Int =
    (viewportTop + viewportHeight - ceil(viewportHeight * bottomPadding).toInt() - cueHeight)
        .coerceAtLeast(viewportTop)

/** Keep a usable text column when the settings panel covers most of a narrow window. */
internal fun captionPreviewInset(viewLeft: Int, viewWidth: Int, rightEdge: Int?): Int =
    if (rightEdge == null) 0 else (viewLeft + viewWidth - rightEdge).coerceIn(0, viewWidth / 2)

/** Media3 lays out the cues. Only bottom-aligned captions with app styling move above the dock. */
@androidx.annotation.OptIn(UnstableApi::class)
internal class PlaybackCaptionLayout(
    private val onProtectedTopChanged: (Int?) -> Unit,
) : View.OnLayoutChangeListener, View.OnAttachStateChangeListener {
    private val location = IntArray(2)
    private val paint = TextPaint()
    private var subtitleView: SubtitleView? = null
    private var trackStyle = PlaybackCaptionTrackStyle.None
    private var cues: List<Cue> = emptyList()
    private var dockCeiling: Int? = null
    private var previewRightEdge: Int? = null
    private var baseRightPadding = 0
    private var preferences = PlaybackCaptionPreferences()
    private var configured = false
    private var stripEmbeddedStyles = false
    private var configuredStyle: PlaybackCaptionStyle? = null
    private var bottomPadding = SubtitleView.DEFAULT_BOTTOM_PADDING_FRACTION
    private var textSize = SubtitleView.DEFAULT_TEXT_SIZE_FRACTION
    private var typeface: android.graphics.Typeface? = null
    private var protectedTop: Int? = null
    private var measuredCues: List<Cue>? = null
    private var measuredWidth = 0
    private var measuredHeight = 0
    private var measuredFullHeight = 0
    private var measuredTop = 0

    fun update(
        view: SubtitleView,
        trackStyle: PlaybackCaptionTrackStyle,
        cues: List<Cue>,
        dockCeiling: Int?,
        preferences: PlaybackCaptionPreferences,
        previewRightEdge: Int? = null,
    ) {
        if (subtitleView !== view) {
            subtitleView?.let(::release)
            subtitleView = view
            baseRightPadding = view.paddingRight
            view.addOnLayoutChangeListener(this)
            view.addOnAttachStateChangeListener(this)
        }
        this.trackStyle = trackStyle
        this.cues = cues
        this.dockCeiling = dockCeiling
        this.previewRightEdge = previewRightEdge
        this.preferences = preferences
        position(view)
    }

    fun release(view: SubtitleView) {
        if (view !== subtitleView) return
        view.removeOnLayoutChangeListener(this)
        view.removeOnAttachStateChangeListener(this)
        setRightPadding(view, baseRightPadding)
        subtitleView = null
        cues = emptyList()
        measuredCues = null
        configured = false
        report(null)
    }

    override fun onLayoutChange(view: View, left: Int, top: Int, right: Int, bottom: Int,
        oldLeft: Int, oldTop: Int, oldRight: Int, oldBottom: Int) {
        if (view === subtitleView && view.isAttachedToWindow) position(view as SubtitleView)
    }

    override fun onViewAttachedToWindow(view: View) {
        if (view !== subtitleView) return
        configured = false
        position(view as SubtitleView)
    }

    override fun onViewDetachedFromWindow(view: View) {
        if (view === subtitleView) report(null)
    }

    private fun configure(view: SubtitleView) {
        val options = preferences.effectiveStyle.takeIf { trackStyle.usesCustomStyle(preferences.overrideStyledText) }
        val strip = options != null && preferences.overrideStyledText
        if (configured && options == configuredStyle && strip == stripEmbeddedStyles) return
        configured = true
        configuredStyle = options
        stripEmbeddedStyles = strip
        measuredCues = null
        val manager = if (options == null) null else
            view.context.getSystemService(CaptioningManager::class.java)?.takeIf { it.isEnabled }
        val style = when {
            options == null -> CaptionStyleCompat.DEFAULT
            manager != null -> CaptionStyleCompat.createFromCaptionStyle(manager.userStyle)
            else -> CaptionStyleCompat(
                Color.BLACK or options.color.rgb,
                (options.opacity.alpha shl 24) or options.background.rgb,
                Color.TRANSPARENT,
                when (options.edge) {
                    PlaybackCaptionEdge.None -> CaptionStyleCompat.EDGE_TYPE_NONE
                    PlaybackCaptionEdge.Outline -> CaptionStyleCompat.EDGE_TYPE_OUTLINE
                    PlaybackCaptionEdge.Shadow -> CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW
                },
                Color.BLACK or options.edgeColor.rgb,
                when (options.font) {
                    PlaybackCaptionFont.System -> null
                    PlaybackCaptionFont.Bold -> Typeface.DEFAULT_BOLD
                    PlaybackCaptionFont.Serif -> Typeface.SERIF
                    PlaybackCaptionFont.Monospace -> Typeface.MONOSPACE
                },
            )
        }
        typeface = style.typeface
        textSize = SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * (manager?.fontScale ?: options?.size?.scale ?: 1f)
        bottomPadding = options?.position?.bottomFraction ?: SubtitleView.DEFAULT_BOTTOM_PADDING_FRACTION
        view.setApplyEmbeddedStyles(!strip)
        view.setStyle(style)
        view.setFractionalTextSize(textSize)
        view.setBottomPaddingFraction(bottomPadding)
    }

    private fun setRightPadding(view: SubtitleView, right: Int) {
        if (view.paddingRight != right) view.setPadding(view.paddingLeft, view.paddingTop, right, view.paddingBottom)
    }

    private fun position(view: SubtitleView) {
        configure(view)
        val custom = trackStyle.usesCustomStyle(preferences.overrideStyledText)
        val rightEdge = previewRightEdge.takeIf { custom }
        if (rightEdge != null || custom && cues.isNotEmpty()) view.getLocationInWindow(location)
        setRightPadding(view, baseRightPadding + captionPreviewInset(location[0], view.width, rightEdge))
        if (!custom || cues.isEmpty()) {
            if (view.translationY != 0f) view.translationY = 0f
            measuredCues = null
            report(null)
            return
        }
        val unshiftedTop = location[1] - view.translationY.roundToInt() + view.paddingTop
        val height = (view.height - view.paddingTop - view.paddingBottom).coerceAtLeast(0)
        val shift = captionDockOffset(unshiftedTop, height, dockCeiling)
        if (view.translationY != shift.toFloat()) view.translationY = shift.toFloat()
        val top = unshiftedTop + shift
        if (!view.isAttachedToWindow || height == 0 || view.width <= view.paddingLeft + view.paddingRight) {
            measuredCues = null
            report(null)
            return
        }
        if (measuredCues == cues && measuredWidth == view.width - view.paddingLeft - view.paddingRight &&
            measuredHeight == height && measuredFullHeight == view.height && measuredTop == top) return
        measuredCues = cues
        measuredWidth = view.width - view.paddingLeft - view.paddingRight
        measuredHeight = height
        measuredFullHeight = view.height
        measuredTop = top
        var boundary: Int? = null
        paint.typeface = typeface
        val availableWidth = view.width - view.paddingLeft - view.paddingRight
        for (cue in cues) {
            val text = cue.text ?: continue
            val bottom = cue.line == Cue.DIMEN_UNSET ||
                cue.lineType == Cue.LINE_TYPE_NUMBER && cue.line < 0
            if (!bottom) continue
            if (cue.verticalType != Cue.TYPE_UNSET) {
                boundary = top
                break
            }
            paint.textSize = if (stripEmbeddedStyles || cue.textSize == Cue.DIMEN_UNSET) height * textSize else when (cue.textSizeType) {
                Cue.TEXT_SIZE_TYPE_ABSOLUTE -> cue.textSize
                Cue.TEXT_SIZE_TYPE_FRACTIONAL -> height * cue.textSize
                Cue.TEXT_SIZE_TYPE_FRACTIONAL_IGNORE_PADDING -> view.height * cue.textSize
                else -> height * textSize
            }
            // Measurement only; rendering remains exclusively Media3. Narrower lines and
            // generous leading cover its text inset, outlines and embedded span metrics.
            val widthFraction = if (cue.size == Cue.DIMEN_UNSET) 1f else cue.size
            val positionFraction = if (cue.position == Cue.DIMEN_UNSET) 1f else when (cue.positionAnchor) {
                Cue.ANCHOR_TYPE_MIDDLE -> 2f * minOf(cue.position, 1f - cue.position)
                Cue.ANCHOR_TYPE_END -> cue.position
                else -> 1f - cue.position
            }
            val width = (availableWidth * minOf(widthFraction, positionFraction) * 0.85f).toInt().coerceAtLeast(1)
            val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .setIncludePad(true)
                .setLineSpacing(0f, 1.2f)
                .build()
            val measuredHeight = layout.height + ceil(paint.textSize * 0.25f).toInt()
            val cueTop = if (cue.line == Cue.DIMEN_UNSET) {
                captionProtectedTop(top, height, bottomPadding, measuredHeight)
            } else {
                // Negative authored numbered lines count up from the viewport bottom.
                val extraLines = (-cue.line - 1f).coerceAtLeast(0f)
                (top + height - measuredHeight - ceil(extraLines * paint.fontSpacing * 1.2f).toInt())
                    .coerceAtLeast(top)
            }
            boundary = boundary?.let { minOf(it, cueTop) } ?: cueTop
        }
        report(boundary)
    }

    private fun report(top: Int?) {
        if (protectedTop == top) return
        protectedTop = top
        onProtectedTopChanged(top)
    }
}
