package de.posentracker.app.tracking

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class TemplateKalmanTrackerTest {

    private fun frameWithRect(w: Int, h: Int, rx: Int, ry: Int, rw: Int, rh: Int): GrayFrame {
        val data = ByteArray(w * h) { 30 } // dark water
        for (y in ry until ry + rh) {
            for (x in rx until rx + rw) {
                data[y * w + x] = 200.toByte() // bright float
            }
        }
        return GrayFrame(w, h, data)
    }

    @Test
    fun `tracks a moving bright patch`() {
        val tracker = TemplateKalmanTracker()
        val w = 160
        val h = 120
        tracker.init(frameWithRect(w, h, 40, 40, 24, 24), 52f, 52f, 24f, 24f)
        assertTrue(tracker.isInitialized)

        var last: TrackResult? = null
        for (i in 1..10) {
            // Move +2 px x, +1 px y per frame.
            val frame = frameWithRect(w, h, 40 + i * 2, 40 + i, 24, 24)
            last = tracker.update(frame)
            assertTrue("frame $i should be found", last.found)
        }
        val result = last!!
        assertEquals(72f, result.x, 3f) // 52 + 10*2
        assertEquals(62f, result.y, 3f) // 52 + 10*1
        assertTrue(result.confidence > 0.8f)
    }

    @Test
    fun `reports lost on flat water`() {
        val tracker = TemplateKalmanTracker()
        val w = 160
        val h = 120
        tracker.init(frameWithRect(w, h, 40, 40, 24, 24), 52f, 52f, 24f, 24f)
        val flat = GrayFrame(w, h, ByteArray(w * h) { 30 })
        val result = tracker.update(flat)
        assertTrue(!result.found)
    }

    @Test
    fun `reset clears state`() {
        val tracker = TemplateKalmanTracker()
        tracker.init(frameWithRect(160, 120, 40, 40, 24, 24), 52f, 52f, 24f, 24f)
        tracker.reset()
        assertTrue(!tracker.isInitialized)
        val result = tracker.update(frameWithRect(160, 120, 40, 40, 24, 24))
        assertTrue(!result.found)
    }

    @Test
    fun `velocity stays bounded on jumps`() {
        val tracker = TemplateKalmanTracker()
        val w = 200
        val h = 120
        tracker.init(frameWithRect(w, h, 20, 40, 24, 24), 32f, 52f, 24f, 24f)
        // Teleport the patch far away: tracker must not explode.
        val result = tracker.update(frameWithRect(w, h, 150, 40, 24, 24))
        assertTrue(abs(result.x) <= w)
        assertTrue(tracker.velocityMagnitude() <= 12.5f)
    }
}
