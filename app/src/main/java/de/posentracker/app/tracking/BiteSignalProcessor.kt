package de.posentracker.app.tracking

import kotlin.math.abs
import kotlin.math.max

/**
 * One tracker observation fed into [BiteSignalProcessor].
 *
 * @param timestampMs monotonic clock (live: SystemClock.elapsedRealtime();
 *   video test: video position in ms). The processor is time-source agnostic.
 * @param y vertical float position in *display* space (positive = down).
 *   Null when the tracker has no fix.
 * @param confidence tracker confidence in [0,1].
 * @param found whether the tracker currently sees the float.
 * @param globalShiftY estimated global camera shake (px, display space).
 *   Subtracted before classification so hand shake does not look like a bite.
 */
data class SignalSample(
    val timestampMs: Long,
    val y: Float?,
    val confidence: Float,
    val found: Boolean,
    val globalShiftY: Float = 0f,
)

/** One point of the compact height trace attached to a [BiteSignal]. */
data class TracePoint(val timestampMs: Long, val y: Float)

/** A classified bite-like event. */
data class BiteSignal(
    val type: BiteEventType,
    val timestampMs: Long,
    /** Peak excursion from baseline in px (analysis resolution). */
    val magnitudePx: Float,
    /** 0..1 confidence derived from magnitude + persistence. */
    val confidence: Float,
    /** ~3 s of height history around the event (for replay / CSV export). */
    val trace: List<TracePoint>,
)

/**
 * Robust bite classification on top of a 1-D vertical float signal.
 *
 * Pipeline per sample:
 *  1. Median filter (length 3) — kills single-frame sun-glare spikes.
 *  2. Global-shake compensation (subtract [SignalSample.globalShiftY]).
 *  3. Rolling wave baseline (median over [SensitivityPreset.baselineWindowMs],
 *     excluding the most recent 200 ms so events do not contaminate it).
 *  4. Wave-amplitude estimate (robust p90-p10 spread). Effective thresholds
 *     grow with wave amplitude, so choppy water does not false-trigger.
 *  5. Candidate state machine: an excursion must (a) exceed the effective
 *     threshold within [SensitivityPreset.dipWindowMs] and (b) persist for
 *     [SensitivityPreset.persistenceMs]. Shorter excursions are glare.
 *  6. Tracking loss is classified as SINK_DISAPPEAR when the last known
 *     position was below baseline, otherwise LOST_TRACK.
 *
 * Pure Kotlin, no Android dependencies — fully unit-testable on the JVM.
 */
class BiteSignalProcessor(private val preset: SensitivityPreset) {

    private data class Raw(val t: Long, val y: Float)

    private val history = ArrayDeque<Raw>()
    private val lastRaw = ArrayDeque<Float>(3)
    private val traceBuffer = ArrayDeque<TracePoint>()

    private var candidateType: BiteEventType? = null
    private var candidateStartMs = 0L
    private var candidatePeakPx = 0f
    private var candidatePersistMs = 0L

    private var lostSinceMs: Long? = null
    private var lastKnownDeviationPx = 0f
    private var lastEventAtMs = Long.MIN_VALUE / 2
    private var lastEventType: BiteEventType? = null

    /** Current smoothed, shake-compensated vertical position (display px). */
    var smoothedY: Float? = null
        private set

    /** Current rolling baseline (display px), null until enough samples. */
    var baselineY: Float? = null
        private set

    /** Robust wave amplitude estimate in px (0 when unknown). */
    var waveAmplitudePx: Float = 0f
        private set

    /** Effective dip threshold after wave adaptation (px). */
    var effectiveDipThresholdPx: Float = preset.dipThresholdPx
        private set

    /** Effective lift threshold after wave adaptation (px). */
    var effectiveLiftThresholdPx: Float = preset.liftThresholdPx
        private set

    fun reset() {
        history.clear()
        lastRaw.clear()
        traceBuffer.clear()
        candidateType = null
        candidateStartMs = 0L
        candidatePeakPx = 0f
        candidatePersistMs = 0L
        lostSinceMs = null
        lastKnownDeviationPx = 0f
        lastEventAtMs = Long.MIN_VALUE / 2
        lastEventType = null
        smoothedY = null
        baselineY = null
        waveAmplitudePx = 0f
        effectiveDipThresholdPx = preset.dipThresholdPx
        effectiveLiftThresholdPx = preset.liftThresholdPx
    }

