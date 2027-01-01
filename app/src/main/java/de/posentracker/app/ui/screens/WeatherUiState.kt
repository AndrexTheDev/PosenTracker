package de.posentracker.app.ui.screens

import de.posentracker.app.data.weather.WeatherSnapshot

/** UI state for the weather / bite-score card on the live tracking screen. */
enum class WeatherStatus { IDLE, LOADING, LOADED, UNAVAILABLE_LOCATION, ERROR }

/**
 * @param snapshot latest forecast snapshot; kept across refreshes/errors so
 *   the card can fall back to the cached forecast when offline.
 */
data class WeatherUiState(
    val status: WeatherStatus = WeatherStatus.IDLE,
    val snapshot: WeatherSnapshot? = null,
    val errorText: String? = null,
)

/** Maps a repository result to UI state, keeping the previous snapshot on errors. */
fun weatherUiStateFor(result: Result<WeatherSnapshot>, previous: WeatherSnapshot?): WeatherUiState =
    if (result.isSuccess) {
        WeatherUiState(WeatherStatus.LOADED, snapshot = result.getOrThrow())
    } else {
        WeatherUiState(
            status = WeatherStatus.ERROR,
            snapshot = previous,
            errorText = result.exceptionOrNull()?.message,
        )
    }
