package app.reocom

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import com.google.zxing.client.android.Intents
import com.google.zxing.integration.android.IntentIntegrator
import com.journeyapps.barcodescanner.CaptureActivity

/** Pairs this phone with Home Assistant: scan the QR code the Reocom integration shows, or paste its text code. */
class PairActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        fun dp(v: Int) = Ui.dp(this, v)
        val field = EditText(this).apply {
            hint = "reocom1:…"
            setSingleLine(true)
            setTextColor(Ui.TEXT)
            setHintTextColor(0xFF6B717B.toInt())
            textSize = 16f
            background = Ui.shape(this@PairActivity, Ui.SURFACE2, 14, Ui.OUTLINE)
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(24))
            addView(Ui.card(this@PairActivity) { addView(Ui.text(this@PairActivity, getString(R.string.pair_help), 16f)) })
            addView(Ui.button(this@PairActivity, getString(R.string.scan_button), Ui.Kind.PRIMARY, 56) { scan() }, Ui.lp(context = this@PairActivity, top = 18))
            addView(Ui.text(this@PairActivity, getString(R.string.or_paste), 14f, Ui.MUTED, bold = true), Ui.lp(context = this@PairActivity, top = 32, bottom = 8, start = 4))
            addView(field, Ui.lp())
            addView(Ui.button(this@PairActivity, getString(R.string.pair), Ui.Kind.TONAL) { pair(field.text.toString()) }, Ui.lp(context = this@PairActivity, top = 10))
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.BG)
            addView(Ui.header(this@PairActivity, getString(R.string.pair_phone)) { finish() })
            addView(ScrollView(this@PairActivity).apply { addView(content) }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            Ui.fitSystemBars(this)
        }
        setContentView(root)
    }

    private fun scan() {
        IntentIntegrator(this)
            .setDesiredBarcodeFormats(IntentIntegrator.QR_CODE)
            .setPrompt(getString(R.string.scan_prompt))
            .setBeepEnabled(false)
            .setOrientationLocked(false)
            .setCaptureActivity(PortraitCapture::class.java)
            // Home Assistant draws the code in the theme's colours: in a dark theme the squares are light on a dark
            // background, an inverted code. Look for both kinds.
            .addExtra(Intents.Scan.SCAN_TYPE, Intents.Scan.MIXED_SCAN)
            .initiateScan()
    }

    /** Either way ends here: a scanned or pasted code is stored, and the screen closes by itself. */
    private fun pair(code: String) {
        try {
            KeyVault.save(Sealed.parsePairing(code))
            Banner.post(getString(R.string.paired))  // read on the screen we go back to
            finish()
        } catch (e: Sealed.SealException) {
            Banner.show(this, getString(R.string.pair_failed))
        }
    }

    override fun onResume() {
        super.onResume()
        Banner.showPending(this)
    }

    @Deprecated("The plain Activity has no result API; the scanner returns here.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        IntentIntegrator.parseActivityResult(requestCode, resultCode, data)?.contents?.let { pair(it) }  // nothing when cancelled
    }
}

/** The scanner, kept upright like the rest of the app. */
class PortraitCapture : CaptureActivity()
