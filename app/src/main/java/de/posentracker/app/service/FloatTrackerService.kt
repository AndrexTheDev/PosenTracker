package de.posentracker.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.Recorder
import androidx.camera.video.VideoCapture
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import de.posentracker.app.MainActivity
import de.posentracker.app.PosenTrackerApp
import de.posentracker.app.R
import de.posentracker.app.alert.AlertSettings
import de.posentracker.app.alert.LowLatencyAlertEngine
import de.posentracker.app.camera.AnalysisResolution
import de.posentracker.app.camera.CameraPipelineManager
import de.posentracker.app.camera.EventClipRecorder
import de.posentracker.app.camera.FrameAnalyzer
import de.posentracker.app.camera.LensSelector
import de.posentracker.app.data.db.BiteEventEntity
import de.posentracker.app.data.db.SessionEntity
import de.posentracker.app.tracking.BiteEventType
import de.posentracker.app.tracking.BiteSignal
import de.posentracker.app.tracking.BiteSignalProcessor
import de.posentracker.app.tracking.SensitivityPreset
import de.posentracker.app.tracking.TrackerBackend
import de.posentracker.app.tracking.TrackerFactory
import de.posentracker.app.tracking.DetectorBackend
import de.posentracker.app.tracking.DetectorFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.json.JSONArray

/**
 * Camera foreground service (Android 14-17 compliant).
 *
 * Android 14+ FGS requirements (see docs/RELEASE.md):
 * - Manifest declares android:foregroundServiceType="camera" plus
 *   FOREGROUND_SERVICE / FOREGROUND_SERVICE_CAMERA permissions.
 * - Started ONLY from a visible Activity via direct user interaction
 *   ([start]) — never from background or BOOT_COMPLETED, otherwise
 *   Android 14+ throws ForegroundServiceStartNotAllowedException.
 * - The notification is built in [onCreate] (before [onStartCommand]) and
 *   [startForeground] runs immediately with NO disk/network I/O in
 *   onStartCommand — well within the 5-second limit
 *   (ForegroundServiceDidNotStartInTimeException otherwise).
 * - dataSync/mediaProcessing types are NOT (ab)used for the live camera
 *   (6 h/24 h timeout from Android 15).
 *
 * The service is its own CameraX LifecycleOwner, so tracking continues
 * while the Activity is paused. The Activity attaches its PreviewView
 * surface via [CameraSession].
 */
class FloatTrackerService : Service(), LifecycleOwner {

    private val registry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = registry

    override fun onBind(intent: Intent?): IBinder? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var notification: Notification
    private lateinit var alertEngine: LowLatencyAlertEngine
    private lateinit var thermalManager: ThermalManager
    private lateinit var pipeline: CameraPipelineManager
    private var clipRecorder: EventClipRecorder? = null

    private var sessionId: Long = 0L
    private var currentResolution: AnalysisResolution = AnalysisResolution.MEDIUM

    override fun onCreate() {
        super.onCreate()
        registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)

        // Build the notification BEFORE onStartCommand (5 s rule).
        notification = buildNotification()

        val app = application as PosenTrackerApp
        alertEngine = LowLatencyAlertEngine(this) {
            val s = app.settingsRepository.currentSettings
            AlertSettings(
                soundEnabled = s.soundEnabled,
                ttsEnabled = s.ttsEnabled,
                vibrationEnabled = s.vibrationEnabled,
                volume = s.alertVolume,
            )
        }

        val tracker = TrackerFactory.create(
            this,
            TrackerBackend.fromSetting(app.settingsRepository.currentSettings.trackerBackend),
        )
        val detector = DetectorFactory.create(
            this,
            DetectorBackend.fromSetting(app.settingsRepository.currentSettings.detectorBackend),
        )
        val processor = BiteSignalProcessor(SensitivityPreset.CUSTOM)
        val analyzer = FrameAnalyzer(
            tracker = tracker,
            processor = processor,
            detector = detector,
            onEvent = { signal -> onBiteEvent(signal) },
            onTrack = { state -> CameraSession.emitTrack(state) },
        )

        thermalManager = ThermalManager(this)
        scope.launch {
            thermalManager.state.collect { state ->
                CameraSession.emitThermal(state)
                val policy = ThermalPolicies.forState(state)
                analyzer.frameSkip = policy.frameSkip
                clipRecorder?.setRecordingAllowed(!policy.pauseClips)
            }
        }

