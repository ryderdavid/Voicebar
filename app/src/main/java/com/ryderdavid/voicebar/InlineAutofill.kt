package com.ryderdavid.voicebar

import android.content.Context
import android.graphics.Color
import android.graphics.RectF
import android.graphics.drawable.Icon
import android.util.Size
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InlineSuggestionsRequest
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.inline.InlinePresentationSpec
import androidx.annotation.RequiresApi
import androidx.autofill.inline.UiVersions
import androidx.autofill.inline.common.ImageViewStyle
import androidx.autofill.inline.common.TextViewStyle
import androidx.autofill.inline.common.ViewStyle
import androidx.autofill.inline.v1.InlineSuggestionUi
import kotlin.math.roundToInt

/**
 * voicebar-c1w: the autofill service's own suggestions (1Password's logins, say) in the tap
 * keyboard's strip, through Android 11's inline autofill: VoiceBar asks for them in the style below,
 * the service draws each one, and a tap on it is the service's to fill. VoiceBar never sees what's in
 * them. https://developer.android.com/identity/autofill/ime-autofill
 */
@RequiresApi(30)
object InlineAutofill {
    const val MAX = 6
    const val CHIP_DP = 36f

    /** What VoiceBar asks the autofill service for: up to [MAX] chips, [CHIP_DP] high, in the keyboard's light or [dark] look. */
    fun request(context: Context, dark: Boolean): InlineSuggestionsRequest {
        val d = context.resources.displayMetrics.density
        fun px(dp: Float) = (dp * d).roundToInt()
        val ink = if (dark) Color.parseColor("#FFE8EAED") else Color.parseColor("#FF202124")
        val faint = if (dark) Color.parseColor("#FFBDC1C6") else Color.parseColor("#FF5F6368")
        val chip = Icon.createWithResource(context, if (dark) R.drawable.inline_chip_dark else R.drawable.inline_chip)
        val style = InlineSuggestionUi.newStyleBuilder()
            .setSingleIconChipStyle(ViewStyle.Builder().setBackground(chip).setPadding(px(8f), 0, px(8f), 0).build())
            .setChipStyle(ViewStyle.Builder().setBackground(chip).setPadding(px(12f), 0, px(12f), 0).build())
            .setStartIconStyle(ImageViewStyle.Builder().setLayoutMargin(0, 0, px(6f), 0).build())
            .setTitleStyle(TextViewStyle.Builder().setTextColor(ink).setTextSize(15f).build())
            .setSubtitleStyle(TextViewStyle.Builder().setTextColor(faint).setTextSize(12f).setLayoutMargin(px(6f), 0, 0, 0).build())
            .setEndIconStyle(ImageViewStyle.Builder().setLayoutMargin(px(6f), 0, 0, 0).build())
            .build()
        val styles = UiVersions.newStylesBuilder().addStyle(style).build()
        val h = px(CHIP_DP)
        val spec = InlinePresentationSpec.Builder(Size(px(40f), h), Size(px(320f), h)).setStyle(styles).build()
        return InlineSuggestionsRequest.Builder(listOf(spec)).setMaxSuggestionCount(MAX).build()
    }
}

/**
 * The row the autofill service's chips sit in, laid over the tap keyboard's strip (they're views of
 * their own, which the keyboard's drawn strip can't hold). Scrolls sideways when they don't fit.
 */
class InlineStrip(context: Context) : HorizontalScrollView(context) {
    private val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private var placed: RectF? = null

    init {
        isHorizontalScrollBarEnabled = false
        isFillViewport = true
        visibility = GONE
        addView(row, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT))
        layoutParams = FrameLayout.LayoutParams(0, 0)
    }

    val chips: Int get() = row.childCount

    /** The service's chips, in its order (replacing any before). */
    fun show(views: List<View>) {
        row.removeAllViews()
        val gap = (6 * resources.displayMetrics.density).roundToInt()
        for (v in views) row.addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginStart = gap; marginEnd = gap
        })
        if (views.isEmpty()) place(null)
    }

    fun clear() = show(emptyList())

    /** Over [r] (in the parent's coordinates), or hidden when null. Only lays out again when it moved. */
    fun place(r: RectF?) {
        val target = r?.takeIf { chips > 0 }
        if (target == placed) return
        placed = target?.let(::RectF)
        if (target == null) { visibility = GONE; return }
        layoutParams = (layoutParams as FrameLayout.LayoutParams).apply {
            width = target.width().roundToInt(); height = target.height().roundToInt()
            leftMargin = target.left.roundToInt(); topMargin = target.top.roundToInt()
            gravity = Gravity.TOP or Gravity.START
        }
        visibility = VISIBLE
    }
}
