package de.posentracker.app.data.weather

import de.posentracker.app.data.db.WeatherCacheDao
import de.posentracker.app.data.db.WeatherCacheEntity
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Repository tests against a local MockWebServer standing in for the
 * production weather proxy (see docs/WEATHER-PROXY.md). Verifies the
 * offline cache (30-min TTL, raw-body storage) and HTTP-429 retry.
 */
class WeatherRepositoryTest {

    private class FakeWeatherCacheDao : WeatherCacheDao {
        private val store = mutableMapOf<String, WeatherCacheEntity>()

        override suspend fun put(entry: WeatherCacheEntity) {
            store[entry.cacheKey] = entry
        }

        override suspend fun get(key: String): WeatherCacheEntity? = store[key]
    }

    private lateinit var server: MockWebServer
    private lateinit var dao: FakeWeatherCacheDao

    private val sampleJson = """
        {"current":{"temp_c":18.5,"pressure_mb":1015.0,"wind_kph":10.0,
        "condition":{"text":"Partly cloudy"}}}
    """.trimIndent()

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        dao = FakeWeatherCacheDao()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun repository(): WeatherRepository = WeatherRepository(
        client = WeatherRepository.defaultClient(),
        cacheDao = dao,
        provider = WeatherApiComProvider(),
        proxyBaseUrl = server.url("/").toString(),
        apiKeyProvider = { "unused-proxy-mode" },
    )

    private fun jsonResponse(code: Int, body: String = sampleJson): MockResponse =
        MockResponse()
            .setResponseCode(code)
            .setHeader("Content-Type", "application/json")
            .setBody(body)

    @Test
    fun forecastIsFetchedOnceAndThenServedFromCache() = runBlocking {
        server.enqueue(jsonResponse(200))
        val repository = repository()

        val first = repository.getForecast(52.52, 13.405).getOrThrow()
        assertEquals("weatherapi", first.provider)
        assertEquals(18.5f, first.temperatureC!!, 0.01f)
        assertEquals(1015f, first.pressureHpa!!, 0.01f)
        assertEquals("Partly cloudy", first.conditionText)

        val second = repository.getForecast(52.52, 13.405).getOrThrow()
        assertEquals(first, second)
        assertEquals(1, server.requestCount) // second call served from Room cache

        // Cache stores the raw provider body for consistent re-parsing.
        val expectedKey = "weatherapi_${"%.3f".format(52.52)}_${"%.3f".format(13.405)}"
        val cached = dao.get(expectedKey)!!
        assertEquals(sampleJson, cached.payloadJson)
    }

    @Test
    fun http429IsRetriedAndThenSucceeds() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "0"))
        server.enqueue(jsonResponse(200))

        val result = repository().getForecast(52.52, 13.405)

        assertTrue(result.isSuccess)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun http500FailsFastAndWritesNoCacheEntry() = runBlocking {
        server.enqueue(jsonResponse(500, "boom"))

        val result = repository().getForecast(52.52, 13.405)

        assertTrue(result.isFailure)
        assertEquals(1, server.requestCount) // non-429 errors are not retried
        val key = "weatherapi_${"%.3f".format(52.52)}_${"%.3f".format(13.405)}"
        assertEquals(null, dao.get(key))
    }

    @Test
    fun biteScoreHeuristicMapsPressureTrendAndWind() {
        assertEquals(5, BiteScore.heuristic(null, null, null))
        assertEquals(7, BiteScore.heuristic(1025f, null, 2f)) // high pressure
        assertEquals(8, BiteScore.heuristic(1025f, 2f, 0f)) // rising pressure
        assertEquals(1, BiteScore.heuristic(990f, null, 12f)) // low + storm
        assertEquals(0, BiteScore.heuristic(900f, -5f, 20f)) // clamped at 0
        assertEquals(3, BiteScore.heuristic(1015f, -3f, 9f))
    }

    @Test
    fun weatherApiDirectUrlCarriesCoordsAndKeyInDevMode() {
        val url = WeatherApiComProvider().buildUrl(52.52, 13.405, "KEY123")
        assertTrue(url.startsWith("https://api.weatherapi.com/v1/forecast.json?"))
        assertTrue(url.contains("key=KEY123"))
        assertTrue(url.contains("q=52.52,13.405"))
    }
}
