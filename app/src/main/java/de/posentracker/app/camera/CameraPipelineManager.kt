package de.posentracker.app.camera

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.camera2.CaptureRequest
import android.util.Size
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.VideoCapture
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.lifecycle.LifecycleOwner
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** Analysis resolution presets (thermal throttling steps down through these). */
enum class AnalysisResolution(val size: Size) {
    LOW(Size(640, 480)),
    MEDIUM(Size(1280, 720)),
    HIGH(Size(1920, 1080)),
}

/**
 * Owns the CameraX use-case graph: decoupled preview (up to 60 fps) and
 * analysis (sustainable ~20-24 fps via STRATEGY_KEEP_ONLY_LATEST).
 *
 * - Physical lens lock via [LensSelector] (tele for distant floats).
 * - Exposure lock via Camera2Interop (manual ISO / shutter / AE off) so
 *   passing clouds and water reflections cannot pump the exposure.
 *   Plain EV compensation uses the native CameraX API.
 * - Output format YUV_420_888 for the luma-only tracker path.
 *   (If a future RGB detector needs tensors, switch to RGBA_8888 and let
 *   CameraX do the hardware-accelerated conversion — never convert in Kotlin.)
 */
// Kotlin @OptIn(ExperimentalCamera2Interop::class) is present at every use
// site below (required by the compiler); AGP 8.5's lint experimental-API
// checker does not recognize Kotlin @OptIn for this Java-defined opt-in API,
// hence the targeted suppression for this file's internal usage only.
@SuppressLint("UnsafeOptInUsageError")
class CameraPipelineManager(
    private val context: Context,
    private val cameraProvider: ProcessCameraProvider,
    private val lifecycleOwner: LifecycleOwner,
    private val analyzer: FrameAnalyzer,
) {
    private var camera: Camera? = null
    private var preview: Preview? = null
    private var imageAnalysis: ImageAnalysis? = null

    private var videoCaptureEnabledState = false

    /** Live video use case (null when event clips are disabled). */
    var videoCapture: VideoCapture<Recorder>? = null
        private set

    /**
     * Invoked on the main thread after every (re)bind/unbind with the new
     * live [VideoCapture] (or null). The service uses it to (re)create its
     * EventClipRecorder so rebinds from the UI never leave it stale.
     */
    var onVideoCaptureChanged: ((VideoCapture<Recorder>?) -> Unit)? = null

    /** Single analysis thread (CameraX setAnalyzer requires an Executor). */
    private var analysisExecutor: ExecutorService = Executors.newSingleThreadExecutor()

    @Volatile
    var currentZoomRatio: Float = 1f
        private set

    val maxZoomRatio: Float
        get() = camera?.cameraInfo?.zoomState?.value?.maxZoomRatio ?: 1f

    /**
     * (Re)binds preview + analysis. Call from the main thread.
     * Safe to call repeatedly (e.g. after lens / resolution changes).
     */
    fun bind(
        lens: LensInfo?,
        zoomRatio: Float,
        exposureLock: Boolean,
        iso: Int?,
        exposureTimeNs: Long?,
        resolution: AnalysisResolution,
        videoCaptureEnabled: Boolean? = null,
    ) {
        // Null keeps the previous state (UI rebinds); the service passes an explicit value.
        val useVideo = videoCaptureEnabled ?: videoCaptureEnabledState
        videoCaptureEnabledState = useVideo
        val selector: CameraSelector = lens?.let { LensSelector.selectorFor(it) }
            ?: LensSelector.defaultSelector()

        val previewBuilder = Preview.Builder()
            .setTargetAspectRatio(androidx.camera.core.AspectRatio.RATIO_16_9)
        val analysisBuilder = ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
            .setTargetResolution(resolution.size)

        if (exposureLock) {
            applyExposureLock(previewBuilder, iso, exposureTimeNs)
            applyExposureLock(analysisBuilder, iso, exposureTimeNs)
        }

        val newPreview = previewBuilder.build()
        val newAnalysis = analysisBuilder.build()
        val newVideoCapture: VideoCapture<Recorder>? = if (useVideo) {
            val recorder = Recorder.Builder()
                .setQualitySelector(QualitySelector.from(Quality.SD))
                .build()
            VideoCapture.withOutput(recorder)
        } else {
            null
        }
        if (analysisExecutor.isShutdown) {
            analysisExecutor = Executors.newSingleThreadExecutor()
        }
        newAnalysis.setAnalyzer(analysisExecutor, analyzer)

        cameraProvider.unbindAll()
        camera = if (newVideoCapture != null) {
            cameraProvider.bindToLifecycle(
                lifecycleOwner,
                selector,
                newPreview,
                newAnalysis,
                newVideoCapture,
            )
        } else {
            cameraProvider.bindToLifecycle(
                lifecycleOwner,
                selector,
                newPreview,
                newAnalysis,
            )
        }
        preview = newPreview
        imageAnalysis = newAnalysis
        videoCapture = newVideoCapture
        onVideoCaptureChanged?.invoke(newVideoCapture)
        setZoom(zoomRatio)
    }

    /** Attaches the Activity's PreviewView surface to the bound preview. */
    fun attachPreview(previewView: PreviewView) {
        preview?.setSurfaceProvider(previewView.surfaceProvider)
    }

    fun setZoom(ratio: Float) {
        val cam = camera ?: return
        val clamped = ratio.coerceIn(1f, maxZoomRatio)
        currentZoomRatio = clamped
        cam.cameraControl.setZoomRatio(clamped)
    }

    /** Native CameraX EV compensation (anti-glare exposure bias). */
    fun setExposureCompensation(index: Int) {
        camera?.cameraControl?.setExposureCompensationIndex(index)
    }

    fun unbind() {
        cameraProvider.unbindAll()
        camera = null
        preview = null
        imageAnalysis = null
        videoCapture = null
        onVideoCaptureChanged?.invoke(null)
    }

    /** Shuts down the analysis executor. Call once when the owner goes away. */
    fun close() {
        analysisExecutor.shutdown()
    }

    @OptIn(ExperimentalCamera2Interop::class)
    private fun applyExposureLock(
        builder: Preview.Builder,
        iso: Int?,
        exposureTimeNs: Long?,
    ) {
        applyExposureOptions(Camera2Interop.Extender(builder), iso, exposureTimeNs)
    }

    @OptIn(ExperimentalCamera2Interop::class)
    private fun applyExposureLock(
        builder: ImageAnalysis.Builder,
        iso: Int?,
        exposureTimeNs: Long?,
    ) {
        applyExposureOptions(Camera2Interop.Extender(builder), iso, exposureTimeNs)
    }

    @OptIn(ExperimentalCamera2Interop::class)
    private fun applyExposureOptions(
        extender: Camera2Interop.Extender<*>,
        iso: Int?,
        exposureTimeNs: Long?,
    ) {
        extender.setCaptureRequestOption(
            CaptureRequest.CONTROL_MODE,
            CaptureRequest.CONTROL_MODE_OFF,
        )
        extender.setCaptureRequestOption(
            CaptureRequest.CONTROL_AE_MODE,
            CaptureRequest.CONTROL_AE_MODE_OFF,
        )
        if (iso != null) {
            extender.setCaptureRequestOption(
                CaptureRequest.SENSOR_SENSITIVITY,
                iso,
            )
        }
        if (exposureTimeNs != null) {
            extender.setCaptureRequestOption(
                CaptureRequest.SENSOR_EXPOSURE_TIME,
                exposureTimeNs,
            )
        }
    }
}
