package app.reocom

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.view.animation.LinearInterpolator

/** Rings expanding from the logo, one after another. */
private class Waves(context: Context) : View(context) {
    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3 * d; color = 0xFF03A9F4.toInt() }
    private var t = 0f
    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 2600
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener { t = it.animatedValue as Float; invalidate() }
    }

    fun begin() { if (!animator.isStarted) animator.start() }
    fun end() { animator.cancel() }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val from = 56 * d  // the logo's edge
        val to = minOf(width, height) / 2f
        for (i in 0 until 3) {
            val phase = (t + i / 3f) % 1f
            paint.alpha = ((1f - phase) * (1f - phase) * 150).toInt()
            canvas.drawCircle(cx, cy, from + (to - from) * phase, paint)
        }
    }
}

/**
 * The ringing screen: the logo shaking like a bell inside expanding rings, who is at the door, a place for the camera's
 * round badge, a slider to answer, and a button to deny. It sits under the call screen, whose live video floats over [badgeSlot].
 */
class RingOverlay(context: Context) : FrameLayout(context) {
    var onAnswer: (() -> Unit)? = null
    var onDeny: (() -> Unit)? = null
    /** The person opened the quick options: the ring has done its job and is silenced. */
    var onQuickOpened: (() -> Unit)? = null

    private val d = resources.displayMetrics.density
    private val waves = Waves(context)
    private val logo = ImageView(context)
    private val name = Ui.text(context, "", 30f, bold = true)
    private val subtitle = Ui.text(context, context.getString(R.string.ring_subtitle), 17f, Ui.MUTED)
    private val slider = SlideToAnswer(context, context.getString(R.string.slide_to_answer))
    private val deny = DenyControl(context)
    /** The quick options card. It belongs on the top layer of the screen, above the live camera view, so the activity places it there. */
    val popup = QuickPopup(context)
    private lateinit var quickButton: android.widget.Button
    private var quickPress: ((QuickOption, QuickChip) -> Unit)? = null

    /** Where the camera badge goes; the call screen's video is moved over it. */
    val badgeSlot = View(context)
    private var shake: ObjectAnimator? = null

    init {
        background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xFF0B2A3D.toInt(), 0xFF0E1014.toInt(), 0xFF0E1014.toInt()))
        logo.setImageDrawable(ringLogo(context))
        val logoBox = FrameLayout(context).apply {
            addView(waves, LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(logo, LayoutParams((104 * d).toInt(), (104 * d).toInt(), Gravity.CENTER))
        }
        // The thin ring around the camera badge.
        val badgeRing = View(context).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x00000000); setStroke((2 * d).toInt(), 0x66FFFFFF) } }
        val badgeBox = FrameLayout(context).apply {
            addView(badgeRing, LayoutParams((BADGE_DP + 14) * d.toInt(), (BADGE_DP + 14) * d.toInt(), Gravity.CENTER))
            addView(badgeSlot, LayoutParams((BADGE_DP * d).toInt(), (BADGE_DP * d).toInt(), Gravity.CENTER))
        }
        quickButton = Ui.button(context, context.getString(R.string.quick_options), Ui.Kind.TONAL, 52) { toggleQuick() }.apply {
            visibility = View.GONE
            compoundDrawablePadding = (10 * d).toInt()
            setCompoundDrawablesWithIntrinsicBounds(R.drawable.ic_bolt, 0, 0, 0)
        }
        // Answer and deny share a row: the slider, with room beside it for the deny control, which sits on top of the screen.
        val answerRow = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(slider, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(View(context), LinearLayout.LayoutParams((72 * d).toInt() + (12 * d).toInt(), (72 * d).toInt()))
        }
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(View(context), LinearLayout.LayoutParams(0, 0, 1f))
            addView(logoBox, LinearLayout.LayoutParams((210 * d).toInt(), (210 * d).toInt()))
            addView(name.apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
            addView(subtitle.apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = (4 * d).toInt() })
            addView(View(context), LinearLayout.LayoutParams(0, 0, 1f))
            addView(badgeBox, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = (16 * d).toInt(); bottomMargin = (16 * d).toInt() })
            addView(View(context), LinearLayout.LayoutParams(0, 0, 1f))
            addView(quickButton, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = (20 * d).toInt() })
            addView(answerRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = (8 * d).toInt() })
        }
        Ui.fitSystemBars(column, extraDp = 24, bottomExtraDp = 24)
        addView(column, LayoutParams(MATCH_PARENT, MATCH_PARENT))
        // The deny control is over everything at the bottom right, beside the slider, and unfolds upward.
        addView(deny, LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.END).apply { bottomMargin = (32 * d).toInt(); marginEnd = (24 * d).toInt() })
        setOnApplyWindowInsetsListener { _, insets ->
            val bars = insets.getInsets(android.view.WindowInsets.Type.systemBars())
            (deny.layoutParams as LayoutParams).apply { bottomMargin = bars.bottom + (32 * d).toInt(); marginEnd = bars.right + (24 * d).toInt() }
            deny.requestLayout()
            insets
        }
        slider.onAnswer = { onAnswer?.invoke() }
        deny.onDeny = { onDeny?.invoke() }
    }

    /** The quick options: one button, opening a card with a row for each. Opening it silences the ring. */
    fun setQuick(options: List<QuickOption>, press: (QuickOption, QuickChip) -> Unit) {
        quickPress = press
        popup.rows.set(options) { option, chip ->
            press(option, chip)
            popup.postDelayed({ popup.hide() }, 900)  // long enough to see it was taken
        }
        quickButton.visibility = if (options.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun toggleQuick() {
        if (popup.isShowing) { popup.hide(); return }
        onQuickOpened?.invoke()
        popup.show(quickButton)
    }

    /** The logo on its blue disc, as in the app icon. */
    private fun ringLogo(context: Context): android.graphics.drawable.Drawable {
        val disc = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFF03A9F4.toInt()) }
        val glyph = context.getDrawable(R.drawable.ic_launcher_foreground)!!
        return android.graphics.drawable.LayerDrawable(arrayOf(disc, glyph))
    }

    fun begin(doorbell: String) {
        name.text = doorbell
        slider.reset()
        deny.reset()
        popup.visibility = View.GONE
        waves.begin()
        // A bell's shake: a quick burst of swings, then a still moment, over and over.
        shake?.cancel()
        shake = ObjectAnimator.ofFloat(logo, View.ROTATION, 0f, -14f, 14f, -13f, 13f, -10f, 10f, -6f, 6f, 0f, 0f, 0f, 0f, 0f).apply {
            duration = 1700
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            start()
        }
    }

    fun end() {
        waves.end()
        shake?.cancel()
        logo.rotation = 0f
    }

    companion object { const val BADGE_DP = 150 }
}
