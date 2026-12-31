package de.posentracker.app.service

import de.posentracker.app.camera.CameraPipelineManager
import de.posentracker.app.camera.FrameAnalyzer
import de.posentracker.app.camera.TrackUiState
import de.posentracker.app.tracking.BiteSignal
import de.posentracker.app.tracking.BiteSignalProcessor
import de.posentracker.app.tracking.FloatTracker
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Shared session state between [FloatTrackerService] (camera owner) and the
 * Compose UI. The service binds CameraX under its own LifecycleOwner so
 * tracking continues while the Activity is paused; the Activity only
 * attaches its PreviewView surface and sends control commands here.
 */
object CameraSession {

    var pipeline: CameraPipelineManager? = null
    var analyzer: FrameAnalyzer? = null
    var tracker: FloatTracker? = null
    var processor: BiteSignalProcessor? = null

    private val _events = MutableSharedFlow<BiteSignal>(extraBufferCapacity = 32)
    val events: SharedFlow<BiteSignal> = _events

    private val _trackState = MutableStateFlow<TrackUiState?>(null)
    val trackState: StateFlow<TrackUiState?> = _trackState

    private val _thermalState = MutableStateFlow(ThermalState.NORMAL)
    val thermalState: StateFlow<ThermalState> = _thermalState

    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running

    fun emitEvent(signal: BiteSignal) {
        _events.tryEmit(signal)
    }

    fun emitTrack(state: TrackUiState) {
        _trackState.value = state
    }

    fun emitThermal(state: ThermalState) {
        _thermalState.value = state
    }

    fun setRunning(running: Boolean) {
        _running.value = running
    }
}
