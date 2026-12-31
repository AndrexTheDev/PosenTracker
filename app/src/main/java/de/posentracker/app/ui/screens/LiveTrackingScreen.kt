package de.posentracker.app.ui.screens

import android.app.Application
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import de.posentracker.app.PosenTrackerApp
import de.posentracker.app.camera.AnalysisResolution
import de.posentracker.app.camera.LensInfo
import de.posentracker.app.camera.LensSelector
import de.posentracker.app.data.db.BiteEventEntity
import de.posentracker.app.data.geo.DeviceLocation
import de.posentracker.app.data.prefs.AppSettings
import de.posentracker.app.service.CameraSession
import de.posentracker.app.service.FloatTrackerService
import de.posentracker.app.service.ThermalState
import de.posentracker.app.tracking.CoordinateTransforms
import de.posentracker.app.tracking.GrayFrame
import de.posentracker.app.tracking.SensitivityPreset
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class LiveTrackingViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as PosenTrackerApp

    val running: StateFlow<Boolean> = CameraSession.running
    val thermalState: StateFlow<ThermalState> = CameraSession.thermalState
    val trackState = CameraSession.trackState
    val settings = app.settingsRepository.settings

    private val _recentEvents = MutableStateFlow<List<BiteEventEntity>>(emptyList())
    val recentEvents: StateFlow<List<BiteEventEntity>> = _recentEvents

    private val _calibrationStatus = MutableStateFlow("Noch nicht kalibriert")
    val calibrationStatus: StateFlow<String> = _calibrationStatus

    private val _lenses = MutableStateFlow<List<LensInfo>>(emptyList())
    val lenses: StateFlow<List<LensInfo>> = _lenses

    init {
        viewModelScope.launch {
            app.database.biteEventDao().observeRecent().collect { _recentEvents.value = it }
        }
        viewModelScope.launch(Dispatchers.IO) {
            _lenses.value = LensSelector.enumerate(app)
        }
    }

    fun startSession() = FloatTrackerService.start(getApplication())

    fun stopSession() = FloatTrackerService.stop(getApplication())

    /**
     * Tap calibration: captures the next analysis frame, maps the tap from
     * display space to sensor space and initializes the tracker.
     */
    fun calibrate(displayNx: Float, displayNy: Float, boxW: Float, boxH: Float) {
        viewModelScope.launch {
            val analyzer = CameraSession.analyzer
            val tracker = CameraSession.tracker
            val processor = CameraSession.processor
            if (analyzer == null || tracker == null || processor == null) {
                _calibrationStatus.value = "Kamera startet noch – gleich erneut tippen"
                return@launch
            }
            val deferred = CompletableDeferred<GrayFrame>()
            analyzer.captureNextFrame = deferred
            val frame = try {
                withTimeout(2_000) { deferred.await() }
            } catch (_: Exception) {
                analyzer.captureNextFrame = null
                _calibrationStatus.value = "Kein Frame erhalten – erneut tippen"
                return@launch
            }
            val rotation = CameraSession.trackState.value?.rotationDegrees ?: 90
            val (dw, dh) = CoordinateTransforms.displaySize(frame.width, frame.height, rotation)
            val (sx, sy) = CoordinateTransforms.toSensorPoint(
                displayNx * dw, displayNy * dh, frame.width, frame.height, rotation,
            )
            tracker.init(frame, sx, sy, boxW * frame.width, boxH * frame.height)
            processor.reset()
            _calibrationStatus.value = "Kalibriert – Tracking aktiv"
        }
    }

    fun markOutcome(eventId: Long, outcome: String) {
        viewModelScope.launch {
            val event = _recentEvents.value.firstOrNull { it.id == eventId } ?: return@launch
            app.database.biteEventDao().update(event.copy(outcome = outcome))
        }
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch {
            app.settingsRepository.save(transform(app.settingsRepository.currentSettings))
        }
    }

    /** Rebinds the pipeline after lens / resolution / exposure changes. */
    fun rebind() {
        viewModelScope.launch {
            val pipeline = CameraSession.pipeline ?: return@launch
            val s = app.settingsRepository.currentSettings
            val lens = s.lensLabel?.let { label ->
                withContext(Dispatchers.IO) {
                    LensSelector.enumerate(app).firstOrNull { it.label == label }
                }
            }
            pipeline.bind(
                lens = lens,
                zoomRatio = s.zoomRatio,
                exposureLock = s.exposureLock,
                iso = s.iso,
                exposureTimeNs = s.exposureTimeNs,
                resolution = s.analysisResolution,
            )
        }
    }

    fun setZoom(ratio: Float) {
        CameraSession.pipeline?.setZoom(ratio)
        updateSettings { it.copy(zoomRatio = ratio) }
    }

    fun setExposureCompensation(index: Int) {
        CameraSession.pipeline?.setExposureCompensation(index)
        updateSettings { it.copy(exposureCompensation = index) }
    }

    private val _weather = MutableStateFlow(WeatherUiState())
    val weather: StateFlow<WeatherUiState> = _weather.asStateFlow()

    /**
     * Loads the forecast for the last known location (Room-cached for
     * 30 min, so it also works offline at the water). Degrades to
     * UNAVAILABLE_LOCATION when no permission/fix exists and to ERROR
     * (keeping the previous snapshot) when the request fails.
     */
    fun refreshWeather() {
        viewModelScope.launch {
            _weather.value = WeatherUiState(
                status = WeatherStatus.LOADING,
                snapshot = _weather.value.snapshot,
            )
            val location = withContext(Dispatchers.IO) { DeviceLocation.lastKnown(app) }
            if (location == null) {
                _weather.value = WeatherUiState(status = WeatherStatus.UNAVAILABLE_LOCATION)
                return@launch
            }
            val result = app.weatherRepository(app.settingsRepository.currentSettings)
                .getForecast(location.first, location.second)
            _weather.value = weatherUiStateFor(result, _weather.value.snapshot)
        }
    }
}

