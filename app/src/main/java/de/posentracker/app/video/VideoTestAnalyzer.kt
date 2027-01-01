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

/** Calibration box in normalized video-frame coordinates (0..1). */
data class VideoCalibration(val cx: Float, val cy: Float, val w: Float, val h: Float)

/** Result of a local video analysis run. */
data class VideoTestResult(
    val events: List<BiteSignal>,
    /** Full height trace for the event curve (video time). */
    val trace: List<TracePoint>,
    val durationMs: Long,
    val framesAnalyzed: Int,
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
            val events = mutableListOf<BiteSignal>()
            val trace = mutableListOf<TracePoint>()
            var frames = 0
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
                frames++
                onProgress((t.toFloat() / durationMs).coerceIn(0f, 1f))
                bitmap.recycle()
                t += stepMs
            }
            VideoTestResult(events, trace, durationMs, frames)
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
}