    /**
     * Feed one sample. Returns a [BiteSignal] when an event is classified,
     * otherwise null.
     */
    fun onSample(sample: SignalSample): BiteSignal? {
        val now = sample.timestampMs

        // --- Tracking loss handling -------------------------------------
        if (!sample.found || sample.y == null || sample.confidence < 0.25f) {
            if (lostSinceMs == null) lostSinceMs = now
            val lostFor = now - (lostSinceMs ?: now)
            if (lostFor >= preset.persistenceMs) {
                val type = if (lastKnownDeviationPx > preset.dipThresholdPx * 0.5f) {
                    BiteEventType.SINK_DISAPPEAR
                } else {
                    BiteEventType.LOST_TRACK
                }
                val signal = maybeFire(type, now, abs(lastKnownDeviationPx), 0.6f)
                if (signal != null) {
                    lostSinceMs = null
                    return signal
                }
            }
            return null
        }
        lostSinceMs = null

        // --- Median filter (glare / spike rejection) --------------------
        lastRaw.addLast(sample.y)
        if (lastRaw.size > 3) lastRaw.removeFirst()
        val median = medianOf(lastRaw)
        val compensated = median - sample.globalShiftY
        smoothedY = compensated

        history.addLast(Raw(now, compensated))
        traceBuffer.addLast(TracePoint(now, compensated))
        while (history.isNotEmpty() && now - history.first().t > preset.baselineWindowMs) {
            history.removeFirst()
        }
        while (traceBuffer.isNotEmpty() && now - traceBuffer.first().timestampMs > 3_000) {
            traceBuffer.removeFirst()
        }

        // --- Baseline + wave amplitude ----------------------------------
        val baselineWindow = history.filter { now - it.t >= 200 }
        if (baselineWindow.size >= 5) {
            val sorted = baselineWindow.map { it.y }.sorted()
            baselineY = sorted[sorted.size / 2]
            val p10 = sorted[(sorted.size * 0.10).toInt().coerceIn(0, sorted.lastIndex)]
            val p90 = sorted[(sorted.size * 0.90).toInt().coerceIn(0, sorted.lastIndex)]
            waveAmplitudePx = (p90 - p10) / 2f
        }
        val baseline = baselineY ?: compensated
        val deviation = compensated - baseline // + = down (dip), - = up (lift)
        lastKnownDeviationPx = deviation

        // Wave-adapted thresholds: never below the preset, grows with chop.
        effectiveDipThresholdPx = max(preset.dipThresholdPx, waveAmplitudePx * 1.8f)
        effectiveLiftThresholdPx = max(preset.liftThresholdPx, waveAmplitudePx * 1.8f)

        // --- Candidate state machine ------------------------------------
        val active = candidateType
        if (active != null) {
            val withinWindow = now - candidateStartMs <= preset.dipWindowMs
            val stillExcursioned = when (active) {
                BiteEventType.QUICK_DIP -> deviation > effectiveDipThresholdPx * 0.6f
                BiteEventType.LIFT -> deviation < -effectiveLiftThresholdPx * 0.6f
                else -> false
            }
            if (stillExcursioned) {
                candidatePersistMs = now - candidateStartMs
                candidatePeakPx = max(candidatePeakPx, abs(deviation))
                if (candidatePersistMs >= preset.persistenceMs &&
                    candidatePersistMs >= preset.glintRejectMs
                ) {
                    val confidence = (candidatePeakPx / max(effectiveDipThresholdPx, 1f))
                        .coerceIn(0f, 1.5f) / 1.5f
                    val signal = maybeFire(active, now, candidatePeakPx, confidence)
                    candidateType = null
                    candidatePersistMs = 0L
                    candidatePeakPx = 0f
                    if (signal != null) return signal
                }
            } else if (!withinWindow || candidatePersistMs >= preset.glintRejectMs) {
                // Excursion ended (or took too long to develop): glare / wave.
                candidateType = null
                candidatePersistMs = 0L
                candidatePeakPx = 0f
            }
            return null
        }

        // Start a new candidate when an excursion crosses the threshold.
        if (deviation > effectiveDipThresholdPx) {
            candidateType = BiteEventType.QUICK_DIP
            candidateStartMs = now
            candidatePeakPx = deviation
            candidatePersistMs = 0L
        } else if (deviation < -effectiveLiftThresholdPx) {
            candidateType = BiteEventType.LIFT
            candidateStartMs = now
            candidatePeakPx = abs(deviation)
            candidatePersistMs = 0L
        }
        return null
    }

    private fun maybeFire(
        type: BiteEventType,
        now: Long,
        magnitudePx: Float,
        confidence: Float,
    ): BiteSignal? {
        val sameTypeCooldown = lastEventType == type &&
            now - lastEventAtMs < preset.cooldownMs
        val globalCooldown = now - lastEventAtMs < 1_000
        if (sameTypeCooldown || globalCooldown) return null
        lastEventAtMs = now
        lastEventType = type
        return BiteSignal(
            type = type,
            timestampMs = now,
            magnitudePx = magnitudePx,
            confidence = confidence.coerceIn(0f, 1f),
            trace = traceBuffer.toList(),
        )
    }

    private fun medianOf(values: Collection<Float>): Float {
        if (values.isEmpty()) return 0f
        val sorted = values.sorted()
        return sorted[sorted.size / 2]
    }
}
