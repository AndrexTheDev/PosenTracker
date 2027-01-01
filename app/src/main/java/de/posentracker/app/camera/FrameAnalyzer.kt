package de.posentracker.app.camera

import android.os.SystemClock
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import de.posentracker.app.tracking.BiteSignal
import de.posentracker.app.tracking.CoordinateTransforms
import de.posentracker.app.tracking.FloatTracker
import de.posentracker.app.tracking.GrayFrame
import de.posentracker.app.tracking.BiteSignalProcessor
import de.posentracker.app.tracking.SignalSample
import de.posentracker.app.tracking.TrackResult
import de.posentracker.app.tracking.FloatDetector
import de.posentracker.app.tracking.NoOpDetector
import de.posentracker.app.tracking.RelockPolicy
import java.nio.ByteBuffer

/** UI-facing tracking state (sensor space + rotation for overlay mapping). */
data class TrackUiState(
    val result: TrackResult,
    val rotationDegrees: Int,
    val frameWidth: Int,
    val frameHeight: Int,
    val baselineY: Float?,
    val waveAmplitudePx: Float,
)

/**
 * CameraX [ImageAnalysis.Analyzer] for the live pipeline.
 *
 * - Reads the Y (luma) plane of YUV_420_888 directly — no YUV->RGB
 *   conversion on the CPU (that costs 8-15 ms/frame on mid-range CPUs).
 * - Reuses one preallocated [ByteArray] for the whole session
 *   (zero-allocation hot path; reallocated once if the frame size changes).
 * - Honors rowStride/pixelStride; orientation is handled via
 *   [ImageProxy.rotationDegrees] coordinate transform, never by rotating
 *   pixels on the CPU.
 * - [frameSkip] implements thermal throttling (1 = every 2nd frame, ...).
 */
class FrameAnalyzer(
    private val tracker: FloatTracker,
    /** Swappable so sensitivity presets can change without rebinding. */
    @Volatile var processor: BiteSignalProcessor,
    private val onEvent: (BiteSignal) -> Unit,
    private val onTrack: (TrackUiState) -> Unit,
    /** Optional re-lock detector (default: none — see RelockPolicy). */
    private val detector: FloatDetector = NoOpDetector(),
) : ImageAnalysis.Analyzer {

    @Volatile
    var frameSkip: Int = 0

    /**
     * When set, the next analyzed frame is copied and delivered here
     * (used for tap calibration). Completed exactly once, then cleared.
     */
    @Volatile
    var captureNextFrame: kotlinx.coroutines.CompletableDeferred<GrayFrame>? = null

    private var frameCounter = 0L
    private var buffer: ByteArray? = null
    private var lastShakeShiftY = 0f
    private var consecutiveLostFrames = 0
    private var lastDetectorRunMs = 0L

    override fun analyze(image: ImageProxy) {
        try {
            frameCounter++
            if (frameSkip > 0 && frameCounter % (frameSkip + 1L) != 0L) return

            val w = image.width
            val h = image.height
            val buf = ensureBuffer(w, h)
            extractY(image.planes[0], buf, w, h)

            // Calibration capture must run even before the tracker is
            // initialized (the user taps to initialize it).
            val capture = captureNextFrame
            if (capture != null) {
                captureNextFrame = null
                capture.complete(GrayFrame(w, h, buf.copyOf()))
            }
            if (!tracker.isInitialized) return

            val frame = GrayFrame(w, h, buf)

            val result = tracker.update(frame)
            if (result.found) {
                consecutiveLostFrames = 0
            } else {
                consecutiveLostFrames++
                maybeRelock(frame)
            }
            val displayY = CoordinateTransforms.toDisplayY(
                result.x, result.y, w, h, image.imageInfo.rotationDegrees
            )

            // Heuristic global-shake compensation: an implausible tracker
            // jump is treated as camera shake and subtracted from the signal.
            val shakeShiftY = if (result.found) {
                val jump = displayY - (processor.smoothedY ?: displayY)
                if (kotlin.math.abs(jump) > 18f) jump else 0f
            } else {
                0f
            }
            lastShakeShiftY = shakeShiftY

            val sample = SignalSample(
                timestampMs = SystemClock.elapsedRealtime(),
                y = if (result.found) displayY else null,
                confidence = result.confidence,
                found = result.found,
                globalShiftY = lastShakeShiftY,
            )
            val signal = processor.onSample(sample)
            if (signal != null) onEvent(signal)

            onTrack(
                TrackUiState(
                    result = result,
                    rotationDegrees = image.imageInfo.rotationDegrees,
                    frameWidth = w,
                    frameHeight = h,
                    baselineY = processor.baselineY,
                    waveAmplitudePx = processor.waveAmplitudePx,
                )
            )
        } finally {
            image.close()
        }
    }

    private fun ensureBuffer(w: Int, h: Int): ByteArray {
        var buf = buffer
        if (buf == null || buf.size < w * h) {
            buf = ByteArray(w * h)
            buffer = buf
        }
        return buf
    }

    private fun extractY(plane: ImageProxy.PlaneProxy, out: ByteArray, w: Int, h: Int) {
        val src: ByteBuffer = plane.buffer
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        if (pixelStride == 1 && rowStride == w) {
            src.get(out, 0, w * h)
            return
        }
        if (pixelStride == 1) {
            val dup = src.duplicate()
            for (y in 0 until h) {
                dup.position(y * rowStride)
                dup.get(out, y * w, w)
            }
            return
        }
        // Rare slow path: interleaved pixels.
        val dup = src.duplicate()
        for (y in 0 until h) {
            val rowBase = y * rowStride
            for (x in 0 until w) {
                dup.position(rowBase + x * pixelStride)
                out[y * w + x] = dup.get()
            }
        }
    }
    /**
     * Phase-2 re-lock (experimental): after several lost frames, ask the
     * detector for a fresh hypothesis — at most every [RELOCK_INTERVAL_MS]
     * (a DNN pass is far above the per-frame budget) — and re-init the
     * tracker on a strong detection. Inert while the detector is NoOp
     * (no float model bundled yet), so default behavior is unchanged.
     */
    private fun maybeRelock(frame: GrayFrame) {
        if (detector is NoOpDetector) return
        val now = SystemClock.uptimeMillis()
        if (now - lastDetectorRunMs < RELOCK_INTERVAL_MS) return
        lastDetectorRunMs = now
        val best = RelockPolicy.bestDetection(consecutiveLostFrames, detector.detect(frame))
            ?: return
        tracker.init(frame, best.x, best.y, best.w, best.h)
        consecutiveLostFrames = 0
    }

    private companion object {
        const val RELOCK_INTERVAL_MS = 500L
    }
}