@Composable
private fun WeatherCard(weather: WeatherUiState, onRefresh: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Wetter & Biss-Score", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.weight(1f))
                Button(onClick = onRefresh) { Text("Aktualisieren") }
            }
            when (weather.status) {
                WeatherStatus.IDLE -> Text(
                    "Wetter wird geladen…",
                    style = MaterialTheme.typography.bodySmall,
                )
                WeatherStatus.LOADING -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Lade Wetter…", style = MaterialTheme.typography.bodySmall)
                }
                WeatherStatus.LOADED -> {
                    val s = weather.snapshot
                    if (s != null) {
                        Text(
                            "${s.temperatureC?.let { "%.1f".format(it) } ?: "–"} °C • " +
                                "${s.pressureHpa?.let { "%.0f".format(it) } ?: "–"} hPa • " +
                                "Wind ${s.windSpeedMs?.let { "%.1f".format(it) } ?: "–"} m/s",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        if (!s.conditionText.isNullOrBlank()) {
                            Text(s.conditionText, style = MaterialTheme.typography.bodySmall)
                        }
                        Text(
                            "Biss-Score ${s.biteScore}/10 – Schätzung aus Luftdruck/Wind, keine Fang-Garantie.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                WeatherStatus.UNAVAILABLE_LOCATION -> Text(
                    "Standort nicht verfügbar. Erteile die Standort-Berechtigung " +
                        "oder warte auf einen GPS-Fix (für die Wetterprognose).",
                    style = MaterialTheme.typography.bodySmall,
                )
                WeatherStatus.ERROR -> Text(
                    "Wetter nicht ladbar (offline oder Proxy/Konfiguration prüfen).",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Text(
                "Wetterdaten © WeatherAPI.com / OpenWeatherMap (siehe Einstellungen).",
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

@Composable
fun LiveTrackingScreen(viewModel: LiveTrackingViewModel = viewModel()) {
    val running by viewModel.running.collectAsState()
    val thermal by viewModel.thermalState.collectAsState()
    val track by viewModel.trackState.collectAsState()
    val settings by viewModel.settings.collectAsState(initial = AppSettings())
    val events by viewModel.recentEvents.collectAsState()
    val calibrationStatus by viewModel.calibrationStatus.collectAsState()
    val lenses by viewModel.lenses.collectAsState()
    val weather by viewModel.weather.collectAsState()

    LaunchedEffect(Unit) { viewModel.refreshWeather() }

    var boxW by remember { mutableFloatStateOf(0.12f) }
    var boxH by remember { mutableFloatStateOf(0.18f) }
    var viewSize by remember { mutableStateOf(IntSize.Zero) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
    ) {
        WeatherCard(weather = weather, onRefresh = { viewModel.refreshWeather() })
        Spacer(Modifier.height(12.dp))

        // --- Preview + tap calibration + tracking overlay ----------------
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(320.dp)
                .background(Color.Black)
                .onSizeChanged { viewSize = it }
                .pointerInput(viewSize, track) {
                    detectTapGestures { offset ->
                        val state = track
                        val dw: Int
                        val dh: Int
                        if (state != null) {
                            val size = CoordinateTransforms.displaySize(
                                state.frameWidth, state.frameHeight, state.rotationDegrees,
                            )
                            dw = size.first
                            dh = size.second
                        } else {
                            dw = 640
                            dh = 480
                        }
                        val scale = minOf(viewSize.width / dw.toFloat(), viewSize.height / dh.toFloat())
                        val offX = (viewSize.width - dw * scale) / 2f
                        val offY = (viewSize.height - dh * scale) / 2f
                        val nx = ((offset.x - offX) / scale / dw).coerceIn(0f, 1f)
                        val ny = ((offset.y - offY) / scale / dh).coerceIn(0f, 1f)
                        viewModel.calibrate(nx, ny, boxW, boxH)
                    }
                },
        ) {
            AndroidView(
                factory = { context ->
                    PreviewView(context).apply {
                        scaleType = PreviewView.ScaleType.FIT_CENTER
                    }
                },
                update = { previewView ->
                    CameraSession.pipeline?.attachPreview(previewView)
                },
                modifier = Modifier.fillMaxSize(),
            )
            // Tracking overlay (exact FIT_CENTER mapping).
            val state = track
            if (state != null && state.result.found && viewSize.width > 0) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val (dw, dh) = CoordinateTransforms.displaySize(
                        state.frameWidth, state.frameHeight, state.rotationDegrees,
                    )
                    val scale = minOf(size.width / dw, size.height / dh)
                    val offX = (size.width - dw * scale) / 2f
                    val offY = (size.height - dh * scale) / 2f
                    val (dx, dy) = CoordinateTransforms.toDisplayPoint(
                        state.result.x, state.result.y,
                        state.frameWidth, state.frameHeight, state.rotationDegrees,
                    )
                    val cx = offX + dx * scale
                    val cy = offY + dy * scale
                    val bw = state.result.width * scale
                    val bh = state.result.height * scale
                    drawRect(
                        color = Color(0xFF7FD4FF),
                        topLeft = Offset(cx - bw / 2f, cy - bh / 2f),
                        size = Size(bw, bh),
                        style = Stroke(width = 3f),
                    )
                    // Baseline marker.
                    state.baselineY?.let { base ->
                        val by = offY + base * scale
                        drawLine(
                            color = Color(0xFFFFD54F),
                            start = Offset(offX, by),
                            end = Offset(offX + dw * scale, by),
                            strokeWidth = 2f,
                        )
                    }
                }
            }
        }

        Text(calibrationStatus, style = MaterialTheme.typography.bodyMedium)
        Row {
            Text("Box Breite", modifier = Modifier.weight(1f))
            Slider(value = boxW, onValueChange = { boxW = it }, valueRange = 0.05f..0.30f)
        }
        Row {
            Text("Box Höhe", modifier = Modifier.weight(1f))
            Slider(value = boxH, onValueChange = { boxH = it }, valueRange = 0.05f..0.40f)
        }

        if (thermal != ThermalState.NORMAL) {
            Text(
                "Gerät wird warm (Thermal-Status: $thermal) – Analyse gedrosselt.",
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
            )
        }

        Button(
            onClick = { if (running) viewModel.stopSession() else viewModel.startSession() },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(if (running) "Tracking stoppen" else "Tracking starten")
        }
        Spacer(Modifier.height(8.dp))

        // --- Presets ------------------------------------------------------
        Text("Empfindlichkeit", style = MaterialTheme.typography.titleMedium)
        Row {
            SensitivityPreset.ALL.forEach { preset ->
                val selected = settings.presetName == preset.name
                Button(
                    onClick = {
                        viewModel.updateSettings { it.copy(presetName = preset.name) }
                    },
                    enabled = !selected,
                    modifier = Modifier.weight(1f).padding(2.dp),
                ) {
                    Text((if (selected) "✓ " else "") + preset.name)
                }
            }
        }

        // --- Lens ---------------------------------------------------------
        Text("Objektiv", style = MaterialTheme.typography.titleMedium)
        Row {
            Button(
                onClick = {
                    viewModel.updateSettings { it.copy(lensLabel = null) }
                    viewModel.rebind()
                },
                enabled = settings.lensLabel != null,
                modifier = Modifier.weight(1f).padding(2.dp),
            ) { Text("Auto") }
            lenses.forEach { lens ->
                val selected = settings.lensLabel == lens.label
                Button(
                    onClick = {
                        viewModel.updateSettings { it.copy(lensLabel = lens.label) }
                        viewModel.rebind()
                    },
                    enabled = !selected,
                    modifier = Modifier.weight(1f).padding(2.dp),
                ) { Text(lens.label) }
            }
        }

        // --- Zoom ---------------------------------------------------------
        Text("Zoom: ${"%.1f".format(settings.zoomRatio)}x", style = MaterialTheme.typography.bodyMedium)
        Slider(
            value = settings.zoomRatio,
            onValueChange = { viewModel.setZoom(it) },
            valueRange = 1f..(CameraSession.pipeline?.maxZoomRatio ?: 4f),
        )

        // --- Exposure -----------------------------------------------------
        Row {
            Text("Belichtung sperren (Anti-Glare)", modifier = Modifier.weight(1f))
            Switch(
                checked = settings.exposureLock,
                onCheckedChange = { enabled ->
                    viewModel.updateSettings { it.copy(exposureLock = enabled) }
                    viewModel.rebind()
                },
            )
        }
        Text(
            "Belichtungskorrektur (EV): ${settings.exposureCompensation}",
            style = MaterialTheme.typography.bodyMedium,
        )
        Slider(
            value = settings.exposureCompensation.toFloat(),
            onValueChange = { viewModel.setExposureCompensation(it.toInt()) },
            valueRange = -4f..4f,
            steps = 7,
        )

        // --- Resolution ---------------------------------------------------
        Text("Analyse-Auflösung", style = MaterialTheme.typography.titleMedium)
        Row {
            AnalysisResolution.entries.forEach { res ->
                val selected = settings.analysisResolution == res
                Button(
                    onClick = {
                        viewModel.updateSettings { it.copy(analysisResolution = res) }
                        viewModel.rebind()
                    },
                    enabled = !selected,
                    modifier = Modifier.weight(1f).padding(2.dp),
                ) { Text("${res.size.width}×${res.size.height}") }
            }
        }

        // --- Events -------------------------------------------------------
        Spacer(Modifier.height(8.dp))
        Text("Ereignisse", style = MaterialTheme.typography.titleMedium)
        val timeFormat = remember {
            SimpleDateFormat("HH:mm:ss", Locale.GERMAN)
        }
        events.take(10).forEach { event ->
            EventRow(event = event, timeFormat = timeFormat, onOutcome = viewModel::markOutcome)
        }
    }
}

@Composable
private fun EventRow(
    event: BiteEventEntity,
    timeFormat: SimpleDateFormat,
    onOutcome: (Long, String) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(
            "${timeFormat.format(Date(event.timestampMs))} · ${event.type} · " +
                "Score ${"%.2f".format(event.confidence)}" +
                (event.outcome?.let { " · $it" } ?: ""),
            style = MaterialTheme.typography.bodyMedium,
        )
        Row {
            listOf("BISS", "FEHLBISS", "FISCH").forEach { outcome ->
                Button(
                    onClick = { onOutcome(event.id, outcome) },
                    modifier = Modifier.padding(end = 4.dp),
                ) { Text(outcome) }
            }
        }
    }
}
