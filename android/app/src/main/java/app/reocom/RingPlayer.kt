package app.reocom

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/** The sounds that ship with the app, and what the person chose. */
object RingSounds {
    class Sound(val id: String, val label: String, val raw: Int)

    val all = listOf(
        Sound("chime_1", "Chime 1", R.raw.chime_1), Sound("chime_2", "Chime 2", R.raw.chime_2), Sound("chime_3", "Chime 3", R.raw.chime_3),
        Sound("chime_4", "Chime 4", R.raw.chime_4), Sound("chime_5", "Chime 5", R.raw.chime_5),
        Sound("ringtone_1", "Ringtone 1", R.raw.ringtone_1), Sound("ringtone_2", "Ringtone 2", R.raw.ringtone_2), Sound("ringtone_3", "Ringtone 3", R.raw.ringtone_3),
        Sound("ringtone_4", "Ringtone 4", R.raw.ringtone_4), Sound("ringtone_5", "Ringtone 5", R.raw.ringtone_5),
    )

    fun byId(id: String?) = all.firstOrNull { it.id == id } ?: all[0]
}

/** Vibration patterns as on/off times in milliseconds, starting with a pause, repeated until stopped. */
enum class VibrationPattern(val id: String, val timings: LongArray) {
    OFF("off", longArrayOf()),
    SHORT("short", longArrayOf(0, 350, 250, 350, 1400)),
    DOUBLE("double", longArrayOf(0, 200, 150, 200, 150, 200, 1300)),
    LONG("long", longArrayOf(0, 900, 500, 900, 1600)),
    PULSE("pulse", longArrayOf(0, 120, 90, 120, 90, 120, 90, 120, 90, 120, 1500));

    companion object {
        fun byId(id: String?) = entries.firstOrNull { it.id == id } ?: DOUBLE
    }
}

/** What the person chose for the ring, kept on the phone. */
class RingSettings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("ring", Context.MODE_PRIVATE)
    var soundId: String
        get() = prefs.getString("sound", "ringtone_1") ?: "ringtone_1"
        set(v) = prefs.edit().putString("sound", v).apply()
    var volumePercent: Int
        get() = prefs.getInt("volume", 80)
        set(v) = prefs.edit().putInt("volume", v.coerceIn(10, 100)).apply()
    var vibration: VibrationPattern
        get() = VibrationPattern.byId(prefs.getString("vibration", null))
        set(v) = prefs.edit().putString("vibration", v.id).apply()

    /** How many times the sound plays before it goes quiet: 1 to 10, or 11 for as long as the ring lasts. */
    var repeatCount: Int
        get() = prefs.getInt("repeat", 3)
        set(v) = prefs.edit().putInt("repeat", v.coerceIn(1, INFINITE_REPEAT)).apply()

    /** How long an unanswered ring goes on before it stops and counts as missed, in seconds. */
    var ringSeconds: Int
        get() = prefs.getInt("ring_seconds", 40)
        set(v) = prefs.edit().putInt("ring_seconds", v.coerceIn(10, 120)).apply()

    /** Ring (over the alarm stream) when the phone is on silent or vibrate. Off by default: the phone's own quiet is respected. */
    var ringOnSilent: Boolean
        get() = prefs.getBoolean("ring_on_silent", false)
        set(v) = prefs.edit().putBoolean("ring_on_silent", v).apply()

    /** Ring through Do Not Disturb. Off by default. (Android's "total silence" blocks alarms too, whatever this says.) */
    var ringInDnd: Boolean
        get() = prefs.getBoolean("ring_in_dnd", false)
        set(v) = prefs.edit().putBoolean("ring_in_dnd", v).apply()

    companion object { const val INFINITE_REPEAT = 11 }
}

/**
 * Plays the ring and vibrates, until stopped. The sound goes over the alarm stream, so it is heard when the ringer and
 * the media volume are off; the alarm volume is set to the person's chosen level for the ring and put back afterwards.
 */
class RingPlayer(context: Context) {
    private val context = context.applicationContext
    private val audio = this.context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val handler = Handler(Looper.getMainLooper())
    private val prefs = this.context.getSharedPreferences("ring", Context.MODE_PRIVATE)
    private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
    private var player: MediaPlayer? = null
    private var focus: AudioFocusRequest? = null
    private var playing = false
    private var repeat = false
    private var plays = 0          // how many times the sound has played in this ring
    private var maxPlays = Int.MAX_VALUE

    init {
        // The app may have been closed during a ring, before it could put the alarm volume back.
        val backup = prefs.getInt(BACKUP, -1)
        if (backup >= 0) { setAlarmVolume(backup); prefs.edit().remove(BACKUP).apply() }
    }

