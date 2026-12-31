package de.posentracker.app.tracking

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin

/**
 * Synthetic-signal tests for the bite classifier (50 Hz sampling).
 */
class BiteSignalProcessorTest {

    private val preset = SensitivityPreset.CALM
    private val stepMs = 20L

    private fun feed(
        processor: BiteSignalProcessor,
        fromMs: Long,
        toMs: Long,
        y: (Long) -> Float,
        found: Boolean = true,
    ): List<BiteSignal> {
        val events = mutableListOf<BiteSignal>()
        var t = fromMs
        while (t <= toMs) {
            val signal = processor.onSample(
                SignalSample(
                    timestampMs = t,
                    y = if (found) y(t) else null,
                    confidence = if (found) 0.95f else 0f,
                    found = found,
                )
            )
            if (signal != null) events += signal
            t += stepMs
        }
        return events
    }

    private fun calmWave(t: Long): Float =
        100f + 2f * sin(t / 1000f * 3.14f) // ±2 px wave, 2 s period

    @Test
    fun `calm wave produces no events`() {
        val processor = BiteSignalProcessor(preset)
        val events = feed(processor, 0, 10_000) { calmWave(it) }
        assertTrue(events.isEmpty())
        assertTrue(processor.waveAmplitudePx < 4f)
    }

    @Test
    fun `quick dip is classified`() {
        val processor = BiteSignalProcessor(preset)
        feed(processor, 0, 3_000) { calmWave(it) } // establish baseline
        val events = feed(processor, 3_020, 4_000) { t ->
            if (t in 3_200..3_800) 118f else calmWave(t) // +18 px dip, 600 ms
        }
        assertEquals(1, events.size)
        assertEquals(BiteEventType.QUICK_DIP, events[0].type)
        assertTrue(events[0].magnitudePx > 10f)
        assertTrue(events[0].confidence in 0f..1f)
        assertTrue(events[0].trace.isNotEmpty())
    }

    @Test
    fun `lift is classified`() {
        val processor = BiteSignalProcessor(preset)
        feed(processor, 0, 3_000) { calmWave(it) }
        val events = feed(processor, 3_020, 4_000) { t ->
            if (t in 3_200..3_800) 82f else calmWave(t) // -18 px lift
        }
        assertEquals(1, events.size)
        assertEquals(BiteEventType.LIFT, events[0].type)
    }

    @Test
    fun `single frame glare spike is rejected`() {
        val processor = BiteSignalProcessor(preset)
        feed(processor, 0, 3_000) { calmWave(it) }
        val events = feed(processor, 3_020, 4_000) { t ->
            if (t == 3_400L) 150f else calmWave(t) // one-frame spike
        }
        assertTrue(events.isEmpty())
    }

    @Test
    fun `short excursion below persistence is rejected`() {
        val processor = BiteSignalProcessor(preset)
        feed(processor, 0, 3_000) { calmWave(it) }
        // 100 ms excursion: above threshold but shorter than persistence (250 ms).
        val events = feed(processor, 3_020, 4_000) { t ->
            if (t in 3_200..3_300) 118f else calmWave(t)
        }
        assertTrue(events.isEmpty())
    }

    @Test
    fun `tracking loss after dip deviation is sink disappear`() {
        val processor = BiteSignalProcessor(preset)
        feed(processor, 0, 3_000) { calmWave(it) }
        // Push the float down (+10 px), then lose tracking.
        feed(processor, 3_020, 3_200) { 110f }
        val events = feed(processor, 3_220, 4_000, { 110f }, found = false)
        assertEquals(1, events.size)
        assertEquals(BiteEventType.SINK_DISAPPEAR, events[0].type)
    }

    @Test
    fun `tracking loss at baseline is lost track`() {
        val processor = BiteSignalProcessor(preset)
        feed(processor, 0, 3_000) { calmWave(it) }
        val events = feed(processor, 3_020, 4_000, { calmWave(it) }, found = false)
        assertEquals(1, events.size)
        assertEquals(BiteEventType.LOST_TRACK, events[0].type)
    }

    @Test
    fun `cooldown suppresses immediate repeat events`() {
        val processor = BiteSignalProcessor(preset)
        feed(processor, 0, 3_000) { calmWave(it) }
        val events = feed(processor, 3_020, 5_000) { t ->
            val dip1 = t in 3_200..3_800
            val dip2 = t in 4_000..4_600 // within 4 s cooldown of the first
            if (dip1 || dip2) 118f else calmWave(t)
        }
        assertEquals(1, events.size)
    }

    @Test
    fun `choppy preset tolerates larger waves`() {
        val processor = BiteSignalProcessor(SensitivityPreset.CHOPPY)
        // ±6 px waves: calm preset would false-trigger, choppy must not.
        val events = feed(processor, 0, 10_000) { t ->
            100f + 6f * sin(t / 1000f * 3.14f)
        }
        assertTrue(events.isEmpty())
    }

    @Test
    fun `event carries trace and timestamp`() {
        val processor = BiteSignalProcessor(preset)
        feed(processor, 0, 3_000) { calmWave(it) }
        val events = feed(processor, 3_020, 4_000) { t ->
            if (t in 3_200..3_800) 118f else calmWave(t)
        }
        assertEquals(1, events.size)
        val event = events.first()
        assertTrue(event.timestampMs in 3_200..4_000)
        assertTrue(event.trace.isNotEmpty())
    }
}
