package app.reocom

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import androidx.core.content.FileProvider

/** About: the version, who made it, where the code is, and updates from the project's releases. */
class InfoActivity : Activity() {
    private lateinit var updateStatus: TextView
    private lateinit var updateBox: LinearLayout
    private lateinit var checkButton: android.widget.Button
    private val prefs by lazy { getSharedPreferences("updates", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        fun dp(v: Int) = Ui.dp(this, v)
        fun row(label: String, value: android.view.View) = LinearLayout(this).apply {
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(8))
            addView(Ui.text(this@InfoActivity, label, 15f, Ui.MUTED), LinearLayout.LayoutParams(dp(110), WRAP_CONTENT))
            addView(value, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }

        val link = Ui.text(this, Updater.REPO_URL.removePrefix("https://"), 16f, Ui.PRIMARY).apply {
            paintFlags = paintFlags or android.graphics.Paint.UNDERLINE_TEXT_FLAG
            setOnClickListener { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Updater.REPO_URL))) }
        }
        val about = Ui.card(this) {
            addView(Ui.text(this@InfoActivity, getString(R.string.app_name), 28f, bold = true))
            addView(Ui.text(this@InfoActivity, getString(R.string.version_line, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE), 15f, Ui.MUTED).apply { setPadding(0, 0, 0, dp(10)) })
            addView(row(getString(R.string.author), Ui.text(this@InfoActivity, "DrieWielRr", 16f)))
            addView(row(getString(R.string.source), link))
            addView(row(getString(R.string.license), Ui.text(this@InfoActivity, "Apache-2.0", 16f)))
        }

        updateStatus = Ui.text(this, getString(R.string.update_idle), 16f).apply { setPadding(0, 0, 0, dp(10)) }
        updateBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        checkButton = Ui.button(this, getString(R.string.check_updates), Ui.Kind.TONAL) { checkNow() }
        val auto = Switch(this).apply {
            text = getString(R.string.auto_check)
            setTextColor(Ui.TEXT)
            textSize = 16f
            isChecked = prefs.getBoolean(AUTO, true)
            setPadding(0, dp(12), 0, 0)
            setOnCheckedChangeListener { _, on -> prefs.edit().putBoolean(AUTO, on).apply() }
        }
        val updates = Ui.card(this) {
            addView(Ui.text(this@InfoActivity, getString(R.string.updates), 18f, bold = true).apply { setPadding(0, 0, 0, dp(8)) })
            addView(updateStatus)
            addView(updateBox)
            addView(checkButton, Ui.lp(context = this@InfoActivity, top = 4))
            addView(auto)
        }

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(24))
            addView(about)
            addView(updates, Ui.lp(context = this@InfoActivity, top = 14))
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.BG)
            addView(Ui.header(this@InfoActivity, getString(R.string.info_title)) { finish() })
            addView(ScrollView(this@InfoActivity).apply { addView(content) }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            Ui.fitSystemBars(this)
        }
        setContentView(root)
    }

    private fun checkNow() {
        checkButton.isEnabled = false
        updateStatus.text = getString(R.string.checking)
        updateBox.removeAllViews()
        Thread {
            val result = Updater.check(BuildConfig.VERSION_NAME)
            prefs.edit().putLong(LAST_CHECK, System.currentTimeMillis()).apply()
            runOnUiThread { show(result) }
        }.start()
    }

    private fun show(result: Updater.Result) {
        checkButton.isEnabled = true
        when (result) {
            is Updater.Result.UpToDate -> updateStatus.text = getString(R.string.up_to_date, result.version)
            Updater.Result.NoReleases -> updateStatus.text = getString(R.string.no_releases)
            is Updater.Result.Failed -> updateStatus.text = getString(R.string.check_failed, result.reason)
            is Updater.Result.Newer -> {
                val release = result.release
                updateStatus.text = getString(R.string.update_available, release.version)
                if (release.notes.isNotEmpty()) updateBox.addView(Ui.text(this, release.notes.take(600), 14f, Ui.MUTED).apply { setPadding(0, 0, 0, Ui.dp(this@InfoActivity, 10)) })
                if (release.apkUrl != null) {
                    lateinit var install: android.widget.Button
                    install = Ui.button(this, getString(R.string.download_install), Ui.Kind.PRIMARY) { install(release, install) }
                    updateBox.addView(install)
                } else {
                    updateBox.addView(Ui.button(this, getString(R.string.open_release), Ui.Kind.PRIMARY) { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(release.pageUrl))) })
                }
            }
        }
    }

    /** Downloads the release's APK and hands it to the system installer, which asks the person to confirm. */
    private fun install(release: Updater.Release, button: android.widget.Button) {
        if (!packageManager.canRequestPackageInstalls()) {
            Banner.show(this, getString(R.string.allow_installs))
            startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            return
        }
        button.isEnabled = false
        Thread {
            try {
                val file = Updater.download(this, release) { percent -> runOnUiThread { button.text = getString(R.string.downloading, percent) } }
                val uri = FileProvider.getUriForFile(this, "$packageName.updates", file)
                runOnUiThread {
                    button.isEnabled = true
                    button.text = getString(R.string.download_install)
                    startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                }
            } catch (e: Exception) {
                runOnUiThread {
                    button.isEnabled = true
                    button.text = getString(R.string.download_install)
                    Banner.show(this, getString(R.string.download_failed, e.message ?: ""))
                }
            }
        }.start()
    }

    override fun onResume() {
        super.onResume()
        Banner.showPending(this)
    }

    companion object {
        const val AUTO = "auto_check"
        const val LAST_CHECK = "last_check"
        const val NOTIFIED = "notified_version"

        /** At most once a day, and only if the person has not turned it off: tell them a newer version exists. */
        fun checkInBackground(activity: Activity) {
            val prefs = activity.getSharedPreferences("updates", Context.MODE_PRIVATE)
            if (!prefs.getBoolean(AUTO, true)) return
            if (System.currentTimeMillis() - prefs.getLong(LAST_CHECK, 0) < 24 * 60 * 60 * 1000) return
            Thread {
                val result = Updater.check(BuildConfig.VERSION_NAME)
                prefs.edit().putLong(LAST_CHECK, System.currentTimeMillis()).apply()
                if (result is Updater.Result.Newer && prefs.getString(NOTIFIED, null) != result.release.version) {
                    prefs.edit().putString(NOTIFIED, result.release.version).apply()
                    activity.runOnUiThread { Banner.show(activity, activity.getString(R.string.update_banner, result.release.version)) }
                }
            }.start()
        }
    }
}
