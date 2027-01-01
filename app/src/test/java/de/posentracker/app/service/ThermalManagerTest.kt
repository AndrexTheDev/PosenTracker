package de.posentracker.app.service

import android.os.PowerManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThermalManagerTest {

    @Test
    fun `headroom thresholds map to states`() {
        assertEquals(ThermalState.NORMAL, ThermalManager.evaluate(PowerManager.THERMAL_STATUS_NONE, 0.5f))
        assertEquals(ThermalState.LIGHT, ThermalManager.evaluate(PowerManager.THERMAL_STATUS_NONE, 0.85f))
        assertEquals(ThermalState.MODERATE, ThermalManager.evaluate(PowerManager.THERMAL_STATUS_NONE, 0.95f))
        assertEquals(ThermalState.SEVERE, ThermalManager.evaluate(PowerManager.THERMAL_STATUS_NONE, 1.05f))
    }

    @Test
    fun `oem status is used when headroom is NaN`() {
        assertEquals(ThermalState.NORMAL, ThermalManager.evaluate(PowerManager.THERMAL_STATUS_NONE, Float.NaN))
        assertEquals(ThermalState.LIGHT, ThermalManager.evaluate(PowerManager.THERMAL_STATUS_LIGHT, Float.NaN))
        assertEquals(ThermalState.MODERATE, ThermalManager.evaluate(PowerManager.THERMAL_STATUS_MODERATE, Float.NaN))
        assertEquals(ThermalState.SEVERE, ThermalManager.evaluate(PowerManager.THERMAL_STATUS_SEVERE, Float.NaN))
        assertEquals(ThermalState.SEVERE, ThermalManager.evaluate(PowerManager.THERMAL_STATUS_SHUTDOWN, Float.NaN))
    }

    @Test
    fun `policy throttles progressively`() {
        val normal = ThermalPolicies.forState(ThermalState.NORMAL)
        val moderate = ThermalPolicies.forState(ThermalState.MODERATE)
        val severe = ThermalPolicies.forState(ThermalState.SEVERE)
        assertEquals(0, normal.frameSkip)
        assertEquals(1, moderate.frameSkip)
        assertEquals(3, severe.frameSkip)
        assertTrue(severe.pauseClips)
        assertTrue(severe.warnUser)
    }
}
