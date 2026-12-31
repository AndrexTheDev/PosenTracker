package de.posentracker.app.ui.screens

import de.posentracker.app.data.weather.WeatherSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WeatherUiStateTest {

    private fun snapshot() = WeatherSnapshot(
        provider = "weatherapi",
        fetchedAtMs = 42L,
        temperatureC = 18.5f,
        pressureHpa = 1015f,
        pressureTrendHpaPer3h = null,
        windSpeedMs = 2.8f,
        conditionText = "Partly cloudy",
        biteScore = 7,
    )

    @Test
    fun successMapsToLoaded() {
        val snap = snapshot()
        val ui = weatherUiStateFor(Result.success(snap), previous = null)
        assertEquals(WeatherStatus.LOADED, ui.status)
        assertEquals(snap, ui.snapshot)
        assertNull(ui.errorText)
    }

    @Test
    fun failureMapsToErrorKeepingPreviousSnapshot() {
        val previous = snapshot()
        val ui = weatherUiStateFor(
            Result.failure(IllegalStateException("boom")),
            previous = previous,
        )
        assertEquals(WeatherStatus.ERROR, ui.status)
        assertEquals(previous, ui.snapshot)
        assertEquals("boom", ui.errorText)
    }

    @Test
    fun failureWithoutPreviousHasNullSnapshot() {
        val ui = weatherUiStateFor(
            Result.failure(IllegalStateException("offline")),
            previous = null,
        )
        assertEquals(WeatherStatus.ERROR, ui.status)
        assertNull(ui.snapshot)
        assertTrue(ui.errorText == "offline")
    }
}
