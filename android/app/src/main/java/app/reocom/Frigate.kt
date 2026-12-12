package app.reocom

import java.net.URLEncoder

/** Links into the person's Frigate, for the recording around a ring. The address and camera name come from Home Assistant. */
object Frigate {
    /**
     * Frigate serves the recording between two times as a video: `/api/<camera>/start/<seconds>/end/<seconds>/clip.mp4`.
     * The clip starts a little before the ring and runs a little after it. Null when Frigate is not set up.
     */
    fun recordingUrl(baseUrl: String, camera: String, atMillis: Long, beforeSeconds: Int = 10, afterSeconds: Int = 50): String? {
        if (baseUrl.isBlank() || camera.isBlank()) return null
        val at = atMillis / 1000
        return "${baseUrl.trim().trimEnd('/')}/api/${URLEncoder.encode(camera.trim(), "UTF-8").replace("+", "%20")}/start/${at - beforeSeconds}/end/${at + afterSeconds}/clip.mp4"
    }
}
