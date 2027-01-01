package de.posentracker.app.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import de.posentracker.app.camera.AnalysisResolution
import de.posentracker.app.tracking.SensitivityPreset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore("posentracker_settings")

/** All user settings (persisted via DataStore, offline-first). */
data class AppSettings(
    val presetName: String = SensitivityPreset.CALM.name,
    val customDipThresholdPx: Float = 8f,
    val customLiftThresholdPx: Float = 8f,
    val soundEnabled: Boolean = true,
    val ttsEnabled: Boolean = true,
    val vibrationEnabled: Boolean = true,
    val alertVolume: Float = 1f,
    /** Label of the locked physical lens (null = auto). */
    val lensLabel: String? = null,
    val zoomRatio: Float = 1f,
    val exposureLock: Boolean = false,
    val exposureCompensation: Int = 0,
    val iso: Int? = null,
    val exposureTimeNs: Long? = null,
    val analysisResolution: AnalysisResolution = AnalysisResolution.MEDIUM,
    /** "weatherapi" | "openweathermap" (never the free Open-Meteo tier). */
    val weatherProvider: String = "weatherapi",
    /** Own server proxy base URL (keys never ship in the APK). */
    val proxyBaseUrl: String = "",
    /**
     * API key. MVP: stored in DataStore. Production: move to
     * EncryptedFile / server-issued tokens (see docs/ARCHITECTURE.md).
     */
    val apiKey: String = "",
    val nightMode: Boolean = true,
    /** Record short local clips around bite events (opt-in, no audio). */
    val eventClipsEnabled: Boolean = false,
    /** "template" (default, dependency-free) | "nano" (OpenCV TrackerNano, experimental). */
    val trackerBackend: String = "template",
    /** "none" (default) | "nanodet" (OpenCV DNN, experimental; needs trained float model). */
    val detectorBackend: String = "none",
)

private object Keys {
    val PRESET = stringPreferencesKey("preset_name")
    val CUSTOM_DIP = floatPreferencesKey("custom_dip_px")
    val CUSTOM_LIFT = floatPreferencesKey("custom_lift_px")
    val SOUND = booleanPreferencesKey("sound_enabled")
    val TTS = booleanPreferencesKey("tts_enabled")
    val VIBRATION = booleanPreferencesKey("vibration_enabled")
    val VOLUME = floatPreferencesKey("alert_volume")
    val LENS = stringPreferencesKey("lens_label")
    val ZOOM = floatPreferencesKey("zoom_ratio")
    val EXPOSURE_LOCK = booleanPreferencesKey("exposure_lock")
    val EV = intPreferencesKey("exposure_compensation")
    val ISO = intPreferencesKey("iso")
    val EXPOSURE_TIME = longPreferencesKey("exposure_time_ns")
    val RESOLUTION = stringPreferencesKey("analysis_resolution")
    val WEATHER_PROVIDER = stringPreferencesKey("weather_provider")
    val PROXY_URL = stringPreferencesKey("proxy_base_url")
    val API_KEY = stringPreferencesKey("api_key")
    val NIGHT_MODE = booleanPreferencesKey("night_mode")
    val EVENT_CLIPS = booleanPreferencesKey("event_clips_enabled")
    val TRACKER_BACKEND = stringPreferencesKey("tracker_backend")
    val DETECTOR_BACKEND = stringPreferencesKey("detector_backend")
}

class SettingsRepository(context: Context) {

    private val dataStore = context.dataStore
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _current = MutableStateFlow(AppSettings())
    /** Latest settings (for synchronous reads in the service / alert engine). */
    val currentSettings: AppSettings get() = _current.value

    val settings: Flow<AppSettings> = dataStore.data.map { prefs ->
        AppSettings(
            presetName = prefs[Keys.PRESET] ?: AppSettings().presetName,
            customDipThresholdPx = prefs[Keys.CUSTOM_DIP] ?: 8f,
            customLiftThresholdPx = prefs[Keys.CUSTOM_LIFT] ?: 8f,
            soundEnabled = prefs[Keys.SOUND] ?: true,
            ttsEnabled = prefs[Keys.TTS] ?: true,
            vibrationEnabled = prefs[Keys.VIBRATION] ?: true,
            alertVolume = prefs[Keys.VOLUME] ?: 1f,
            lensLabel = prefs[Keys.LENS],
            zoomRatio = prefs[Keys.ZOOM] ?: 1f,
            exposureLock = prefs[Keys.EXPOSURE_LOCK] ?: false,
            exposureCompensation = prefs[Keys.EV] ?: 0,
            iso = prefs[Keys.ISO],
            exposureTimeNs = prefs[Keys.EXPOSURE_TIME],
            analysisResolution = runCatching {
                AnalysisResolution.valueOf(prefs[Keys.RESOLUTION] ?: "MEDIUM")
            }.getOrDefault(AnalysisResolution.MEDIUM),
            weatherProvider = prefs[Keys.WEATHER_PROVIDER] ?: "weatherapi",
            proxyBaseUrl = prefs[Keys.PROXY_URL] ?: "",
            apiKey = prefs[Keys.API_KEY] ?: "",
            nightMode = prefs[Keys.NIGHT_MODE] ?: true,
            eventClipsEnabled = prefs[Keys.EVENT_CLIPS] ?: false,
            trackerBackend = prefs[Keys.TRACKER_BACKEND] ?: "template",
            detectorBackend = prefs[Keys.DETECTOR_BACKEND] ?: "none",
        )
    }

    init {
        scope.launch {
            settings.collect { _current.value = it }
        }
    }

    /** Persists the full settings object (UI passes a modified copy). */
    suspend fun save(settings: AppSettings) {
        dataStore.edit { prefs ->
            prefs[Keys.PRESET] = settings.presetName
            prefs[Keys.CUSTOM_DIP] = settings.customDipThresholdPx
            prefs[Keys.CUSTOM_LIFT] = settings.customLiftThresholdPx
            prefs[Keys.SOUND] = settings.soundEnabled
            prefs[Keys.TTS] = settings.ttsEnabled
            prefs[Keys.VIBRATION] = settings.vibrationEnabled
            prefs[Keys.VOLUME] = settings.alertVolume
            settings.lensLabel?.let { prefs[Keys.LENS] = it } ?: prefs.remove(Keys.LENS)
            prefs[Keys.ZOOM] = settings.zoomRatio
            prefs[Keys.EXPOSURE_LOCK] = settings.exposureLock
            prefs[Keys.EV] = settings.exposureCompensation
            settings.iso?.let { prefs[Keys.ISO] = it } ?: prefs.remove(Keys.ISO)
            settings.exposureTimeNs?.let { prefs[Keys.EXPOSURE_TIME] = it }
                ?: prefs.remove(Keys.EXPOSURE_TIME)
            prefs[Keys.RESOLUTION] = settings.analysisResolution.name
            prefs[Keys.WEATHER_PROVIDER] = settings.weatherProvider
            prefs[Keys.PROXY_URL] = settings.proxyBaseUrl
            prefs[Keys.API_KEY] = settings.apiKey
            prefs[Keys.NIGHT_MODE] = settings.nightMode
            prefs[Keys.EVENT_CLIPS] = settings.eventClipsEnabled
            prefs[Keys.TRACKER_BACKEND] = settings.trackerBackend
            prefs[Keys.DETECTOR_BACKEND] = settings.detectorBackend
        }
    }
}
