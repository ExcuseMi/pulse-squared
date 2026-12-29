package io.github.excusemi.pulsesquared.notifications

import io.github.excusemi.pulsesquared.notifications.PhoneCallTracker.Step
import io.github.excusemi.pulsesquared.notifications.PhoneState.IDLE
import io.github.excusemi.pulsesquared.notifications.PhoneState.OFFHOOK
import io.github.excusemi.pulsesquared.notifications.PhoneState.RINGING
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A call told by the phone's state: once, whose it is, and off again. Made-up names and numbers. */
class PhoneCallsTest {
    private val number = "+32400000000"
    private var now = 1_000L
    private val t = PhoneCallTracker { now++ }

    private fun rings(n: String? = number) = (t.on(RINGING, n) as Step.Rings).call

    @Test fun androidsWords() {
        assertEquals(listOf(IDLE, RINGING, OFFHOOK, null, null), listOf("IDLE", "RINGING", "OFFHOOK", "x", null).map(PhoneState::of))
    }

    @Test fun theNumberAfterTheRinging() {
        val c = rings(null)
        assertNull(c.number)
        assertEquals(Step.Number(c), t.on(RINGING, number))
        assertEquals(number, c.number)
        assertTrue(t.take(c))
        assertFalse("one buzz", t.take(c))
        assertEquals(Step.None, t.on(RINGING, null))
        assertEquals(Step.None, t.on(RINGING, number))
    }

    @Test fun theNumberFirst() {
        val c = rings()
        assertEquals(number, c.number)
        assertEquals(Step.None, t.on(RINGING, null))
        assertEquals(Step.None, t.on(RINGING, ""))
        assertEquals(number, c.number)
    }

    @Test fun aNumberAfterTheRoutinesGotItIsNoSecondCall() {
        val c = rings(null)
        assertTrue(t.take(c))
        assertEquals(Step.None, t.on(RINGING, number))
    }

    @Test fun aHiddenNumberHasNone() = assertNull(rings("").number)

    @Test fun answeredEndedAndSaidOnce() {
        val a = rings()
        assertTrue(t.inCall)
        assertEquals(Step.Over(a, "answered"), t.on(OFFHOOK, number))
        assertEquals(Step.None, t.on(OFFHOOK, null))
        assertTrue("going on", t.inCall)
        assertEquals(Step.None, t.on(IDLE, null))
        assertFalse(t.inCall)
        val b = rings()
        assertEquals(Step.Over(b, "ended"), t.on(IDLE, null))
        assertTrue("each call its own", a.at != b.at)
    }

    @Test fun aCallThatIsOverIsNeverHandedOn() {
        val c = rings(null)
        t.on(IDLE, null)
        assertFalse(t.open(c))
        assertFalse(t.take(c))
        val next = rings()
        assertFalse("nor when the next one rings", t.take(c))
        assertTrue(t.take(next))
    }

    @Test fun aSecondCallWhileOneGoesOn() {
        assertEquals(Step.None, t.on(OFFHOOK, null))
        val c = rings()
        assertFalse(c.afterIdle)
        // Answered or declined: Android says OFFHOOK for both.
        assertEquals(Step.Over(c, "answered or ended"), t.on(OFFHOOK, null))
        val again = rings()
        assertFalse(again.afterIdle)
        assertEquals(Step.Over(again, "ended"), t.on(IDLE, null))
    }

    private fun own(number: String? = null, afterIdle: Boolean = true, managed: Boolean? = null, simRings: Boolean? = null, dialerRings: Boolean = false) =
        PhoneCallRules.isPhoneCall(number, afterIdle, managed, simRings, dialerRings)

    @Test fun aChatAppsCallIsNotThePhones() {
        assertFalse("WhatsApp: no number, not managed", own(managed = false, simRings = false))
        assertFalse("nor with something as its number", own("someone", managed = false, simRings = false))
        assertFalse("while a phone call goes on", own(afterIdle = false, managed = true, simRings = false))
        assertFalse("not known: left to its notification", own())
    }

    @Test fun aPhoneCallIsThePhones() {
        assertTrue(own(number, managed = true))
        assertTrue("not known, but a number", own(number))
        assertTrue("a hidden number", own(managed = true))
        assertTrue("a hidden number while a call goes on", own(afterIdle = false, managed = true, simRings = true))
        assertTrue("the SIM before the rest of the phone", own(managed = false, simRings = true))
        assertTrue("the phone app shows it", own(dialerRings = true))
    }

