package de.posentracker.app.tracking

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Grayscale analysis frame. [data] is row-major, `width * height` bytes.
 *
 * NOTE: live frames share a reused buffer (zero-allocation hot path) — the
 * tracker must copy what it needs (template) and never retain the frame.
 */
data class GrayFrame(val width: Int, val height: Int, val data: ByteArray) {
    fun pixel(x: Int, y: Int): Int = data[y * width + x].toInt() and 0xFF

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is GrayFrame) return false
        return width == other.width && height == other.height && data.contentEquals(other.data)
    }

    override fun hashCode(): Int {
        var result = width
        result = 31 * result + height
        result = 31 * result + data.contentHashCode()
        return result
    }
}

/** Result of one tracker update. Coordinates are in sensor space. */
data class TrackResult(
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
    /** Normalized cross-correlation score in [0,1]. */
    val confidence: Float,
    val found: Boolean,
)

/**
 * Real-time float tracker.
 *
 * Production swap-in point: OpenCV 4.10+ `TrackerVit` (VitTrack) or
 * `TrackerNano` (both Apache-2.0, ONNX) implement this same interface —
 * see docs/ARCHITECTURE.md. The default [TemplateKalmanTracker] below is a
 * dependency-free NCC template matcher with an alpha-beta (Kalman-lite)
 * motion model, so the app runs with zero native libraries.
 */
interface FloatTracker {
    fun init(frame: GrayFrame, cx: Float, cy: Float, w: Float, h: Float)
    fun update(frame: GrayFrame): TrackResult
    fun reset()
    val isInitialized: Boolean
}

/**
 * NCC template matching + alpha-beta motion prediction with motion bounds.
 *
 * - Search window follows the predicted position (velocity-aware), so the
 *   float is re-acquired after brief wave occlusion.
 * - Template adapts slowly (EMA) only on high-confidence frames, which
 *   tracks changing light without drifting onto glare.
 * - Velocity is clamped (motion bounds) to reject impossible jumps.
 */
