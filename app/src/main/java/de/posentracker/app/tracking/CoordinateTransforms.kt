package de.posentracker.app.tracking

/**
 * Maps sensor-space tracker coordinates to display space (what the user
 * sees in the preview), using [androidx.camera.core.ImageProxy.rotationDegrees].
 *
 * The vertical axis matters: a bite is vertical motion in the *world*, which
 * is horizontal in sensor space when the phone is held in portrait.
 * [toDisplayY] therefore returns the world-vertical position used by
 * [BiteSignalProcessor] (positive = down = dip direction).
 */
object CoordinateTransforms {

    /** World-vertical position (display space) of a sensor-space point. */
    fun toDisplayY(x: Float, y: Float, w: Int, h: Int, rotationDegrees: Int): Float {
        return when (((rotationDegrees % 360) + 360) % 360) {
            0 -> y
            90 -> x
            180 -> h - y
            270 -> w - x
            else -> y
        }
    }

    /** Full sensor -> display point transform (for overlay drawing). */
    fun toDisplayPoint(x: Float, y: Float, w: Int, h: Int, rotationDegrees: Int): Pair<Float, Float> {
        return when (((rotationDegrees % 360) + 360) % 360) {
            0 -> x to y
            90 -> (h - y) to x
            180 -> (w - x) to (h - y)
            270 -> y to (w - x)
            else -> x to y
        }
    }

    /** Inverse of [toDisplayPoint]: display -> sensor (for tap calibration). */
    fun toSensorPoint(dx: Float, dy: Float, w: Int, h: Int, rotationDegrees: Int): Pair<Float, Float> {
        return when (((rotationDegrees % 360) + 360) % 360) {
            0 -> dx to dy
            90 -> dy to (h - dx)
            180 -> (w - dx) to (h - dy)
            270 -> (w - dy) to dx
            else -> dx to dy
        }
    }

    /** Display-space frame size for a sensor frame of (w x h). */
    fun displaySize(w: Int, h: Int, rotationDegrees: Int): Pair<Int, Int> {
        return when (((rotationDegrees % 360) + 360) % 360) {
            90, 270 -> h to w
            else -> w to h
        }
    }
}
