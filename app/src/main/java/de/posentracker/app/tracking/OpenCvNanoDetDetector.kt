package de.posentracker.app.tracking

import android.content.Context
import org.opencv.android.OpenCVLoader
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.dnn.Dnn
import org.opencv.dnn.Net
import org.opencv.imgproc.Imgproc
import java.io.File

/**
 * Creates the configured [FloatDetector]. The NanoDet backend needs OpenCV
 * DNN and the bundled float ONNX model (`assets/nanodet/float_det.onnx`,
 * Phase-2 training — see docs/DETECTOR-DATASET.md). Until a trained model
 * is shipped the asset is absent and this factory silently returns the
 * [NoOpDetector], so the setting is safe to offer already. Any failure
 * falls back likewise — detection must never break tracking.
 */
object DetectorFactory {

    const val MODEL_DIR = "nanodet"
    const val MODEL_ASSET = "float_det.onnx"

    fun create(context: Context, backend: DetectorBackend): FloatDetector {
        if (backend != DetectorBackend.NANODET) return NoOpDetector()
        return runCatching {
            check(OpenCVLoader.initLocal()) { "OpenCV initLocal failed" }
            val model = copyModelAsset(context, MODEL_ASSET)
            OpenCvNanoDetDetector(model.absolutePath)
        }.getOrDefault(NoOpDetector())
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
 * NanoDet-Plus (1 class "float", 416×416) via OpenCV DNN behind
 * [FloatDetector] — no new dependency (OpenCV is already bundled for
 * TrackerNano). Input frames arrive grayscale-only (live pipeline keeps
 * the Y plane): the gray image is replicated to 3 channels and normalized
 * with the training mean/std per channel (BGR order, matching the cv2
 * training pipeline). Pure tensor decoding lives in [NanoDetDecode].
 *
 * Any OpenCV/model failure degrades to an empty detection list.
 */
class OpenCvNanoDetDetector(modelPath: String) : FloatDetector {

    private val net: Net = Dnn.readNetFromONNX(modelPath)

    override fun detect(frame: GrayFrame): List<Detection> =
        runCatching { detectInternal(frame) }.getOrDefault(emptyList())

    private fun detectInternal(frame: GrayFrame): List<Detection> {
        val needed = frame.width * frame.height
        val bytes = if (frame.data.size == needed) frame.data else frame.data.copyOf(needed)
        val gray = Mat(frame.height, frame.width, CvType.CV_8UC1)
        gray.put(0, 0, bytes)
        val resized = Mat()
        val bgr = Mat()
        val f32 = Mat()
        val merged = Mat()
        val planes = mutableListOf<Mat>()
        var blob: Mat? = null
        var output: Mat? = null
        var flat: Mat? = null
        try {
            val size = Size(NanoDetDecode.INPUT_SIZE.toDouble(), NanoDetDecode.INPUT_SIZE.toDouble())
            Imgproc.resize(gray, resized, size)
            Imgproc.cvtColor(resized, bgr, Imgproc.COLOR_GRAY2BGR)
            bgr.convertTo(f32, CvType.CV_32F)
            Core.split(f32, planes)
            // Training normalization (config pipeline, BGR channel order).
            val mean = doubleArrayOf(103.53, 116.28, 123.675)
            val std = doubleArrayOf(57.375, 57.12, 58.395)
            for (c in 0 until 3) {
                Core.subtract(planes[c], Scalar(mean[c]), planes[c])
                Core.divide(planes[c], Scalar(std[c]), planes[c])
            }
            Core.merge(planes, merged)
            blob = Dnn.blobFromImage(merged, 1.0, size, Scalar(0.0, 0.0, 0.0), false, false)
            net.setInput(blob)
            output = net.forward()
            val total = output.total().toInt()
            flat = output.reshape(1, total)
            val arr = FloatArray(total)
            flat.get(0, 0, arr)
            return NanoDetDecode.decode(arr, frame.width, frame.height)
        } finally {
            gray.release()
            resized.release()
            bgr.release()
            f32.release()
            merged.release()
            planes.forEach { it.release() }
            blob?.release()
            output?.release()
            flat?.release()
        }
    }
}
