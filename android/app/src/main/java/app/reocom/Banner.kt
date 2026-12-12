package app.reocom

import android.animation.ObjectAnimator
import android.app.Activity
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView

/**
 * Our own toast: the whole message on as many lines as it needs, on screen for as long as it takes to read, dismissed by
 * a tap. A message can be posted by a screen that is about to close; the next screen shows it when it comes forward.
 */
object Banner {
    private var pending: String? = null
    private var visible: TextView? = null

    /** Shows the message on the next screen that comes forward (for a screen that closes itself right away). */
    fun post(message: String) {
        pending = message
    }

    fun showPending(activity: Activity) {
        val message = pending ?: return
        pending = null
        show(activity, message)
    }

    fun show(activity: Activity, message: String) {
        android.util.Log.i("ReocomTiming", "banner: $message")
        val content = activity.findViewById<ViewGroup>(android.R.id.content) as? FrameLayout ?: return
        dismiss()
        val density = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val view = TextView(activity).apply {
            text = message
            textSize = 16f
            setTextColor(0xFFFFFFFF.toInt())
            gravity = Gravity.CENTER
            setPadding(dp(18), dp(14), dp(18), dp(14))
            maxWidth = activity.resources.displayMetrics.widthPixels - dp(32)
            background = GradientDrawable().apply { setColor(0xF2202124.toInt()); cornerRadius = dp(18).toFloat() }
            elevation = dp(8).toFloat()
            alpha = 0f
            setOnClickListener { dismiss() }
        }
        content.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(150) })
        visible = view
        ObjectAnimator.ofFloat(view, View.ALPHA, 0f, 1f).setDuration(180).start()
        view.postDelayed({ if (visible === view) dismiss() }, durationFor(message))
    }

    /** Long enough to read it: a few seconds plus a little for each character. */
    fun durationFor(message: String): Long = (3500 + 70L * message.length).coerceAtMost(15_000)

    fun dismiss() {
        val view = visible ?: return
        visible = null
        ObjectAnimator.ofFloat(view, View.ALPHA, view.alpha, 0f).setDuration(180).apply {
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) { (view.parent as? ViewGroup)?.removeView(view) }
            })
            start()
        }
    }
}