class TemplateKalmanTracker(
    private val searchRadiusPx: Int = 28,
    private val minConfidence: Float = 0.55f,
    private val maxVelocityPxPerFrame: Float = 12f,
) : FloatTracker {

    private var template: FloatArray? = null
    private var templateW = 0
    private var templateH = 0
    private var templateMean = 0f
    private var templateStd = 1f

    /** True when the captured template is (near-)uniform, e.g. a plain-colored float. */
    private var templateFlat = false

    /** Mean intensity of a flat template (for SSD-style scoring in [ncc]). */
    private var templateRawMean = 0f

    private var px = 0f
    private var py = 0f
    private var vx = 0f
    private var vy = 0f
    private var boxW = 0f
    private var boxH = 0f

    override val isInitialized: Boolean get() = template != null

    override fun init(frame: GrayFrame, cx: Float, cy: Float, w: Float, h: Float) {
        boxW = w.coerceIn(8f, frame.width.toFloat())
        boxH = h.coerceIn(8f, frame.height.toFloat())
        templateW = boxW.toInt()
        templateH = boxH.toInt()
        val x0 = (cx - boxW / 2f).toInt().coerceIn(0, frame.width - templateW)
        val y0 = (cy - boxH / 2f).toInt().coerceIn(0, frame.height - templateH)
        template = extractTemplate(frame, x0, y0)
        normalizeTemplate()
        px = cx
        py = cy
        vx = 0f
        vy = 0f
    }

    override fun update(frame: GrayFrame): TrackResult {
        val tpl = template ?: return TrackResult(0f, 0f, 0f, 0f, 0f, false)

        // Predict (constant velocity).
        val predX = px + vx
        val predY = py + vy

        // Coarse-to-fine NCC search around the prediction.
        val best = searchNcc(frame, tpl, predX, predY, searchRadiusPx, step = 2)
        val refined = searchNcc(frame, tpl, best.first, best.second, 3, step = 1)
        val score = refined.third

        if (score < minConfidence) {
            // Keep predicting through short occlusions (waves), report lost.
            px = predX
            py = predY
            return TrackResult(px, py, boxW, boxH, score.coerceAtLeast(0f), false)
        }

        // Alpha-beta update with motion bounds.
        val rx = refined.first - predX
        val ry = refined.second - predY
        val alpha = 0.7f
        val beta = 0.2f
        px = predX + alpha * rx
        py = predY + alpha * ry
        vx = (vx + beta * rx).coerceIn(-maxVelocityPxPerFrame, maxVelocityPxPerFrame)
        vy = (vy + beta * ry).coerceIn(-maxVelocityPxPerFrame, maxVelocityPxPerFrame)

        // Slow template adaptation on confident frames only. Skipped for
        // flat templates (blending raw intensities into the zeroed
        // template would corrupt templateRawMean).
        if (score > 0.8f && !templateFlat) {
            val x0 = (px - boxW / 2f).toInt().coerceIn(0, frame.width - templateW)
            val y0 = (py - boxH / 2f).toInt().coerceIn(0, frame.height - templateH)
            val fresh = extractTemplate(frame, x0, y0)
            for (i in tpl.indices) {
                tpl[i] = tpl[i] * 0.95f + fresh[i] * 0.05f
            }
            normalizeTemplate()
        }

        return TrackResult(px, py, boxW, boxH, score.coerceIn(0f, 1f), true)
    }

    override fun reset() {
        template = null
        vx = 0f
        vy = 0f
    }

    /** Returns (centerX, centerY, nccScore). */
    private fun searchNcc(
        frame: GrayFrame,
        tpl: FloatArray,
        cx: Float,
        cy: Float,
        radius: Int,
        step: Int,
    ): Triple<Float, Float, Float> {
        var bestX = cx
        var bestY = cy
        var bestScore = -1f
        val halfW = templateW / 2
        val halfH = templateH / 2
        var dy = -radius
        while (dy <= radius) {
            var dx = -radius
            while (dx <= radius) {
                val x0 = (cx + dx).toInt() - halfW
                val y0 = (cy + dy).toInt() - halfH
                if (x0 >= 0 && y0 >= 0 && x0 + templateW <= frame.width && y0 + templateH <= frame.height) {
                    val score = ncc(frame, tpl, x0, y0)
                    if (score > bestScore) {
                        bestScore = score
                        bestX = x0 + halfW.toFloat()
                        bestY = y0 + halfH.toFloat()
                    }
                }
                dx += step
            }
            dy += step
        }
        return Triple(bestX, bestY, bestScore)
    }

    /** Normalized cross-correlation of the template at (x0, y0). */
    private fun ncc(frame: GrayFrame, tpl: FloatArray, x0: Int, y0: Int): Float {
        var sum = 0f
        var sumSq = 0f
        var cross = 0f
        var i = 0
        for (ty in 0 until templateH) {
            val rowBase = (y0 + ty) * frame.width + x0
            for (tx in 0 until templateW) {
                val v = frame.data[rowBase + tx].toInt() and 0xFF
                sum += v
                sumSq += v * v
                cross += v * tpl[i]
                i++
            }
        }
        val n = (templateW * templateH).toFloat()
        val mean = sum / n
        val variance = sumSq / n - mean * mean
        if (templateFlat) {
            // Uniform template (plain float): NCC is degenerate (a
            // zero-variance template correlates to 0 everywhere). Score by
            // intensity match instead: MSE against the template mean,
            // mapped to [0,1]. Exact alignment is the unique minimum when
            // sizes match; flat water scores low (mean far off).
            val mse = variance + (mean - templateRawMean) * (mean - templateRawMean)
            return (1f - sqrt(mse) / 255f).coerceIn(0f, 1f)
        }
        if (variance <= 1f) return -1f // flat patch (water / glare) — no signal
        val std = sqrt(variance)
        // tpl is zero-mean / unit-variance, so NCC reduces to:
        return (cross / n - mean * templateMean) / (std * templateStd)
    }

    private fun extractTemplate(frame: GrayFrame, x0: Int, y0: Int): FloatArray {
        val out = FloatArray(templateW * templateH)
        var i = 0
        for (ty in 0 until templateH) {
            val rowBase = (y0 + ty) * frame.width + x0
            for (tx in 0 until templateW) {
                out[i] = (frame.data[rowBase + tx].toInt() and 0xFF).toFloat()
                i++
            }
        }
        return out
    }

    private fun normalizeTemplate() {
        val tpl = template ?: return
        var sum = 0f
        for (v in tpl) sum += v
        val mean = sum / tpl.size
        var sumSq = 0f
        for (v in tpl) sumSq += (v - mean) * (v - mean)
        val rawStd = sqrt(sumSq / tpl.size)
        templateFlat = rawStd < 1e-3f
        templateRawMean = mean
        val std = if (rawStd < 1e-3f) 1f else rawStd
        for (i in tpl.indices) tpl[i] = (tpl[i] - mean) / std
        templateMean = 0f
        templateStd = 1f
    }

    /** Current velocity magnitude (px/frame) — used for shake estimation. */
    fun velocityMagnitude(): Float = sqrt(vx * vx + vy * vy)

    /** True when the tracker moved implausibly fast (camera shake indicator). */
    fun isShaking(): Boolean = abs(vx) + abs(vy) > maxVelocityPxPerFrame * 1.5f
}
