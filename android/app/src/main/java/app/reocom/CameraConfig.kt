package app.reocom

import org.json.JSONObject

/** A shortcut on the ringing and call screens: how it is drawn. What it does is kept in Home Assistant. */
data class QuickOption(val id: Int, val label: String, val icon: String, val hold: Boolean, val speaker: Boolean = false)

/** Everything the call screen needs to know about one doorbell, wherever it came from. */
data class CameraConfig(val id: String, val name: String, val host: String, val port: Int, val user: String, val password: String, val ring: Boolean = false, val issued: Long = 0,
    val quick: List<QuickOption> = emptyList(), val ha: String = "", val app: String = "", val phoneId: String = "",
    val frigateUrl: String = "", val frigateCamera: String = "", val ringId: String = "") {
    companion object {
        /** The package kept for a camera added by hand: the same shape the integration sends, without anything of Home Assistant's. */
        fun manualJson(id: String, name: String, host: String, port: Int, user: String, password: String): ByteArray =
            JSONObject()
                .put("v", 1).put("doorbell", id).put("name", name).put("issued", 0).put("ring", false)
                .put("camera", JSONObject().put("host", host).put("port", port).put("user", user).put("password", password))
                .toString().toByteArray(Charsets.UTF_8)

        /** From the integration's sealed package, once opened. */
        fun fromPackageJson(json: ByteArray): CameraConfig {
            val root = JSONObject(String(json, Charsets.UTF_8))
            val camera = root.getJSONObject("camera")
            return CameraConfig(root.getString("doorbell"), root.getString("name"), camera.getString("host"), camera.optInt("port", 9000), camera.getString("user"), camera.getString("password"), root.optBoolean("ring", false), root.optLong("issued", 0),
                quick(root), root.optString("ha"), root.optString("app"), "",
                root.optJSONObject("frigate")?.optString("url").orEmpty(), root.optJSONObject("frigate")?.optString("camera").orEmpty(), root.optString("ringId"))
        }

        private fun quick(root: JSONObject): List<QuickOption> {
            val array = root.optJSONArray("buttons") ?: return emptyList()
            return (0 until minOf(array.length(), 3)).map { i ->
                val o = array.getJSONObject(i)
                QuickOption(o.getInt("id"), o.getString("label"), o.optString("icon", "bell"), o.optBoolean("hold", false), o.optBoolean("speaker", true))  // an older integration does not say: assume it plays on the speaker
            }
        }
    }
}
