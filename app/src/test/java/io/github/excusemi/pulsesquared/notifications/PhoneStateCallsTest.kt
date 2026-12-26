package io.github.excusemi.pulsesquared.notifications

import android.Manifest
import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.ContactsContract.PhoneLookup
import android.telephony.TelephonyManager
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.permissions.AppPermissions
import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.Companion as B
import io.github.excusemi.pulsesquared.routine.model.Arg
import io.github.excusemi.pulsesquared.routine.model.Call
import io.github.excusemi.pulsesquared.routine.model.Ref
import io.github.excusemi.pulsesquared.routine.model.RefKinds
import io.github.excusemi.pulsesquared.routine.model.Routine
import io.github.excusemi.pulsesquared.routine.store.RoutineStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The Android side of calls, on the oldest Android the app runs on and on current ones. Made-up names and numbers. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26, 31, 34, 35], application = Application::class)
class PhoneStateCallsTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val dialer = "com.example.dialer"

    class Contacts : ContentProvider() {
        override fun onCreate() = true
        override fun query(uri: Uri, projection: Array<String>?, s: String?, a: Array<String>?, o: String?): Cursor =
            MatrixCursor(arrayOf(PhoneLookup.DISPLAY_NAME, PhoneLookup.CONTACT_ID, PhoneLookup.LOOKUP_KEY)).apply {
                if (uri.lastPathSegment.orEmpty().filter(Char::isDigit) == "32400000000") addRow(arrayOf<Any>("Test Contact", 1L, "key"))
            }
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, s: String?, a: Array<String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, s: String?, a: Array<String>?) = 0
    }

    @Before fun contacts() {
        Robolectric.setupContentProvider(Contacts::class.java, "com.android.contacts")
        shadowOf(app.getSystemService(android.telecom.TelecomManager::class.java)).setDefaultDialerPackage(dialer)
        RoutineStore.of(app).put(Routine(id = "calls", on = true,
            trigger = Call(B.CALL), steps = emptyList()))
    }

    private fun named(pkg: String, title: String) = runBlocking { PhoneStateCalls.named(app, pkg, title) }

    @Test fun aNumberInTheNotificationBecomesTheContactsName() {
        assertEquals("not allowed: as it is", "+32 400 00 00 00", named(dialer, "+32 400 00 00 00"))
        shadowOf(app).grantPermissions(Manifest.permission.READ_CONTACTS)
        assertFalse("the contacts alone do not switch to the phone's state", PhoneStateCalls.on(app))
        assertEquals("Test Contact", named(dialer, "+32 400 00 00 00"))
        assertEquals("nobody has it", "+32 400 00 00 01", named(dialer, "+32 400 00 00 01"))
        assertEquals("a name stays", "Test Caller", named(dialer, "Test Caller"))
        assertEquals("no routine on the app: nobody is looked up", "+32 400 00 00 00", named("com.example.other", "+32 400 00 00 00"))
    }

    @Test fun beforeAndroid9TheCallLogIsNotAsked() {
        assertTrue(Manifest.permission.READ_CALL_LOG !in AppPermissions.calls(26))
        assertTrue(Manifest.permission.READ_CALL_LOG !in AppPermissions.calls(27))
        assertTrue(Manifest.permission.READ_CALL_LOG in AppPermissions.calls(28))
        assertEquals(AppPermissions.calls().map { it.substringAfterLast('.') }, PhoneStateCalls.missing(app))
    }

    /** Nothing in the state's way needs a newer Android: the broadcasts of a call pass, whatever is allowed. */
    @Test fun theBroadcastsPass() {
        shadowOf(app).grantPermissions(*AppPermissions.calls().toTypedArray())
        assertTrue(PhoneStateCalls.on(app))
        for (state in listOf(TelephonyManager.EXTRA_STATE_RINGING, TelephonyManager.EXTRA_STATE_OFFHOOK, TelephonyManager.EXTRA_STATE_IDLE))
            PhoneStateCalls.receive(app as Context, state, "+32400000000")
    }

    /** The phone app rings and Android's state says nothing: its notification is sent after the wait, not when it went before. */
    @Test fun aRingingNotificationIsSentWhenTheStateStaysSilent() {
        PhoneStateCalls.noLonger(null)
        val main = shadowOf(android.os.Looper.getMainLooper())
        val sent = mutableListOf<String>()
        repeat(2) { PhoneStateCalls.orElse("a") { sent += "a" } }
        PhoneStateCalls.orElse("b") { sent += "b" }
        main.idleFor(java.time.Duration.ofMillis(PhoneStateCalls.STATE_WAIT_MS - 100))
        assertEquals("still waiting for the state", emptyList<String>(), sent)
        PhoneStateCalls.noLonger("b")
        main.idleFor(java.time.Duration.ofMillis(200))
        assertEquals("once, and not the one that went", listOf("a"), sent)
        PhoneStateCalls.noLonger(null)
    }
}
