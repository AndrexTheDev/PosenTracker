package de.posentracker.app.alert

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.VibrationEffect
import android.os.Vibrator
import android.speech.tts.TextToSpeech
import de.posentracker.app.tracking.BiteEventType
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/** User alert preferences (from Settings). */
data class AlertSettings(
    val soundEnabled: Boolean = true,
    val ttsEnabled: Boolean = true,
    val vibrationEnabled: Boolean = true,
    val volume: Float = 1f,
)

/**
 * Low-latency multimodal bite alerts: SoundPool + TTS + vibration.
 *
 * - SoundPool keeps short clips uncompressed in the audio process
 *   (~17 ms Java overhead in dev traces) — ideal for repeated alarm pings.
 *   Clips are synthesized as PCM at runtime (no assets, far below the
 *   1 MB uncompressed-per-clip limit) and [OnLoadCompleteListener] is
 *   awaited before the first alert can play.
 * - AudioAttributes USAGE_ALARM routes alerts to the alarm/media channel,
 *   so a silent ringer does not mute bite alarms.
 * - TTS speaks short German utterances ("Dip", "Lift", "Pose weg").
 * - For dynamically synthesized tones later: AudioTrack (FastMixer) or
 *   AAudio (MMAP, API 27+) — see docs/ARCHITECTURE.md.
 */
class LowLatencyAlertEngine(
    context: Context,
    private val settingsProvider: () -> AlertSettings,
) {
    private val appContext: Context = context.applicationContext
    private val soundPool: SoundPool
    private var dipSoundId = 0
    private var liftSoundId = 0
    private var disappearSoundId = 0
    private var lostSoundId = 0
    private var soundsReady = false

    private val tts: TextToSpeech
    private var ttsReady = false
    private val vibrator: Vibrator

    init {
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        soundPool = SoundPool.Builder()
            .setMaxStreams(4)
            .setAudioAttributes(attributes)
            .build()

        // Synthesized PCM pings: dip = low, lift = high, disappear = double.
        dipSoundId = loadPing(520f, 160)
        liftSoundId = loadPing(880f, 160)
        disappearSoundId = loadPing(700f, 220)
        lostSoundId = loadPing(440f, 120)
        soundPool.setOnLoadCompleteListener { _, _, status ->
            if (status == 0) soundsReady = true
        }

        tts = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts.language = Locale.GERMAN
                ttsReady = true
            }
        }
        vibrator = context.getSystemService(Vibrator::class.java)
    }

    fun alert(type: BiteEventType) {
        val settings = settingsProvider()
        if (settings.soundEnabled && soundsReady) {
            val id = when (type) {
                BiteEventType.QUICK_DIP -> dipSoundId
                BiteEventType.LIFT -> liftSoundId
                BiteEventType.SINK_DISAPPEAR -> disappearSoundId
                BiteEventType.LOST_TRACK -> lostSoundId
            }
            // Pitch variation: stronger bites sound higher.
            val rate = when (type) {
                BiteEventType.QUICK_DIP -> 1.0f
                BiteEventType.LIFT -> 1.15f
                else -> 0.9f
            }
            soundPool.play(id, settings.volume, settings.volume, 1, 0, rate)
        }
        if (settings.vibrationEnabled) {
            val pattern = when (type) {
                BiteEventType.QUICK_DIP -> longArrayOf(0, 150, 80, 150)
                BiteEventType.LIFT -> longArrayOf(0, 80, 60, 80, 60, 220)
                BiteEventType.SINK_DISAPPEAR -> longArrayOf(0, 320)
                BiteEventType.LOST_TRACK -> longArrayOf(0, 100)
            }
            vibrator.vibrate(VibrationEffect.createWaveform(pattern, -1))
        }
        if (settings.ttsEnabled && ttsReady) {
            tts.speak(type.ttsText, TextToSpeech.QUEUE_FLUSH, null, "bite_${type.name}")
        }
    }

    fun release() {
        soundPool.release()
        tts.shutdown()
    }

    /**
     * Synthesizes a short decaying sine ping as 16-bit mono PCM (44.1 kHz),
     * writes it as a WAV file to the cache dir and loads it into SoundPool.
     * (SoundPool.load has no ByteBuffer overload; the WAV file is only a
     * few KB — far below the 1 MB uncompressed-per-clip limit.)
     */
    private fun loadPing(frequencyHz: Float, durationMs: Int): Int {
        return try {
            val sampleRate = 44_100
            val samples = sampleRate * durationMs / 1000
            val pcm = ByteBuffer.allocate(samples * 2).order(ByteOrder.LITTLE_ENDIAN)
            val durationSec = durationMs / 1000f
            for (i in 0 until samples) {
                val t = i.toFloat() / sampleRate
                val envelope = exp(-3f * t / durationSec)
                val value = (sin(2 * PI * frequencyHz * t) * envelope * 0.7f * Short.MAX_VALUE)
                    .toInt()
                    .toShort()
                pcm.putShort(value)
            }
            val wavFile = File(
                appContext.cacheDir,
                "ping_${frequencyHz.toInt()}hz_${durationMs}ms.wav",
            )
            writeWav(wavFile, pcm.array(), sampleRate)
            soundPool.load(wavFile.absolutePath, 1)
        } catch (e: Exception) {
            0 // Degraded: no sound for this ping; vibration/TTS still alert.
        }
    }

    /** Writes a canonical 44-byte-header PCM WAV (mono, 16-bit, little-endian). */
    private fun writeWav(file: File, pcm: ByteArray, sampleRate: Int) {
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray(Charsets.US_ASCII))
        header.putInt(36 + pcm.size)
        header.put("WAVE".toByteArray(Charsets.US_ASCII))
        header.put("fmt ".toByteArray(Charsets.US_ASCII))
        header.putInt(16) // Subchunk1Size (PCM)
        header.putShort(1) // AudioFormat = PCM
        header.putShort(1) // NumChannels = mono
        header.putInt(sampleRate)
        header.putInt(sampleRate * 2) // ByteRate
        header.putShort(2) // BlockAlign
        header.putShort(16) // BitsPerSample
        header.put("data".toByteArray(Charsets.US_ASCII))
        header.putInt(pcm.size)
        file.outputStream().use { out ->
            out.write(header.array())
            out.write(pcm)
        }
    }
}
