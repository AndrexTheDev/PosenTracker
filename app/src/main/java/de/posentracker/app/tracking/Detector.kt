package de.posentracker.app.tracking

/** One detector hypothesis (sensor space). */
data class Detection(
    val x: Float,
    val y: Float,
    val w: Float,
    val h: Float,
    val score: Float,
)

/**
 * Optional auto-find / re-lock detector.
 *
 * Commercial-safe options (all Apache-2.0): YOLOX-Nano/Tiny, NanoDet-Plus,
 * PicoDet, RTMDet, RT-DETR, D-FINE — run via LiteRT / Google AI Edge.
 * Ultralytics YOLOv8/v11 are AGPL-3.0 and MUST NOT be bundled (see
 * docs/LICENSE-BOM.md).
 *
 * The default [NoOpDetector] disables auto-find; the user taps the float
 * to calibrate (with magnifier overlay). Drop a LiteRT implementation in
 * behind this interface without touching the rest of the pipeline.
 */
interface FloatDetector {
    fun detect(frame: GrayFrame): List<Detection>
}

class NoOpDetector : FloatDetector {
    override fun detect(frame: GrayFrame): List<Detection> = emptyList()
}
