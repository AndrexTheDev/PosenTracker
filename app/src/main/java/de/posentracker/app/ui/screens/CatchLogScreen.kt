package de.posentracker.app.ui.screens

import android.app.Application
import android.content.Context
import android.location.LocationManager
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import de.posentracker.app.PosenTrackerApp
import de.posentracker.app.data.db.CatchLogEntity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class CatchLogViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as PosenTrackerApp

    private val _entries = MutableStateFlow<List<CatchLogEntity>>(emptyList())
    val entries: StateFlow<List<CatchLogEntity>> = _entries

    init {
        viewModelScope.launch {
            app.database.catchLogDao().observeAll().collect { _entries.value = it }
        }
    }

    fun add(entry: CatchLogEntity) {
        viewModelScope.launch {
            app.database.catchLogDao().insert(entry)
        }
    }

    fun delete(id: Long) {
        viewModelScope.launch {
            app.database.catchLogDao().delete(id)
        }
    }

    /** Last known GPS fix (private pin, stays on device). */
    fun lastKnownLocation(): Pair<Double, Double>? {
        val manager = getApplication<Context>()
            .getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            ?: return null
        val providers = listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
        )
        for (provider in providers) {
            val location = try {
                manager.getLastKnownLocation(provider)
            } catch (_: SecurityException) {
                null
            }
            if (location != null) return location.latitude to location.longitude
        }
        return null
    }
}

@Composable
fun CatchLogScreen(viewModel: CatchLogViewModel = viewModel()) {
    val entries by viewModel.entries.collectAsState()

    var species by remember { mutableStateOf("") }
    var length by remember { mutableStateOf("") }
    var weight by remember { mutableStateOf("") }
    var bait by remember { mutableStateOf("") }
    var rig by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var pin by remember { mutableStateOf<Pair<Double, Double>?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
    ) {
        Text("Fangbuch (offline, ohne Account)", style = MaterialTheme.typography.headlineSmall)

        OutlinedTextField(
            value = species, onValueChange = { species = it },
            label = { Text("Art") }, modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = length, onValueChange = { length = it },
            label = { Text("Länge (cm)") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = weight, onValueChange = { weight = it },
            label = { Text("Gewicht (g)") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = bait, onValueChange = { bait = it },
            label = { Text("Köder") }, modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = rig, onValueChange = { rig = it },
            label = { Text("Montage") }, modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = notes, onValueChange = { notes = it },
            label = { Text("Notizen") }, modifier = Modifier.fillMaxWidth(),
        )
        Row {
            Button(onClick = { pin = viewModel.lastKnownLocation() }) {
                Text("GPS-Pin setzen")
            }
            Text(
                pin?.let { " ${"%.5f".format(it.first)}, ${"%.5f".format(it.second)}" } ?: "",
                modifier = Modifier.padding(start = 8.dp),
            )
        }
        Button(
            onClick = {
                if (species.isBlank()) return@Button
                viewModel.add(
                    CatchLogEntity(
                        dateMs = System.currentTimeMillis(),
                        species = species.trim(),
                        lengthCm = length.toFloatOrNull(),
                        weightG = weight.toFloatOrNull(),
                        bait = bait.trim(),
                        rig = rig.trim(),
                        lat = pin?.first,
                        lon = pin?.second,
                        notes = notes.trim(),
                    )
                )
                species = ""
                length = ""
                weight = ""
                bait = ""
                rig = ""
                notes = ""
                pin = null
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Eintrag speichern") }

        val dateFormat = remember { SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.GERMAN) }
        entries.forEach { entry ->
            Column(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Text(
                    "${dateFormat.format(Date(entry.dateMs))} · ${entry.species}" +
                        (entry.lengthCm?.let { " · ${it} cm" } ?: "") +
                        (entry.weightG?.let { " · ${it} g" } ?: "") +
                        (entry.bait.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Button(onClick = { viewModel.delete(entry.id) }) { Text("Löschen") }
            }
        }
    }
}
