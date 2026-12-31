package de.posentracker.app.tracking

/**
 * Classified float-motion events. The processor distinguishes periodic wave
 * motion from abrupt bite-like motion and from tracking loss.
 */
enum class BiteEventType(
    /** German UI label. */
    val labelDe: String,
    /** Short German TTS utterance (analogous to BobberCue's voice alerts). */
    val ttsText: String,
) {
    /** Fast downward movement of the float (sinking / dipping). */
    QUICK_DIP("Schneller Dip", "Dip"),

    /** Fast upward movement of the float (lifted by a fish). */
    LIFT("Lift", "Lift"),

    /** Float sank below the surface / disappeared while tracked. */
    SINK_DISAPPEAR("Pose versunken / weg", "Pose weg"),

    /** Tracker lost the float without a sink pattern (waves, glare, shake). */
    LOST_TRACK("Tracking verloren", "Signal verloren"),
}
