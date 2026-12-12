package app.reocom

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View

/**
 * The red button that denies a ring, guarded against a pocket tap: touching it unfolds a short vertical track upward, and
 * sliding the red thumb to the top in the same motion denies. Letting go early folds it back. A tap, a graze, or a flick
 * that is over too fast does nothing.
 *
 * The view is as tall as the unfolded track and sits at the bottom of its space; it reacts to touches only where it is drawn.
 */
class DenyControl(context: Context) : View(context) {
    var onDeny: (() -> Unit)? = null

    private val d = resources.displayMetrics.density
    private val size = 72f * d
    private val trackHeight = 210f * d
    private val margin = 4f * d
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val track = RectF()
    private val close = context.getDrawable(R.drawable.ic_close)!!.mutate().apply { setTint(0xFFFFFFFF.toInt()) }
    private var open = 0f           // 0 folded, 1 unfolded
    private var thumb = 0f          // 0 at the bottom, 1 at the top of the track
    private var dragging = false
    private var done = false
    private var hint = 0f
    private val unfoldAnimator = ValueAnimator()
    private val hintAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1100
        repeatCount = ValueAnimator.INFINITE
        addUpdateListener { hint = it.animatedValue as Float; if (open > 0.5f) invalidate() }
    }
    private val foldBack = Runnable { animateOpen(0f) }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) = setMeasuredDimension(size.toInt(), trackHeight.toInt())

    override fun onAttachedToWindow() { super.onAttachedToWindow(); hintAnimator.start() }
    override fun onDetachedFromWindow() { hintAnimator.cancel(); removeCallbacks(foldBack); super.onDetachedFromWindow() }

    private fun trackTop() = height - (size + (trackHeight - size) * open)
    private val travel get() = (height - trackTop()) - size - 2 * margin  // how far the thumb can move up right now
    private val fullTravel get() = trackHeight - size - 2 * margin  // and when the track is fully unfolded
    private var downY = 0f
    private var downTime = 0L

    override fun onDraw(canvas: Canvas) {
        val top = trackTop()
        // The track: red while folded (it is the button), dark red once unfolded.
        paint.style = Paint.Style.FILL
        paint.color = blend(Ui.RED, 0x40E5484D, open)
        track.set(0f, top, width.toFloat(), height.toFloat())
        canvas.drawRoundRect(track, size / 2, size / 2, paint)
        if (open > 0.05f) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = d
            paint.color = (0x99E5484D.toLong() and 0xFFFFFFFFL).toInt()
            paint.alpha = (open * 150).toInt()
            canvas.drawRoundRect(track, size / 2, size / 2, paint)
            // Chevrons running upward.
            paint.strokeWidth = 2.5f * d
            paint.strokeCap = Paint.Cap.ROUND
            for (i in 0 until 3) {
                val phase = (hint + i / 3f) % 1f
                paint.color = 0xFFFFFFFF.toInt()
                paint.alpha = ((1f - kotlin.math.abs(phase - 0.5f) * 2f).coerceIn(0f, 1f) * open * 170).toInt()
                val y = top + 34f * d + (1f - phase) * (travel * 0.55f)
                val cx = width / 2f
                canvas.drawLine(cx - 8f * d, y + 6f * d, cx, y - 2f * d, paint)
                canvas.drawLine(cx, y - 2f * d, cx + 8f * d, y + 6f * d, paint)
            }
            paint.alpha = 255
        }
        // The thumb: the red button itself.
        val cy = height - margin - (size - 2 * margin) / 2 - minOf(thumb * fullTravel, maxOf(travel, 0f))  // never past the end of the track while it unfolds, never below the folded button
        paint.style = Paint.Style.FILL
        paint.color = Ui.RED
        canvas.drawCircle(width / 2f, cy, (size - 2 * margin) / 2, paint)
        val half = (13 * d).toInt()
        close.setBounds((width / 2f - half).toInt(), (cy - half).toInt(), (width / 2f + half).toInt(), (cy + half).toInt())
        close.draw(canvas)
    }

    private fun blend(from: Int, to: Int, t: Float): Int {
        fun c(shift: Int) = ((from shr shift and 0xFF) + ((to shr shift and 0xFF) - (from shr shift and 0xFF)) * t).toInt()
        return c(24) shl 24 or (c(16) shl 16) or (c(8) shl 8) or c(0)
    }

    private fun animateOpen(target: Float, foldAfter: Boolean = true) {
        unfoldAnimator.cancel()
        unfoldAnimator.setFloatValues(open, target)
        unfoldAnimator.duration = 220
        unfoldAnimator.removeAllUpdateListeners()
        unfoldAnimator.addUpdateListener { open = it.animatedValue as Float; invalidate() }
        unfoldAnimator.start()
        removeCallbacks(foldBack)
        if (target > 0f && foldAfter) postDelayed(foldBack, FOLD_DELAY_MILLIS)
    }

    /** True where the control is drawn: a touch elsewhere in the view's tall area goes on to whatever is beneath. */
    private fun onControl(x: Float, y: Float) = y >= trackTop() && x in 0f..width.toFloat()

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (done) return true
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!onControl(event.x, event.y)) return false
                parent?.requestDisallowInterceptTouchEvent(true)
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                removeCallbacks(foldBack)
                dragging = true
                downY = event.y
                downTime = event.eventTime
                animateOpen(1f, foldAfter = false)  // the touch itself unfolds the track
                return true
            }
            MotionEvent.ACTION_MOVE -> if (dragging) {
                thumb = ((downY - event.y) / fullTravel).coerceIn(0f, 1f)  // the thumb follows the finger's movement
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (dragging) {
                dragging = false
                val slow = event.eventTime - downTime >= MIN_MILLIS  // a flick over in an instant is not a decision
                if (thumb >= 0.85f && slow && event.actionMasked == MotionEvent.ACTION_UP) {
                    done = true; thumb = 1f; invalidate(); performHapticFeedback(HapticFeedbackConstants.CONFIRM); onDeny?.invoke()
                } else {
                    snapBack()
                    postDelayed(foldBack, FOLD_DELAY_MILLIS)
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun snapBack() {
        ValueAnimator.ofFloat(thumb, 0f).apply { duration = 160; addUpdateListener { thumb = it.animatedValue as Float; invalidate() }; start() }
    }

    fun reset() { done = false; dragging = false; thumb = 0f; open = 0f; invalidate() }

    private companion object {
        const val FOLD_DELAY_MILLIS = 450L  // after letting go, a moment to see where it was, then it folds back
        const val MIN_MILLIS = 220L  // the slide takes at least this long to count
    }
}
