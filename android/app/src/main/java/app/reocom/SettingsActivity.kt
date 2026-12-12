package app.reocom

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.ScrollView

/** The settings: the doorbells this phone knows (open or remove one), pairing, about, and forgetting everything. */
class SettingsActivity : Activity() {
    private lateinit var list: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        fun dp(v: Int) = Ui.dp(this, v)
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(24))
            addView(Ui.text(this@SettingsActivity, getString(R.string.doorbells_title), 14f, Ui.MUTED, bold = true).apply { setPadding(dp(4), dp(4), 0, dp(8)) })
            addView(list)
            addView(Ui.button(this@SettingsActivity, getString(R.string.pair_phone), Ui.Kind.PRIMARY) {
                startActivity(Intent(this@SettingsActivity, PairActivity::class.java))
            }, Ui.lp(context = this@SettingsActivity, top = 20))
            addView(Ui.button(this@SettingsActivity, getString(R.string.manual_title), Ui.Kind.TONAL) {
                startActivity(Intent(this@SettingsActivity, ManualCameraActivity::class.java))
            }, Ui.lp(context = this@SettingsActivity, top = 10))
            addView(Ui.button(this@SettingsActivity, getString(R.string.history_title), Ui.Kind.TONAL) {
                startActivity(Intent(this@SettingsActivity, HistoryActivity::class.java))
            }, Ui.lp(context = this@SettingsActivity, top = 10))
            addView(Ui.text(this@SettingsActivity, getString(R.string.talk_section), 14f, Ui.MUTED, bold = true).apply { setPadding(dp(4), dp(24), 0, dp(8)) })
            addView(Ui.card(this@SettingsActivity) {
                addView(android.widget.CheckBox(this@SettingsActivity).apply {
                    text = getString(R.string.echo_cancel)
                    setTextColor(Ui.TEXT)
                    textSize = 16f
                    isChecked = TalkSettings(this@SettingsActivity).echoCancel
                    buttonTintList = android.content.res.ColorStateList.valueOf(Ui.PRIMARY)
                    setOnCheckedChangeListener { _, on -> TalkSettings(this@SettingsActivity).echoCancel = on }
                })
                addView(Ui.text(this@SettingsActivity, getString(R.string.echo_cancel_help), 13f, Ui.MUTED).apply { setPadding(dp(6), dp(2), 0, 0) })
            })
            addView(Ui.button(this@SettingsActivity, getString(R.string.sound_title), Ui.Kind.TONAL) {
                startActivity(Intent(this@SettingsActivity, SoundActivity::class.java))
            }, Ui.lp(context = this@SettingsActivity, top = 10))
            addView(Ui.button(this@SettingsActivity, getString(R.string.info), Ui.Kind.TONAL) {
                startActivity(Intent(this@SettingsActivity, InfoActivity::class.java))
            }, Ui.lp(context = this@SettingsActivity, top = 10))
            addView(Ui.button(this@SettingsActivity, getString(R.string.forget_everything), Ui.Kind.DANGER) {
                Doorbell(this@SettingsActivity).forgetEverything(); refresh()
            }, Ui.lp(context = this@SettingsActivity, top = 28))
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.BG)
            addView(Ui.header(this@SettingsActivity, getString(R.string.settings_title)) { finish() })
            addView(ScrollView(this@SettingsActivity).apply { addView(content) }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            Ui.fitSystemBars(this)
        }
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        refresh()
        Banner.showPending(this)
    }

    private fun refresh() {
        list.removeAllViews()
        val doorbells = Doorbell(this).list()
        if (doorbells.isEmpty()) {
            list.addView(Ui.card(this) { addView(Ui.text(this@SettingsActivity, getString(R.string.no_doorbells), 15f, Ui.MUTED)) })
        }
        for (config in doorbells) {
            val row = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                background = Ui.surface(this@SettingsActivity, Ui.SURFACE, 20, Ui.OUTLINE)
                setPadding(Ui.dp(this@SettingsActivity, 18), Ui.dp(this@SettingsActivity, 6), Ui.dp(this@SettingsActivity, 8), Ui.dp(this@SettingsActivity, 6))
                setOnClickListener {
                    startActivity(Intent(this@SettingsActivity, CallActivity::class.java).putExtra(Doorbell.EXTRA_DOORBELL, config.id).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP))
                    finish()
                }
                addView(Ui.text(this@SettingsActivity, config.name, 18f, bold = true), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                addView(Ui.iconButton(this@SettingsActivity, R.drawable.ic_trash, getString(R.string.remove), 44, 0x00000000) {
                    Doorbell(this@SettingsActivity).forget(config.id); refresh()
                })
            }
            list.addView(row, Ui.lp(context = this, bottom = 8))
        }
    }
}
