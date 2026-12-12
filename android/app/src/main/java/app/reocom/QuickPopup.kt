package app.reocom

import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout

/** The quick options as a small card that opens above the button that asked for it, over a dimmed screen. */
class QuickPopup(context: Context) : FrameLayout(context) {
    val rows = QuickRow(context, vertical = true)
    private val card = LinearLayout(context)
    private val d = resources.displayMetrics.density

    init {
        visibility = View.GONE
        setBackgroundColor(0x99000000.toInt())
        setOnClickListener { hide() }
        card.apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.shape(context, Ui.SURFACE, 22, Ui.OUTLINE)
            setPadding((14 * d).toInt(), (14 * d).toInt(), (14 * d).toInt(), (14 * d).toInt())
            elevation = 12 * d
            setOnClickListener { }  // a tap on the card itself is not a tap outside it
            addView(rows, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        addView(card, LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
    }

    val isShowing get() = visibility == View.VISIBLE

    /** Opens the card just above [anchor], as wide as it. */
    fun show(anchor: View) {
        val here = IntArray(2); getLocationInWindow(here)
        val there = IntArray(2); anchor.getLocationInWindow(there)
        val lp = card.layoutParams as LayoutParams
        lp.width = anchor.width
        // Hidden until now, this view has not been laid out and says its height is 0: its parent has the same size.
        val room = if (height > 0) height else (parent as? View)?.height ?: 0
        lp.bottomMargin = (room - (there[1] - here[1]) + 10 * d).toInt()
        card.layoutParams = lp
        visibility = View.VISIBLE
        alpha = 0f
        card.translationY = 18 * d
        animate().alpha(1f).setDuration(150).start()
        card.animate().translationY(0f).setDuration(180).start()
    }

    fun hide() {
        if (!isShowing) return
        animate().alpha(0f).setDuration(120).withEndAction { visibility = View.GONE }.start()
    }
}
