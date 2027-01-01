package de.posentracker.app

import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Instrumented smoke test: MainActivity must launch without crashing
 * (shows the permission onboarding when CAMERA is not granted, which is
 * the default state on a fresh emulator). Camera/tracking itself is
 * covered by the JVM unit tests for the signal processor and tracker.
 */
@RunWith(AndroidJUnit4::class)
class MainActivitySmokeTest {

    @Test
    fun activityLaunchesWithoutCrashing() {
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        scenario.onActivity { activity ->
            assertFalse(activity.isFinishing)
            assertFalse(activity.isDestroyed)
        }
        scenario.close()
    }
}
