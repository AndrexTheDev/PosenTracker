package de.posentracker.app.video

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Pure helpers for the video-test dataset export (Phase 2 bootstrap,
 * see docs/DETECTOR-DATASET.md): turn a tracked box (pixel center + size)
 * into a normalized YOLO label line for class 0 ("float") that
 * `ml/float-detector/prepare_dataset.py` can ingest directly.
 *
 * No Android types here — everything is JVM-unit-testable.
 */
object DatasetLabels {

    /** Normalized box (center + size in fractions of frame width/height). */
    data class NormalizedBox(val cx: Float, val cy: Float, val w: Float, val h: Float)

    /**
     * Clamp a pixel box into the frame and normalize. Returns null when the
     * box is degenerate or lies entirely outside the frame (caller treats
     * that as a background frame).
     */
    fun normalize(
        cxPx: Float,
        cyPx: Float,
        wPx: Float,
        hPx: Float,
        frameW: Int,
        frameH: Int,
    ): NormalizedBox? {
        if (frameW <= 0 || frameH <= 0 || wPx <= 0f || hPx <= 0f) return null
        val x0 = ((cxPx - wPx / 2f) / frameW).coerceIn(0f, 1f)
        val x1 = ((cxPx + wPx / 2f) / frameW).coerceIn(0f, 1f)
        val y0 = ((cyPx - hPx / 2f) / frameH).coerceIn(0f, 1f)
        val y1 = ((cyPx + hPx / 2f) / frameH).coerceIn(0f, 1f)
        val w = x1 - x0
        val h = y1 - y0
        if (w <= 0f || h <= 0f) return null
        return NormalizedBox(cx = (x0 + x1) / 2f, cy = (y0 + y1) / 2f, w = w, h = h)
    }

    /** YOLO line "0 cx cy w h" (6 decimals), or "" for a background frame. */
    fun yoloLine(box: NormalizedBox?): String {
        if (box == null) return ""
        return String.format(
            Locale.US, "0 %.6f %.6f %.6f %.6f", box.cx, box.cy, box.w, box.h,
        )
    }

    /** Convenience: pixel box -> YOLO line ("" when the box is unusable). */
    fun yoloLineFor(
        cxPx: Float,
        cyPx: Float,
        wPx: Float,
        hPx: Float,
        frameW: Int,
        frameH: Int,
    ): String = yoloLine(normalize(cxPx, cyPx, wPx, hPx, frameW, frameH))

    /** Export cadence: export the frame at/after the next scheduled time. */
    fun isExportFrame(tMs: Long, nextExportMs: Long): Boolean = tMs >= nextExportMs

    /** Session directory name (UTC, sortable): "20261231_221500". */
    fun sessionDirName(epochMs: Long): String {
        val fmt = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone("UTC")
        return fmt.format(Date(epochMs))
    }
}
