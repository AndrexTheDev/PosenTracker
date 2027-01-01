package de.posentracker.app.ui.screens

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import de.posentracker.app.PosenTrackerApp
import de.posentracker.app.data.prefs.AppSettings
import de.posentracker.app.tracking.SensitivityPreset
import kotlinx.coroutines.launch

class SettingsViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as PosenTrackerApp
    val settings = app.settingsRepository.settings

    fun update(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch {
            app.settingsRepository.save(transform(app.settingsRepository.currentSettings))
        }
    }
}

@Composable
fun SettingsScreen(viewModel: SettingsViewModel = viewModel()) {
    val settings by viewModel.settings.collectAsState(initial = AppSettings())

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
    ) {
        Text("Einstellungen", style = MaterialTheme.typography.headlineSmall)

        Text("Empfindlichkeit", style = MaterialTheme.typography.titleMedium)
        Row {
            SensitivityPreset.ALL.forEach { preset ->
                val selected = settings.presetName == preset.name
                Button(
                    onClick = { viewModel.update { it.copy(presetName = preset.name) } },
                    enabled = !selected,
                    modifier = Modifier.weight(1f).padding(2.dp),
                ) { Text(preset.name) }
            }
        }
        if (settings.presetName == SensitivityPreset.CUSTOM.name) {
            Text("Dip-Schwelle: ${"%.0f".format(settings.customDipThresholdPx)} px")
            Slider(
                value = settings.customDipThresholdPx,
                onValueChange = { v -> viewModel.update { it.copy(customDipThresholdPx = v) } },
                valueRange = 3f..20f,
            )
            Text("Lift-Schwelle: ${"%.0f".format(settings.customLiftThresholdPx)} px")
            Slider(
                value = settings.customLiftThresholdPx,
                onValueChange = { v -> viewModel.update { it.copy(customLiftThresholdPx = v) } },
                valueRange = 3f..20f,
            )
        }

        Text("Tracker", style = MaterialTheme.typography.titleMedium)
        Row {
            Button(
                onClick = { viewModel.update { it.copy(trackerBackend = "template") } },
                enabled = settings.trackerBackend != "template",
                modifier = Modifier.weight(1f).padding(2.dp),
            ) { Text("Template") }
            Button(
                onClick = { viewModel.update { it.copy(trackerBackend = "nano") } },
                enabled = settings.trackerBackend != "nano",
                modifier = Modifier.weight(1f).padding(2.dp),
            ) { Text("NanoTrack (OpenCV)") }
        }
        Text(
            "Template (Standard): dependency-frei, schnell. NanoTrack: lernbasiertes " +
                "OpenCV-Tracking (experimentell), kann bei Signalverlust robuster sein, " +
                "kostet aber CPU. Wirkt ab dem nächsten Tracking-Start; bei Fehlern " +
                "automatischer Fallback aufs Template.",
            style = MaterialTheme.typography.bodySmall,
        )

        Text("Detektor", style = MaterialTheme.typography.titleMedium)
        Row {
            Button(
                onClick = { viewModel.update { it.copy(detectorBackend = "none") } },
                enabled = settings.detectorBackend != "none",
                modifier = Modifier.weight(1f).padding(2.dp),
            ) { Text("Aus") }
            Button(
                onClick = { viewModel.update { it.copy(detectorBackend = "nanodet") } },
                enabled = settings.detectorBackend != "nanodet",
                modifier = Modifier.weight(1f).padding(2.dp),
            ) { Text("NanoDet (OpenCV)") }
        }
        Text(
            "Standard: aus (Pose wird angetippt). NanoDet ist experimentell für die " +
                "automatische Wiedererfassung nach Signalverlust und braucht ein " +
                "trainiertes Float-Modell (Phase 2) — es wird noch nicht mitgeliefert; " +
                "ohne Modell bleibt die App wirkungsgleich zu Aus. Wirkt ab dem " +
                "nächsten Tracking-Start.",
            style = MaterialTheme.typography.bodySmall,
        )

        Text("Alarme", style = MaterialTheme.typography.titleMedium)
        SettingSwitch("Ton (SoundPool)", settings.soundEnabled) { enabled ->
            viewModel.update { it.copy(soundEnabled = enabled) }
        }
        SettingSwitch("Sprachausgabe (TTS)", settings.ttsEnabled) { enabled ->
            viewModel.update { it.copy(ttsEnabled = enabled) }
        }
        SettingSwitch("Vibration", settings.vibrationEnabled) { enabled ->
            viewModel.update { it.copy(vibrationEnabled = enabled) }
        }
        Text("Lautstärke: ${"%.0f".format(settings.alertVolume * 100)} %")
        Slider(
            value = settings.alertVolume,
            onValueChange = { v -> viewModel.update { it.copy(alertVolume = v) } },
            valueRange = 0.1f..1f,
        )

        SettingSwitch("Nachtmodus (blendfrei)", settings.nightMode) { enabled ->
            viewModel.update { it.copy(nightMode = enabled) }
        }

        Text("Aufzeichnung", style = MaterialTheme.typography.titleMedium)
        SettingSwitch("Ereignis-Clips (lokal, ohne Ton)", settings.eventClipsEnabled) { enabled ->
            viewModel.update { it.copy(eventClipsEnabled = enabled) }
        }
        Text(
            "Kurze Clips um Biss-Events (ca. -5 s bis +3 s) als MP4 im Videos-Ordner " +
                "PosenTracker. Automatische Löschung nach 7 Tagen. " +
                "Wirkt ab dem nächsten Tracking-Start; pausiert bei Hitze (Thermal ≥ MODERATE).",
            style = MaterialTheme.typography.bodySmall,
        )

        Text("Wetter & Prognose", style = MaterialTheme.typography.titleMedium)
        Text(
            "Kommerzielle Free-Tiers: WeatherAPI.com oder OpenWeatherMap " +
                "(mit Attribution). Das kostenlose Open-Meteo-Tier ist strikt " +
                "nicht-kommerziell und wird nicht genutzt.",
            style = MaterialTheme.typography.bodySmall,
        )
        Row {
            Button(
                onClick = { viewModel.update { it.copy(weatherProvider = "weatherapi") } },
                enabled = settings.weatherProvider != "weatherapi",
                modifier = Modifier.weight(1f).padding(2.dp),
            ) { Text("WeatherAPI.com") }
            Button(
                onClick = { viewModel.update { it.copy(weatherProvider = "openweathermap") } },
                enabled = settings.weatherProvider != "openweathermap",
                modifier = Modifier.weight(1f).padding(2.dp),
            ) { Text("OpenWeatherMap") }
        }
        OutlinedTextField(
            value = settings.proxyBaseUrl,
            onValueChange = { v -> viewModel.update { it.copy(proxyBaseUrl = v) } },
            label = { Text("Server-Proxy Basis-URL (Keys nie in der APK)") },
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = settings.apiKey,
            onValueChange = { v -> viewModel.update { it.copy(apiKey = v) } },
            label = { Text("API-Key (nur Dev; Prod: Proxy)") },
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            "Attribution: Wetterdaten © WeatherAPI.com bzw. © OpenWeatherMap. " +
                "Biss-Score ist eine Heuristik (Druck/Wind), keine Garantie.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun SettingSwitch(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(label, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
