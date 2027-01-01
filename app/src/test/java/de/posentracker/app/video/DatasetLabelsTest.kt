package de.posentracker.app.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DatasetLabelsTest {

    @Test
    fun centeredBoxNormalizes() {
        val box = DatasetLabels.normalize(
            cxPx = 500f, cyPx = 250f, wPx = 200f, hPx = 100f,
            frameW = 1000, frameH = 500,
        )
        assertNotNull(box)
        assertEquals(0.5f, box!!.cx, 1e-6f)
        assertEquals(0.5f, box.cy, 1e-6f)
        assertEquals(0.2f, box.w, 1e-6f)
        assertEquals(0.2f, box.h, 1e-6f)
    }

    @Test
    fun boxIsClampedToFrame() {
        // Center near the right edge: x1 clamps to 1.0 -> cx shifts left.
        val box = DatasetLabels.normalize(
            cxPx = 950f, cyPx = 250f, wPx = 200f, hPx = 100f,
            frameW = 1000, frameH = 500,
        )
        assertNotNull(box)
        assertEquals(0.925f, box!!.cx, 1e-6f)
        assertEquals(0.15f, box.w, 1e-6f)
    }

    @Test
    fun degenerateOrOutsideBoxIsBackground() {
        // Fully outside the frame.
        assertNull(
            DatasetLabels.normalize(1100f, 250f, 100f, 100f, 1000, 500)
        )
        // Zero-size box.
        assertNull(DatasetLabels.normalize(500f, 250f, 0f, 100f, 1000, 500))
        // Zero-size frame.
        assertNull(DatasetLabels.normalize(500f, 250f, 100f, 100f, 0, 500))
    }

    @Test
    fun yoloLineFormatting() {
        val line = DatasetLabels.yoloLineFor(
            cxPx = 500f, cyPx = 250f, wPx = 200f, hPx = 100f,
            frameW = 1000, frameH = 500,
        )
        assertEquals("0 0.500000 0.500000 0.200000 0.200000", line)
        assertEquals("", DatasetLabels.yoloLine(null))
    }

    @Test
    fun exportCadence() {
        assertTrue(DatasetLabels.isExportFrame(0L, 0L))
        assertTrue(DatasetLabels.isExportFrame(334L, 334L))
        assertTrue(!DatasetLabels.isExportFrame(333L, 334L))
    }

    @Test
    fun sessionDirNameIsUtcSortable() {
        assertEquals("19700101_000000", DatasetLabels.sessionDirName(0L))
        assertEquals("20261231_220000", DatasetLabels.sessionDirName(1798754400000L))
    }
}