    @Test fun theDialersNotificationOfTheCallAndItsOthers() {
        fun its(s: CallState, category: String? = "call", ringing: Boolean = false, inCall: Boolean = ringing) = PhoneCallRules.isTheCall(s, category, ringing, inCall)
        assertTrue("before the phone's state came", its(CallState.RINGING))
        assertTrue(its(CallState.NOT_RINGING, inCall = true))
        assertFalse(its(CallState.NOT_RINGING))
        assertTrue("a dialer without labels", its(CallState.NONE, null, ringing = true))
        assertFalse(its(CallState.NONE, null, inCall = true))
        assertFalse("a missed call", its(CallState.NONE, "missed_call", ringing = true))
        assertFalse("voicemail", its(CallState.NONE, "voicemail", ringing = true))
    }

    @Test fun whoCalls() {
        fun who(contact: String? = null, dialer: String? = null, number: String? = null) = PhoneCallRules.caller(contact, dialer, number)
        assertEquals("Test Contact", who("Test Contact", "Test Caller", number))
        assertEquals("Test Caller", who(null, "Test Caller", number))
        assertEquals(number, who(null, "0400 00 00 00", number))
        assertEquals("0400 00 00 00", who(null, "0400 00 00 00"))
        assertEquals("Private number", who(" ", "Private number"))
        assertNull(who())
    }

    /** The person filter of the app's chip works with the name as shown; a caller who is not known passes no "only from". */
    @Test fun thePersonFilter() {
        val ann = AppFilter(people = listOf("Ann"))
        assertNull(AppFilterPolicy.skipReason(ann, Who(PhoneCallRules.caller("Ann", null, number))))
        assertEquals(AppFilterPolicy.NOT_PERSON, AppFilterPolicy.skipReason(ann, Who(PhoneCallRules.caller("Bob", null, number))))
        assertEquals(AppFilterPolicy.NOT_PERSON, AppFilterPolicy.skipReason(ann, Who(null)))
    }

    @Test fun theLogSaysTheWayAndWhatIsMissing() {
        assertEquals("Phone call ringing (phone state): to the routines on an incoming call, with the contact's name",
            PhoneCallRules.ringLine(contact = true, dialer = false, number = true, missing = emptyList()))
        assertEquals("Phone call ringing (phone state): to the routines on an incoming call, with no name or number; not allowed: READ_CALL_LOG, READ_CONTACTS",
            PhoneCallRules.ringLine(contact = false, dialer = false, number = false, missing = listOf("READ_CALL_LOG", "READ_CONTACTS")))
    }

    /** The phone app rings and the phone's state says nothing: its notification is the call after the wait, once. */
    @Test fun aCallTheStateNeverTellsIsTakenFromItsNotification() {
        val u = UntoldCalls()
        assertTrue("wait", u.posted("k", told = false))
        assertFalse("posted again: one wait", u.posted("k", told = false))
        assertTrue(u.due("k"))
        assertTrue(u.handed)
        assertFalse("never twice", u.due("k") || u.posted("k", told = false))
        u.told()
        assertTrue("the late state does not tell it again", u.handed)
        u.over("k")
        assertFalse(u.handed)
        assertTrue("the next call under the same key", u.posted("k", told = false))
    }

    @Test fun aCallTheStateTellsIsNotTakenFromItsNotification() {
        val u = UntoldCalls()
        assertFalse("the state was first", u.posted("a", told = true))
        assertFalse("also after the ringing ended there", u.posted("a", told = false) || u.due("a"))
        assertTrue(u.posted("b", told = false))
        u.told()
        assertFalse("the state came within the wait", u.due("b"))
        assertTrue(u.posted("c", told = false))
        u.over("c")
        assertFalse("answered or gone within the wait", u.due("c"))
        assertFalse(u.handed)
    }

    @Test fun anAnsweredCallIsNoNotificationOfThePhoneApp() {
        val ongoing = PhoneNotificationPolicy.CALL_TYPE_ONGOING
        val unknown = PhoneNotificationPolicy.CALL_TYPE_UNKNOWN
        assertTrue(PhoneCallRules.goingOn(CallState.NOT_RINGING, ongoing, answered = false))
        assertTrue(PhoneCallRules.goingOn(CallState.NOT_RINGING, unknown, answered = true))
        assertFalse("a missed call some dialers label as a call", PhoneCallRules.goingOn(CallState.NOT_RINGING, unknown, answered = false))
        assertFalse(PhoneCallRules.goingOn(CallState.RINGING, ongoing, answered = false))
    }
}
