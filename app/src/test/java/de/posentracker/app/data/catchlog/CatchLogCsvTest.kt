package de.posentracker.app.data.catchlog

import de.posentracker.app.data.db.CatchLogEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CatchLogCsvTest {

    private fun entry(
        species: String = "Karpfen",
        lengthCm: Float? = null,
        weightG: Float? = null,
        bait: String = "",
        rig: String = "",
        lat: Double? = null,
        lon: Double? = null,
        notes: String = "",
    ) = CatchLogEntity(
        dateMs = 0L,
        species = species,
        lengthCm = lengthCm,
        weightG = weightG,
        bait = bait,
        rig = rig,
        lat = lat,
        lon = lon,
        notes = notes,
    )

    private fun lines(csv: String): List<String> = csv.removeSuffix("\r\n").split("\r\n")

    @Test
    fun headerOnlyForEmptyList() {
        assertEquals(CatchLogCsv.HEADER + "\r\n", CatchLogCsv.toCsv(emptyList()))
    }

    @Test
    fun fullEntryIsSerialized() {
        val csv = CatchLogCsv.toCsv(
            listOf(
                entry(
                    lengthCm = 42.5f,
                    weightG = 3200f,
                    bait = "Wurm",
                    rig = "Grundmontage",
                    lat = 52.52,
                    lon = 13.405,
                    notes = "Schöner Aal",
                )
            )
        )
        assertEquals(
            listOf(
                CatchLogCsv.HEADER,
                "1970-01-01T00:00:00Z,Karpfen,42.5,3200.0,Wurm,Grundmontage,52.52,13.405,Schöner Aal",
            ),
            lines(csv),
        )
    }

    @Test
    fun missingOptionalFieldsBecomeEmptyColumns() {
        val csv = CatchLogCsv.toCsv(listOf(entry(species = "Barsch")))
        val expected = listOf("1970-01-01T00:00:00Z", "Barsch", "", "", "", "", "", "", "")
            .joinToString(",")
        assertEquals(expected, lines(csv)[1])
    }

    @Test
    fun fieldsWithCommaQuoteOrNewlineAreQuoted() {
        val csv = CatchLogCsv.toCsv(
            listOf(
                entry(
                    bait = "Made, rot",
                    notes = "Er sagte \"Top\"\nZweite Zeile",
                )
            )
        )
        assertTrue(csv.contains("\"Made, rot\""))
        assertTrue(csv.contains("\"Er sagte \"\"Top\"\"\nZweite Zeile\""))
    }

    @Test
    fun everyEntryGetsOwnRow() {
        val csv = CatchLogCsv.toCsv(listOf(entry(species = "A"), entry(species = "B")))
        assertEquals(3, lines(csv).size)
        assertTrue(lines(csv)[1].contains(",A,"))
        assertTrue(lines(csv)[2].contains(",B,"))
    }
}
