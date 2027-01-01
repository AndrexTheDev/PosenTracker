package de.posentracker.app.tracking

import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/**
 * Detector backends selectable in settings. The pure string mapping lives
 * here so it stays JVM-testable without OpenCV on the classpath
 * (same pattern as [TrackerBackend]).
 */
enum class DetectorBackend(val settingValue: String) {
    NONE("none"),
    NANODET("nanodet"),
    ;

    companion object {
        fun fromSetting(value: String?): DetectorBackend =
            entries.firstOrNull { it.settingValue == value } ?: NONE
    }
}

/**
 * Pure decoding of the NanoDet-Plus ONNX output for our 1-class float model.
 *
 * Format verified against upstream RangiLyu/nanodet (Apache-2.0):
 * `NanoDetPlusHead._forward_onnx` concatenates all FPN levels into one
 * tensor `[1, totalAnchors, numClasses + 4*(regMax+1)]`; the class scores
 * already carry a sigmoid in the graph. Per anchor: 1 class score followed
 * by 4×(regMax+1) regression logits (left/top/right/bottom discrete
 * distance distributions). Decoding mirrors `get_bboxes`:
 * Integral/softmax distances × stride around the anchor-center prior
 * `(col*stride, row*stride)`, clamp to the 416×416 input, then class-wise
 * NMS (here: single class). Anchors are ordered level by level
 * (strides 8/16/32/64), row-major within each level — exactly the export
 * flattening order. Boxes are mapped to frame pixels proportionally
 * (training used `keep_ratio: false`, i.e. a plain stretch to 416²).
 */
object NanoDetDecode {

    const val INPUT_SIZE = 416
    const val REG_MAX = 7

    val STRIDES = intArrayOf(8, 16, 32, 64)

    class Params(
        val inputSize: Int = INPUT_SIZE,
        val strides: IntArray = STRIDES,
        val regMax: Int = REG_MAX,
        /** Upstream NMS score threshold is 0.05; we keep only plausible hypotheses. */
        val scoreThreshold: Float = 0.35f,
        val iouThreshold: Float = 0.6f,
        val maxDetections: Int = 20,
    )

    fun expectedAnchors(params: Params = Params()): Int =
        params.strides.sumOf { stride ->
            val f = ceilDiv(params.inputSize, stride)
            f * f
        }

    /** Total float count of the exported tensor for the given params. */
    fun expectedOutputLength(params: Params = Params()): Int =
        expectedAnchors(params) * rowLength(params)

    private fun rowLength(params: Params): Int = 1 + 4 * (params.regMax + 1)

    /**
     * Decode one exported output tensor into [Detection] boxes in frame
     * pixel coordinates (center x/y + w/h, like [TrackResult]).
     * Returns an empty list for malformed/short tensors instead of throwing.
     */
    fun decode(
        output: FloatArray,
        frameW: Int,
        frameH: Int,
        params: Params = Params(),
    ): List<Detection> {
        if (frameW <= 0 || frameH <= 0) return emptyList()
        val bins = params.regMax + 1
        val rowLen = rowLength(params)
        if (output.size < expectedAnchors(params) * rowLen) return emptyList()

        val scaleX = frameW.toFloat() / params.inputSize
        val scaleY = frameH.toFloat() / params.inputSize
        val limit = params.inputSize.toFloat()
        val candidates = mutableListOf<Detection>()

        var anchor = 0
        for (stride in params.strides) {
            val f = ceilDiv(params.inputSize, stride)
            for (row in 0 until f) {
                for (col in 0 until f) {
                    val base = anchor * rowLen
                    anchor++
                    val score = output[base]
                    // `>=` also rejects NaN scores.
                    if (!(score >= params.scoreThreshold)) continue
                    val cx = col * stride.toFloat()
                    val cy = row * stride.toFloat()
                    val left = distance(output, base + 1, bins) * stride
                    val top = distance(output, base + 1 + bins, bins) * stride
                    val right = distance(output, base + 1 + 2 * bins, bins) * stride
                    val bottom = distance(output, base + 1 + 3 * bins, bins) * stride
                    val x1 = (cx - left).coerceIn(0f, limit)
                    val y1 = (cy - top).coerceIn(0f, limit)
                    val x2 = (cx + right).coerceIn(0f, limit)
                    val y2 = (cy + bottom).coerceIn(0f, limit)
                    if (x2 <= x1 || y2 <= y1) continue
                    candidates += Detection(
                        x = (x1 + x2) / 2f * scaleX,
                        y = (y1 + y2) / 2f * scaleY,
                        w = (x2 - x1) * scaleX,
                        h = (y2 - y1) * scaleY,
                        score = score.coerceIn(0f, 1f),
                    )
                }
            }
        }
        return nms(candidates, params.iouThreshold, params.maxDetections)
    }

    /** Softmax-weighted bin index (upstream `Integral` layer), stable. */
    private fun distance(output: FloatArray, offset: Int, bins: Int): Float {
        var maxLogit = Float.NEGATIVE_INFINITY
        for (i in 0 until bins) {
            val v = output[offset + i]
            if (v > maxLogit) maxLogit = v
        }
        var sum = 0f
        var weighted = 0f
        for (i in 0 until bins) {
            val e = exp((output[offset + i] - maxLogit).toDouble()).toFloat()
            sum += e
            weighted += e * i
        }
        return if (sum > 0f) weighted / sum else 0f
    }

    /** Greedy NMS by descending score (single class). */
    fun nms(dets: List<Detection>, iouThreshold: Float, maxDetections: Int): List<Detection> {
        val sorted = dets.sortedByDescending { it.score }
        val kept = mutableListOf<Detection>()
        for (d in sorted) {
            if (kept.size >= maxDetections) break
            if (kept.none { iou(it, d) > iouThreshold }) kept += d
        }
        return kept
    }

    fun iou(a: Detection, b: Detection): Float {
        val ax1 = a.x - a.w / 2f
        val ay1 = a.y - a.h / 2f
        val ax2 = a.x + a.w / 2f
        val ay2 = a.y + a.h / 2f
        val bx1 = b.x - b.w / 2f
        val by1 = b.y - b.h / 2f
        val bx2 = b.x + b.w / 2f
        val by2 = b.y + b.h / 2f
        val iw = max(0f, min(ax2, bx2) - max(ax1, bx1))
        val ih = max(0f, min(ay2, by2) - max(ay1, by1))
        val inter = iw * ih
        val union = a.w * a.h + b.w * b.h - inter
        return if (union > 0f) inter / union else 0f
    }

    private fun ceilDiv(a: Int, b: Int): Int = (a + b - 1) / b
}

/**
 * Re-lock policy for the live pipeline: only after the tracker has lost
 * the float for a few consecutive frames may the detector propose a new
 * box, and only strong hypotheses are accepted (the user-tapped
 * calibration stays the trust anchor). Pure function — unit-tested.
 */
object RelockPolicy {
    const val MIN_LOST_FRAMES = 3
    const val MIN_SCORE = 0.5f

    fun bestDetection(consecutiveLostFrames: Int, detections: List<Detection>): Detection? {
        if (consecutiveLostFrames < MIN_LOST_FRAMES) return null
        return detections.filter { it.score >= MIN_SCORE }.maxByOrNull { it.score }
    }
}
