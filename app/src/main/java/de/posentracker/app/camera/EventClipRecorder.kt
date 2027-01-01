package de.posentracker.app.camera

import android.content.ContentValues
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.camera.video.AudioConfig
import androidx.camera.video.FileVideoOutputOptions
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.core.content.ContextCompat
import java.io.File
import java.util.concurrent.Executors
import java.util.function.Consumer

/**
 * Pure filename/retention helpers for [EventClipRecorder] (JVM-testable).
 * File names carry the epoch-ms timestamp: `seg_<ts>.mp4` for rolling
 * segments, `event_<ts>_<part>.mp4` for published event bundles.
 */
object EventClipFiles {

    /** Rolling segment length (pre-roll resolution). */
    const val SEGMENT_MS = 5_000L

    /** Post-event recording length. */
    const val POST_EVENT_MS = 3_000L

    /** Finalized segments kept in the ring (pre-roll source). */
    const val KEEP_SEGMENTS = 2

    /** Internal fallback copies are deleted after this age (7 days). */
    const val MAX_AGE_MS = 7L * 24L * 60L * 60L * 1000L

    fun segmentName(epochMs: Long): String = "seg_$epochMs.mp4"

    fun eventFileName(epochMs: Long, part: String): String = "event_${epochMs}_$part.mp4"

    fun timestampOf(fileName: String): Long? {
        val token = fileName.removeSuffix(".mp4").split("_").getOrNull(1) ?: return null
        return token.toLongOrNull()
    }

    /** Oldest-first list -> names beyond the newest [keep] (to delete). */
    fun ringDeletions(finalizedOldestFirst: List<String>, keep: Int = KEEP_SEGMENTS): List<String> =
        if (finalizedOldestFirst.size <= keep) emptyList()
        else finalizedOldestFirst.subList(0, finalizedOldestFirst.size - keep)

    fun isExpired(fileName: String, nowMs: Long, maxAgeMs: Long = MAX_AGE_MS): Boolean {
        val ts = timestampOf(fileName) ?: return false
        return nowMs - ts > maxAgeMs
    }
}

/**
 * Records short local clips around bite events (opt-in via settings).
 *
 * While running it records rolling [EventClipFiles.SEGMENT_MS] segments
 * (SD, **no audio track**) into the app-private cache and keeps only the
 * newest [EventClipFiles.KEEP_SEGMENTS] finalized segments. On a bite
 * event the current segment is finalized immediately, a
 * [EventClipFiles.POST_EVENT_MS] post segment follows, and the bundle
 * (pre/event/post) is published to `Movies/PosenTracker` via MediaStore
 * (internal copies are deleted on success, otherwise kept as a 7-day
 * fallback). Recording pauses whenever [setRecordingAllowed] is false
 * (thermal >= MODERATE, see ThermalPolicy.pauseClips).
 *
 * All recording control happens on the main thread (CameraX requirement);
 * public methods are safe to call from any thread.
 */
