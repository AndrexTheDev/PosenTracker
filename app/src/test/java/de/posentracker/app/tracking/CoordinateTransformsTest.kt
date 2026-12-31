package de.posentracker.app.tracking

import org.junit.Assert.assertEquals
import org.junit.Test

class CoordinateTransformsTest {

    @Test
    fun `portrait rotation maps sensor x to display y`() {
        // rotationDegrees = 90 (portrait phone): world-vertical = sensor x.
        assertEquals(10f, CoordinateTransforms.toDisplayY(10f, 20f, 640, 480, 90), 0.001f)
        assertEquals(630f, CoordinateTransforms.toDisplayY(630f, 20f, 640, 480, 90), 0.001f)
    }

    @Test
    fun `display size swaps for 90 and 270`() {
        assertEquals(480 to 640, CoordinateTransforms.displaySize(640, 480, 90))
        assertEquals(480 to 640, CoordinateTransforms.displaySize(640, 480, 270))
        assertEquals(640 to 480, CoordinateTransforms.displaySize(640, 480, 0))
        assertEquals(640 to 480, CoordinateTransforms.displaySize(640, 480, 180))
    }

    @Test
    fun `sensor and display transforms are inverse`() {
        val w = 640
        val h = 480
        for (rotation in listOf(0, 90, 180, 270)) {
            val (dx, dy) = CoordinateTransforms.toDisplayPoint(123f, 234f, w, h, rotation)
            val (sx, sy) = CoordinateTransforms.toSensorPoint(dx, dy, w, h, rotation)
            assertEquals("rotation $rotation x", 123f, sx, 0.001f)
            assertEquals("rotation $rotation y", 234f, sy, 0.001f)
        }
    }
}
