package de.posentracker.app

import android.app.Application
import androidx.room.Room
import de.posentracker.app.data.db.AppDatabase
import de.posentracker.app.data.prefs.SettingsRepository

/**
 * Manual dependency graph (no DI framework — keeps the APK lean and the
 * graph explicit). All state is local/offline-first.
 */
class PosenTrackerApp : Application() {

    lateinit var database: AppDatabase
        private set

    lateinit var settingsRepository: SettingsRepository
        private set

    override fun onCreate() {
        super.onCreate()
        database = Room.databaseBuilder(this, AppDatabase::class.java, "posentracker.db")
            .build()
        settingsRepository = SettingsRepository(this)
    }
}
