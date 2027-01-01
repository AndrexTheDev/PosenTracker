package de.posentracker.app.ui.screens

import android.app.Application
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import de.posentracker.app.tracking.BiteSignal
import de.posentracker.app.tracking.SensitivityPreset
import de.posentracker.app.video.DatasetLabels
import de.posentracker.app.video.VideoCalibration
import de.posentracker.app.video.VideoTestAnalyzer
import de.posentracker.app.video.VideoTestResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File

class VideoTestViewModel(application: Application) : AndroidViewModel(application) {

    private val analyzer = VideoTestAnalyzer(application)

    private val _previewFrame = MutableStateFlow<Bitmap?>(null)
    val previewFrame: StateFlow<Bitmap?> = _previewFrame

    private val _result = MutableStateFlow<VideoTestResult?>(null)
    val result: StateFlow<VideoTestResult?> = _result

    private val _progress = MutableStateFlow(0f)
    val progress: StateFlow<Float> = _progress

    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running

    private val _preset = MutableStateFlow(SensitivityPreset.CALM)
    val preset: StateFlow<SensitivityPreset> = _preset

    private val _exporting = MutableStateFlow(false)
    val exporting: StateFlow<Boolean> = _exporting

    private val _exportInfo = MutableStateFlow<String?>(null)
    val exportInfo: StateFlow<String?> = _exportInfo

    private var lastCalibration: VideoCalibration? = null
    private var lastUri: Uri? = null

    fun setPreset(preset: SensitivityPreset) {
        _preset.value = preset
    }

    fun loadPreview(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(getApplication(), uri)
                val frame = retriever.getFrameAtTime(
                    0,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                )
                _previewFrame.value = frame?.copy(Bitmap.Config.ARGB_8888, false)
            } finally {
                retriever.release()
            }
        }
    }

    fun run(uri: Uri, calibration: VideoCalibration) {
        lastUri = uri
        lastCalibration = calibration
        _exportInfo.value = null
        viewModelScope.launch {
            _running.value = true
            _result.value = null
            _progress.value = 0f
            _result.value = analyzer.analyze(uri, calibration, _preset.value) { p ->
                _progress.value = p
            }
            _running.value = false
        }
    }

    /**
     * Dataset bootstrap export (Phase 2): re-runs the analysis and writes
     * sampled frames + YOLO labels (class 0) into a new session directory
     * under externalFilesDir/float-dataset — ready for CVAT review and
     * `ml/float-detector/prepare_dataset.py`.
     */
    fun exportDataset() {
        val cal = lastCalibration ?: return
        val uri = lastUri ?: return
        viewModelScope.launch {
            _exporting.value = true
            _exportInfo.value = null
            val app = getApplication<Application>()
            val base = app.getExternalFilesDir("float-dataset") ?: app.filesDir
            val session = File(base, DatasetLabels.sessionDirName(System.currentTimeMillis()))
            session.mkdirs()
            val res = analyzer.analyze(
                uri = uri,
                calibration = cal,
                preset = _preset.value,
                exportDir = session,
            ) { p ->
                _progress.value = p
            }
            _exportInfo.value =
                "Exportiert: ${res.exportedFrames} Frames " +
                "(${res.labeledFrames} mit Label, ${res.backgroundFrames} Hintergrund) → " +
                session.absolutePath
            _exporting.value = false
        }
    }
}

