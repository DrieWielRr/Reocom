package app.reocom

import java.net.HttpURLConnection
import java.net.URL
import java.security.GeneralSecurityException
import java.security.SecureRandom
import org.json.JSONObject

/**
 * Presses a quick option: tells Home Assistant "option N of this doorbell was pressed" in a message sealed with the key
 * the phone shares with it. Home Assistant decides what that does; the message carries the time and a random id, so a
 * recorded copy is refused.
 */
object QuickClient {
    sealed class Result {
        object Sent : Result()
        object NoChannel : Result()      // the package did not say where to send it
        object NeedsRepair : Result()    // the stored key cannot seal messages: pair again
        class Failed(val reason: String) : Result()
    }

    /** Blocking: call from a thread. */
    fun press(config: CameraConfig, optionId: Int): Result = send(config, "button") { it.put("button", optionId) }.first

    /** This phone answered the ring: Home Assistant tells the other phones to stop. Blocking. */
    fun answered(config: CameraConfig): Result = send(config, "answered") { it.put("ring", config.ringId) }.first

    /** Has somebody else answered this ring? Null when Home Assistant could not be asked. Blocking. */
    fun answeredElsewhere(config: CameraConfig): Boolean? {
        val (result, body) = send(config, "poll", readSeconds = 5) { it.put("ring", config.ringId) }
        return if (result is Result.Sent) runCatching { JSONObject(body).optBoolean("answered", false) }.getOrNull() else null
    }

    private fun send(config: CameraConfig, type: String, readSeconds: Int = 25, fill: (JSONObject) -> Unit): Pair<Result, String> {
        if (config.ha.isEmpty() || config.app.isEmpty()) return Result.NoChannel to ""
        val key = KeyVault.get(config.phoneId) ?: return Result.NeedsRepair to ""
        val message = JSONObject()
            .put("t", System.currentTimeMillis() / 1000)
            .put("n", ByteArray(8).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) })
            .put("type", type)
            .put("doorbell", config.id)
        fill(message)
        val sealed = try {
            Sealed.seal(key, config.phoneId, message.toString().toByteArray())
        } catch (e: GeneralSecurityException) {
            return Result.NeedsRepair to ""  // a key stored before messages existed can only open packages
        }
        return try {
            val connection = (URL("${config.ha.trimEnd('/')}/api/webhook/${config.app}").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 5000
                readTimeout = readSeconds * 1000  // a press is answered once the doorbell has done it: a recorded reply takes a while
                doOutput = true
                setRequestProperty("Content-Type", "text/plain")
            }
            try {
                connection.outputStream.use { it.write(sealed.toByteArray()) }
                when (val code = connection.responseCode) {
                    200 -> Result.Sent to connection.inputStream.use { String(it.readBytes()) }
                    400, 401 -> Result.Failed("Home Assistant did not accept the message") to ""
                    404 -> Result.Failed("Home Assistant does not know this option") to ""
                    else -> Result.Failed("Home Assistant answered $code") to ""
                }
            } finally {
                connection.disconnect()
            }
        } catch (e: java.net.SocketTimeoutException) {
            Result.Failed("Home Assistant took too long to answer") to ""
        } catch (e: java.io.IOException) {
            Result.Failed("Home Assistant could not be reached") to ""
        }
    }
}
