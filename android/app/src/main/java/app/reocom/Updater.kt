package app.reocom

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONObject

/**
 * Updates come from the project's GitHub releases, not from an app store: the app asks GitHub for the latest release,
 * compares its version, and can download the APK for the system installer. Android only installs an update that is signed
 * with the same key as the installed app, so a swapped file cannot replace it.
 */
object Updater {
    const val REPO_URL = "https://github.com/DrieWielRr/reocom"
    const val LATEST_RELEASE_API = "https://api.github.com/repos/DrieWielRr/reocom/releases/latest"
    private const val DOWNLOAD_PREFIX = "$REPO_URL/releases/download/"

    class Release(val version: String, val notes: String, val apkUrl: String?, val pageUrl: String)

    sealed class Result {
        class Newer(val release: Release) : Result()
        class UpToDate(val version: String) : Result()
        object NoReleases : Result()
        class Failed(val reason: String) : Result()
    }

    /** "v0.2.0", "android-v0.2.0" or "0.2.0" all mean 0.2.0. */
    fun versionOf(tag: String): String? = Regex("""(\d+(?:\.\d+)*)""").find(tag)?.value

    fun isNewer(latest: String, current: String): Boolean {
        val a = latest.split(".").map { it.toIntOrNull() ?: 0 }
        val b = current.split(".").map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    /** What GitHub answered for "latest release", or null when it holds no usable version. */
    fun parse(json: String): Release? {
        val root = JSONObject(json)
        val version = versionOf(root.optString("tag_name")) ?: return null
        var apk: String? = null
        val assets = root.optJSONArray("assets")
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val asset = assets.getJSONObject(i)
                val url = asset.optString("browser_download_url")
                // Only a file from this project's own releases is ever downloaded.
                if (asset.optString("name").endsWith(".apk") && url.startsWith(DOWNLOAD_PREFIX)) { apk = url; break }
            }
        }
        return Release(version, root.optString("body").trim(), apk, root.optString("html_url", "$REPO_URL/releases"))
    }

    /** Blocking: call from a thread. */
    fun check(currentVersion: String): Result {
        return try {
            val connection = (URL(LATEST_RELEASE_API).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 8000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "Reocom/$currentVersion")
            }
            try {
                when (val code = connection.responseCode) {
                    200 -> {
                        val release = parse(connection.inputStream.bufferedReader().readText()) ?: return Result.NoReleases
                        if (isNewer(release.version, currentVersion)) Result.Newer(release) else Result.UpToDate(currentVersion)
                    }
                    404 -> Result.NoReleases  // no release yet
                    403, 429 -> Result.Failed("GitHub is limiting requests; try again later")
                    else -> Result.Failed("GitHub answered $code")
                }
            } finally {
                connection.disconnect()
            }
        } catch (e: java.io.IOException) {
            Result.Failed(e.message ?: "no connection")
        } catch (e: org.json.JSONException) {
            Result.Failed("unreadable answer")
        }
    }

    /** Blocking: downloads the release's APK into the cache and returns it. progress is 0..100. */
    fun download(context: Context, release: Release, progress: (Int) -> Unit): File {
        val url = release.apkUrl ?: throw java.io.IOException("this release has no APK")
        require(url.startsWith(DOWNLOAD_PREFIX))
        val dir = File(context.cacheDir, "updates").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
        val file = File(dir, "reocom-${release.version}.apk")
        val connection = (URL(url).openConnection() as HttpURLConnection).apply { connectTimeout = 10000; readTimeout = 15000 }
        try {
            if (connection.responseCode != 200) throw java.io.IOException("download answered ${connection.responseCode}")
            val total = connection.contentLengthLong
            connection.inputStream.use { input ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(32 * 1024)
                    var done = 0L
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        done += n
                        if (total > 0) progress((done * 100 / total).toInt())
                    }
                }
            }
        } finally {
            connection.disconnect()
        }
        return file
    }
}