class EventClipRecorder(
    private val context: Context,
    private val videoCapture: VideoCapture<Recorder>,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val mainExecutor = ContextCompat.getMainExecutor(context)
    private val ioExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "event-clips-io")
    }

    private val baseDir = File(context.filesDir, "event-clips").apply { mkdirs() }
    private val segmentsDir = File(baseDir, "segments").apply { mkdirs() }
    private val eventsDir = File(baseDir, "events").apply { mkdirs() }

    @Volatile
    private var recordingAllowed = true

    // Main-thread confined state.
    private var running = false
    private var stopped = false
    private var currentRecording: Recording? = null
    private var currentSegment: File? = null
    private var currentStopping = false
    private var scheduledStop: Runnable? = null
    private val finalizedSegments = ArrayDeque<File>()
    private var pendingEvent: PendingEvent? = null

    private class PendingEvent(
        val timestampMs: Long,
        val preSegment: File?,
        val eventSegment: File?,
        var postSegment: File? = null,
        var postStarted: Boolean = false,
    )

    fun start() = postToMain {
        if (running || stopped) return@postToMain
        running = true
        purgeExpiredAsync()
        if (recordingAllowed) beginSegmentLocked(EventClipFiles.SEGMENT_MS)
    }

    fun setRecordingAllowed(allowed: Boolean) {
        recordingAllowed = allowed
        postToMain {
            if (stopped || !running) return@postToMain
            if (!allowed) {
                stopCurrentSegmentLocked()
            } else if (currentRecording == null && pendingEvent == null) {
                beginSegmentLocked(EventClipFiles.SEGMENT_MS)
            }
        }
    }

    fun onEvent(timestampMs: Long) = postToMain { handleEventLocked(timestampMs) }

    fun stop() {
        if (Looper.myLooper() == Looper.getMainLooper()) stopLocked()
        else mainHandler.post { stopLocked() }
    }

    // --- state machine (main thread only below) ---

    private fun handleEventLocked(timestampMs: Long) {
        if (!running || stopped || !recordingAllowed || pendingEvent != null) return
        val current = currentSegment ?: return
        val pre = finalizedSegments.lastOrNull()
        if (pre != null) finalizedSegments.removeLast() // reserve: out of the ring
        pendingEvent = PendingEvent(
            timestampMs = timestampMs,
            preSegment = pre,
            eventSegment = current,
        )
        stopCurrentSegmentLocked()
    }

    private fun beginSegmentLocked(durationMs: Long): File? {
        if (!running || stopped || !recordingAllowed || currentRecording != null) return null
        val file = File(segmentsDir, EventClipFiles.segmentName(System.currentTimeMillis()))
        val recording = runCatching {
            // New CameraX 1.4 API: prepareRecording + start(). Audio stays
            // off unless withAudioEnabled() is called (we never call it).
            videoCapture.output
                .prepareRecording(context, FileOutputOptions.Builder(file).build())
                .start(mainExecutor) { event: VideoRecordEvent ->
                    if (event is VideoRecordEvent.Finalize) {
                        onSegmentFinalized(file, event)
                    }
                }
        }.getOrNull() ?: run {
            file.delete()
            return null
        }
        currentRecording = recording
        currentSegment = file
        currentStopping = false
        val stopRunnable = Runnable {
            if (currentSegment == file) stopCurrentSegmentLocked()
        }
        scheduledStop = stopRunnable
        mainHandler.postDelayed(stopRunnable, durationMs)
        return file
    }

    private fun stopCurrentSegmentLocked() {
        scheduledStop?.let { mainHandler.removeCallbacks(it) }
        scheduledStop = null
        if (currentStopping) return
        currentStopping = true
        runCatching { currentRecording?.stop() }
    }

    private fun onSegmentFinalized(file: File, event: VideoRecordEvent.Finalize) {
        if (file == currentSegment) {
            currentSegment = null
            runCatching { currentRecording?.close() }
            currentRecording = null
            currentStopping = false
        }
        scheduledStop?.let { mainHandler.removeCallbacks(it) }
        scheduledStop = null

        if (stopped) {
            file.delete()
            return
        }
        if (event.hasError() || !file.exists() || file.length() == 0L) {
            file.delete()
            if (pendingEvent?.postSegment == file) pendingEvent = null
            if (pendingEvent?.eventSegment == file) pendingEvent = null
            resumeIfNeededLocked()
            return
        }

        val pending = pendingEvent
        when {
            pending != null && file == pending.eventSegment && !pending.postStarted -> {
                pending.postStarted = true
                pending.postSegment = beginSegmentLocked(EventClipFiles.POST_EVENT_MS)
                if (pending.postSegment == null) {
                    publishBundleLocked(pending)
                    pendingEvent = null
                    resumeIfNeededLocked()
                }
            }
            pending != null && file == pending.postSegment -> {
                publishBundleLocked(pending)
                pendingEvent = null
                resumeIfNeededLocked()
            }
            else -> {
                finalizedSegments.addLast(file)
                pruneRingLocked()
                resumeIfNeededLocked()
            }
        }
    }

    private fun resumeIfNeededLocked() {
        if (running && !stopped && recordingAllowed &&
            currentRecording == null && pendingEvent == null
        ) {
            beginSegmentLocked(EventClipFiles.SEGMENT_MS)
        }
    }

    private fun pruneRingLocked() {
        val names = finalizedSegments.map { it.name }
        EventClipFiles.ringDeletions(names).forEach { name ->
            val victim = finalizedSegments.firstOrNull { it.name == name } ?: return@forEach
            finalizedSegments.remove(victim)
            victim.delete()
        }
    }

    private fun publishBundleLocked(pending: PendingEvent) {
        val parts = listOf(
            "pre" to pending.preSegment,
            "event" to pending.eventSegment,
            "post" to pending.postSegment,
        )
        for ((part, src) in parts) {
            val source = src ?: continue
            if (!source.exists()) continue
            val destName = EventClipFiles.eventFileName(pending.timestampMs, part)
            val dest = File(eventsDir, destName)
            val internalReady = runCatching {
                if (!source.renameTo(dest)) {
                    source.copyTo(dest, overwrite = true)
                    source.delete()
                }
                true
            }.getOrDefault(false)
            if (!internalReady) continue
            ioExecutor.execute {
                val published = publishToMediaStore(dest, destName)
                if (published) runCatching { dest.delete() }
            }
        }
    }

    private fun purgeExpiredAsync() {
        ioExecutor.execute {
            val now = System.currentTimeMillis()
            runCatching {
                listOf(segmentsDir, eventsDir).forEach { dir ->
                    dir.listFiles()?.forEach { f ->
                        if (EventClipFiles.isExpired(f.name, now)) f.delete()
                    }
                }
            }
            runCatching { purgeMediaStoreExpired(now) }
        }
    }

    private fun publishToMediaStore(file: File, displayName: String): Boolean = runCatching {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/PosenTracker")
        }
        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: return false
        val copied = resolver.openOutputStream(uri)?.use { out ->
            file.inputStream().use { input -> input.copyTo(out) }
        } ?: 0L
        if (copied == 0L) {
            resolver.delete(uri, null, null)
            return false
        }
        true
    }.getOrDefault(false)

    private fun purgeMediaStoreExpired(nowMs: Long) {
        val resolver = context.contentResolver
        val cutoffSec = nowMs / 1000 - EventClipFiles.MAX_AGE_MS / 1000
        val selection = "${MediaStore.Video.Media.RELATIVE_PATH} LIKE ? AND " +
            "${MediaStore.Video.Media.DATE_ADDED} < ?"
        resolver.delete(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            selection,
            arrayOf("Movies/PosenTracker%", cutoffSec.toString()),
        )
    }

    private fun stopLocked() {
        if (stopped) return
        stopped = true
        running = false
        scheduledStop?.let { mainHandler.removeCallbacks(it) }
        scheduledStop = null
        runCatching { currentRecording?.stop() }
        runCatching { currentRecording?.close() }
        currentRecording = null
        currentSegment = null
        pendingEvent = null
        ioExecutor.shutdown()
    }

    private fun postToMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block()
        else mainHandler.post(block)
    }
}
