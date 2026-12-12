package app.reocom

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RingHistoryTest {
    @get:Rule val folder = TemporaryFolder()

    private fun entry(id: Long) = RingHistory.Entry(id, "door", "Front door", RingHistory.PENDING, null, "http://frigate.example:5000", "front")

    @Test fun keepsOnlyTheLastTenAndTheirPictures() {
        val history = RingHistory(folder.newFolder("rings"))
        for (i in 1L..12L) {
            history.add(entry(i))
            history.setImage(i, byteArrayOf(1, 2, 3))
        }
        val list = history.list()
        assertEquals((12L downTo 3L).toList(), list.map { it.id })  // newest first, the two oldest are gone
        assertEquals(10, list.size)
        assertEquals(10, File(folder.root, "rings").listFiles { f -> f.name.endsWith(".jpg") }!!.size)  // and so are their pictures
        assertNull(history.imageFile(entry(1)))
    }

    @Test fun anOutcomeIsSetOnceAndNotOverwritten() {
        val history = RingHistory(folder.newFolder("rings"))
        history.add(entry(1))
        history.setOutcome(1, RingHistory.ANSWERED)
        history.setOutcome(1, RingHistory.MISSED)  // e.g. the timer firing after the person already answered
        assertEquals(RingHistory.ANSWERED, history.list().single().outcome)
    }

    @Test fun aPictureCanArriveAfterTheOutcome() {
        val history = RingHistory(folder.newFolder("rings"))
        history.add(entry(5))
        history.setOutcome(5, RingHistory.DENIED)
        history.setImage(5, byteArrayOf(9))
        val e = history.list().single()
        assertEquals(RingHistory.DENIED, e.outcome)
        assertTrue(history.imageFile(e)!!.exists())
        assertEquals("front", e.frigateCamera)
    }

    @Test fun clearingRemovesEverything() {
        val history = RingHistory(folder.newFolder("rings"))
        history.add(entry(1)); history.setImage(1, byteArrayOf(1))
        history.clear()
        assertTrue(history.list().isEmpty())
        assertEquals(0, File(folder.root, "rings").listFiles()!!.size)
    }
}

class FrigateTest {
    @Test fun linksTheRecordingAroundTheRing() {
        val at = 1_700_000_100_000L
        assertEquals("http://frigate.example:5000/api/front_door/start/1700000090/end/1700000150/clip.mp4", Frigate.recordingUrl("http://frigate.example:5000/", "front_door", at))
        assertEquals("http://f/api/my%20cam/start/90/end/150/clip.mp4", Frigate.recordingUrl("http://f", "my cam", 100_000L))
    }

    @Test fun noLinkWithoutFrigate() {
        assertNull(Frigate.recordingUrl("", "front", 1L))
        assertNull(Frigate.recordingUrl("http://f", " ", 1L))
    }
}
