package app.reocom

import android.Manifest
import android.app.Activity
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.graphics.Outline
import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.TextureView
import android.view.ViewOutlineProvider
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.graphics.Color
import android.media.AudioManager
import android.view.HapticFeedbackConstants
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import io.github.patrick11994.reolinkdoorbell.AudioRenderer
import io.github.patrick11994.reolinkdoorbell.CallMode
import io.github.patrick11994.reolinkdoorbell.MicCapture
import io.github.patrick11994.reolinkdoorbell.VideoRenderer
import io.github.patrick11994.reolinkdoorbell.baichuan.BaichuanStream
import io.github.patrick11994.reolinkdoorbell.baichuan.BaichuanTalk

/**
 * Milestone 0: one hard-coded doorbell (from local.properties). Video and sound start at once,
 * the microphone stays off until Talk is held. Timings go to logcat under "ReocomTiming".
 */
class CallActivity : Activity() {
    private companion object {
        const val RETRY_SECONDS = 5
        const val TALK_ATTEMPTS = 6
        const val SLIDE_LOCK_DP = 72  // how far up the talk button is slid to lock the microphone on
        const val TALKING_DUCK = 0.3f  // the door's loudness while the microphone is open
        const val ANSWER_POLL_MILLIS = 2000L  // how often a ringing phone asks whether another phone has answered
        const val RING_FRESH_SECONDS = 90  // a ring older than this, tapped late, just opens the call
        const val TALK_RETRY_MILLIS = 2500L
        const val REPLY_PLAYING_MILLIS = 9000L  // about as long as a recorded reply plays, before the talk channel is opened again
        // How long a refused talk channel waits before it is announced: when the whole camera is gone, the video stream
        // says so within a few seconds, and that is the message that matters.
        const val TALK_BANNER_DELAY_MILLIS = 4000L
    }

    private var t0 = SystemClock.elapsedRealtime()  // restarted at each connection, for the timings in the log
    private var stream: BaichuanStream? = null
    private var talk: BaichuanTalk? = null
    private var mic: MicCapture? = null
    private var audio: AudioRenderer? = null
    private var video: VideoRenderer? = null
    private lateinit var title: TextView
    private lateinit var controls: LinearLayout
    private lateinit var callRoot: LinearLayout
    private lateinit var headerView: View
    private lateinit var topRow: View
    private lateinit var ringOverlay: RingOverlay
    private lateinit var actionsRow: LinearLayout
    private lateinit var quickRow: QuickRow
    private var hasQuick = false
    private lateinit var emptyView: LinearLayout
    private lateinit var emptyImage: ImageView
    private lateinit var emptyText: TextView
    private lateinit var emptyButton: Button
    private lateinit var emptyChoices: LinearLayout  // the cameras to pick from, when the one in use has been removed
    private var currentConfig: CameraConfig? = null
    private lateinit var strip: LinearLayout
    private lateinit var signal: SignalBars
    private lateinit var micIcon: ImageView
    private var micPulse: android.animation.ObjectAnimator? = null
    private var debugRoundTrip = -1  // debug builds: `--ei debug_rtt <ms>` forces the signal bars, for screenshots
    private var roundTrip = -1  // milliseconds to the camera; -1 until the first answer
    private var talkAttempts = 0
    private var talkFailed = false  // gave up for now: the button offers a retry
    private var lostBannerShown = false  // the "camera lost" banner was shown for this outage
    private var disconnected = false  // showing "camera disconnected", waiting for a retry
    private var videoSurface: Surface? = null
    private var callMode: CallMode? = null
    private lateinit var talkButton: Button
    private var talkOpen = false
    private var micLive = false
    private var pressed = false
    private var locked = false
    private lateinit var timer: TextView
    private var callStart = 0L  // when the camera connected; 0 while there is none
    private val tick = object : Runnable {
        override fun run() {
            if (callStart > 0) {
                val sec = (SystemClock.elapsedRealtime() - callStart) / 1000
                timer.text = "%d:%02d".format(sec / 60, sec % 60)
                timer.visibility = View.VISIBLE
            } else {
                timer.visibility = View.GONE
            }
            timer.postDelayed(this, 1000)
        }
    }

    private fun startTimer() = runOnUiThread { lostBannerShown = false; if (callStart == 0L) { callStart = SystemClock.elapsedRealtime(); tick.run() } }
    private var lastUp = 0L
    private var speaker = true
    private lateinit var speakerButton: ImageButton

