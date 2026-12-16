package io.github.excusemi.pulsesquared.log

import org.junit.Assert.assertEquals
import org.junit.Test

/** A place's name with a comma or a colon, or one that starts with "home", is masked whole; "home" itself stays. */
class PlaceNameRedactionTest {
    private fun up(l: String) = UploadRedaction.text(l)

    @Test fun namesWithCommasColonsOrAHomeStartAreMaskedWhole() {
        assertEquals("Phone events: driving true to false (arrived at [place])", up("Phone events: driving true to false (arrived at Mum, Ghent)"))
        assertEquals("Phone events: driving true to false (arrived at [place])", up("Phone events: driving true to false (arrived at home office)"))
        assertEquals("Phone events: the phone left [place], Android Auto", up("Phone events: the phone left Work: lab, Android Auto"))
        assertEquals("Phone events: the phone left [place], in a vehicle (activity recognition)", up("Phone events: the phone left Mum, Ghent, in a vehicle (activity recognition)"))
        assertEquals("Phone events: in a vehicle again after the arrival at [place]", up("Phone events: in a vehicle again after the arrival at Mum, Ghent"))
        assertEquals("Phone events: hold ended (12 h after it): the arrival at [place]", up("Phone events: hold ended (12 h after it): the arrival at home office"))
        assertEquals("Phone events: Android Auto, but the drive ended at the arrival at [place]: not driving",
            up("Phone events: Android Auto, but the drive ended at the arrival at Work: lab: not driving"))
        assertEquals("Phone events: the phone left home, Android Auto", up("Phone events: the phone left home, Android Auto"))
        assertEquals("Phone events: driving true to false (arrived at home)", up("Phone events: driving true to false (arrived at home)"))
    }
}
