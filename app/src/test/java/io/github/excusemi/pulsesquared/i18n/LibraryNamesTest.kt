package io.github.excusemi.pulsesquared.i18n

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.avmedia.gshockapi.io.ActivityModels
import org.avmedia.gshockapi.io.ActivityNames
import org.avmedia.gshockapi.io.NotificationSoundCodec
import org.avmedia.gshockapi.io.TrainingAlertCodec
import org.avmedia.gshockapi.model.WorkoutSports
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Every name the watch library gives in English has a string resource under its id, whose English is the library's:
 * a new sport, activity or alert choice in the library fails here until the app has its text (Dutch by TranslationsTest).
 */
@RunWith(RobolectricTestRunner::class)
class LibraryNamesTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test fun everySportHasItsText() {
        val wrong = WorkoutSports.NAMES.filter { (code, name) -> LibraryNames.SPORTS[code]?.let(context::getString) != name }
        assertEquals(emptyMap<Int, String>(), wrong)
    }

    @Test fun everyActivityHasItsText() {
        val codes = (0..255).filter { ActivityNames.known(it) }
        val wrong = codes.filter { LibraryNames.activityRes(null, it)?.let(context::getString) != ActivityNames.name(it) } +
            ActivityModels.offered(ActivityModels.H5600).filter { LibraryNames.activityRes(ActivityModels.H5600, it)?.let(context::getString) != ActivityModels.name(ActivityModels.H5600, it) }
        assertEquals(emptyList<Int>(), wrong)
    }

    @Test fun aWatchRepeatOutsideTheChoicesIsKeptAsAChoice() {
        assertEquals(listOf(0, 1, 2, 3, 5, 10, 255), LibraryNames.repeatChoices(3))
        assertEquals(listOf(0, 1, 2, 3, 4, 5, 10, 255), LibraryNames.repeatChoices(4))
    }

    /** The library's names in its order; the ones the app words more plainly than the library does. */
    @Test fun everyNotificationEventHasItsText() {
        val plain = mapOf(
            "Breathing, SpO2 and stress done" to "Measurement finished (breathing, SpO2, stress)",
            "GPS fix" to "GPS signal found", "Log full" to "Memory full",
            "MS alert (meaning not confirmed)" to "Unknown alert", // never shown: no group of the page lists it
        )
        assertEquals(NotificationSoundCodec.EVENTS.map { plain[it] ?: it }, LibraryNames.NOTIFICATION_EVENTS.map(context::getString))
        assertEquals(plain.keys, plain.keys.intersect(NotificationSoundCodec.EVENTS.toSet()))
        // The event nobody can explain has no switch.
        assertEquals(emptyList<Int>(), io.github.excusemi.pulsesquared.ui.watchhealth.EVENT_GROUPS.flatMap { it.second }.filter { NotificationSoundCodec.EVENTS[it].startsWith("MS alert") })
    }
}
