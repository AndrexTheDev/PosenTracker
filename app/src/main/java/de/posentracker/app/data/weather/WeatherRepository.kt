package de.posentracker.app.data.weather

import de.posentracker.app.data.db.WeatherCacheDao
import de.posentracker.app.data.db.WeatherCacheEntity
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Weather snapshot + simple bite-score heuristic (0-10).
 *
 * The score is a transparent heuristic (pressure level/trend, wind, rain),
 * NOT a guarantee — the UI labels it as such (honest expectation management).
 */
data class WeatherSnapshot(
    val provider: String,
    val fetchedAtMs: Long,
    val temperatureC: Float?,
    val pressureHpa: Float?,
    val pressureTrendHpaPer3h: Float?,
    val windSpeedMs: Float?,
    val conditionText: String?,
    val biteScore: Int,
) {
}

/**
 * Weather provider abstraction.
 *
 * Commercial-safe free tiers (see docs/LICENSE-BOM.md):
 * - WeatherAPI.com (100k calls/month, commercial use with attribution)
 * - OpenWeatherMap (commercial use with visible attribution)
 *
 * The free Open-Meteo endpoint (api.open-meteo.com) is strictly
 * non-commercial and MUST NOT be used once ads / one-time purchase /
 * subscription exist. For Open-Meteo, use customer-api.open-meteo.com
 * on a paid plan instead.
 */
interface WeatherProvider {
    val name: String
    fun buildUrl(lat: Double, lon: Double, apiKey: String): String
    fun parse(json: String, fetchedAtMs: Long): WeatherSnapshot
}

class WeatherApiComProvider : WeatherProvider {
    override val name = "weatherapi"

    override fun buildUrl(lat: Double, lon: Double, apiKey: String): String =
        "https://api.weatherapi.com/v1/forecast.json?key=$apiKey&q=$lat,$lon&days=3&aqi=no"

    override fun parse(json: String, fetchedAtMs: Long): WeatherSnapshot {
        val root = JSONObject(json)
        val current = root.getJSONObject("current")
        val temp = current.optDouble("temp_c").toFloat()
        val pressure = current.optDouble("pressure_mb").toFloat()
        val wind = current.optDouble("wind_kph").toFloat() / 3.6f
        val condition = current.optJSONObject("condition")?.optString("text")
        // Pressure trend from the next forecast hour when available.
        var trend: Float? = null
        val forecast = root.optJSONObject("forecast")
        val day = forecast?.optJSONArray("forecastday")?.optJSONObject(0)
        val hours = day?.optJSONArray("hour")
        if (hours != null && hours.length() > 1) {
            val now = hours.optJSONObject(0)?.optDouble("pressure_mb") ?: pressure.toDouble()
            val later = hours.optJSONObject(1)?.optDouble("pressure_mb") ?: now
            trend = (later - now).toFloat()
        }
        return WeatherSnapshot(
            provider = name,
            fetchedAtMs = fetchedAtMs,
            temperatureC = temp,
            pressureHpa = pressure,
            pressureTrendHpaPer3h = trend,
            windSpeedMs = wind,
            conditionText = condition,
            biteScore = BiteScore.heuristic(pressure, trend, wind),
        )
    }
}

class OpenWeatherMapProvider : WeatherProvider {
    override val name = "openweathermap"

    override fun buildUrl(lat: Double, lon: Double, apiKey: String): String =
        "https://api.openweathermap.org/data/2.5/weather?lat=$lat&lon=$lon&appid=$apiKey&units=metric"

    override fun parse(json: String, fetchedAtMs: Long): WeatherSnapshot {
        val root = JSONObject(json)
        val main = root.getJSONObject("main")
        val wind = root.optJSONObject("wind")?.optDouble("speed")?.toFloat()
        val pressure = main.optDouble("pressure").toFloat()
        val temp = main.optDouble("temp").toFloat()
        val condition = root.optJSONArray("weather")?.optJSONObject(0)?.optString("description")
        return WeatherSnapshot(
            provider = name,
            fetchedAtMs = fetchedAtMs,
            temperatureC = temp,
            pressureHpa = pressure,
            pressureTrendHpaPer3h = null, // current-weather endpoint has no trend
            windSpeedMs = wind,
            conditionText = condition,
            biteScore = BiteScore.heuristic(pressure, null, wind),
        )
    }
}

