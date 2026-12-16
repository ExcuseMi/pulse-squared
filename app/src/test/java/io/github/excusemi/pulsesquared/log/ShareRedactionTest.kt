package io.github.excusemi.pulsesquared.log

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The App log as the share sheet hands it on: only the app's own lines, masked. */
class ShareRedactionTest {
    private fun line(sec: Int, text: String) = "2026-11-27 21:04:%02d.000  100  200 I App: %s".format(sec, text)

    @Test fun theSharedLogIsFilteredAndMasked() {
        val log = listOf("--------- beginning of main", "2026-11-27 21:04:01.000  1  2 D OpenGLRenderer: not ours",
            line(2, "token s3cretTokenValue for https://ha.example.org/api"), line(3, "watch AA:BB:CC:DD:EE:FF"))
        val shared = ShareRedaction.shareable(log, listOf(" s3cretTokenValue "))
        assertEquals(2, shared.size)
        assertFalse(shared.any { "not ours" in it || "s3cretTokenValue" in it || "ha.example.org" in it || "AA:BB:CC:DD" in it })
        assertTrue(shared[1].endsWith("watch xx:xx:xx:xx:EE:FF"))
    }

    /** An IP address is masked; a longer dotted path (a screen node of Remote help) and a version are not. */
    @Test fun onlyFourOctetsInRangeAreAnIpAddress() {
        fun up(l: String) = UploadRedaction.text(l)
        assertEquals("Home Assistant at [ip]:8123", up("Home Assistant at 192.168.1.20:8123"))
        assertEquals("ping [ip].", up("ping 10.0.0.1."))
        assertEquals("Remote help: tap: tap 0.0.1.4.0.0.2.1.4 #add_place [Button]", up("Remote help: tap: tap 0.0.1.4.0.0.2.1.4 #add_place [Button]"))
        assertEquals("type into 0.1.2.3.1 [TextField]", up("type into 0.1.2.3.1 [TextField]"))
        assertEquals("version 300.1.2.999", up("version 300.1.2.999"))
    }

    /** Calendar names and e-mail addresses stay on the phone. */
    @Test fun calendarNamesAndEmailAddressesAreMasked() {
        fun up(l: String) = UploadRedaction.text(l)
        assertEquals("Calendar reminders (ab12, [calendar]): the evening before at 20:00",
            up("Calendar reminders (ab12, jane.doe@gmail.com): the evening before at 20:00"))
        assertEquals("Calendar reminders (ab12, [calendar]): the same on all watches, as on ab12",
            up("Calendar reminders (ab12, Family (shared)): the same on all watches, as on ab12"))
        assertEquals("Calendar reminders ([calendar]): moved to Sources, the same on all watches",
            up("Calendar reminders (Werk Jane): moved to Sources, the same on all watches"))
        assertEquals("Calendar reminders (ab12): the settings of before moved to each calendar: [calendars]",
            up("Calendar reminders (ab12): the settings of before moved to each calendar: Bins at 20:00, Jane at 7:00"))
        assertEquals("Calendar reminders (ab12, [calendar]): arrived at [place] at 17:02",
            up("Calendar reminders (ab12, Gym): arrived at Basic-Fit Delft at 17:02"))
        assertEquals("Sync failed for [e-mail] (401)", up("Sync failed for jane.doe+cal@example.co.uk (401)"))
        assertEquals("Fact app:calendar/in_event:[calendar]: yes, was unknown (new value)", up("Fact app:calendar/in_event:Bins: yes, was unknown (new value)"))
        assertEquals("Fact app:calendar/in_event:link:lb9: no, was unknown (new value)", up("Fact app:calendar/in_event:link:lb9: no, was unknown (new value)"))
        // A drive ended by arriving names the place.
        assertEquals("Phone events: driving true to false (arrived at [place])", up("Phone events: driving true to false (arrived at Work)"))
        assertEquals("Phone events: driving true to false (arrived at home)", up("Phone events: driving true to false (arrived at home)"))
        assertEquals("Phone events: the phone left [place], Android Auto", up("Phone events: the phone left Basic-Fit Delft, Android Auto"))
        assertEquals("Phone events: hold ended (the place is gone or off): the arrival at [place]",
            up("Phone events: hold ended (the place is gone or off): the arrival at Work"))
        assertEquals("Phone events: hold ended (Home is off): the arrival at home", up("Phone events: hold ended (Home is off): the arrival at home"))
        // Lines without a name stay as they were.
        assertEquals("Calendar reminders (ab12): nothing due", up("Calendar reminders (ab12): nothing due"))
    }
}
