package app.reocom

import android.app.Activity
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.text.format.DateUtils
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import java.io.File

/** The last ten rings: a picture from the camera, when, what happened, and a link to the recording in Frigate. */
class HistoryActivity : Activity() {
    private lateinit var history: RingHistory
    private lateinit var list: LinearLayout
    private lateinit var root: FrameLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        history = RingHistory(File(filesDir, "rings"))
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val clear = Ui.iconButton(this, R.drawable.ic_trash, getString(R.string.clear_history), 44, 0x00000000) {
            history.clear(); refresh(); Banner.show(this, getString(R.string.history_cleared))
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(this@HistoryActivity, 16), Ui.dp(this@HistoryActivity, 4), Ui.dp(this@HistoryActivity, 16), Ui.dp(this@HistoryActivity, 24))
            addView(list)
        }
        val screen = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.BG)
            addView(Ui.header(this@HistoryActivity, getString(R.string.history_title), clear) { finish() })
            addView(ScrollView(this@HistoryActivity).apply { addView(content) }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            Ui.fitSystemBars(this)
        }
        root = FrameLayout(this).apply { addView(screen, MATCH_PARENT, MATCH_PARENT) }
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        refresh()
        Banner.showPending(this)
    }

    private fun refresh() {
        list.removeAllViews()
        val entries = history.list()
        if (entries.isEmpty()) {
            list.addView(Ui.card(this) { addView(Ui.text(this@HistoryActivity, getString(R.string.no_history), 15f, Ui.MUTED)) })
            return
        }
        for (entry in entries) list.addView(row(entry), Ui.lp(context = this, bottom = 10))
    }

    private fun row(entry: RingHistory.Entry): LinearLayout {
        fun dp(v: Int) = Ui.dp(this, v)
        val picture = history.imageFile(entry)?.let { BitmapFactory.decodeFile(it.path) }
        val thumb = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = Ui.shape(this@HistoryActivity, Ui.SURFACE2, 12)
            clipToOutline = true
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(view: android.view.View, outline: android.graphics.Outline) { outline.setRoundRect(0, 0, view.width, view.height, dp(12).toFloat()) }
            }
            if (picture != null) { setImageBitmap(picture); setOnClickListener { showPicture(picture) } } else setImageResource(R.drawable.ic_q_door)
            if (picture == null) { scaleType = ImageView.ScaleType.CENTER; imageTintList = android.content.res.ColorStateList.valueOf(Ui.MUTED) }
        }
        val (outcomeText, outcomeColor) = when (entry.outcome) {
            RingHistory.ANSWERED -> getString(R.string.outcome_answered) to Ui.GREEN
            RingHistory.DENIED -> getString(R.string.outcome_denied) to Ui.MUTED
            RingHistory.MISSED -> getString(R.string.outcome_missed) to Ui.AMBER
            else -> getString(R.string.outcome_pending) to Ui.MUTED
        }
        val details = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), 0, 0, 0)
            addView(Ui.text(this@HistoryActivity, entry.doorbellName, 18f, bold = true))
            addView(Ui.text(this@HistoryActivity, DateUtils.formatDateTime(this@HistoryActivity, entry.id, DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH), 14f, Ui.MUTED))
            addView(Ui.text(this@HistoryActivity, outcomeText, 14f, outcomeColor, bold = true).apply { setPadding(0, dp(2), 0, 0) })
            Frigate.recordingUrl(entry.frigateUrl, entry.frigateCamera, entry.id)?.let { url ->
                addView(Ui.button(this@HistoryActivity, getString(R.string.view_recording), Ui.Kind.GHOST, 40) {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                }.apply { setPadding(0, 0, 0, 0) }, Ui.lp(width = WRAP_CONTENT, context = this@HistoryActivity, top = 4))
            }
        }
        return LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = Ui.shape(this@HistoryActivity, Ui.SURFACE, 20, Ui.OUTLINE)
            setPadding(dp(12), dp(12), dp(14), dp(12))
            addView(thumb, LinearLayout.LayoutParams(dp(112), dp(84)))
            addView(details, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }
    }

    /** The picture full size, over the list; a tap closes it. */
    private fun showPicture(bitmap: android.graphics.Bitmap) {
        val overlay = FrameLayout(this).apply {
            setBackgroundColor(0xEE000000.toInt())
            addView(ImageView(this@HistoryActivity).apply { setImageBitmap(bitmap); scaleType = ImageView.ScaleType.FIT_CENTER }, MATCH_PARENT, MATCH_PARENT)
        }
        overlay.setOnClickListener { root.removeView(overlay) }
        root.addView(overlay, MATCH_PARENT, MATCH_PARENT)
    }
}
