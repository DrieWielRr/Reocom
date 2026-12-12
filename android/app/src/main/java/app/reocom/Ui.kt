package app.reocom

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.widget.Button
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** The look of the app: one dark palette, rounded shapes, and the few building blocks every screen uses. */
object Ui {
    const val BG = 0xFF0E1014.toInt()
    const val SURFACE = 0xFF171A21.toInt()
    const val SURFACE2 = 0xFF20242D.toInt()
    const val OUTLINE = 0xFF2B303B.toInt()
    const val TEXT = 0xFFE8EAED.toInt()
    const val MUTED = 0xFF9AA0A6.toInt()
    const val PRIMARY = 0xFF4FC3F7.toInt()
    const val ON_PRIMARY = 0xFF00131C.toInt()
    const val GREEN = 0xFF2E9E57.toInt()
    const val RED = 0xFFE5484D.toInt()
    const val AMBER = 0xFFFFA726.toInt()

    enum class Kind { PRIMARY, TONAL, DANGER, GHOST }

    fun dp(context: Context, value: Int) = (value * context.resources.displayMetrics.density).toInt()

    fun shape(context: Context, color: Int, radiusDp: Int, stroke: Int? = null) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(context, radiusDp).toFloat()
        if (stroke != null) setStroke(dp(context, 1), stroke)
    }

    /** A rounded background that reacts to touch. */
    fun surface(context: Context, color: Int, radiusDp: Int, stroke: Int? = null) =
        RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), shape(context, color, radiusDp, stroke), null)

    fun text(context: Context, text: CharSequence, sizeSp: Float = 16f, color: Int = TEXT, bold: Boolean = false) = TextView(context).apply {
        this.text = text
        textSize = sizeSp
        setTextColor(color)
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    /** A button in one of four weights: filled accent, tonal, red, or text only. */
    fun button(context: Context, label: String, kind: Kind = Kind.TONAL, heightDp: Int = 52, onClick: () -> Unit): Button = Button(context).apply {
        text = label
        isAllCaps = false
        textSize = 16f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        stateListAnimator = null
        minHeight = 0
        minimumHeight = dp(context, heightDp)
        setPadding(dp(context, 20), 0, dp(context, 20), 0)
        applyKind(this, kind)
        setOnClickListener { onClick() }
    }

    fun applyKind(button: Button, kind: Kind) {
        val context = button.context
        when (kind) {
            Kind.PRIMARY -> { button.background = surface(context, PRIMARY, 26); button.setTextColor(ON_PRIMARY) }
            Kind.TONAL -> { button.background = surface(context, SURFACE2, 26); button.setTextColor(TEXT) }
            Kind.DANGER -> { button.background = surface(context, 0x33E5484D, 26, 0x66E5484D); button.setTextColor(0xFFFF8A8F.toInt()) }
            Kind.GHOST -> { button.background = surface(context, 0x00000000, 26); button.setTextColor(PRIMARY) }
        }
    }

    /** A round icon button, 48 dp by default. */
    fun iconButton(context: Context, icon: Int, description: String, sizeDp: Int = 48, color: Int = SURFACE2, onClick: () -> Unit): ImageButton =
        ImageButton(context).apply {
            setImageResource(icon)
            contentDescription = description
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            background = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }, null)
            val pad = dp(context, sizeDp / 4)
            setPadding(pad, pad, pad, pad)
            layoutParams = LinearLayout.LayoutParams(dp(context, sizeDp), dp(context, sizeDp))
            setOnClickListener { onClick() }
        }

    /** The top bar of a screen: an optional back arrow, a title, and room on the right. */
    fun header(context: Context, title: String, trailing: View? = null, onBack: (() -> Unit)?): LinearLayout = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(context, 12), dp(context, 8), dp(context, 12), dp(context, 8))
        if (onBack != null) {
            addView(iconButton(context, R.drawable.ic_back, context.getString(R.string.back), 44, 0x00000000, onBack))
        } else {
            setPadding(dp(context, 20), dp(context, 8), dp(context, 12), dp(context, 8))
        }
        addView(text(context, title, 22f, bold = true).apply { setPadding(dp(context, if (onBack != null) 4 else 0), 0, 0, 0) }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        if (trailing != null) addView(trailing)
    }

    /** A card: a rounded surface with room inside. */
    fun card(context: Context, content: LinearLayout.() -> Unit): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = shape(context, SURFACE, 20, OUTLINE)
        setPadding(dp(context, 18), dp(context, 16), dp(context, 18), dp(context, 16))
        content()
    }

    /** Applies the system bar insets as padding, since the app draws behind the bars. */
    fun fitSystemBars(root: View, extraDp: Int = 0, bottomExtraDp: Int = 0) {
        root.setOnApplyWindowInsetsListener { v, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars())
            val extra = dp(v.context, extraDp)
            v.setPadding(bars.left + extra, bars.top, bars.right + extra, bars.bottom + dp(v.context, bottomExtraDp))
            insets
        }
    }

    fun lp(width: Int = MATCH_PARENT, height: Int = WRAP_CONTENT, top: Int = 0, bottom: Int = 0, start: Int = 0, end: Int = 0, context: Context? = null, weight: Float = 0f): LinearLayout.LayoutParams {
        val d = { v: Int -> if (context == null) v else dp(context, v) }
        return LinearLayout.LayoutParams(width, height, weight).apply { setMargins(d(start), d(top), d(end), d(bottom)) }
    }

    fun full(): ViewGroup.LayoutParams = ViewGroup.LayoutParams(MATCH_PARENT, MATCH_PARENT)
}
