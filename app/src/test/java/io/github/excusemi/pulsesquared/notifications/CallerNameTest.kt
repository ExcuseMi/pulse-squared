package io.github.excusemi.pulsesquared.notifications

import android.app.Notification
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The title of a ringing call on the watch: the caller's name when the phone gives it apart from a number (all made up). */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class CallerNameTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val number = "+32 400 00 00 00"

    private fun call(title: String?, caller: String?): Notification =
        Notification.Builder(context, "c").setSmallIcon(android.R.drawable.ic_dialog_info).setCategory(Notification.CATEGORY_CALL)
            .apply { title?.let { setContentTitle(it) } }.build()
            .apply { caller?.let { extras.putParcelable("android.callPerson", android.app.Person.Builder().setName(it).build()) } }

    @Test fun aNumberIsOnlyDigitsAndTheirSigns() {
        for (n in listOf(number, "0400/00.00.00", "(0)400-000000", "\u202A+32\u00A0400 00 00 00\u202C", "*100#", "112")) assertTrue(n, CallerName.isNumber(n))
        for (n in listOf("", " ", "+", "Test Caller", "Caller 2", "Unknown")) assertFalse(n, CallerName.isNumber(n))
    }

    @Test fun theNameTakesThePlaceOfANumberOrNothingOnlyWhileRinging() {
        assertEquals("Test Caller", CallerName.title(number, " Test  Caller ", ringing = true))
        assertEquals("Test Caller", CallerName.title("", "Test Caller", ringing = true))
        assertEquals("Test Caller", CallerName.title(" \u200E", "Test Caller", ringing = true))
        // A title with words stays, and so does any title without a name to show.
        assertEquals("Work: Test", CallerName.title("Work: Test", "Test Caller", ringing = true))
        assertEquals(number, CallerName.title(number, null, ringing = true))
        assertEquals(number, CallerName.title(number, " \u200E ", ringing = true))
        assertEquals(number, CallerName.title(number, "Test Caller", ringing = false))
    }

    @Test @Config(sdk = [32, 34]) fun theCallPersonOfTheNotificationIsRead() {
        assertEquals("Test Caller", CallerName.titleOf(call(number, "Test Caller"), ringing = true))
        assertEquals("Test Caller", CallerName.titleOf(call(null, "Test Caller"), ringing = true))
        assertEquals("Other Name", CallerName.titleOf(call("Other Name", "Test Caller"), ringing = true))
        assertEquals(number, CallerName.titleOf(call(number, null), ringing = true))
        assertEquals(number, CallerName.titleOf(call(number, "Test Caller"), ringing = false))
        assertEquals("", CallerName.titleOf(call(null, null), ringing = true))
    }

    @Test @Config(sdk = [26]) fun beforeAndroid12TheTitleStays() {
        // Android 8 has no Person class: anything under the key is not looked at.
        val n = call(number, null).apply { extras.putParcelable("android.callPerson", android.os.Bundle()) }
        assertEquals(number, CallerName.titleOf(n, ringing = true))
    }

    /** What the log says of a call: lengths, never the name or the number. */
    @Test @Config(sdk = [34]) fun theLogLineHasNeitherNameNorNumber() {
        val line = io.github.excusemi.pulsesquared.services.NotificationInfo(
            packageName = "com.example.dialer", appName = "Phone", title = CallerName.titleOf(call(number, "Test Caller"), ringing = true),
            text = number, shortText = "", type = org.avmedia.gshockapi.NotificationType.PHONE_CALL, timestamp = 0L).logLine()
        assertFalse(line, "Caller" in line || "400" in line)
    }
}
