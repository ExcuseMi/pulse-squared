package io.github.excusemi.pulsesquared.screenshots

import io.github.excusemi.pulsesquared.phoneevents.PhoneSource
import io.github.excusemi.pulsesquared.phoneevents.PhoneStatus
import io.github.excusemi.pulsesquared.phoneevents.Place
import io.github.excusemi.pulsesquared.phoneevents.SourceState
import io.github.excusemi.pulsesquared.ui.settings.PhoneEventsContent
import io.github.excusemi.pulsesquared.ui.settings.PhoneEventsUi
import org.junit.Test
import org.robolectric.annotation.Config

/** App settings > Phone events: all off (the default), and on with places and a source turned off for a permission. */
class PhoneEventsScreenshotTest : ScreenshotTest() {
    private val on = PhoneEventsUi(
        status = PhoneStatus(driving = false, activity = "WALKING", asleep = false, atHome = false, areas = listOf("Work"), dnd = "PRIORITY", charging = true, battery = 80),
        sources = mapOf(
            PhoneSource.DRIVING to SourceState(false, PhoneSource.DRIVING.deniedReason("android.permission.ACTIVITY_RECOGNITION")),
            PhoneSource.SLEEP to SourceState(true), PhoneSource.HOME to SourceState(true), PhoneSource.DND to SourceState(true), PhoneSource.CHARGING to SourceState(true),
        ),
        home = Place("home", "Home", 0.0, 0.0, 150),
        areas = listOf(Place("area:1", "Work", 0.0, 0.0, 300), Place("area:2", "Gym", 0.0, 0.0, 120)),
    )

    @Test fun offLight() = snap("phone_events_off", false) { PhoneEventsContent(PhoneEventsUi()) }
    @Test fun offDark() = snap("phone_events_off", true) { PhoneEventsContent(PhoneEventsUi()) }
    @Test fun onLight() = snap("phone_events_on", false) { PhoneEventsContent(on) }
    @Test fun onDark() = snap("phone_events_on", true) { PhoneEventsContent(on) }
    @Test @Config(qualifiers = "+nl") fun onDutch() = snap("phone_events_on_nl", false) { PhoneEventsContent(on) }
}
