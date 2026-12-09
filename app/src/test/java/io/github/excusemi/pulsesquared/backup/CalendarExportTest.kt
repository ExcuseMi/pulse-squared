package io.github.excusemi.pulsesquared.backup

import org.junit.Assert.assertEquals
import org.junit.Test

/** Calendar data in Export data: an ICS link's address is a secret (left out, only named), the phone calendar ids stay on the phone. */
class CalendarExportTest {
    @Test fun aLinkAddressIsASecretAndTheSharedPhoneCalendarsStayOnThePhone() {
        val all = mapOf(
            "plugin.jsruntime.calendar.link.l1.secret_url" to "https://example.org",
            "plugin.jsruntime.calendar.link.l2.secret_url" to "https://example.org/private/abc",
            "plugin.jsruntime.calendar.link.l1.meta" to """{"name":"Bins","at":1764000000000}""",
            "plugin.jsruntime.calendar.links" to """["l1","l2"]""",
            "plugin.jsruntime.calendar.phone.enabled" to """["1","2"]""",
        )
        val (exported, secrets) = ExportRules.split(all)
        assertEquals(setOf("plugin.jsruntime.calendar.link.l1.meta", "plugin.jsruntime.calendar.links"), exported.keys)
        assertEquals(2, secrets.size)
    }
}
