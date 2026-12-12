package app.reocom

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View

/** Five rising bars, like a phone's signal strength: the connection quality to the camera. */
class SignalBars(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bar = RectF()
    private val density = resources.displayMetrics.density

    /** 0 to 5 bars lit; null while nothing has been measured yet. */
    var level: Int? = null
        set(value) {
            if (field != value) { field = value; invalidate() }
        }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension((26 * density).toInt(), (18 * density).toInt())
    }

    override fun onDraw(canvas: Canvas) {
        val lit = level ?: 0
        val gap = 2 * density
        val width = (width - gap * (BARS - 1)) / BARS
        for (i in 0 until BARS) {
            val height = this.height * (i + 1) / BARS.toFloat()
            val left = i * (width + gap)
            bar.set(left, this.height - height, left + width, this.height.toFloat())
            paint.color = if (i < lit) SignalLevel.litColor(lit) else SignalLevel.unlitColor(level)
            canvas.drawRoundRect(bar, density, density, paint)
        }
    }

    companion object {
        const val BARS = 5
        fun levelFor(roundTripMillis: Int): Int = SignalLevel.forRoundTrip(roundTripMillis)
    }
}
