package de.posentracker.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import de.posentracker.app.data.prefs.AppSettings
import de.posentracker.app.ui.screens.CatchLogScreen
import de.posentracker.app.ui.screens.LiveTrackingScreen
import de.posentracker.app.ui.screens.OnboardingScreen
import de.posentracker.app.ui.screens.SettingsScreen
import de.posentracker.app.ui.screens.VideoTestScreen
import de.posentracker.app.ui.theme.PosenTrackerTheme

private enum class Screen(val label: String) {
    LIVE("Tracking"),
    VIDEO_TEST("Video-Test"),
    CATCH_LOG("Fangbuch"),
    SETTINGS("Einstellungen"),
}

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as PosenTrackerApp

        setContent {
            val settings by app.settingsRepository.settings
                .collectAsState(initial = AppSettings())

            var cameraGranted by remember {
                mutableStateOf(
                    ContextCompat.checkSelfPermission(
                        this@MainActivity,
                        Manifest.permission.CAMERA,
                    ) == PackageManager.PERMISSION_GRANTED
                )
            }
            val permissionLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestMultiplePermissions()
            ) { result ->
                cameraGranted = result[Manifest.permission.CAMERA] == true
            }

            PosenTrackerTheme(darkTheme = settings.nightMode) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    if (!cameraGranted) {
                        OnboardingScreen(
                            onRequestPermissions = {
                                permissionLauncher.launch(
                                    arrayOf(
                                        Manifest.permission.CAMERA,
                                        Manifest.permission.POST_NOTIFICATIONS,
                                        Manifest.permission.ACCESS_FINE_LOCATION,
                                    )
                                )
                            },
                        )
                    } else {
                        var screen by remember { mutableStateOf(Screen.LIVE) }
                        Column(modifier = Modifier.fillMaxSize()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(8.dp),
                            ) {
                                Screen.entries.forEach { entry ->
                                    Button(
                                        onClick = { screen = entry },
                                        modifier = Modifier
                                            .weight(1f)
                                            .padding(horizontal = 2.dp),
                                    ) {
                                        Text(entry.label)
                                    }
                                }
                            }
                            when (screen) {
                                Screen.LIVE -> LiveTrackingScreen()
                                Screen.VIDEO_TEST -> VideoTestScreen()
                                Screen.CATCH_LOG -> CatchLogScreen()
                                Screen.SETTINGS -> SettingsScreen()
                            }
                        }
                    }
                }
            }
        }
    }
}
