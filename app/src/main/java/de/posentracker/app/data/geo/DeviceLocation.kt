package de.posentracker.app.data.geo

import android.content.Context
import android.location.LocationManager

/**
 * Last-known device location (no active GPS fix request).
 *
 * Used for the optional catch-log pin (stays on device) and as the
 * approximate position for the weather forecast. Returns null when no
 * location permission is granted or no fix is cached by the system.
 */
object DeviceLocation {

    fun lastKnown(context: Context): Pair<Double, Double>? {
        val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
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
