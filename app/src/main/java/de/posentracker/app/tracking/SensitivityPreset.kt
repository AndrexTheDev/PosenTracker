package de.posentracker.app.tracking

/**
 * Sensitivity preset for [BiteSignalProcessor].
 *
 * All thresholds are in pixels of the analysis frame (default 640x480).
 * The processor scales them by frame height, so presets stay valid at
 * other analysis resolutions.
 *
 * @param dipThresholdPx downward excursion that counts as a dip candidate.
 * @param liftThresholdPx upward excursion that counts as a lift candidate.
 * @param dipWindowMs max time for a candidate excursion to develop.
 * @param persistenceMs an excursion must persist at least this long
 *   (rejects sun-glare spikes and single-frame glitches).
 * @param cooldownMs per-type suppression after an event fired.
 * @param glintRejectMs excursions shorter than this are treated as glare.
 * @param baselineWindowMs rolling window for the wave baseline estimate.
 */
data class SensitivityPreset(
    val name: String,
    val dipThresholdPx: Float,
    val liftThresholdPx: Float,
    val dipWindowMs: Long,
    val persistenceMs: Long,
    val cooldownMs: Long,
    val glintRejectMs: Long,
    val baselineWindowMs: Long,
) {
    companion object {
        /** Calm water: sensitive, short persistence. */
        val CALM = SensitivityPreset(
            name = "Ruhiges Wasser",
            dipThresholdPx = 6f,
            liftThresholdPx = 6f,
            dipWindowMs = 350,
            persistenceMs = 250,
            cooldownMs = 4_000,
            glintRejectMs = 120,
            baselineWindowMs = 5_000,
        )

        /** Choppy / windy water: higher thresholds, longer persistence. */
        val CHOPPY = SensitivityPreset(
            name = "Kabbelig / Windig",
            dipThresholdPx = 10f,
            liftThresholdPx = 10f,
            dipWindowMs = 500,
            persistenceMs = 400,
            cooldownMs = 6_000,
            glintRejectMs = 200,
            baselineWindowMs = 8_000,
        )

        /** User-tunable defaults (editable in Settings). */
        val CUSTOM = SensitivityPreset(
            name = "Benutzerdefiniert",
            dipThresholdPx = 8f,
            liftThresholdPx = 8f,
            dipWindowMs = 400,
            persistenceMs = 300,
            cooldownMs = 5_000,
            glintRejectMs = 150,
            baselineWindowMs = 6_000,
        )

        val ALL: List<SensitivityPreset> = listOf(CALM, CHOPPY, CUSTOM)

        fun byName(name: String): SensitivityPreset =
            ALL.firstOrNull { it.name == name } ?: CUSTOM
    }
}
