package com.mccray.heyingtv.ui

import android.graphics.Color
import android.view.View
import android.view.accessibility.CaptioningManager
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.SubtitleView
import kotlin.math.roundToInt

/** Moves the subtitle layer, not the video viewport. Author-positioned tracks never get a ceiling. */
@androidx.annotation.OptIn(UnstableApi::class)
internal class PlaybackCaptionLayout : View.OnLayoutChangeListener {
    private val location = IntArray(2)
    private var ceiling: Int? = null
    private var plainTextStyle = false

    fun update(view: SubtitleView, plainText: Boolean, ceiling: Int?) {
        if (plainTextStyle != plainText) {
            plainTextStyle = plainText
            val accessibility = view.context.getSystemService(CaptioningManager::class.java)?.isEnabled == true
            if (plainText && !accessibility) view.setStyle(outlinedStyle) else view.setUserDefaultStyle()
        }
        this.ceiling = ceiling
        position(view)
    }

    override fun onLayoutChange(view: View, left: Int, top: Int, right: Int, bottom: Int,
        oldLeft: Int, oldTop: Int, oldRight: Int, oldBottom: Int) = position(view)

    private fun position(view: View) {
        val translated = ceiling?.takeIf { view.height > 0 }?.let { top ->
            view.getLocationInWindow(location)
            val unshiftedBottom = location[1] - view.translationY.roundToInt() + view.height
            -(unshiftedBottom - top).coerceIn(0, view.height / 2).toFloat()
        } ?: 0f
        if (view.translationY != translated) view.translationY = translated
    }

    private companion object {
        val outlinedStyle = CaptionStyleCompat(Color.WHITE, Color.TRANSPARENT, Color.TRANSPARENT,
            CaptionStyleCompat.EDGE_TYPE_OUTLINE, Color.BLACK, null)
    }
}
