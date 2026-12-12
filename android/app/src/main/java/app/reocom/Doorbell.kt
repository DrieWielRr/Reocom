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
        object None : Result()
    }

    /** The doorbell to show: the one in a notification, the one picked from the list, or the last one used. */
    fun resolve(intent: Intent?): Result {
        // A notification may carry several doorbells ("blob", "blob1", ...): all are remembered, the first is shown.
        val sent = packagesIn(intent)
        if (sent.isNotEmpty()) return sent.map { open(it, remember = true) }.let { results -> results.first() }
        val id = intent?.getStringExtra(EXTRA_DOORBELL) ?: prefs.getString(LAST, null) ?: return Result.None
        val pkg = packages()[id] ?: return Result.None
        return open(pkg, remember = false).also { if (it is Result.Found) prefs.edit().putString(LAST, id).apply() }
    }

    private fun packagesIn(intent: Intent?): List<String> {
        val extras = intent?.extras ?: return emptyList()
        return (listOf(EXTRA_PACKAGE) + (1..MAX_SENT).map { "$EXTRA_PACKAGE$it" }).mapNotNull { extras.getString(it) }
    }

    /** Every doorbell this phone can open, by name; packages it can no longer read are left out. */
    fun list(): List<CameraConfig> = packages().values.mapNotNull { (open(it, remember = false) as? Result.Found)?.config }.sortedBy { it.name.lowercase() }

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
        private const val MAX_SENT = 9
        private const val PACKAGES = "packages"
        private const val LAST = "last"
    }
}