    /** Loudspeaker or earpiece; the call mode itself stays on. */
    private fun setSpeaker(on: Boolean) {
        speaker = on
        val audio = getSystemService(AUDIO_SERVICE) as AudioManager
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            val type = if (on) android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER else android.media.AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
            audio.availableCommunicationDevices.firstOrNull { it.type == type }?.let { audio.setCommunicationDevice(it) }
        } else {
            @Suppress("DEPRECATION") audio.isSpeakerphoneOn = on
        }
        speakerButton.setImageResource(if (on) R.drawable.ic_speaker else R.drawable.ic_earpiece)
        speakerButton.contentDescription = getString(if (on) R.string.speaker else R.string.earpiece)
    }

    /** Grey while connecting, green when talking is possible, red while the microphone is sending. */
    private enum class Mic { OFF, CONNECTING, ON }

    private fun micAllowed() = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED

    /** The status strip: signal bars from the round trip, and the microphone's three looks. */
    private fun updateStrip() = runOnUiThread {
        signal.level = if (roundTrip < 0) null else SignalBars.levelFor(roundTrip)
        val state = when {
            !micAllowed() || talkFailed || stream == null -> Mic.OFF
            talkOpen && micLive -> Mic.ON
            else -> Mic.CONNECTING
        }
        micIcon.setImageResource(when (state) { Mic.ON -> R.drawable.ic_mic_on; Mic.CONNECTING -> R.drawable.ic_mic_connecting; Mic.OFF -> R.drawable.ic_mic_off })
        micIcon.contentDescription = getString(when (state) { Mic.ON -> R.string.mic_connected; Mic.CONNECTING -> R.string.mic_connecting; Mic.OFF -> R.string.mic_disconnected })
        micPulse?.cancel()
        micIcon.alpha = 1f
        if (state == Mic.CONNECTING) {
            micPulse = android.animation.ObjectAnimator.ofFloat(micIcon, View.ALPHA, 1f, 0.25f).apply {
                duration = 600; repeatCount = android.animation.ValueAnimator.INFINITE; repeatMode = android.animation.ValueAnimator.REVERSE; start()
            }
        }
    }

    /** A tap on the microphone icon fixes what it can: ask for the permission, or try the talk channel again. */
    private fun onMicIconClicked() {
        if (!micAllowed()) requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
        else if (talkFailed) { talkAttempts = 0; currentConfig?.let { openTalk(it) }; updateButton() }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (grantResults.isNotEmpty() && grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED && currentConfig != null) retry()
        else updateStrip()
    }

    /** The talk button always says the same; it is grey until the channel is open. A banner says what is wrong. */
    private fun updateButton() = runOnUiThread {
        val ready = talkOpen && micLive
        talkButton.isEnabled = ready || talkFailed  // grey, but when it gave up, a press tries again
        val fill = if (pressed || locked) Ui.RED else if (ready) Ui.GREEN else Ui.SURFACE2
        talkButton.background = Ui.surface(this, fill, 32)
        talkButton.setTextColor(if (ready || pressed || locked) Color.WHITE else Ui.MUTED)
        talkButton.setCompoundDrawablesWithIntrinsicBounds(R.drawable.ic_mic_white, 0, 0, 0)
        talkButton.compoundDrawableTintList = android.content.res.ColorStateList.valueOf(if (ready || pressed || locked) Color.WHITE else Ui.MUTED)
        talkButton.text = when {
            locked -> getString(R.string.talking_locked)
            pressed -> getString(R.string.talking_slide)
            else -> getString(R.string.hold_to_talk)
        }
        // While the microphone is open the door is turned down, so the phone's speaker is not heard again by its microphone (echo).
        audio?.setDuck(if (pressed || locked) TALKING_DUCK else 1f)
        updateStrip()
    }
    private lateinit var videoFrame: FrameLayout
    private lateinit var videoView: TextureView
    private var videoW = 0
    private var videoH = 0
    private var firstFrameLogged = false

    /** Largest picture of the video's own shape that fits the free space. */
    private fun fitVideo() {
        if ((videoW == 0 || videoH == 0) && !ringing) return
        if (videoFrame.width == 0) return
        if (ringing) {
            // The camera badge: a circle as tall as the box, so the box is as tall as the badge.
            val side = dp(RingOverlay.BADGE_DP)
            val lp = videoView.layoutParams
            val w = if (videoW > 0 && videoH > 0) side * videoW / videoH else side
            if (lp.width != w || lp.height != side) { lp.width = w; lp.height = side; videoView.layoutParams = lp }
            return
        }
        val scale = minOf(videoFrame.width.toFloat() / videoW, videoFrame.height.toFloat() / videoH)
        val w = (videoW * scale).toInt()
        val h = (videoH * scale).toInt()
        val lp = videoView.layoutParams
        if (lp.width != w || lp.height != h) { lp.width = w; lp.height = h; videoView.layoutParams = lp }
    }

    private fun mark(what: String) {
        val msg = "$what at ${SystemClock.elapsedRealtime() - t0} ms"
        Log.i("ReocomTiming", msg)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A ring must reach the person even when the phone is locked: show over the lock screen and wake the display.
        // Only this screen does so; settings and pairing stay behind the lock.
        if (android.os.Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or android.view.WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        history = RingHistory(java.io.File(filesDir, "rings"))
        val surface = TextureView(this)
        talkButton = Button(this).apply {
            isAllCaps = false
            textSize = 17f
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            stateListAnimator = null
            compoundDrawablePadding = dp(10)
            setPadding(dp(20), 0, dp(20), 0)
        }
        speakerButton = Ui.iconButton(this, R.drawable.ic_speaker, getString(R.string.speaker), 56) { }
        val closeButton = Ui.iconButton(this, R.drawable.ic_close, getString(R.string.close), 56, 0x33E5484D) { finish() }
        timer = Ui.text(this, "", 16f, Ui.MUTED)
        title = Ui.text(this, getString(R.string.doorbell_default), 24f, bold = true)

        // Header bar: the app's name, and the settings.
        val settingsButton = Ui.iconButton(this, R.drawable.ic_settings, getString(R.string.settings), 44, 0x00000000) {
            startActivity(android.content.Intent(this, SettingsActivity::class.java))
        }
        val header = Ui.header(this, getString(R.string.app_name), settingsButton, null)
        headerView = header

        // Title row: the doorbell's name, then "timer  bars  microphone", all on one bottom edge.
        val top = LinearLayout(this).apply {
            gravity = Gravity.BOTTOM
            setPadding(dp(20), dp(4), dp(20), dp(10))
            addView(title, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(timer, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        }
        topRow = top
        val frame = FrameLayout(this)
        frame.addView(surface, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT, Gravity.CENTER))
        videoFrame = frame
        emptyImage = ImageView(this)
        emptyText = Ui.text(this, "", 18f, 0xCCFFFFFF.toInt()).apply { gravity = Gravity.CENTER; setPadding(dp(32), dp(20), dp(32), dp(20)) }
        emptyButton = Ui.button(this, "", Ui.Kind.PRIMARY) { }
        emptyChoices = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        emptyView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            visibility = View.GONE
            setBackgroundColor(Ui.BG)  // covers the last video frame, which the surface keeps
            addView(emptyImage, LinearLayout.LayoutParams(dp(200), dp(200)))
            addView(emptyText, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(emptyChoices, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { setMargins(dp(32), 0, dp(32), dp(12)) })
            addView(emptyButton, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        }
        signal = SignalBars(this)
        micIcon = ImageView(this).apply {
            setOnClickListener { onMicIconClicked() }
        }
        strip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
            visibility = View.GONE
            // The text has room under its baseline; lift the icons by about that much so everything sits on one line.
            addView(signal, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { bottomMargin = dp(6) })
            addView(micIcon, LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginStart = dp(10); bottomMargin = dp(4) })
        }
        (timer.parent as LinearLayout).addView(strip, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(14) })
        frame.addView(emptyView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT, Gravity.CENTER))
        videoView = surface

        // Room for the buttons Home Assistant advertises (gate, light, ...); empty until the doorbell sends some.
        quickRow = QuickRow(this)
        actionsRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setPadding(dp(16), dp(10), dp(16), 0)
            addView(quickRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        controls = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(16))
            addView(speakerButton, LinearLayout.LayoutParams(dp(56), dp(56)))
            addView(talkButton, LinearLayout.LayoutParams(0, dp(64), 1f).apply { setMargins(dp(12), 0, dp(12), 0) })
            addView(closeButton, LinearLayout.LayoutParams(dp(56), dp(56)))
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.BG)
            addView(header, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(top, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(frame, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            addView(actionsRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(controls, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            // The app draws behind the system bars: keep the content clear of them.
            Ui.fitSystemBars(this)
        }
        callRoot = root
        ringOverlay = RingOverlay(this).apply {
            visibility = View.GONE
            onAnswer = { answer() }
            onDeny = { deny() }
            onQuickOpened = { ringPlayer?.stop() }  // the person is looking at the options: stop the noise
        }
        // The ring screen sits under the call screen: while ringing, the call screen is empty but for the live video, which
        // is moved over the ring screen's badge.
        setContentView(FrameLayout(this).apply {
            setBackgroundColor(Ui.BG)
            addView(ringOverlay, MATCH_PARENT, MATCH_PARENT)
            addView(root, MATCH_PARENT, MATCH_PARENT)
            addView(ringOverlay.popup, MATCH_PARENT, MATCH_PARENT)  // above the live video, which floats over the ring screen
        })
        frame.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fitVideo(); if (ringing) positionBadge() }
        logIntent(intent)
        volumeControlStream = AudioManager.STREAM_VOICE_CALL
        updateButton()
        tick.run()
        (getSystemService(CONNECTIVITY_SERVICE) as android.net.ConnectivityManager).registerDefaultNetworkCallback(networkCallback)
        requestPermissions(if (android.os.Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS) else arrayOf(Manifest.permission.RECORD_AUDIO), 1)
        InfoActivity.checkInBackground(this)  // at most once a day: is there a newer release?

        // Hold to talk. Slide up while holding, or press twice quickly, to lock the microphone on; a press ends the lock.
        var downY = 0f
        talkButton.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_MOVE -> if (pressed && !locked) {
                    val up = (downY - e.rawY).coerceAtLeast(0f)
                    talkButton.translationY = -minOf(up, Ui.dp(this, SLIDE_LOCK_DP).toFloat())  // the button follows the finger up
                    if (up >= Ui.dp(this, SLIDE_LOCK_DP)) {
                        locked = true
                        talkButton.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                        talkButton.animate().translationY(0f).setDuration(160).start()
                        updateButton()
                    }
                }
                MotionEvent.ACTION_DOWN -> if (talkFailed) {
                    talkAttempts = 0
                    currentConfig?.let { openTalk(it) }
                    updateButton()
                } else if (talkButton.isEnabled) {
                    downY = e.rawY
                    if (locked) {
                        locked = false; pressed = false; mic?.setMuted(true)
                    } else {
                        locked = SystemClock.elapsedRealtime() - lastUp < 350
                        pressed = true; mic?.setMuted(false); mark("talk pressed")
                    }
                    talkButton.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); updateButton()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (pressed) {
                    talkButton.animate().translationY(0f).setDuration(160).start()
                    pressed = false; lastUp = SystemClock.elapsedRealtime()
                    if (!locked) mic?.setMuted(true)
                    updateButton()
                } else lastUp = 0
            }
            true
        }
        speakerButton.setOnClickListener { setSpeaker(!speaker) }

        // A TextureView, not a SurfaceView: it can be clipped to a circle and moved, for the camera badge while ringing.
        surface.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
                val created = Surface(texture)
                videoSurface = created
                connect(created)
            }
            override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) {}
            override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
                disconnect()
                videoSurface?.release()
                videoSurface = null
                return true
            }
            override fun onSurfaceTextureUpdated(texture: SurfaceTexture) {}
        }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    /** The screen's three states: a call (video and controls), no camera yet, or the camera is out of reach. */
    private fun showCall() = runOnUiThread {
        disconnected = false
        emptyButton.removeCallbacks(countdown)
        (emptyImage.drawable as? android.graphics.drawable.Animatable)?.stop()
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)  // a conversation must not be cut by the screen timeout
        emptyView.visibility = View.GONE
        controls.visibility = if (ringing) View.GONE else View.VISIBLE
        strip.visibility = View.VISIBLE
        updateStrip()
    }

    private fun showEmpty(art: Int, message: String, action: String, onAction: () -> Unit) = runOnUiThread {
        emptyImage.setImageResource(art)
        (emptyImage.drawable as? android.graphics.drawable.Animatable)?.start()  // the illustrations move: a pulse, or bars searching
        emptyText.text = message
        emptyChoices.removeAllViews()
        emptyButton.text = action
        emptyButton.setOnClickListener { onAction() }
        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        emptyView.visibility = View.VISIBLE
        controls.visibility = View.GONE  // nothing to talk to
        strip.visibility = View.GONE
        timer.visibility = View.GONE
        title.text = if (disconnected) title.text else getString(R.string.doorbell_default)
    }

    private fun showNoCamera(message: String) =
        showEmpty(R.drawable.art_no_camera_anim, message, getString(R.string.pair_phone)) { startActivity(android.content.Intent(this, PairActivity::class.java)) }
            .also { runOnUiThread { emptyChoices.addView(Ui.button(this, getString(R.string.manual_title), Ui.Kind.TONAL) { startActivity(android.content.Intent(this, ManualCameraActivity::class.java)) }) } }

    /** The camera that was in use is gone and several remain: the person picks one (or adds another). */
    private fun showChooser(cameras: List<CameraConfig>) {
        showEmpty(R.drawable.art_no_camera_anim, getString(R.string.choose_camera), getString(R.string.manual_title)) { startActivity(android.content.Intent(this, ManualCameraActivity::class.java)) }
        runOnUiThread {
            for (camera in cameras) {
                emptyChoices.addView(Ui.button(this, camera.name, Ui.Kind.TONAL) {
                    startActivity(android.content.Intent(this, CallActivity::class.java).putExtra(Doorbell.EXTRA_DOORBELL, camera.id).addFlags(android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP))
                }, Ui.lp(context = this, bottom = 8))
            }
        }
    }

    private fun showDisconnected(reason: String, banner: String) = runOnUiThread {
        if (ringing) { lostWhileRinging = true; return@runOnUiThread }  // the ring goes on; the connection is retried on answer
        disconnect()
        disconnected = true
        // Say what happened once per outage; the retries that follow stay quiet until a picture has come back.
        if (!lostBannerShown) { lostBannerShown = true; Banner.show(this, banner) }
        showEmpty(R.drawable.art_disconnected_anim, reason, getString(R.string.try_again)) { retry() }
        startCountdown()
    }

    private fun retry() {
        emptyButton.removeCallbacks(countdown)
        videoSurface?.let { disconnect(); connect(it) }
    }

    /** "Try again (5)": the button counts down and presses itself, and starts over if the camera is still out of reach. */
    private val countdown = object : Runnable {
        var left = RETRY_SECONDS

        override fun run() {
            if (!disconnected) return
            if (left <= 0) { retry(); return }
            emptyButton.text = "${getString(R.string.try_again)} ($left)"
            left--
            emptyButton.postDelayed(this, 1000)
        }
    }

    private fun startCountdown() {
        emptyButton.removeCallbacks(countdown)
        countdown.left = RETRY_SECONDS
        emptyButton.post(countdown)
    }

    private fun networkUp(): Boolean {
        val cm = getSystemService(CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        return cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }

    private val networkCallback = object : android.net.ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: android.net.Network) {
            // The network is back: try the camera again by itself.
            runOnUiThread { if (disconnected) retry() }
        }
    }

    // --- Ringing: the app was opened by a ring, so it rings (sound, vibration) until answered, denied or timed out ---

    private var ringing = false
    private lateinit var history: RingHistory
    private var ringEntryId = 0L
    private var ringPictureTaken = false
    private var ringPlayer: RingPlayer? = null
    private var lostWhileRinging = false
    private var lastRungIntent: android.content.Intent? = null
    private val ringTimeout = Runnable { if (ringing) endRing(RingHistory.MISSED) }
    private var ringConfig: CameraConfig? = null

    /** While it rings, ask Home Assistant every couple of seconds whether another phone (or the door sensor) has answered. */
    private val pollAnswered: Runnable = Runnable {
        val config = ringConfig
        if (!ringing || config == null || config.ringId.isEmpty()) return@Runnable
        Thread {
            val elsewhere = QuickClient.answeredElsewhere(config)
            runOnUiThread {
                if (!ringing) return@runOnUiThread
                if (elsewhere == true) endRing(RingHistory.ANSWERED)  // somebody else has it: silence, write it down as answered, close
                else window.decorView.postDelayed(pollAnswered, ANSWER_POLL_MILLIS)
            }
        }.start()
    }

    /** Tells Home Assistant this phone answered, so the others stop ringing. */
    private fun tellAnswered() {
        val config = ringConfig ?: return
        if (config.ringId.isEmpty()) return
        Thread { QuickClient.answered(config) }.start()
    }

    private val circleOutline = object : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) {
            val r = minOf(view.width, view.height) / 2
            outline.setOval(view.width / 2 - r, view.height / 2 - r, view.width / 2 + r, view.height / 2 + r)
        }
    }

    /** A fresh ring that arrived with the package (not a doorbell opened from the list), or the settings' test ring. */
    private fun shouldRing(resolved: Doorbell.Result): Boolean {
        if (ringing || resolved !is Doorbell.Result.Found || intent === lastRungIntent) return false
        val test = intent.getBooleanExtra("test_ring", false)
        val fresh = resolved.config.issued == 0L || System.currentTimeMillis() / 1000 - resolved.config.issued <= RING_FRESH_SECONDS
        val ring = test || (resolved.fromIntent && resolved.config.ring && fresh)  // an old ring, tapped late, just opens the call
        if (ring) lastRungIntent = intent
        return ring
    }

    private fun startRinging(config: CameraConfig) {
        ringing = true
        ringConfig = config
        window.decorView.post(pollAnswered)
        lostWhileRinging = false
        ringEntryId = System.currentTimeMillis()
        ringPictureTaken = false
        history.add(RingHistory.Entry(ringEntryId, config.id, config.name, RingHistory.PENDING, null, config.frigateUrl, config.frigateCamera))
        ringOverlay.alpha = 1f
        ringOverlay.visibility = View.VISIBLE
        ringOverlay.begin(config.name)
        callRoot.setBackgroundColor(Color.TRANSPARENT)
        headerView.visibility = View.GONE
        topRow.visibility = View.GONE
        controls.visibility = View.GONE
        actionsRow.visibility = View.GONE
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        videoView.outlineProvider = circleOutline
        videoView.clipToOutline = true
        fitVideo()
        positionBadge()
        ringPlayer = RingPlayer(this).also { it.start(RingSettings(this)) }
        window.decorView.postDelayed(ringTimeout, RingSettings(this).ringSeconds * 1000L)  // the person\u2019s own choice
    }

    /** The quick options of this doorbell, on the ring screen and on the call screen. */
    private fun setQuick(config: CameraConfig) {
        val press = { option: QuickOption, chip: QuickChip -> pressQuick(config, option, chip) }
        quickRow.set(config.quick, press)
        ringOverlay.setQuick(config.quick, press)
        hasQuick = config.quick.isNotEmpty()
        actionsRow.visibility = if (hasQuick && !ringing) View.VISIBLE else View.GONE
    }

    /** Asks Home Assistant to do it; pressing one while it rings also silences the ring, since the person has acted. */
    private fun pressQuick(config: CameraConfig, option: QuickOption, chip: QuickChip) {
        chip.busy()
        // A recorded reply plays on the doorbell's speaker, which refuses while this phone's talk channel is open.
        val closingTalk = if (option.speaker) releaseTalk() else null
        Thread {
            closingTalk?.stop()
            val result = QuickClient.press(config, option.id)
            runOnUiThread {
                chip.done(result is QuickClient.Result.Sent)
                if (option.speaker && stream != null) window.decorView.postDelayed(talkRetry, REPLY_PLAYING_MILLIS)  // talk again once it has played
                when (result) {
                    QuickClient.Result.Sent -> if (ringing) { ringPlayer?.stop(); history.setOutcome(ringEntryId, RingHistory.ANSWERED); tellAnswered() }
                    QuickClient.Result.NeedsRepair -> Banner.show(this, getString(R.string.quick_repair))
                    QuickClient.Result.NoChannel -> Banner.show(this, getString(R.string.quick_no_channel))
                    is QuickClient.Result.Failed -> Banner.show(this, result.reason)
                }
            }
        }.start()
    }

    /** Lets go of the talk channel and the microphone (the doorbell's speaker is then free); returns the channel to close off the main thread. */
    private fun releaseTalk(): BaichuanTalk? {
        window.decorView.removeCallbacks(talkRetry)
        window.decorView.removeCallbacks(talkBanner)
        val closing = talk
        talk = null
        mic?.release(); mic = null
        talkOpen = false; micLive = false; pressed = false; locked = false; talkAttempts = 0
        updateButton()
        return closing
    }

    /** Puts the live video over the ring screen's badge slot. */
    private fun positionBadge() {
        ringOverlay.post {
            val slot = ringOverlay.badgeSlot
            if (!ringing || slot.width == 0 || videoView.width == 0) return@post
            val s = IntArray(2); slot.getLocationInWindow(s)
            val v = IntArray(2); videoView.getLocationInWindow(v)
            videoView.translationX += s[0] + slot.width / 2f - (v[0] + videoView.width / 2f)
            videoView.translationY += s[1] + slot.height / 2f - (v[1] + videoView.height / 2f)
        }
    }

    /** The call screen as it is without a ring: the ring screen gone, the video full size again. */
    private fun leaveRingMode() {
        ringing = false
        window.decorView.removeCallbacks(ringTimeout)
        window.decorView.removeCallbacks(pollAnswered)
        ringPlayer?.stop()
        ringPlayer = null
        ringOverlay.popup.hide()
        videoView.clipToOutline = false
        videoView.translationX = 0f
        videoView.translationY = 0f
        callRoot.setBackgroundColor(Ui.BG)
        headerView.visibility = View.VISIBLE
        topRow.visibility = View.VISIBLE
        controls.visibility = View.VISIBLE
        actionsRow.visibility = if (hasQuick) View.VISIBLE else View.GONE
        fitVideo()
        ringOverlay.animate().alpha(0f).setDuration(220).withEndAction { ringOverlay.visibility = View.GONE; ringOverlay.end() }.start()
    }

    /** Answered: the sound and vibration stop, the camera's sound comes in, and the microphone can be used. */
    private fun answer() {
        if (!ringing) return
        history.setOutcome(ringEntryId, RingHistory.ANSWERED)
        tellAnswered()
        leaveRingMode()
        enterCallAudio()
        audio = AudioRenderer { Log.w("ReocomTiming", it) }.also { stream?.attachAudio(it) }  // the camera\u2019s sound comes in now
        val tk = talk
        if (tk != null && mic == null) startMic(tk)
        if (lostWhileRinging) retry()
        updateButton()
    }

    /** Denied: the ring stops and the app closes, and leaves no trace in the recent apps. */
    private fun deny() = endRing(RingHistory.DENIED)

    /** The ring is over without an answer (denied, or nobody came): write it down, tell the person if it was missed, and close. */
    private fun endRing(outcome: String) {
        window.decorView.removeCallbacks(ringTimeout)
        window.decorView.removeCallbacks(pollAnswered)
        ringPlayer?.stop()
        ringPlayer = null
        ringOverlay.end()
        ringing = false
        history.setOutcome(ringEntryId, outcome)
        if (outcome == RingHistory.MISSED) notifyMissed()
        disconnect()
        finishAndRemoveTask()
    }

    private fun notifyMissed() {
        val entry = history.list().firstOrNull { it.id == ringEntryId } ?: return
        val picture = history.imageFile(entry)?.let { android.graphics.BitmapFactory.decodeFile(it.path) }
        MissedNotification.show(this, entry, picture)
    }

    /** A frame from the camera, taken while it rings, for the history and the missed-ring notification. */
    private fun captureRingPicture() {
        if (!ringing || ringPictureTaken || videoW <= 0 || videoH <= 0 || !videoView.isAvailable) return
        ringPictureTaken = true
        val bitmap = videoView.getBitmap(640, 640 * videoH / videoW) ?: return
        val jpeg = java.io.ByteArrayOutputStream().also { bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 82, it) }.toByteArray()
        val id = ringEntryId
        Thread { history.setImage(id, jpeg) }.start()
    }

    private fun enterCallAudio() {
        callMode = CallMode(this).also { Log.i("ReocomTiming", it.enter() ?: "call mode already on") }
        (getSystemService(AUDIO_SERVICE) as AudioManager).let { it.setStreamVolume(AudioManager.STREAM_VOICE_CALL, it.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL), 0) }
    }

    @Deprecated("Back while it rings means deny.")
    override fun onBackPressed() {
        // Not super: on the app's first screen Android's back only moves it away, and the camera's sound would play on.
        if (ringing) deny() else { disconnect(); finishAndRemoveTask() }
    }

    override fun onStop() {
        super.onStop()
        if (ringing) ringPlayer?.stop()  // the person left or switched the screen off: silence, but the ring screen stays until it times out
    }

    private fun connect(surface: Surface) {
        t0 = SystemClock.elapsedRealtime()
        val resolved = Doorbell(this).resolve(intent)
        val config = when (val found = resolved) {
            is Doorbell.Result.Found -> found.config
            is Doorbell.Result.Failed -> { showNoCamera(found.reason); return }
            is Doorbell.Result.Choose -> { showChooser(found.cameras); return }
            Doorbell.Result.None -> { showNoCamera(getString(R.string.not_configured)); return }
        }
        title.text = config.name
        setQuick(config)
        if (shouldRing(resolved)) startRinging(config)
        if (!networkUp()) { showDisconnected(getString(R.string.no_network), getString(R.string.banner_no_network)); return }
        showCall()
        val host = config.host
        if (!ringing) enterCallAudio()  // while it rings, the camera stays silent
        val s = BaichuanStream(host, config.port, config.user, config.password, 0, false) { state ->
            if (state == "streaming") { mark("stream up"); startTimer() }
            else {
                Log.i("ReocomTiming", state)
                // "stream failed: ..." or "stream ended: ...": the camera is out of reach.
                if (state.startsWith("stream failed") || state.startsWith("stream ended")) showDisconnected(getString(R.string.camera_disconnected), getString(R.string.banner_camera_lost))
            }
        }
        video = VideoRenderer(surface, object : VideoRenderer.Listener {
            override fun onVideoSize(width: Int, height: Int) { videoW = width; videoH = height; runOnUiThread { fitVideo() } }
            override fun onVideoStats(firstFrameMillis: Long, decodeMillis: Double) {
                if (!firstFrameLogged) {
                    firstFrameLogged = true
                    mark("first frame")
                    if (ringing) runOnUiThread { window.decorView.postDelayed({ captureRingPicture() }, 900) }  // a moment in, when the picture has settled
                }
            }
            override fun onVideoError(message: String?) { Log.w("ReocomTiming", message ?: "video error") }
            override fun onVideoLog(message: String) { Log.i("ReocomTiming", message) }
        })
        // While it rings there is no camera sound player at all: an active voice-call stream makes the phone turn the ring down.
        audio = if (ringing) null else AudioRenderer { Log.w("ReocomTiming", it) }
        s.setRoundTripListener { ms -> if (debugRoundTrip < 0) { roundTrip = ms; updateStrip() } }
        s.attachVideo(video)
        s.attachAudio(audio)
        stream = s
        s.start()

        currentConfig = config
        openTalk(config)
    }

    /**
     * Opens the talk channel. The doorbell refuses a new one (422) while it still holds the last one, for a while after
     * an app was killed, so a refusal is tried again every few seconds; after a few tries the button offers a retry.
     */
    private fun openTalk(config: CameraConfig) {
        talkFailed = false
        var self: BaichuanTalk? = null
        val tk = BaichuanTalk(config.host, config.port, config.user, config.password, 0) { state ->
            if (talk !== self) return@BaichuanTalk  // an older channel reporting late
            when {
                state == "open" -> { window.decorView.removeCallbacks(talkBanner); talkAttempts = 0; talkOpen = true; updateButton(); mark("talk channel open") }
                state.startsWith("talk refused") || state.startsWith("talk failed") || state.startsWith("talk ended") -> talkLost(config, state)
                else -> Log.i("ReocomTiming", state)
            }
        }
        self = tk
        talk = tk
        tk.start()
        if (!ringing) startMic(tk)
    }

    /** The microphone is only opened once the call is answered: a ring must not light the phone\u2019s microphone indicator. */
    private fun startMic(tk: BaichuanTalk) {
        mic = MicCapture(tk, if (BuildConfig.DEBUG) intent.getStringExtra("debug_mic") ?: "Automatic" else "Automatic", "Automatic", true, TalkSettings(this).echoCancel) { if (BuildConfig.DEBUG || !it.startsWith("level")) Log.i("ReocomTiming", "mic $it"); if (it.startsWith("mic live") || it.startsWith("live")) { micLive = true; updateButton() } }
    }

    private fun talkLost(config: CameraConfig, state: String) = runOnUiThread {
        Log.i("ReocomTiming", state)
        if (stream == null) return@runOnUiThread  // the whole call is gone
        val closingTalk = talk
        talk = null
        Thread { closingTalk?.stop() }.start()
        mic?.release(); mic = null
        talkOpen = false; micLive = false; pressed = false; locked = false
        if (talkAttempts < TALK_ATTEMPTS) {
            // Say it once per episode, not at every try, and only if the camera itself is still there after a moment.
            if (talkAttempts == 0) window.decorView.postDelayed(talkBanner, TALK_BANNER_DELAY_MILLIS)
            talkAttempts++
            window.decorView.postDelayed(talkRetry, TALK_RETRY_MILLIS)
        } else {
            talkFailed = true
            if (stream != null && !ringing) Banner.show(this, getString(R.string.banner_talk_gave_up))
        }
        updateButton()
    }

    /** The "camera refuses the two-way channel" message, unless the channel came back or the whole camera dropped meanwhile. */
    private val talkBanner = Runnable {
        if (stream != null && !disconnected && !talkOpen && !ringing) Banner.show(this, getString(R.string.banner_talk_refused))
    }

    private val talkRetry = Runnable { currentConfig?.let { if (stream != null && talk == null) openTalk(it) } }

    private fun disconnect() {
        // Take the sessions first: the thread below runs later, when the fields are already null.
        val closingStream = stream
        val closingTalk = talk
        audio?.setDuck(0f)  // the sound stops now; closing the connections below takes a moment
        Thread { closingStream?.stop(); closingTalk?.stop() }.start()
        window.decorView.removeCallbacks(talkRetry)
        window.decorView.removeCallbacks(talkBanner)
        talkAttempts = 0; talkFailed = false; currentConfig = null; roundTrip = if (debugRoundTrip >= 0) debugRoundTrip else -1
        mic?.release(); audio?.release(); callMode?.leave(); callMode = null
        talkOpen = false; micLive = false; pressed = false; locked = false
        callStart = 0L; firstFrameLogged = false
        stream = null; talk = null; mic = null; audio = null; video = null
    }

    override fun onResume() {
        super.onResume()
        Banner.showPending(this)
        // Back from Settings: if the doorbell in use was removed there, stop it now and pick another (the only one left, or a choice).
        val inUse = currentConfig
        if (inUse != null && !ringing && Doorbell(this).list().none { it.id == inUse.id }) {
            setIntent(android.content.Intent(this, CallActivity::class.java))  // not the old intent, which would bring the removed doorbell back
            videoSurface?.let { disconnect(); connect(it) }
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        logIntent(intent)
        // A new ring while the screen is open: show that doorbell.
        if (ringing) { leaveRingMode() }
        videoSurface?.let { disconnect(); connect(it) }
    }

    private fun logIntent(intent: android.content.Intent) {
        // Debug builds only, for tests from the command line: `--es debug_pair <pairing code>` pairs this phone.
        if (BuildConfig.DEBUG) intent.getStringExtra("debug_pair")?.let { runCatching { KeyVault.save(Sealed.parsePairing(it)) } }
        if (BuildConfig.DEBUG && intent.hasExtra("debug_rtt")) { debugRoundTrip = intent.getIntExtra("debug_rtt", -1); roundTrip = debugRoundTrip }
        val extras = intent.extras?.keySet()?.joinToString { "$it=${intent.extras?.get(it)}" }
        Log.i("ReocomTiming", "intent at ${SystemClock.elapsedRealtime() - t0} ms: action=${intent.action} data=${intent.dataString} extras=[$extras]")
    }

    override fun onDestroy() {
        if (ringing) { ringing = false; history.setOutcome(ringEntryId, RingHistory.MISSED); notifyMissed() }  // swiped away while it rang
        runCatching { (getSystemService(CONNECTIVITY_SERVICE) as android.net.ConnectivityManager).unregisterNetworkCallback(networkCallback) }
        emptyButton.removeCallbacks(countdown)
        window.decorView.removeCallbacks(ringTimeout)
        window.decorView.removeCallbacks(pollAnswered)
        ringPlayer?.stop()
        timer.removeCallbacks(tick); disconnect(); super.onDestroy()
    }
}
