package de.posentracker.app.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * Onboarding with honest expectation management: waves, sun glare and
 * camera shake can cause false alarms or missed bites. The detection
 * score reflects a motion pattern — never a guaranteed bite.
 */
@Composable
fun OnboardingScreen(onRequestPermissions: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
    ) {
        Text("PosenTracker", style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(8.dp))
        Text(
            "Optische Live-Überwachung deiner Angelpose per Smartphone-Kamera — " +
                "offline, ohne Account, mit Echtzeit-Bissalarmen.",
            style = MaterialTheme.typography.bodyLarge,
        )
        Spacer(Modifier.height(16.dp))
        Text("Wichtig zu wissen", style = MaterialTheme.typography.titleMedium)
        Text(
            "• Wellengang, Sonnenglitzern und Kamerawackeln können Fehlalarme " +
                "oder verpasste Signale verursachen.\n" +
                "• Der Erkennungs-Score bildet ein Bewegungsmuster ab — " +
                "keinen garantierten Biss.\n" +
                "• Alles bleibt lokal auf deinem Gerät. Angelspots sind privat.\n" +
                "• Tipp: Teste deine Montage zuerst im „Video-Test“-Modus mit " +
                "eigenen Gewässeraufnahmen.",
            style = MaterialTheme.typography.bodyMedium,
        )
        Spacer(Modifier.height(24.dp))
        Button(onClick = onRequestPermissions) {
            Text("Kamera-Berechtigung erteilen")
        }
    }
}
