package app.reocom

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdaterTest {
    @Test fun readsVersionsFromTags() {
        assertEquals("0.2.0", Updater.versionOf("v0.2.0"))
        assertEquals("1.10.3", Updater.versionOf("android-v1.10.3"))
        assertEquals("2", Updater.versionOf("2"))
        assertNull(Updater.versionOf("nightly"))
    }

    @Test fun comparesNumbersNotText() {
        assertTrue(Updater.isNewer("0.2.0", "0.1.0"))
        assertTrue(Updater.isNewer("0.10.0", "0.9.0"))  // not "0.10" < "0.9"
        assertTrue(Updater.isNewer("1.0", "0.9.9"))
        assertFalse(Updater.isNewer("0.1.0", "0.1.0"))
        assertFalse(Updater.isNewer("0.1", "0.1.0"))
        assertFalse(Updater.isNewer("0.0.9", "0.1.0"))
    }

    private val release = """
        {"tag_name":"v0.2.0","body":"Faster pairing.\n\nFixes the lock screen.","html_url":"https://github.com/DrieWielRr/reocom/releases/tag/v0.2.0",
         "assets":[{"name":"notes.txt","browser_download_url":"https://github.com/DrieWielRr/reocom/releases/download/v0.2.0/notes.txt"},
                   {"name":"reocom-0.2.0.apk","browser_download_url":"https://github.com/DrieWielRr/reocom/releases/download/v0.2.0/reocom-0.2.0.apk"}]}
    """

    @Test fun parsesTheLatestRelease() {
        val r = Updater.parse(release)!!
        assertEquals("0.2.0", r.version)
        assertEquals("https://github.com/DrieWielRr/reocom/releases/download/v0.2.0/reocom-0.2.0.apk", r.apkUrl)
        assertTrue(r.notes.startsWith("Faster pairing."))
    }

    @Test fun onlyDownloadsFromTheProjectsOwnReleases() {
        val elsewhere = release.replace("https://github.com/DrieWielRr/reocom/releases/download/v0.2.0/reocom-0.2.0.apk", "https://example.com/evil.apk")
        assertNull(Updater.parse(elsewhere)!!.apkUrl)
    }

    @Test fun aReleaseWithoutAnApkStillParses() {
        val r = Updater.parse("""{"tag_name":"v0.3.0","body":"","html_url":"https://github.com/DrieWielRr/reocom/releases/tag/v0.3.0","assets":[]}""")!!
        assertNull(r.apkUrl)
        assertEquals("0.3.0", r.version)
    }

    @Test fun aTagWithoutANumberIsNoRelease() {
        assertNull(Updater.parse("""{"tag_name":"nightly"}"""))
    }
}
