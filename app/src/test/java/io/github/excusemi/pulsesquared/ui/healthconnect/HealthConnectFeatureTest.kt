package io.github.excusemi.pulsesquared.ui.healthconnect

import io.github.excusemi.pulsesquared.history.WorkoutRow
import io.github.excusemi.pulsesquared.plugin.healthconnect.RecordPlanner
import io.github.excusemi.pulsesquared.plugin.healthconnect.RecordType
import io.github.excusemi.pulsesquared.plugin.healthconnect.SinkStatus
import io.github.excusemi.pulsesquared.plugins.HistoryRecords
import io.github.excusemi.pulsesquared.ui.healthconnect.HealthConnectFeature.Kind
import io.github.excusemi.pulsesquared.ui.healthconnect.HealthConnectFeature.State
import io.github.excusemi.pulsesquared.ui.today.FirstRun
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Health Connect's status line in Settings, its first-run step and the "sent" note, from the plugin's own state. */
class HealthConnectFeatureTest {
    private val counts = mapOf(RecordType.STEPS to 40L, RecordType.SLEEP to 3L, RecordType.RESTING_HEART_RATE to 2L, RecordType.HEART_RATE to 3L, RecordType.EXERCISE to 1L, RecordType.DISTANCE to 1L)

    @Test fun offIsOff() {
        assertEquals(State.Off, HealthConnectFeature.state(SinkStatus.AVAILABLE, on = false, missing = true, counts = counts, lastWrite = "2026-11-30T14:20:00"))
    }

    @Test fun onNamesWhatItSentAndWhen() {
        val s = HealthConnectFeature.state(SinkStatus.AVAILABLE, on = true, missing = false, counts = counts, lastWrite = "2026-11-30T14:20:05")
        assertEquals(State.On(listOf(Kind.STEPS, Kind.SLEEP, Kind.HEART_RATE, Kind.WORKOUTS), LocalDateTime.of(2026, 11, 30, 14, 20, 5)), s)
        val nothing = HealthConnectFeature.state(SinkStatus.AVAILABLE, on = true, missing = false, counts = emptyMap(), lastWrite = null)
        assertEquals(State.On(emptyList(), null), nothing)
    }

    @Test fun missingPermissionsAreAProblemSaidAsRemovedOnceItWrote() {
        assertEquals(State.NoPermission(removed = true), HealthConnectFeature.state(SinkStatus.AVAILABLE, true, true, counts, "2026-11-30T14:20:00"))
        assertEquals(State.NoPermission(removed = false), HealthConnectFeature.state(SinkStatus.AVAILABLE, true, true, emptyMap(), null))
    }

    /** Only the route permission missing (users who allowed the nine before routes came): one still needed. */
    @Test fun someMissingSayHowManyAreStillNeeded() {
        assertEquals(State.NoPermission(removed = true, stillNeeded = 1), HealthConnectFeature.state(SinkStatus.AVAILABLE, true, true, counts, "2026-11-30T14:20:00", missingCount = 1))
        val all = io.github.excusemi.pulsesquared.plugin.healthconnect.HealthConnectPlugin.ACCESS.androidPermissions.size
        assertEquals(State.NoPermission(removed = false), HealthConnectFeature.state(SinkStatus.AVAILABLE, true, true, emptyMap(), null, missingCount = all))
    }

    @Test fun withoutHealthConnectOnThePhoneThatIsTheLineOnOrOff() {
        assertEquals(State.Unavailable(update = false), HealthConnectFeature.state(SinkStatus.NOT_INSTALLED, on = false, missing = false, counts = emptyMap(), lastWrite = null))
        assertEquals(State.Unavailable(update = false), HealthConnectFeature.state(SinkStatus.NOT_INSTALLED, on = true, missing = false, counts = counts, lastWrite = null))
        assertEquals(State.Unavailable(update = true), HealthConnectFeature.state(SinkStatus.UPDATE_REQUIRED, on = true, missing = false, counts = counts, lastWrite = null))
    }

    @Test fun eachStateHasItsOneAction() {
        assertEquals(HcAction.TURN_ON, actionOf(State.Off))
        assertEquals(HcAction.ALLOW, actionOf(State.NoPermission(true)))
        assertEquals(HcAction.INSTALL, actionOf(State.Unavailable(false)))
        assertNull(actionOf(State.On(listOf(Kind.STEPS), null)))
    }

    @Test fun theLastWriteIsATimeTodayElseWithItsDate() {
        val at = LocalDateTime.of(2026, 11, 30, 14, 20)
        assertEquals("14:20", HealthConnectFeature.sentAt(at, LocalDate.of(2026, 11, 30), hour24 = true, Locale.UK))
        assertEquals("30 Nov 14:20", HealthConnectFeature.sentAt(at, LocalDate.of(2026, 12, 1), hour24 = true, Locale.UK))
    }

    /** The keys the app asks are the ones the plugin writes under. */
    @Test fun theNoteAsksTheLedgerByThePluginsOwnKeys() {
        assertEquals("sleep/2026-11-29", HealthConnectFeature.nightKey("2026-11-29"))
        assertNull(HealthConnectFeature.nightKey("not a date"))
        val w = WorkoutRow(1_764_500_000_000L, 1, "Running", totalSec = 1800)
        val planned = RecordPlanner(ZoneId.of("UTC")).workout(HistoryRecords.workout(w))
        assertEquals(planned.first().key, HealthConnectFeature.workoutKey(w))
    }

    @Test fun theNoteShowsOnlyForAWrittenRecordWhileThePluginIsOn() {
        val keys = setOf("plugin.health_connect.written.sleep_2F2026-11-29@watch1", "plugin.health_connect.written.steps_2F2026-11-29T10_3A00@watch1")
        assertTrue(HealthConnectFeature.sent(on = true, storeKeys = keys, ledgerKey = "sleep/2026-11-29"))
        assertFalse("another night", HealthConnectFeature.sent(on = true, storeKeys = keys, ledgerKey = "sleep/2026-11-28"))
        assertFalse("the plugin is off", HealthConnectFeature.sent(on = false, storeKeys = keys, ledgerKey = "sleep/2026-11-29"))
        assertFalse(HealthConnectFeature.sent(on = true, storeKeys = keys, ledgerKey = null))
    }

    @Test fun theFirstRunStepShowsOnlyWithHealthConnectAndIsDoneWhenOn() {
        assertNull(FirstRun.healthConnectStep(available = false, on = false))
        assertNull(FirstRun.healthConnectStep(available = false, on = true))
        assertEquals(false, FirstRun.healthConnectStep(available = true, on = false))
        assertEquals(true, FirstRun.healthConnectStep(available = true, on = true))
    }
}
