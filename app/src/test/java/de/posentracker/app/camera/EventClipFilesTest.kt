package de.posentracker.app.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EventClipFilesTest {

    @Test
    fun segmentNameFormat() {
        assertEquals("seg_123.mp4", EventClipFiles.segmentName(123L))
    }

    @Test
    fun eventFileNameFormat() {
        assertEquals("event_456_post.mp4", EventClipFiles.eventFileName(456L, "post"))
        assertEquals("event_456_pre.mp4", EventClipFiles.eventFileName(456L, "pre"))
    }

    @Test
    fun timestampParsing() {
        assertEquals(123L, EventClipFiles.timestampOf("seg_123.mp4"))
        assertEquals(456L, EventClipFiles.timestampOf("event_456_pre.mp4"))
        assertNull(EventClipFiles.timestampOf("other.mp4"))
        assertNull(EventClipFiles.timestampOf("seg_abc.mp4"))
    }

    @Test
    fun ringKeepsNewestTwo() {
        val names = listOf("seg_1.mp4", "seg_2.mp4", "seg_3.mp4", "seg_4.mp4")
        assertEquals(listOf("seg_1.mp4", "seg_2.mp4"), EventClipFiles.ringDeletions(names))
        assertTrue(EventClipFiles.ringDeletions(names.take(2)).isEmpty())
        assertTrue(EventClipFiles.ringDeletions(emptyList()).isEmpty())
    }

    @Test
    fun expiryUsesEmbeddedTimestamp() {
        val now = 10L * 24 * 3600 * 1000
        assertTrue(EventClipFiles.isExpired("seg_1000.mp4", now))
        assertFalse(EventClipFiles.isExpired("seg_${now - 1000}.mp4", now))
        assertFalse(EventClipFiles.isExpired("junk.mp4", now))
    }
}
