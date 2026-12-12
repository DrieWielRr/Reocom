package app.reocom

import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** The package the integration sends, and the pairing code. The format is described in the integration's crypto.py. */
object Sealed {
    class SealException(message: String) : Exception(message)

    class Pairing(val phoneId: String, val key: ByteArray)

    private const val VERSION = "1"
    private const val NONCE_BYTES = 12
    private const val TAG_BITS = 128
    private const val PAIRING_PREFIX = "reocom1"

    private val encoder = Base64.getUrlEncoder().withoutPadding()
    private val decoder = Base64.getUrlDecoder()

    /** "reocom1:<phone id>:<key>", as in the QR code. */
    fun parsePairing(code: String): Pairing {
        val parts = code.trim().split(":")
        if (parts.size != 3 || parts[0] != PAIRING_PREFIX || parts[1].isEmpty()) throw SealException("not a Reocom pairing code")
        val key = try { decoder.decode(parts[2]) } catch (e: IllegalArgumentException) { throw SealException("not a Reocom pairing code") }
        if (key.size != 32) throw SealException("not a Reocom pairing code")
        return Pairing(parts[1], key)
    }

    /** The phone id in a package: which key opens it. */
    fun phoneId(pkg: String): String {
        val parts = pkg.split(".")
        if (parts.size != 3 || parts[0] != VERSION) throw SealException("not a version 1 package")
        return parts[1]
    }

    fun open(key: SecretKey, pkg: String): ByteArray {
        val id = phoneId(pkg)
        val raw = try { decoder.decode(pkg.split(".")[2]) } catch (e: IllegalArgumentException) { throw SealException("damaged package") }
        if (raw.size < NONCE_BYTES + TAG_BITS / 8) throw SealException("package too short")
        return try {
            Cipher.getInstance("AES/GCM/NoPadding").run {
                init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, raw.copyOfRange(0, NONCE_BYTES)))
                updateAAD("$VERSION.$id".toByteArray(Charsets.US_ASCII))
                doFinal(raw, NONCE_BYTES, raw.size - NONCE_BYTES)
            }
        } catch (e: AEADBadTagException) {
            throw SealException("wrong key or changed package")
        }
    }

    /**
     * Seals a message for Home Assistant, in the same format it seals packages for the phone. The nonce is chosen by the
     * key store unless one is given (only a test with a software key can give one).
     */
    fun seal(key: SecretKey, phoneId: String, plaintext: ByteArray, nonce: ByteArray? = null): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        if (nonce != null) cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, nonce)) else cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD("$VERSION.$phoneId".toByteArray(Charsets.US_ASCII))
        val sealed = cipher.doFinal(plaintext)
        return "$VERSION.$phoneId." + encoder.encodeToString(cipher.iv + sealed)
    }

    fun encodeKey(key: ByteArray): String = encoder.encodeToString(key)
}
