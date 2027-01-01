package de.posentracker.app.service

import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Thermal load stages (mapped from PowerManager status + ADPF headroom). */
enum class ThermalState { NORMAL, LIGHT, MODERATE, SEVERE }

/**
 * What the app does at each thermal stage.
 *
 * @param frameSkip analyzer frame skip (0 = every frame, 1 = every 2nd, ...).
 * @param pauseClips pause optional event-clip recording.
 * @param reduceOverlays drop non-essential UI effects.
 * @param warnUser show a clear thermal warning.
 */
data class ThermalPolicy(
    val frameSkip: Int,
    val pauseClips: Boolean,
    val reduceOverlays: Boolean,
    val warnUser: Boolean,
)

object ThermalPolicies {
    fun forState(state: ThermalState): ThermalPolicy = when (state) {
        ThermalState.NORMAL -> ThermalPolicy(0, false, false, false)
        ThermalState.LIGHT -> ThermalPolicy(0, false, true, true)
        ThermalState.MODERATE -> ThermalPolicy(1, true, true, true)
        ThermalState.SEVERE -> ThermalPolicy(3, true, true, true)
    }
}

/**
 * Thermal monitoring via [PowerManager.OnThermalStatusChangedListener]
 * (API 29+) plus ADPF thermal headroom.
 *
 * Some OEMs report a permanently NONE thermal status, so
 * [PowerManager.getThermalHeadroom] is used as a supplement — at most
 * once every 10 seconds and only from this single listener thread
 * (otherwise the API returns NaN, per the official ADPF docs).
 */
class ThermalManager(context: Context) {

    private val powerManager: PowerManager =
        context.getSystemService(PowerManager::class.java)

    private val executor = ContextCompat.getMainExecutor(context)

    private val _state = MutableStateFlow(ThermalState.NORMAL)
    val state: StateFlow<ThermalState> = _state.asStateFlow()

    private var lastHeadroomCheckMs = 0L
    private var lastHeadroom = Float.NaN

    private val listener = PowerManager.OnThermalStatusChangedListener { status ->
        _state.value = evaluate(status, headroom())
    }

    fun start() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            powerManager.addThermalStatusListener(executor, listener)
            _state.value = evaluate(powerManager.currentThermalStatus, headroom())
        } else {
            // Pre-API-29: no thermal status API available.
            _state.value = evaluate(STATUS_UNKNOWN, headroom())
        }
    }

    fun stop() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            powerManager.removeThermalStatusListener(listener)
        }
    }

    /** ADPF headroom in [0, ~1+]; NaN when unavailable. Polled <= 1x/10 s. */
    fun headroom(): Float {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return Float.NaN // getThermalHeadroom: API 30+
        val now = SystemClock.elapsedRealtime()
        if (now - lastHeadroomCheckMs < 10_000) return lastHeadroom
        lastHeadroomCheckMs = now
        lastHeadroom = try {
            powerManager.getThermalHeadroom(0)
        } catch (_: Exception) {
            Float.NaN
        }
        return lastHeadroom
    }

    companion object {
        /** Sentinel status when the thermal API is unavailable (pre-API-29). */
        const val STATUS_UNKNOWN = -1
        /**
         * Pure mapping (unit-tested): headroom takes precedence when valid,
         * otherwise the OEM thermal status is used.
         *
         * - headroom >= 0.85  -> LIGHT    (warn, reduce overlays)
         * - headroom >= 0.95  -> MODERATE (throttle fps/resolution, pause clips)
         * - headroom >  1.0   -> SEVERE   (power-saving / protection mode)
         */
        fun evaluate(status: Int, headroom: Float): ThermalState {
            if (!headroom.isNaN()) {
                return when {
                    headroom > 1.0f -> ThermalState.SEVERE
                    headroom >= 0.95f -> ThermalState.MODERATE
                    headroom >= 0.85f -> ThermalState.LIGHT
                    else -> ThermalState.NORMAL
                }
            }
            return when (status) {
                PowerManager.THERMAL_STATUS_LIGHT -> ThermalState.LIGHT
                PowerManager.THERMAL_STATUS_MODERATE -> ThermalState.MODERATE
                PowerManager.THERMAL_STATUS_SEVERE,
                PowerManager.THERMAL_STATUS_CRITICAL,
                PowerManager.THERMAL_STATUS_EMERGENCY,
                PowerManager.THERMAL_STATUS_SHUTDOWN -> ThermalState.SEVERE
                else -> ThermalState.NORMAL
            }
        }
    }
}