    /**
     * Rings until stop(): the sound over and over with a pause between, and the vibration pattern. The phone's quiet is
     * respected unless the person chose otherwise: Do Not Disturb keeps it silent, silent mode keeps it silent, and
     * vibrate mode lets only the vibration through.
     */
    fun start(settings: RingSettings) {
        val notifications = context.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
        val filter = notifications.currentInterruptionFilter
        val doNotDisturb = filter != android.app.NotificationManager.INTERRUPTION_FILTER_ALL && filter != android.app.NotificationManager.INTERRUPTION_FILTER_UNKNOWN
        if (doNotDisturb && !settings.ringInDnd) return
        if (!settings.ringOnSilent) {
            when (audio.ringerMode) {
                AudioManager.RINGER_MODE_SILENT -> return
                AudioManager.RINGER_MODE_VIBRATE -> { vibrate(settings.vibration.timings, repeatIndex = 0); return }
            }
        }
        play(settings, repeat = true, vibrate = true)
    }

    /** One go of the sound, at the chosen volume, for the settings. */
    fun preview(settings: RingSettings, soundId: String = settings.soundId) = play(settings, repeat = false, vibrate = false, soundId = soundId)

    fun previewVibration(pattern: VibrationPattern) {
        stopVibration()
        vibrate(pattern.timings, repeatIndex = -1)  // once through
    }

    private fun play(settings: RingSettings, repeat: Boolean, vibrate: Boolean, soundId: String = settings.soundId) {
        stopSound()
        this.repeat = repeat
        plays = 0
        maxPlays = if (settings.repeatCount >= RingSettings.INFINITE_REPEAT) Int.MAX_VALUE else settings.repeatCount
        playing = true
        if (prefs.getInt(BACKUP, -1) < 0) prefs.edit().putInt(BACKUP, audio.getStreamVolume(AudioManager.STREAM_ALARM)).apply()
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_ALARM)
        setAlarmVolume(maxOf(1, Math.round(settings.volumePercent / 100f * max)))
        focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(attributes).build().also { audio.requestAudioFocus(it) }
        startSound(RingSounds.byId(soundId))
        if (vibrate) vibrate(settings.vibration.timings, repeatIndex = 0)
    }

    private fun startSound(sound: RingSounds.Sound) {
        if (!playing) return
        val afd = context.resources.openRawResourceFd(sound.raw)
        player?.release()
        player = MediaPlayer().apply {
            setAudioAttributes(attributes)
            setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
            afd.close()
            setOnCompletionListener {
                plays++
                // Again until it has played as often as chosen; then the sound goes quiet. The vibration carries on until stop().
                if (repeat && playing && plays < maxPlays) handler.postDelayed({ startSound(sound) }, GAP_MILLIS) else if (repeat) soundDone() else stop()
            }
            prepare()
            start()
        }
    }

    private fun vibrate(timings: LongArray, repeatIndex: Int) {
        if (timings.isEmpty()) return
        val vibrator = if (android.os.Build.VERSION.SDK_INT >= 31) (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
        else @Suppress("DEPRECATION") context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        @Suppress("DEPRECATION")
        vibrator.vibrate(VibrationEffect.createWaveform(timings, repeatIndex), attributes)
    }

    private fun stopVibration() {
        val vibrator = if (android.os.Build.VERSION.SDK_INT >= 31) (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
        else @Suppress("DEPRECATION") context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        vibrator.cancel()
    }

    private fun stopSound() {
        playing = false
        handler.removeCallbacksAndMessages(null)
        player?.release()
        player = null
    }

    /** The sound has played as often as chosen: it ends, its volume and focus are given back, and the vibration goes on. */
    private fun soundDone() {
        stopSound()
        focus?.let { audio.abandonAudioFocusRequest(it) }
        focus = null
        val backup = prefs.getInt(BACKUP, -1)
        if (backup >= 0) { setAlarmVolume(backup); prefs.edit().remove(BACKUP).apply() }
    }

    /** Stops the sound and the vibration, and puts the alarm volume and the audio focus back. */
    fun stop() {
        val wasActive = playing || player != null
        stopSound()
        stopVibration()
        focus?.let { audio.abandonAudioFocusRequest(it) }
        focus = null
        val backup = prefs.getInt(BACKUP, -1)
        if (backup >= 0) { setAlarmVolume(backup); prefs.edit().remove(BACKUP).apply() }
        if (!wasActive) return
    }

    private fun setAlarmVolume(index: Int) {
        try { audio.setStreamVolume(AudioManager.STREAM_ALARM, index, 0) } catch (e: SecurityException) { /* a Do Not Disturb policy may refuse; the sound then plays at the current level */ }
    }

    private companion object {
        const val BACKUP = "alarm_volume_backup"
        const val GAP_MILLIS = 1200L
    }
}
