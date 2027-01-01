package de.posentracker.app.data.catchlog

import de.posentracker.app.data.db.CatchLogEntity
import java.time.Instant

/**
 * Serializes catch-log entries to CSV (RFC 4180) for export via SAF.
 *
 * Pure JVM logic (no Android dependencies apart from the entity data class),
 * so the quoting/escaping rules are unit-testable. Numbers use the
 * locale-independent [Float.toString]/[Double.toString] form ("42.5"),
 * dates are ISO-8601 UTC. The raw weather snapshot JSON is intentionally
 * not exported (provider-specific, not user data).
 */
object CatchLogCsv {

    const val HEADER = "date,species,length_cm,weight_g,bait,rig,lat,lon,notes"

    fun toCsv(entries: List<CatchLogEntity>): String = buildString {
        append(HEADER).append("\r\n")
        for (entry in entries) {
            appendRow(
                listOf(
                    Instant.ofEpochMilli(entry.dateMs).toString(),
                    entry.species,
                    entry.lengthCm?.toString() ?: "",
                    entry.weightG?.toString() ?: "",
                    entry.bait,
                    entry.rig,
                    entry.lat?.toString() ?: "",
                    entry.lon?.toString() ?: "",
                    entry.notes,
                )
            )
        }
    }

    private fun StringBuilder.appendRow(fields: List<String>) {
        fields.forEachIndexed { index, field ->
            if (index > 0) append(',')
            append(escape(field))
        }
        append("\r\n")
    }

    /** RFC 4180: fields containing comma, quote or line breaks are quoted; inner quotes are doubled. */
    private fun escape(field: String): String =
        if (field.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) {
            "\"" + field.replace("\"", "\"\"") + "\""
        } else {
            field
        }
}
