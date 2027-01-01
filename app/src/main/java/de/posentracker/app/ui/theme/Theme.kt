package de.posentracker.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * High-contrast night-fishing theme: blend-free dark mode with large
 * touch targets (wet hands) and strong signal colors.
 */
private val NightColors = darkColorScheme(
    primary = Color(0xFF7FD4FF),
    onPrimary = Color(0xFF06202E),
    secondary = Color(0xFFFFD54F),
    onSecondary = Color(0xFF3A2E00),
    background = Color(0xFF05090F),
    surface = Color(0xFF0B1220),
    onBackground = Color(0xFFF2F7FB),
    onSurface = Color(0xFFF2F7FB),
    error = Color(0xFFFF8A80),
)

private val DayColors = lightColorScheme(
    primary = Color(0xFF0B5C7A),
    onPrimary = Color(0xFFFFFFFF),
    secondary = Color(0xFF8A6D00),
    onSecondary = Color(0xFFFFFFFF),
    background = Color(0xFFF7FAFC),
    surface = Color(0xFFFFFFFF),
    onBackground = Color(0xFF0B1220),
    onSurface = Color(0xFF0B1220),
    error = Color(0xFFB3261E),
)

@Composable
fun PosenTrackerTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) NightColors else DayColors,
        shapes = MaterialTheme.shapes.copy(
            medium = RoundedCornerShape(12.dp),
            large = RoundedCornerShape(16.dp),
        ),
        content = content,
    )
}
