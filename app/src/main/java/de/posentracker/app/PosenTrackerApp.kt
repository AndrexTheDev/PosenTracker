package de.posentracker.app

import android.app.Application
import androidx.room.Room
import de.posentracker.app.data.db.AppDatabase
import de.posentracker.app.data.prefs.AppSettings
import de.posentracker.app.data.prefs.SettingsRepository
import de.posentracker.app.data.weather.OpenWeatherMapProvider
import de.posentracker.app.data.weather.WeatherApiComProvider
import de.posentracker.app.data.weather.WeatherProvider
import de.posentracker.app.data.weather.WeatherRepository
import okhttp3.OkHttpClient

/**
 * Manual dependency graph (no DI framework — keeps the APK lean and the
 * graph explicit). All state is local/offline-first.
 */
class PosenTrackerApp : Application() {

    lateinit var database: AppDatabase
        private set

    lateinit var settingsRepository: SettingsRepository
        private set

    private val weatherHttpClient: OkHttpClient by lazy { WeatherRepository.defaultClient() }

    /**
     * Creates a weather repository bound to the user's current settings
     * (provider + own proxy + dev API key). Production builds must use the
     * proxy so provider keys never ship in the APK — see
     * docs/WEATHER-PROXY.md. Responses are cached in Room (30 min), so the
     * forecast also works offline at the water.
     */
    fun weatherRepository(settings: AppSettings): WeatherRepository {
        val provider: WeatherProvider = when (settings.weatherProvider) {
            "openweathermap" -> OpenWeatherMapProvider()
            else -> WeatherApiComProvider()
        }
        return WeatherRepository(
            client = weatherHttpClient,
            cacheDao = database.weatherCacheDao(),
            provider = provider,
            proxyBaseUrl = settings.proxyBaseUrl,
            apiKeyProvider = { settings.apiKey },
        )
    }

    override fun onCreate() {
        super.onCreate()
        database = Room.databaseBuilder(this, AppDatabase::class.java, "posentracker.db")
            .build()
        settingsRepository = SettingsRepository(this)
    }
}