@Composable
fun VideoTestScreen(viewModel: VideoTestViewModel = viewModel()) {
    var uri by remember { mutableStateOf<Uri?>(null) }
    var cx by remember { mutableFloatStateOf(0.5f) }
    var cy by remember { mutableFloatStateOf(0.5f) }
    var boxW by remember { mutableFloatStateOf(0.12f) }
    var boxH by remember { mutableFloatStateOf(0.18f) }

    val preview by viewModel.previewFrame.collectAsState()
    val result by viewModel.result.collectAsState()
    val progress by viewModel.progress.collectAsState()
    val running by viewModel.running.collectAsState()
    val exporting by viewModel.exporting.collectAsState()
    val exportInfo by viewModel.exportInfo.collectAsState()
    val preset by viewModel.preset.collectAsState()

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { picked: Uri? ->
        uri = picked
        picked?.let { viewModel.loadPreview(it) }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
    ) {
        Text("Mit Video testen", style = MaterialTheme.typography.headlineSmall)
        Text(
            "Lokale Analyse eigener Gewässeraufnahmen mit derselben Tracking-Logik. " +
                "Es werden keine Videokopien gespeichert — nur der optionale Export schreibt Frames + Labels.",
            style = MaterialTheme.typography.bodyMedium,
        )
        Button(
            onClick = {
                picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Video auswählen") }

        val frame = preview
        if (frame != null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(240.dp)
                    .pointerInput(frame) {
                        detectTapGestures { offset ->
                            cx = (offset.x / size.width).coerceIn(0f, 1f)
                            cy = (offset.y / size.height).coerceIn(0f, 1f)
                        }
                    },
            ) {
                Image(
                    bitmap = frame.asImageBitmap(),
                    contentDescription = "Video-Startframe (Pose antippen)",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            Text(
                "Pose: ${"%.2f".format(cx)} / ${"%.2f".format(cy)} (antippen zum Setzen)",
                style = MaterialTheme.typography.bodyMedium,
            )
        }

        Row {
            Text("Box Breite", modifier = Modifier.weight(1f))
            Slider(value = boxW, onValueChange = { boxW = it }, valueRange = 0.05f..0.30f)
        }
        Row {
            Text("Box Höhe", modifier = Modifier.weight(1f))
            Slider(value = boxH, onValueChange = { boxH = it }, valueRange = 0.05f..0.40f)
        }

        Row {
            SensitivityPreset.ALL.forEach { p ->
                Button(
                    onClick = { viewModel.setPreset(p) },
                    enabled = preset != p,
                    modifier = Modifier.weight(1f).padding(2.dp),
                ) { Text(p.name) }
            }
        }

        Button(
            onClick = {
                uri?.let { viewModel.run(it, VideoCalibration(cx, cy, boxW, boxH)) }
            },
            enabled = uri != null && !running,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Analyse starten") }

        if (running || exporting) {
            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
        }

        val res = result
        if (res != null) {
            Spacer(Modifier.height(8.dp))
            Text(
                "${res.framesAnalyzed} Frames · ${res.events.size} Ereignisse",
                style = MaterialTheme.typography.titleMedium,
            )
            // Height trace curve.
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(140.dp),
            ) {
                val points = res.trace
                if (points.size > 1) {
                    val minY = points.minOf { it.y }
                    val maxY = points.maxOf { it.y }
                    val range = (maxY - minY).takeIf { it > 0.01f } ?: 1f
                    val stepX = size.width / (points.size - 1)
                    for (i in 1 until points.size) {
                        val y1 = size.height - ((points[i - 1].y - minY) / range) * size.height
                        val y2 = size.height - ((points[i].y - minY) / range) * size.height
                        drawLine(
                            color = Color(0xFF7FD4FF),
                            start = androidx.compose.ui.geometry.Offset((i - 1) * stepX, y1),
                            end = androidx.compose.ui.geometry.Offset(i * stepX, y2),
                            strokeWidth = 2f,
                        )
                    }
                    res.events.forEach { event ->
                        val x = (event.timestampMs.toFloat() / res.durationMs) * size.width
                        drawLine(
                            color = Color(0xFFFF5252),
                            start = androidx.compose.ui.geometry.Offset(x, 0f),
                            end = androidx.compose.ui.geometry.Offset(x, size.height),
                            strokeWidth = 3f,
                        )
                    }
                }
            }
            res.events.forEach { event -> VideoEventRow(event) }
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = { viewModel.exportDataset() },
                enabled = !running && !exporting,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Als Datensatz exportieren (Frames + Labels)") }
            Text(
                "Erneute Analyse; schreibt JPG-Frames (alle ≈0,33 s) + YOLO-Labels " +
                    "(Klasse 0) aus dem Tracking nach " +
                    "Android/data/de.posentracker.app/files/float-dataset/<Session>. " +
                    "Nicht gefundene Frames erhalten ein leeres Label (Hintergrund) — " +
                    "vor dem Training in CVAT gegenprüfen.",
                style = MaterialTheme.typography.bodySmall,
            )
        }

        val exp = exportInfo
        if (exp != null) {
            Spacer(Modifier.height(8.dp))
            Text(exp, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun VideoEventRow(event: BiteSignal) {
    Text(
        "${event.type.labelDe} · t=${event.timestampMs} ms · Score ${"%.2f".format(event.confidence)}",
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.padding(vertical = 2.dp),
    )
}
