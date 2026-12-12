package app.reocom

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView

/**
 * Adds a camera by hand: its address, user and password. It then works without Home Assistant: live video and talk, from the
 * app itself. There is no ring, no notification and no quick option, since those come from Home Assistant.
 */
class ManualCameraActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        fun dp(v: Int) = Ui.dp(this, v)
        fun field(hintText: String, type: Int = InputType.TYPE_CLASS_TEXT, initial: String = "") = EditText(this).apply {
            hint = hintText
            setText(initial)
            inputType = type
            setSingleLine(true)
            setTextColor(Ui.TEXT)
            setHintTextColor(0xFF6B717B.toInt())
            textSize = 16f
            background = Ui.shape(this@ManualCameraActivity, Ui.SURFACE2, 14, Ui.OUTLINE)
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        val name = field("", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, getString(R.string.manual_name_default))
        val host = field("192.168.1.20", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        val port = field("9000", InputType.TYPE_CLASS_NUMBER, "9000")
        val user = field("", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
        val password = field("", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(24))
            addView(Ui.card(this@ManualCameraActivity) { addView(Ui.text(this@ManualCameraActivity, getString(R.string.manual_help), 15f)) })
            for ((label, view) in listOf(R.string.manual_name to name, R.string.manual_address to host, R.string.manual_port to port, R.string.manual_user to user, R.string.manual_password to password)) {
                addView(Ui.text(this@ManualCameraActivity, getString(label), 14f, Ui.MUTED, bold = true), Ui.lp(context = this@ManualCameraActivity, top = 16, bottom = 6, start = 4))
                addView(view, Ui.lp())
            }
            addView(Ui.button(this@ManualCameraActivity, getString(R.string.manual_add), Ui.Kind.PRIMARY, 56) {
                val portNumber = port.text.toString().trim().toIntOrNull()
                val hostText = host.text.toString().trim()
                if (hostText.isEmpty() || user.text.isBlank() || password.text.isEmpty() || portNumber == null || portNumber !in 1..65535) {
                    Banner.show(this@ManualCameraActivity, getString(R.string.manual_incomplete))
                } else {
                    val id = Doorbell(this@ManualCameraActivity).addManual(name.text.toString().trim().ifEmpty { getString(R.string.manual_name_default) }, hostText, portNumber, user.text.toString().trim(), password.text.toString())
                    startActivity(Intent(this@ManualCameraActivity, CallActivity::class.java).putExtra(Doorbell.EXTRA_DOORBELL, id).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP))
                    finish()
                }
            }, Ui.lp(context = this@ManualCameraActivity, top = 26))
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.BG)
            addView(Ui.header(this@ManualCameraActivity, getString(R.string.manual_title)) { finish() })
            addView(ScrollView(this@ManualCameraActivity).apply { isFillViewport = true; addView(content) }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            Ui.fitSystemBars(this)
        }
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        Banner.showPending(this)
    }
}