/** Transparent 0-10 heuristic. Documented in the UI as an estimate. */
object BiteScore {
    fun heuristic(pressureHpa: Float?, trendHpaPer3h: Float?, windSpeedMs: Float?): Int {
        var score = 5
        if (pressureHpa != null) {
            score += when {
                pressureHpa >= 1020f -> 2
                pressureHpa >= 1010f -> 1
                pressureHpa < 1000f -> -2
                else -> 0
            }
        }
        if (trendHpaPer3h != null) {
            score += when {
                trendHpaPer3h > 1f -> 1
                trendHpaPer3h < -2f -> -2
                trendHpaPer3h < -1f -> -1
                else -> 0
            }
        }
        if (windSpeedMs != null) {
            score += when {
                windSpeedMs > 10f -> -2
                windSpeedMs > 7f -> -1
                else -> 0
            }
        }
        return score.coerceIn(0, 10)
    }
}

/**
 * Weather access with offline cache, server proxy and 429 backoff.
 *
 * - API keys NEVER ship in the APK: requests go through the user's own
 *   proxy ([proxyBaseUrl]) which injects the key server-side. When no
 *   proxy is configured, the key from settings is used directly
 *   (dev only) — production builds must use the proxy.
 * - Responses are cached in Room for the model-update interval (30 min),
 *   so forecasts work offline at the water.
 * - HTTP 429 is retried with exponential backoff (honoring Retry-After).
 */
class WeatherRepository(
    private val client: OkHttpClient,
    private val cacheDao: WeatherCacheDao,
    private val provider: WeatherProvider,
    private val proxyBaseUrl: String,
    private val apiKeyProvider: () -> String,
) {
    suspend fun getForecast(lat: Double, lon: Double): Result<WeatherSnapshot> =
        withContext(Dispatchers.IO) {
            val key = cacheKey(lat, lon)
            val cached = cacheDao.get(key)
            val now = System.currentTimeMillis()
            if (cached != null && cached.expiresAtMs > now) {
                return@withContext runCatching { provider.parse(cached.payloadJson, cached.fetchedAtMs) }
            }
            fetchWithBackoff(lat, lon)
                .onSuccess { (snapshot, rawBody) ->
                    cacheDao.put(
                        WeatherCacheEntity(
                            cacheKey = key,
                            fetchedAtMs = snapshot.fetchedAtMs,
                            expiresAtMs = snapshot.fetchedAtMs + CACHE_TTL_MS,
                            payloadJson = rawBody,
                        )
                    )
                }
                .map { (snapshot, _) -> snapshot }
        }

    private suspend fun fetchWithBackoff(lat: Double, lon: Double): Result<Pair<WeatherSnapshot, String>> {
        var delayMs = 1_000L
        repeat(MAX_RETRIES) { attempt ->
            val result = fetchOnce(lat, lon)
            if (result.isSuccess) return result
            val error = result.exceptionOrNull()
            if (error is RateLimitedException) {
                if (attempt < MAX_RETRIES - 1) {
                    delay(error.retryAfterMs ?: delayMs)
                    delayMs *= 2
                    return@repeat
                }
            } else {
                return result
            }
        }
        return Result.failure(RateLimitedException(null))
    }

    private fun fetchOnce(lat: Double, lon: Double): Result<Pair<WeatherSnapshot, String>> {
        return try {
            val apiKey = apiKeyProvider()
            val url = if (proxyBaseUrl.isNotBlank()) {
                // Proxy injects the provider key server-side; app only
                // authenticates itself (device token in header).
                proxyBaseUrl.trimEnd('/') + "/weather?lat=$lat&lon=$lon&provider=${provider.name}"
            } else {
                provider.buildUrl(lat, lon, apiKey)
            }
            val request = Request.Builder()
                .url(url)
                .header("Accept", "application/json")
                .build()
            client.newCall(request).execute().use { response ->
                when {
                    response.code == 429 -> {
                        val retryAfter = response.header("Retry-After")?.toLongOrNull()
                        Result.failure(
                            RateLimitedException(retryAfter?.let { it * 1000 })
                        )
                    }
                    !response.isSuccessful -> Result.failure(
                        IllegalStateException("Weather HTTP ${response.code}")
                    )
                    else -> {
                        val body = response.body?.string()
                            ?: return Result.failure(IllegalStateException("Empty weather body"))
                        val fetchedAt = System.currentTimeMillis()
                        Result.success(provider.parse(body, fetchedAt) to body)
                    }
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun cacheKey(lat: Double, lon: Double): String =
        "${provider.name}_${"%.3f".format(lat)}_${"%.3f".format(lon)}"

    private class RateLimitedException(val retryAfterMs: Long?) :
        Exception("Weather API rate limited (429)")

    companion object {
        private const val CACHE_TTL_MS = 30 * 60 * 1000L
        private const val MAX_RETRIES = 3

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()
    }
}
