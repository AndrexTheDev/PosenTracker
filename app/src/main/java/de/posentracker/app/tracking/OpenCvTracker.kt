package de.posentracker.app.tracking

import android.content.Context
import org.opencv.android.OpenCVLoader
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Rect
import org.opencv.dnn.Dnn
import org.opencv.imgproc.Imgproc
import org.opencv.video.TrackerNano
import org.opencv.video.TrackerNano_Params
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Tracker backends selectable in settings. The pure string mapping lives
 * here so it stays JVM-testable without OpenCV on the classpath.
 */
enum class TrackerBackend(val settingValue: String) {
    TEMPLATE("template"),
    NANO("nano"),
    ;

    companion object {
        fun fromSetting(value: String?): TrackerBackend =
            entries.firstOrNull { it.settingValue == value } ?: TEMPLATE
    }
}

/**
 * Creates the configured [FloatTracker]. The Nano backend needs OpenCV and
 * the bundled ONNX models; any failure falls back to the dependency-free
 * [TemplateKalmanTracker] so tracking never hard-fails.
 */
object TrackerFactory {

    const val MODEL_DIR = "nanotrack"
    const val BACKBONE_ASSET = "nanotrack_backbone_sim.onnx"
    const val HEAD_ASSET = "nanotrack_head_sim.onnx"

    fun create(context: Context, backend: TrackerBackend): FloatTracker {
        if (backend != TrackerBackend.NANO) return TemplateKalmanTracker()
        return runCatching {
            check(OpenCVLoader.initLocal()) { "OpenCV initLocal failed" }
            val backbone = copyModelAsset(context, BACKBONE_ASSET)
            val head = copyModelAsset(context, HEAD_ASSET)
            OpenCvNanoTracker(backbone.absolutePath, head.absolutePath)
        }.getOrDefault(TemplateKalmanTracker())
    }

    private fun copyModelAsset(context: Context, assetName: String): File {
        val dir = File(context.cacheDir, MODEL_DIR).apply { mkdirs() }
        val out = File(dir, assetName)
        if (!out.exists() || out.length() == 0L) {
            context.assets.open("$MODEL_DIR/$assetName").use { input ->
                out.outputStream().use { output -> input.copyTo(output) }
            }
        }
        return out
    }
}

/**
 * OpenCV TrackerNano (Siamese CNN via OpenCV DNN; models: NanoTrack v2,
 * Apache-2.0, SiamTrackers — see docs/LICENSE-BOM.md) behind [FloatTracker].
 *
 * Updates run on an ROI crop around the last position (the gray->BGR
 * conversion only touches the crop) to stay inside the analysis budget.
 * Any OpenCV failure degrades to `found=false`.
 */
class OpenCvNanoTracker(backbonePath: String, headPath: String) : FloatTracker {

    // OpenCV 4.12 Java bindings expose Params via accessors (no public fields).
    private val params = TrackerNano_Params().apply {
        set_backbone(backbonePath)
        set_neckhead(headPath)
        set_backend(Dnn.DNN_BACKEND_OPENCV)
        set_target(Dnn.DNN_TARGET_CPU)
    }

    private var tracker: TrackerNano? = null
    private var lastRect = Rect(0, 0, 1, 1)
    private var initialized = false

    override val isInitialized: Boolean get() = initialized

    override fun init(frame: GrayFrame, cx: Float, cy: Float, w: Float, h: Float) {
        val rect = rectAround(frame, cx, cy, w, h)
        val bgr = frame.toBgrMat()
        try {
            val t = tracker ?: TrackerNano.create(params).also { tracker = it }
            initialized = runCatching {
                t.init(bgr, rect)
                true
            }.getOrDefault(false)
            if (initialized) lastRect = rect
        } finally {
            bgr.release()
        }
    }

    override fun update(frame: GrayFrame): TrackResult {
        val t = tracker
        if (t == null || !initialized) return lostResult(0f)
        val crop = expandRect(lastRect, CROP_FACTOR, frame.width, frame.height)
        val grayMat = frame.toGrayMat()
        val cropGray = grayMat.submat(crop)
        val cropBgr = Mat()
        try {
            Imgproc.cvtColor(cropGray, cropBgr, Imgproc.COLOR_GRAY2BGR)
            val local = Rect(
                lastRect.x - crop.x,
                lastRect.y - crop.y,
                lastRect.width,
                lastRect.height,
            )
            val ok = runCatching { t.update(cropBgr, local) }.getOrDefault(false)
            val score = runCatching { t.getTrackingScore() }.getOrDefault(0f)
            if (ok && score >= MIN_SCORE) {
                val global = Rect(
                    local.x + crop.x,
                    local.y + crop.y,
                    local.width,
                    local.height,
                )
                lastRect = global
                return TrackResult(
                    x = global.x + global.width / 2f,
                    y = global.y + global.height / 2f,
                    width = global.width.toFloat(),
                    height = global.height.toFloat(),
                    confidence = score.coerceIn(0f, 1f),
                    found = true,
                )
            }
            return lostResult(score)
        } finally {
            cropBgr.release()
            cropGray.release()
            grayMat.release()
        }
    }

    override fun reset() {
        tracker = null
        initialized = false
        lastRect = Rect(0, 0, 1, 1)
    }

    private fun lostResult(score: Float) = TrackResult(
        x = lastRect.x + lastRect.width / 2f,
        y = lastRect.y + lastRect.height / 2f,
        width = lastRect.width.toFloat(),
        height = lastRect.height.toFloat(),
        confidence = score.coerceIn(0f, 1f),
        found = false,
    )

    private fun rectAround(frame: GrayFrame, cx: Float, cy: Float, w: Float, h: Float): Rect {
        val width = max(1, w.roundToInt())
        val height = max(1, h.roundToInt())
        val x = (cx - width / 2f).roundToInt().coerceIn(0, max(0, frame.width - width))
        val y = (cy - height / 2f).roundToInt().coerceIn(0, max(0, frame.height - height))
        return Rect(x, y, min(width, frame.width), min(height, frame.height))
    }

    private fun expandRect(r: Rect, factor: Float, frameW: Int, frameH: Int): Rect {
        val w = max(1, (r.width * factor).roundToInt())
        val h = max(1, (r.height * factor).roundToInt())
        val cx = r.x + r.width / 2
        val cy = r.y + r.height / 2
        val x = (cx - w / 2).coerceIn(0, max(0, frameW - w))
        val y = (cy - h / 2).coerceIn(0, max(0, frameH - h))
        return Rect(x, y, min(w, frameW), min(h, frameH))
    }

    private fun GrayFrame.toGrayMat(): Mat {
        val needed = width * height
        val bytes = if (data.size == needed) data else data.copyOf(needed)
        val m = Mat(height, width, CvType.CV_8UC1)
        m.put(0, 0, bytes)
        return m
    }

    private fun GrayFrame.toBgrMat(): Mat {
        val gray = toGrayMat()
        val bgr = Mat()
        try {
            Imgproc.cvtColor(gray, bgr, Imgproc.COLOR_GRAY2BGR)
            return bgr
        } finally {
            gray.release()
        }
    }

    private companion object {
        const val CROP_FACTOR = 3f
        const val MIN_SCORE = 0.35f
    }
}
