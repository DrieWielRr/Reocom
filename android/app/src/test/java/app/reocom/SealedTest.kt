package app.reocom

import java.util.Base64
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** The same fixed vectors as the integration's tests/test_crypto.py. */
class SealedTest {
    private val key = SecretKeySpec(ByteArray(32) { it.toByte() }, "AES")
    private val vector = "1.a1b2c3d4.ZGVmZ2hpamtsbW5vMzmoREPYerxQAzKN-F9IuzCtaH6rCJwd1fPR_RS2aD9gRgR84-LMqd7cEQ"

    @Test fun opensWhatPythonSealed() {
        assertEquals("""{"v":1,"name":"Front door"}""", String(Sealed.open(key, vector), Charsets.UTF_8))
        assertEquals("a1b2c3d4", Sealed.phoneId(vector))
    }

    @Test fun sealsWhatPythonSealsToo() {
        // Same key, nonce, phone and text as the integration's tests: the two sides produce the same package.
        val nonce = ByteArray(12) { (100 + it).toByte() }
        assertEquals(vector, Sealed.seal(key, "a1b2c3d4", """{"v":1,"name":"Front door"}""".toByteArray(), nonce))
    }

    @Test fun readsTheQuickOptionsFromAPackage() {
        val json = """{"v":1,"doorbell":"x","name":"Door","camera":{"host":"h","port":9000,"user":"u","password":"p"},
            "buttons":[{"id":1,"label":"Open gate","icon":"gate","hold":true},{"id":2,"label":"Reply","icon":"reply","hold":false}],
            "ha":"http://192.0.2.5:8123","app":"abc"}"""
        val config = CameraConfig.fromPackageJson(json.toByteArray())
        // An older integration does not say which options play on the speaker: they count as doing so.
        assertEquals(listOf(QuickOption(1, "Open gate", "gate", true, true), QuickOption(2, "Reply", "reply", false, true)), config.quick)
        assertEquals("http://192.0.2.5:8123", config.ha)
        assertEquals("abc", config.app)
        // A package without them (an older one) has none.
        assertEquals(emptyList<QuickOption>(), CameraConfig.fromPackageJson("""{"v":1,"doorbell":"x","name":"D","camera":{"host":"h","user":"u","password":"p"}}""".toByteArray()).quick)
    }

    @Test fun refusesAChangedPackage() {
        val head = vector.substringBeforeLast('.')
        val body = vector.substringAfterLast('.')
        val flipped = body.substring(0, 5) + (if (body[5] != 'B') 'B' else 'C') + body.substring(6)
        assertThrows(Sealed.SealException::class.java) { Sealed.open(key, "$head.$flipped") }
        // The header is authenticated: another phone id is refused even with the right key.
        assertThrows(Sealed.SealException::class.java) { Sealed.open(key, vector.replace("a1b2c3d4", "ffffffff")) }
        assertThrows(Sealed.SealException::class.java) { Sealed.open(SecretKeySpec(ByteArray(32), "AES"), vector) }
    }

    @Test fun refusesWhatIsNotAPackage() {
        assertThrows(Sealed.SealException::class.java) { Sealed.open(key, "2.a1b2c3d4.AAAA") }
        assertThrows(Sealed.SealException::class.java) { Sealed.open(key, "1.a1b2c3d4.AAAA") }
        assertThrows(Sealed.SealException::class.java) { Sealed.phoneId("nonsense") }
    }

    @Test fun readsAPairingCode() {
        val raw = ByteArray(32) { it.toByte() }
        val code = "reocom1:a1b2c3d4:" + Base64.getUrlEncoder().withoutPadding().encodeToString(raw)
        val pairing = Sealed.parsePairing(code)
        assertEquals("a1b2c3d4", pairing.phoneId)
        assertEquals(raw.toList(), pairing.key.toList())
        assertThrows(Sealed.SealException::class.java) { Sealed.parsePairing("reocom1:a1b2c3d4:AAAA") }  // key too short
        assertThrows(Sealed.SealException::class.java) { Sealed.parsePairing("other:a1b2c3d4:" + code.substringAfterLast(':')) }
    }

    @Test fun readsTheCameraFromAnOpenedPackage() {
        val json = """{"v":1,"doorbell":"x","name":"Front door","camera":{"host":"192.0.2.10","port":9000,"user":"viewer","password":"pw"},"webhook":"w"}"""
        assertEquals(CameraConfig("x", "Front door", "192.0.2.10", 9000, "viewer", "pw"), CameraConfig.fromPackageJson(json.toByteArray()))
    }

    @Test fun aCameraAddedByHandSurvivesSealingAndOpening() {
        val json = CameraConfig.manualJson("manual-1", "Doorbell", "192.168.1.20", 9000, "viewer", "pass word")
        val sealed = Sealed.seal(key, "local", json, nonce = ByteArray(12) { 1 })
        assertEquals("local", Sealed.phoneId(sealed))
        val config = CameraConfig.fromPackageJson(Sealed.open(key, sealed))
        assertEquals(listOf("manual-1", "Doorbell", "192.168.1.20", 9000, "viewer", "pass word"), listOf(config.id, config.name, config.host, config.port, config.user, config.password))
        assertEquals(false, config.ring)  // nothing rings without Home Assistant
        assertEquals("", config.ha)
        assertEquals(emptyList<QuickOption>(), config.quick)
    }
}
