package app.reocom

import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/**
 * The last few rings, kept on the phone: when, which doorbell, what happened, and a frame from the camera taken while it
 * rang. Only the newest [MAX] are kept; older ones and their pictures are deleted. Nothing leaves the phone.
 */
class RingHistory(private val dir: File) {
    class Entry(
        val id: Long,                 // when it rang, in milliseconds: also the key
        val doorbellId: String,
        val doorbellName: String,
        val outcome: String,          // PENDING, MISSED, ANSWERED or DENIED
        val image: String?,           // the picture's file name in the folder
        val frigateUrl: String = "",
        val frigateCamera: String = "",
    )

    private val index get() = File(dir, "index.json")

    @Synchronized fun list(): List<Entry> {
        if (!index.exists()) return emptyList()
        return try {
            val array = JSONArray(index.readText())
            (0 until array.length()).map { i ->
                val o = array.getJSONObject(i)
                Entry(o.getLong("id"), o.getString("doorbell"), o.getString("name"), o.getString("outcome"), o.optString("image").ifEmpty { null },
                    o.optString("frigateUrl"), o.optString("frigateCamera"))
            }.sortedByDescending { it.id }
        } catch (e: org.json.JSONException) {
            emptyList()
        }
    }

    @Synchronized fun add(entry: Entry) {
        save((list().filter { it.id != entry.id } + entry).sortedByDescending { it.id })
    }

    @Synchronized fun setOutcome(id: Long, outcome: String, onlyIfPending: Boolean = true) {
        save(list().map { if (it.id == id && (!onlyIfPending || it.outcome == PENDING)) copy(it, outcome = outcome) else it })
    }

    @Synchronized fun setImage(id: Long, jpeg: ByteArray) {
        val name = "$id.jpg"
        dir.mkdirs()
        File(dir, name).writeBytes(jpeg)
        save(list().map { if (it.id == id) copy(it, image = name) else it })
    }

    fun imageFile(entry: Entry): File? = entry.image?.let { File(dir, it) }?.takeIf { it.exists() }

    @Synchronized fun clear() {
        dir.listFiles()?.forEach { it.delete() }
    }

    private fun copy(e: Entry, outcome: String = e.outcome, image: String? = e.image) = Entry(e.id, e.doorbellId, e.doorbellName, outcome, image, e.frigateUrl, e.frigateCamera)

    private fun save(entries: List<Entry>) {
        dir.mkdirs()
        val kept = entries.take(MAX)
        // The pictures of the rings that fell out of the list go with them.
        val keep = kept.mapNotNull { it.image }.toSet() + "index.json"
        dir.listFiles()?.filter { it.name !in keep }?.forEach { it.delete() }
        index.writeText(JSONArray().apply {
            kept.forEach {
                put(JSONObject().put("id", it.id).put("doorbell", it.doorbellId).put("name", it.doorbellName).put("outcome", it.outcome)
                    .put("image", it.image ?: "").put("frigateUrl", it.frigateUrl).put("frigateCamera", it.frigateCamera))
            }
        }.toString())
    }

    companion object {
        const val MAX = 10
        const val PENDING = "pending"
        const val MISSED = "missed"
        const val ANSWERED = "answered"
        const val DENIED = "denied"
    }
}
