package de.posentracker.app.video

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import de.posentracker.app.PosenTrackerApp
import de.posentracker.app.tracking.BiteSignal
import de.posentracker.app.tracking.BiteSignalProcessor
import de.posentracker.app.tracking.GrayFrame
import de.posentracker.app.tracking.SensitivityPreset
import de.posentracker.app.tracking.SignalSample
import de.posentracker.app.tracking.TrackerBackend
import de.posentracker.app.tracking.TrackerFactory
import de.posentracker.app.tracking.TracePoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/** Calibration box in normalized video-frame coordinates (0..1). */
data class VideoCalibration(val cx: Float, val cy: Float, val w: Float, val h: Float)

/** Result of a local video analysis run. */
data class VideoTestResult(
    val events: List<BiteSignal>,
    /** Full height trace for the event curve (video time). */
    val trace: List<TracePoint>,
    val durationMs: Long,
    val framesAnalyzed: Int,
    /** Dataset-export counters (0 unless exportDir was given). */
    val exportedFrames: Int = 0,
    val labeledFrames: Int = 0,
    val backgroundFrames: Int = 0,
)

/**
 * "Mit Video testen" mode (QA + user trust feature, analogous to BobberCue):
 * reuses the exact same tracker pipeline (per setting: template or
 * OpenCV Nano, see TrackerFactory) + [BiteSignalProcessor]
 * pipeline on a local video file. No copies are stored; analysis is fully
 * offline.
 *
 * Frames are extracted with [MediaMetadataRetriever] every [stepMs] and
 * converted to grayscale. This path allocates per frame (offline analysis,
 * not the live hot path) — the live pipeline stays zero-allocation.
 */
class VideoTestAnalyzer(private val context: Context) {

    suspend fun analyze(
        uri: Uri,
        calibration: VideoCalibration,
        preset: SensitivityPreset,
        stepMs: Long = 66,
        /** When set, also export sampled frames + YOLO labels into this dir. */
        exportDir: File? = null,
        exportStepMs: Long = 334,
        onProgress: (Float) -> Unit = {},
    ): VideoTestResult = withContext(Dispatchers.Default) {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            val durationMs = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_DURATION
            )?.toLongOrNull() ?: 0L
            if (durationMs <= 0) return@withContext VideoTestResult(emptyList(), emptyList(), 0, 0)

            val app = context.applicationContext as? PosenTrackerApp
            val backend = TrackerBackend.fromSetting(
                app?.settingsRepository?.currentSettings?.trackerBackend
            )
            val tracker = TrackerFactory.create(context, backend)
            val processor = BiteSignalProcessor(preset)
            exportDir?.mkdirs()
            val events = mutableListOf<BiteSignal>()
            val trace = mutableListOf<TracePoint>()
            var frames = 0
            var exportedFrames = 0
            var labeledFrames = 0
            var backgroundFrames = 0
            var nextExportMs = 0L
            var initialized = false

