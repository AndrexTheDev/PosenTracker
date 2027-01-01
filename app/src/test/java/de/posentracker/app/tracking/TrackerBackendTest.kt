package de.posentracker.app.tracking

import org.junit.Assert.assertEquals
import org.junit.Test

class TrackerBackendTest {

    @Test
    fun templateIsDefault() {
        assertEquals(TrackerBackend.TEMPLATE, TrackerBackend.fromSetting(null))
        assertEquals(TrackerBackend.TEMPLATE, TrackerBackend.fromSetting("template"))
    }

    @Test
    fun nanoIsSelectable() {
        assertEquals(TrackerBackend.NANO, TrackerBackend.fromSetting("nano"))
    }

    @Test
    fun unknownFallsBackToTemplate() {
        assertEquals(TrackerBackend.TEMPLATE, TrackerBackend.fromSetting("vit"))
        assertEquals(TrackerBackend.TEMPLATE, TrackerBackend.fromSetting(""))
        assertEquals(TrackerBackend.TEMPLATE, TrackerBackend.fromSetting("csrt"))
    }
}
