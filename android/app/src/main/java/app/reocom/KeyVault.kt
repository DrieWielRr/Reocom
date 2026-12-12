package app.reocom

import android.security.keystore.KeyProperties
import android.security.keystore.KeyProtection
import java.security.KeyStore
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

/** The phone keys, kept in the Android Keystore: the app can use them but never reads them back. */
object KeyVault {
    private const val PROVIDER = "AndroidKeyStore"

    private fun store(): KeyStore = KeyStore.getInstance(PROVIDER).apply { load(null) }

    private fun alias(phoneId: String) = "reocom_phone_$phoneId"

    fun save(pairing: Sealed.Pairing) {
        val protection = KeyProtection.Builder(KeyProperties.PURPOSE_DECRYPT or KeyProperties.PURPOSE_ENCRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build()
        store().setEntry(alias(pairing.phoneId), KeyStore.SecretKeyEntry(SecretKeySpec(pairing.key, "AES")), protection)
    }

    /** Removes every phone key: nothing sealed for this phone can be opened afterwards. */
    fun clear() {
        val keystore = store()
        keystore.aliases().toList().filter { it.startsWith("reocom_phone_") }.forEach { keystore.deleteEntry(it) }
    }

    fun get(phoneId: String): SecretKey? = store().getKey(alias(phoneId), null) as? SecretKey
}
