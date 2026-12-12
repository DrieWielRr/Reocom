package app.reocom

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView

/** The ring: which sound, how loud, and how the phone vibrates. Choosing a sound plays it. */
class SoundActivity : Activity() {
    private lateinit var settings: RingSettings
    private lateinit var player: RingPlayer
    private lateinit var soundList: LinearLayout
    private lateinit var vibrationRow: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = RingSettings(this)
        player = RingPlayer(this)
        fun dp(v: Int) = Ui.dp(this, v)

        soundList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        vibrationRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(4), 0, 0) }

        val volumeLabel = Ui.text(this, "", 15f, Ui.MUTED)
        val volume = SeekBar(this).apply {
            max = 90
            progress = settings.volumePercent - 10
            setPadding(dp(4), dp(8), dp(4), dp(8))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                    volumeLabel.text = getString(R.string.volume_percent, value + 10)
                }
                override fun onStartTrackingTouch(bar: SeekBar) {}
                override fun onStopTrackingTouch(bar: SeekBar) {
                    settings.volumePercent = bar.progress + 10
                    player.preview(settings)  // hear the level just chosen
                }
            })
        }
        volumeLabel.text = getString(R.string.volume_percent, settings.volumePercent)

        val repeatLabel = Ui.text(this, "", 15f, Ui.MUTED)
        fun repeatText(count: Int) = if (count >= RingSettings.INFINITE_REPEAT) getString(R.string.repeat_infinite) else getString(R.string.repeat_times, count)
        val repeat = SeekBar(this).apply {
            max = RingSettings.INFINITE_REPEAT - 1  // 1 to 10 plays, and the last step is "until the ring ends"
            progress = settings.repeatCount - 1
            setPadding(dp(4), dp(8), dp(4), dp(8))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                    repeatLabel.text = repeatText(value + 1)
                    if (fromUser) settings.repeatCount = value + 1
                }
                override fun onStartTrackingTouch(bar: SeekBar) {}
                override fun onStopTrackingTouch(bar: SeekBar) {}
            })
        }
        repeatLabel.text = repeatText(settings.repeatCount)

        val durationLabel = Ui.text(this, "", 15f, Ui.MUTED)
        val duration = SeekBar(this).apply {
            max = 22  // 10 to 120 seconds in steps of 5
            progress = (settings.ringSeconds - 10) / 5
            setPadding(dp(4), dp(8), dp(4), dp(8))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                    durationLabel.text = getString(R.string.seconds_value, 10 + value * 5)
                    if (fromUser) settings.ringSeconds = 10 + value * 5
                }
                override fun onStartTrackingTouch(bar: SeekBar) {}
                override fun onStopTrackingTouch(bar: SeekBar) {}
            })
        }
        durationLabel.text = getString(R.string.seconds_value, settings.ringSeconds)

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(24))
            addView(section(getString(R.string.sound_section)))
            addView(soundList)
            addView(section(getString(R.string.ring_repeat)), Ui.lp(context = this@SoundActivity, top = 22))
            addView(Ui.card(this@SoundActivity) {
                addView(repeat)
                addView(repeatLabel)
                addView(Ui.text(this@SoundActivity, getString(R.string.ring_repeat_help), 13f, Ui.MUTED).apply { setPadding(0, dp(6), 0, 0) })
            })
            addView(section(getString(R.string.ring_volume)), Ui.lp(context = this@SoundActivity, top = 22))
            addView(Ui.card(this@SoundActivity) {
                addView(volume)
                addView(volumeLabel)
                addView(Ui.text(this@SoundActivity, getString(R.string.ring_volume_help), 13f, Ui.MUTED).apply { setPadding(0, dp(6), 0, 0) })
            })
            addView(Ui.button(this@SoundActivity, getString(R.string.ring_test), Ui.Kind.PRIMARY) { testRing() }, Ui.lp(context = this@SoundActivity, top = 22))
            addView(section(getString(R.string.silent_section)), Ui.lp(context = this@SoundActivity, top = 22))
            addView(Ui.card(this@SoundActivity) {
                fun box(label: Int, help: Int, value: Boolean, save: (Boolean) -> Unit) {
                    addView(android.widget.CheckBox(this@SoundActivity).apply {
                        text = getString(label)
                        setTextColor(Ui.TEXT)
                        textSize = 16f
                        isChecked = value
                        buttonTintList = android.content.res.ColorStateList.valueOf(Ui.PRIMARY)
                        setOnCheckedChangeListener { _, on -> save(on) }
                    })
                    addView(Ui.text(this@SoundActivity, getString(help), 13f, Ui.MUTED).apply { setPadding(Ui.dp(this@SoundActivity, 6), Ui.dp(this@SoundActivity, 2), 0, Ui.dp(this@SoundActivity, 14)) })
                }
                box(R.string.ring_on_silent, R.string.ring_on_silent_help, settings.ringOnSilent) { settings.ringOnSilent = it }
                box(R.string.ring_in_dnd, R.string.ring_in_dnd_help, settings.ringInDnd) { settings.ringInDnd = it }
            })
            addView(section(getString(R.string.ring_duration)), Ui.lp(context = this@SoundActivity, top = 22))
            addView(Ui.card(this@SoundActivity) {
                addView(duration)
                addView(durationLabel)
                addView(Ui.text(this@SoundActivity, getString(R.string.ring_duration_help), 13f, Ui.MUTED).apply { setPadding(0, dp(6), 0, 0) })
            })
            addView(section(getString(R.string.vibration_section)), Ui.lp(context = this@SoundActivity, top = 22))
            addView(vibrationRow)
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.BG)
            addView(Ui.header(this@SoundActivity, getString(R.string.sound_title)) { finish() })
            addView(ScrollView(this@SoundActivity).apply { addView(content) }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            Ui.fitSystemBars(this)
        }
        setContentView(root)
        refresh()
    }

    /** Rings as a real ring would, for the first doorbell the phone knows. */
    private fun testRing() {
        val doorbell = Doorbell(this).list().firstOrNull()
        if (doorbell == null) { Banner.show(this, getString(R.string.ring_test_none)); return }
        startActivity(android.content.Intent(this, CallActivity::class.java).putExtra(Doorbell.EXTRA_DOORBELL, doorbell.id).putExtra("test_ring", true))
    }

    private fun section(text: String): TextView = Ui.text(this, text, 14f, Ui.MUTED, bold = true).apply { setPadding(Ui.dp(this@SoundActivity, 4), Ui.dp(this@SoundActivity, 4), 0, Ui.dp(this@SoundActivity, 8)) }

    private fun refresh() {
        soundList.removeAllViews()
        for (sound in RingSounds.all) {
            val chosen = sound.id == settings.soundId
            val row = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                background = Ui.surface(this@SoundActivity, if (chosen) 0x264FC3F7 else Ui.SURFACE, 16, if (chosen) Ui.PRIMARY else Ui.OUTLINE)
                setPadding(Ui.dp(this@SoundActivity, 18), Ui.dp(this@SoundActivity, 14), Ui.dp(this@SoundActivity, 14), Ui.dp(this@SoundActivity, 14))
                setOnClickListener {
                    settings.soundId = sound.id
                    player.preview(settings, sound.id)  // plays once, so the choice can be heard
                    refresh()
                }
                addView(Ui.text(this@SoundActivity, sound.label, 17f, if (chosen) Ui.PRIMARY else Ui.TEXT, bold = chosen), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                if (chosen) addView(android.widget.ImageView(this@SoundActivity).apply { setImageResource(R.drawable.ic_check); imageTintList = android.content.res.ColorStateList.valueOf(Ui.PRIMARY) }, LinearLayout.LayoutParams(Ui.dp(this@SoundActivity, 22), Ui.dp(this@SoundActivity, 22)))
            }
            soundList.addView(row, Ui.lp(context = this, bottom = 6))
        }
        vibrationRow.removeAllViews()
        val labels = mapOf(VibrationPattern.OFF to R.string.vib_off, VibrationPattern.SHORT to R.string.vib_short, VibrationPattern.DOUBLE to R.string.vib_double,
            VibrationPattern.LONG to R.string.vib_long, VibrationPattern.PULSE to R.string.vib_pulse)
        val scroll = android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val chips = LinearLayout(this)
        for (pattern in VibrationPattern.entries) {
            val chosen = pattern == settings.vibration
            chips.addView(Ui.button(this, getString(labels.getValue(pattern)), if (chosen) Ui.Kind.PRIMARY else Ui.Kind.TONAL, 44) {
                settings.vibration = pattern
                player.previewVibration(pattern)  // feel it
                refresh()
            }, Ui.lp(width = WRAP_CONTENT, context = this, end = 8))
        }
        scroll.addView(chips)
        vibrationRow.addView(scroll)
    }

    override fun onPause() {
        super.onPause()
        player.stop()  // a preview must not carry on once the screen is left
    }

    override fun onResume() {
        super.onResume()
        Banner.showPending(this)
    }
}