        // CameraX provider (async). Binding happens in onStartCommand once
        // the provider is ready; lifecycle events are dispatched there.
        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener(
            {
                val provider = providerFuture.get()
                pipeline = CameraPipelineManager(this, provider, this, analyzer)
                pipeline.onVideoCaptureChanged = { vc -> onVideoCaptureChanged(vc) }
                CameraSession.pipeline = pipeline
                CameraSession.analyzer = analyzer
                CameraSession.tracker = tracker
                CameraSession.processor = processor
                if (isRunning) bindCamera()
            },
            ContextCompat.getMainExecutor(this),
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // NO blocking I/O here — startForeground must complete within 5 s.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        registry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)

        if (!isRunning) {
            isRunning = true
            CameraSession.setRunning(true)
            thermalManager.start()
            val app = application as PosenTrackerApp
            scope.launch {
                sessionId = app.database.sessionDao().insert(
                    SessionEntity(
                        startedAt = System.currentTimeMillis(),
                        spotName = "",
                        presetName = app.settingsRepository.currentSettings.presetName,
                    )
                )
                applySettingsAndBind()
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        isRunning = false
        CameraSession.setRunning(false)
        thermalManager.stop()
        clipRecorder?.stop()
        clipRecorder = null
        if (::pipeline.isInitialized) {
            pipeline.onVideoCaptureChanged = null
            pipeline.unbind()
            pipeline.close()
        }
        CameraSession.pipeline = null
        CameraSession.analyzer = null
        CameraSession.tracker = null
        CameraSession.processor = null
        alertEngine.release()
        val app = application as PosenTrackerApp
        val endedSessionId = sessionId
        // Dedicated scope: the main scope is cancelled right below.
        CoroutineScope(Dispatchers.IO).launch {
            if (endedSessionId != 0L) {
                app.database.sessionDao().closeSession(endedSessionId, System.currentTimeMillis())
            }
        }
        scope.cancel()
        registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        registry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        registry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        super.onDestroy()
    }

    private var isRunning = false

    /** (Re)creates the clip recorder whenever the pipeline rebinds video. */
    private fun onVideoCaptureChanged(videoCapture: VideoCapture<Recorder>?) {
        clipRecorder?.stop()
        clipRecorder = null
        if (videoCapture == null) return
        val app = application as PosenTrackerApp
        if (!app.settingsRepository.currentSettings.eventClipsEnabled) return
        val recorder = EventClipRecorder(this, videoCapture)
        clipRecorder = recorder
        recorder.start()
        recorder.setRecordingAllowed(
            !ThermalPolicies.forState(thermalManager.state.value).pauseClips
        )
    }

    private suspend fun applySettingsAndBind() {
        if (!::pipeline.isInitialized) return
        val app = application as PosenTrackerApp
        val settings = app.settingsRepository.settings.first()
        val base = SensitivityPreset.byName(settings.presetName)
        val preset = if (base == SensitivityPreset.CUSTOM) {
            base.copy(
                dipThresholdPx = settings.customDipThresholdPx,
                liftThresholdPx = settings.customLiftThresholdPx,
            )
        } else {
            base
        }
        val newProcessor = BiteSignalProcessor(preset)
        CameraSession.analyzer?.processor = newProcessor
        CameraSession.processor = newProcessor
        currentResolution = settings.analysisResolution
        val lens = settings.lensLabel?.let { label ->
            kotlinx.coroutines.withContext(Dispatchers.IO) {
                LensSelector.enumerate(this@FloatTrackerService)
                    .firstOrNull { it.label == label }
            }
        }
        pipeline.bind(
            lens = lens,
            zoomRatio = settings.zoomRatio,
            exposureLock = settings.exposureLock,
            iso = settings.iso,
            exposureTimeNs = settings.exposureTimeNs,
            resolution = currentResolution,
            videoCaptureEnabled = settings.eventClipsEnabled,
        )
    }

    private fun bindCamera() {
        scope.launch { applySettingsAndBind() }
    }

    private fun onBiteEvent(signal: BiteSignal) {
        alertEngine.alert(signal.type)
        if (signal.type != BiteEventType.LOST_TRACK) {
            clipRecorder?.onEvent(signal.timestampMs)
        }
        CameraSession.emitEvent(signal)
        val app = application as PosenTrackerApp
        val traceJson = JSONArray().apply {
            for (point in signal.trace) {
                put(
                    JSONArray().apply {
                        put(point.timestampMs)
                        put(point.y.toDouble())
                    }
                )
            }
        }.toString()
        scope.launch(Dispatchers.IO) {
            app.database.biteEventDao().insert(
                BiteEventEntity(
                    sessionId = sessionId,
                    timestampMs = signal.timestampMs,
                    type = signal.type.name,
                    confidence = signal.confidence,
                    magnitudePx = signal.magnitudePx,
                    traceJson = traceJson,
                    elapsedMs = SystemClock.elapsedRealtime(),
                )
            )
        }
    }

    private fun buildNotification(): Notification {
        val channelId = "posen_tracker_fgs"
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            channelId,
            getString(R.string.fgs_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        )
        manager.createNotificationChannel(channel)

        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, channelId)
            .setContentTitle(getString(R.string.fgs_notification_title))
            .setContentText(getString(R.string.fgs_notification_text))
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val NOTIFICATION_ID = 1001

        /** Start from a visible Activity only (while-in-use requirement). */
        fun start(context: Context) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, FloatTrackerService::class.java),
            )
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, FloatTrackerService::class.java))
        }
    }
}
