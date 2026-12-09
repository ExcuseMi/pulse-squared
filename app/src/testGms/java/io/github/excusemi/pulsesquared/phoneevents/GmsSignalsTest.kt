package io.github.excusemi.pulsesquared.phoneevents

import com.google.android.gms.location.ActivityTransition
import com.google.android.gms.location.DetectedActivity
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.SleepSegmentEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Play services' constants map to the app's own types; what the app does not listen for gives nothing. */
class GmsSignalsTest {
    @Test fun transitionsAreTheAppsActivities() {
        assertEquals(Sensed.Activity(PhoneActivity.IN_VEHICLE, true, 5L),
            GmsSignals.transition(DetectedActivity.IN_VEHICLE, ActivityTransition.ACTIVITY_TRANSITION_ENTER, 5L))
        assertEquals(Sensed.Activity(PhoneActivity.ON_FOOT, false, null),
            GmsSignals.transition(DetectedActivity.ON_FOOT, ActivityTransition.ACTIVITY_TRANSITION_EXIT, null))
        assertNull("tilting", GmsSignals.transition(DetectedActivity.TILTING, ActivityTransition.ACTIVITY_TRANSITION_ENTER, null))
        assertEquals(PhoneActivity.entries.toSet(), GmsSignals.ACTIVITY_TYPES.values.toSet())
    }

    @Test fun geofenceTransitionsAreCrossingsADwellIsNothing() {
        assertEquals(Sensed.PlaceCrossed("home", true), GmsSignals.crossing("home", Geofence.GEOFENCE_TRANSITION_ENTER))
        assertEquals(Sensed.PlaceCrossed("area:1", false), GmsSignals.crossing("area:1", Geofence.GEOFENCE_TRANSITION_EXIT))
        assertNull(GmsSignals.crossing("home", Geofence.GEOFENCE_TRANSITION_DWELL))
    }

    @Test fun onlyASuccessfulSegmentIsANight() {
        assertTrue(GmsSignals.segment(1, 2, SleepSegmentEvent.STATUS_SUCCESSFUL).successful)
        assertFalse(GmsSignals.segment(1, 2, SleepSegmentEvent.STATUS_MISSING_DATA).successful)
        assertFalse(GmsSignals.segment(1, 2, SleepSegmentEvent.STATUS_NOT_DETECTED).successful)
    }

    @Test fun theseBuildsSenseEverything() {
        assertEquals(Sensing.entries.toSet(), io.github.excusemi.pulsesquared.flavor.Flavor.sensing.supported)
        assertEquals(emptySet<PhoneSource>(), SensingSupport.missing(GmsSensing.supported))
    }
}
