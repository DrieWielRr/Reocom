package app.reocom

import android.content.Context
import android.content.Intent
import org.json.JSONObject

/**
 * The doorbells this phone knows. Each is kept as the package Home Assistant sent, still sealed with the phone's key,
 * under the doorbell's own id. Nothing is known until a package has arrived, and nothing connects without one.
 */
class Doorbell(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("doorbell", Context.MODE_PRIVATE)

    sealed class Result {
        class Found(val config: CameraConfig, val fromIntent: Boolean = false) : Result()
        class Failed(val reason: String) : Result()
        class Choose(val cameras: List<CameraConfig>) : Result()  // the one asked for is gone and there are several: let the person pick
        object None : Result()
    }

    /** The doorbell to show: the one in a notification, the one picked from the list, or the last one used. */
    fun resolve(intent: Intent?): Result {
        // A notification may carry several doorbells ("blob", "blob1", ...): all are remembered, the first is shown.
        val sent = packagesIn(intent)
        if (sent.isNotEmpty()) return sent.map { open(it, remember = true) }.let { results -> results.first() }
        val id = intent?.getStringExtra(EXTRA_DOORBELL) ?: prefs.getString(LAST, null)
        val pkg = id?.let { packages()[it] }
        if (id != null && pkg != null) return open(pkg, remember = false).also { if (it is Result.Found) prefs.edit().putString(LAST, id).apply() }
        // Nothing asked for, or the doorbell that was last used has been removed: the only camera there is, or a choice.
        val all = list()
        return when (all.size) {
            0 -> Result.None
            1 -> { prefs.edit().putString(LAST, all[0].id).apply(); Result.Found(all[0]) }
            else -> Result.Choose(all)
        }
    }

    private fun packagesIn(intent: Intent?): List<String> {
        val extras = intent?.extras ?: return emptyList()
        return (listOf(EXTRA_PACKAGE) + (1..MAX_SENT).map { "$EXTRA_PACKAGE$it" }).mapNotNull { extras.getString(it) }
    }

    /** Every doorbell this phone can open, by name; packages it can no longer read are left out. */
    fun list(): List<CameraConfig> = packages().values.mapNotNull { (open(it, remember = false) as? Result.Found)?.config }.sortedBy { it.name.lowercase() }

    /**
     * Adds a camera by hand, without Home Assistant. It is kept like any other doorbell, sealed, with a key made on this phone
     * (kept in the Keystore) instead of one shared with Home Assistant. Returns its id.
     */
    fun addManual(name: String, host: String, port: Int, user: String, password: String): String {
        if (KeyVault.get(LOCAL_PHONE) == null) KeyVault.save(Sealed.Pairing(LOCAL_PHONE, ByteArray(32).also { java.security.SecureRandom().nextBytes(it) }))
        val id = "manual-" + ByteArray(6).also { java.security.SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        val sealed = Sealed.seal(KeyVault.get(LOCAL_PHONE)!!, LOCAL_PHONE, CameraConfig.manualJson(id, name, host, port, user, password))
        val all = packages().toMutableMap().also { it[id] = sealed }
        prefs.edit().putString(PACKAGES, JSONObject(all as Map<*, *>).toString()).putString(LAST, id).apply()
        return id
    }

    fun forget(id: String) {
        val all = packages().toMutableMap().also { it.remove(id) }
        prefs.edit().putString(PACKAGES, JSONObject(all as Map<*, *>).toString()).apply { if (prefs.getString(LAST, null) == id) remove(LAST) }.apply()
    }

    /** Removes every doorbell and every key. */
    fun forgetEverything() {
        prefs.edit().clear().apply()
        KeyVault.clear()
    }

    private fun packages(): Map<String, String> {
        val json = JSONObject(prefs.getString(PACKAGES, "{}") ?: "{}")
        return json.keys().asSequence().associateWith { json.getString(it) }
    }

    private fun open(pkg: String, remember: Boolean): Result = try {
        val key = KeyVault.get(Sealed.phoneId(pkg)) ?: return Result.Failed(appContext.getString(R.string.err_not_paired))
        val config = CameraConfig.fromPackageJson(Sealed.open(key, pkg)).copy(phoneId = Sealed.phoneId(pkg))
        if (remember) {
            val all = packages().toMutableMap().also { it[config.id] = pkg }
            prefs.edit().putString(PACKAGES, JSONObject(all as Map<*, *>).toString()).putString(LAST, config.id).apply()
        }
        Result.Found(config, fromIntent = remember)
    } catch (e: Sealed.SealException) {
        Result.Failed(appContext.getString(R.string.err_unreadable))
    } catch (e: Exception) {
        Result.Failed(appContext.getString(R.string.err_damaged))
    }

    companion object {
        const val EXTRA_PACKAGE = "blob"  // the sealed package, from a notification
        const val EXTRA_DOORBELL = "doorbell"  // a doorbell id, from the list
        private const val LOCAL_PHONE = "local"  // the key id of cameras added by hand
        private const val MAX_SENT = 9
        private const val PACKAGES = "packages"
        private const val LAST = "last"
    }
}