            var t = 0L
            while (t <= durationMs) {
                val bitmap = retriever.getFrameAtTime(
                    t * 1000,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                )
                if (bitmap == null) {
                    t += stepMs
                    continue
                }
                val gray = bitmap.toGrayFrame()
                if (!initialized) {
                    tracker.init(
                        gray,
                        calibration.cx * gray.width,
                        calibration.cy * gray.height,
                        calibration.w * gray.width,
                        calibration.h * gray.height,
                    )
                    initialized = true
                }
                val result = tracker.update(gray)
                // Video frames are already display-oriented: y is world-vertical.
                val sample = SignalSample(
                    timestampMs = t,
                    y = if (result.found) result.y else null,
                    confidence = result.confidence,
                    found = result.found,
                )
                processor.onSample(sample)?.let { events += it }
                processor.smoothedY?.let { trace += TracePoint(t, it) }
                if (exportDir != null && DatasetLabels.isExportFrame(t, nextExportMs)) {
                    exportedFrames++
                    if (writeExportFrame(bitmap, result, exportDir, exportedFrames)) {
                        labeledFrames++
                    } else {
                        backgroundFrames++
                    }
                    nextExportMs = t + exportStepMs
                }
                frames++
                onProgress((t.toFloat() / durationMs).coerceIn(0f, 1f))
                bitmap.recycle()
                t += stepMs
            }
            if (exportDir != null) {
                writeSessionJson(
                    exportDir, durationMs, frames, exportedFrames, labeledFrames,
                    backgroundFrames, exportStepMs, stepMs, calibration, backend, preset,
                )
            }
            VideoTestResult(
                events = events,
                trace = trace,
                durationMs = durationMs,
                framesAnalyzed = frames,
                exportedFrames = exportedFrames,
                labeledFrames = labeledFrames,
                backgroundFrames = backgroundFrames,
            )
        } finally {
            retriever.release()
        }
    }

    private fun Bitmap.toGrayFrame(): GrayFrame {
        val w = width
        val h = height
        val pixels = IntArray(w * h)
        getPixels(pixels, 0, w, 0, 0, w, h)
        val data = ByteArray(w * h)
        for (i in pixels.indices) {
            val p = pixels[i]
            // ITU-R BT.601 luma.
            data[i] = (0.299f * ((p shr 16) and 0xFF) +
                0.587f * ((p shr 8) and 0xFF) +
                0.114f * (p and 0xFF)).toInt().toByte()
        }
        return GrayFrame(w, h, data)
    }

    /**
     * Writes one exported frame: JPEG + YOLO label from the tracked box.
     * Frames where the tracker lost the float get an empty label
     * (background candidate — must be reviewed before training).
     * Returns true when a label line was written.
     */
    private fun writeExportFrame(
        bitmap: Bitmap,
        result: de.posentracker.app.tracking.TrackResult,
        dir: File,
        index: Int,
    ): Boolean {
        val stem = String.format(java.util.Locale.US, "img_%06d", index)
        FileOutputStream(File(dir, "$stem.jpg")).use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)
        }
        val line = if (result.found) {
            DatasetLabels.yoloLineFor(
                result.x, result.y, result.width, result.height,
                bitmap.width, bitmap.height,
            )
        } else {
            ""
        }
        File(dir, "$stem.txt").writeText(if (line.isEmpty()) "" else line + "\n")
        return line.isNotEmpty()
    }

    /** Provenance sidecar for the exported session (see DETECTOR-DATASET.md). */
    private fun writeSessionJson(
        dir: File,
        durationMs: Long,
        framesAnalyzed: Int,
        exported: Int,
        labeled: Int,
        background: Int,
        exportStepMs: Long,
        stepMs: Long,
        calibration: VideoCalibration,
        backend: TrackerBackend,
        preset: SensitivityPreset,
    ) {
        fun f(v: Float): String = String.format(java.util.Locale.US, "%.4f", v)
        val json = buildString {
            append("{\n")
            append("  \"format\": \"yolo_txt v1 (class 0 = float)\",\n")
            append("  \"durationMs\": $durationMs,\n")
            append("  \"framesAnalyzed\": $framesAnalyzed,\n")
            append("  \"exportedFrames\": $exported,\n")
            append("  \"labeledFrames\": $labeled,\n")
            append("  \"backgroundFrames\": $background,\n")
            append("  \"exportStepMs\": $exportStepMs,\n")
            append("  \"analysisStepMs\": $stepMs,\n")
            append("  \"trackerBackend\": \"${backend.name}\",\n")
            append("  \"preset\": \"${preset.name}\",\n")
            append("  \"calibration\": {")
            append("\"cx\": ${f(calibration.cx)}, ")
            append("\"cy\": ${f(calibration.cy)}, ")
            append("\"w\": ${f(calibration.w)}, ")
            append("\"h\": ${f(calibration.h)}}\n")
            append("}\n")
        }
        File(dir, "session.json").writeText(json)
    }
}
