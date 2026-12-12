package app.reocom

import android.content.Context

/** How talking to the door works. */
class TalkSettings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("talk", Context.MODE_PRIVATE)

    /**
     * The phone's echo canceller on the microphone. Off by default: while the door's sound is on the phone's speaker, some
     * phones turn the voice down with it, so the person at the door barely hears you. The door is turned down while you
     * talk, which keeps most of the echo out.
     */
    var echoCancel: Boolean
        get() = prefs.getBoolean("echo_cancel", false)
        set(v) = prefs.edit().putBoolean("echo_cancel", v).apply()
}
