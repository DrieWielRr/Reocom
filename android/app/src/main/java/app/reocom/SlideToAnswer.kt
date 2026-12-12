package app.reocom

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View

/** A pill track with a round thumb: slide it to the end to answer. Letting go early sends it back. */
class SlideToAnswer(context: Context, private val label: String) : View(context) {
    var onAnswer: (() -> Unit)? = null

    private val d = resources.displayMetrics.density
    private val track = RectF()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.TEXT; textSize = 16f * d; textAlign = Paint.Align.CENTER }
    private val icon = context.getDrawable(R.drawable.ic_earpiece)!!.mutate().apply { setTint(0xFFFFFFFF.toInt()) }
    private var thumbX = 0f  // left edge of the thumb, 0 until the track's width less the thumb
    private var dragging = false
    private var done = false
    private var downX = 0f
    private var grabOffset = 0f
    private var hint = 0f  // 0..1, the chevrons running toward the end
    private val hintAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1400
        repeatCount = ValueAnimator.INFINITE
        addUpdateListener { hint = it.animatedValue as Float; if (!dragging) invalidate() }
    }

    private val thumb get() = 64f * d
    private val margin get() = 4f * d
    private val maxX get() = width - thumb - 2 * margin

    init {
        contentDescription = label
        minimumHeight = (72 * d).toInt()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), (72 * d).toInt())
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); hintAnimator.start() }
    override fun onDetachedFromWindow() { hintAnimator.cancel(); super.onDetachedFromWindow() }

    override fun onDraw(canvas: Canvas) {
        val h = height.toFloat()
        val progress = if (maxX > 0) thumbX / maxX else 0f
        track.set(0f, 0f, width.toFloat(), h)
        paint.style = Paint.Style.FILL
        paint.color = Ui.SURFACE2
        canvas.drawRoundRect(track, h / 2, h / 2, paint)
        // The part already slid over turns green.
        paint.color = 0x552E9E57
        track.set(0f, 0f, margin + thumbX + thumb + margin, h)
        canvas.drawRoundRect(track, h / 2, h / 2, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = d
        paint.color = Ui.OUTLINE
        track.set(0f, 0f, width.toFloat(), h)
        canvas.drawRoundRect(track, h / 2, h / 2, paint)

        // The label fades as the thumb moves; chevrons run toward the end.
        // The label sits between the thumb at rest and the arrows, and shrinks to fit that space (a longer translation fits too).
        val arrowsStart = width - 24f * d - 38f * d
        val free = arrowsStart - (2 * margin + thumb) - 12f * d
        var size = 16f * d
        text.textSize = size
        while (text.measureText(label) > free && size > 11f * d) { size -= d / 2; text.textSize = size }
        text.alpha = ((1f - progress * 1.6f).coerceIn(0f, 1f) * 255).toInt()
        canvas.drawText(label, (2 * margin + thumb) + 6f * d + free / 2, h / 2 - (text.descent() + text.ascent()) / 2, text)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2.5f * d
        paint.strokeCap = Paint.Cap.ROUND
        for (i in 0 until 3) {
            val phase = ((hint + i / 3f) % 1f)
            val alpha = (1f - kotlin.math.abs(phase - 0.5f) * 2f).coerceIn(0f, 1f) * (1f - progress)
            paint.color = 0xFFFFFFFF.toInt()
            paint.alpha = (alpha * 200).toInt()
            val x = width - 24f * d - 38f * d + i * 14f * d
            canvas.drawLine(x, h / 2 - 7f * d, x + 7f * d, h / 2, paint)
            canvas.drawLine(x + 7f * d, h / 2, x, h / 2 + 7f * d, paint)
        }
        paint.alpha = 255

        // The thumb.
        paint.style = Paint.Style.FILL
        paint.color = Ui.GREEN
        val cx = margin + thumbX + thumb / 2
        canvas.drawCircle(cx, h / 2, thumb / 2, paint)
        val half = (14 * d).toInt()
        icon.setBounds((cx - half).toInt(), (h / 2 - half).toInt(), (cx + half).toInt(), (h / 2 + half).toInt())
        icon.draw(canvas)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (done) return true
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val thumbLeft = margin + thumbX
                if (event.x < thumbLeft - 8 * d || event.x > thumbLeft + thumb + 8 * d) return false  // only the thumb can be grabbed
                dragging = true
                downX = event.x
                grabOffset = event.x - thumbLeft
                parent?.requestDisallowInterceptTouchEvent(true)
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                return true
            }
            MotionEvent.ACTION_MOVE -> if (dragging) {
                thumbX = (event.x - grabOffset - margin).coerceIn(0f, maxX)
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (dragging) {
                dragging = false
                if (thumbX >= maxX * 0.85f && event.actionMasked == MotionEvent.ACTION_UP) complete() else snapBack()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun complete() {
        done = true
        animateThumbTo(maxX) {
            performHapticFeedback(HapticFeedbackConstants.CONFIRM)
            onAnswer?.invoke()
        }
    }

    private fun snapBack() = animateThumbTo(0f) {}

    private fun animateThumbTo(target: Float, end: () -> Unit) {
        ValueAnimator.ofFloat(thumbX, target).apply {
            duration = 160
            addUpdateListener { thumbX = it.animatedValue as Float; invalidate() }
            addListener(object : android.animation.AnimatorListenerAdapter() { override fun onAnimationEnd(animation: android.animation.Animator) { end() } })
            start()
        }
    }

    /** For a new ring on the same screen. */
    fun reset() { done = false; dragging = false; thumbX = 0f; invalidate() }
}
