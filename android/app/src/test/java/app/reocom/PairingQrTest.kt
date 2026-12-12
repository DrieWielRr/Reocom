package app.reocom

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.NotFoundException
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** What the integration puts in the QR code can be read back and understood, as the scanner would. */
class PairingQrTest {
    private fun roundTrip(text: String): String {
        val hints = mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.Q, EncodeHintType.MARGIN to 4)
        val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 400, 400, hints)
        val pixels = IntArray(matrix.width * matrix.height) { i -> if (matrix.get(i % matrix.width, i / matrix.width)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
        val bitmap = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(matrix.width, matrix.height, pixels)))
        return MultiFormatReader().decode(bitmap).text
    }

    @Test fun aPairingCodeSurvivesTheQrCode() {
        val key = ByteArray(32) { (it * 7).toByte() }
        val code = "reocom1:a1b2c3d4:" + Base64.getUrlEncoder().withoutPadding().encodeToString(key)
        val scanned = roundTrip(code)
        assertEquals(code, scanned)
        val pairing = Sealed.parsePairing(scanned)
        assertEquals("a1b2c3d4", pairing.phoneId)
        assertEquals(key.toList(), pairing.key.toList())
    }

    /** Home Assistant draws the code in its theme's colours, so in a dark theme the squares are light on dark. */
    @Test fun anInvertedCodeIsOnlyReadByLookingForBothKinds() {
        val code = "reocom1:a1b2c3d4:" + Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32) { it.toByte() })
        val matrix = QRCodeWriter().encode(code, BarcodeFormat.QR_CODE, 400, 400, mapOf(EncodeHintType.MARGIN to 4))
        val inverted = IntArray(matrix.width * matrix.height) { i -> if (matrix.get(i % matrix.width, i / matrix.width)) 0xFFFFFFFF.toInt() else 0xFF000000.toInt() }
        val source = RGBLuminanceSource(matrix.width, matrix.height, inverted)
        // The plain way does not find it...
        assertThrows(NotFoundException::class.java) { MultiFormatReader().decode(BinaryBitmap(HybridBinarizer(source))) }
        // ...looking at the inverted picture does, which is what the scanner's mixed mode adds.
        assertEquals(code, MultiFormatReader().decode(BinaryBitmap(HybridBinarizer(source.invert()))).text)
    }
}
