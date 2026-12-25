package io.github.excusemi.pulsesquared.notifications

import io.github.excusemi.pulsesquared.notifications.PhoneNotificationPolicy.CALL_TYPE_INCOMING
import io.github.excusemi.pulsesquared.notifications.PhoneNotificationPolicy.CALL_TYPE_ONGOING
import io.github.excusemi.pulsesquared.notifications.PhoneNotificationPolicy.CALL_TYPE_SCREENING
import io.github.excusemi.pulsesquared.notifications.PhoneNotificationPolicy.CALL_TYPE_UNKNOWN
import io.github.excusemi.pulsesquared.notifications.PhoneNotificationPolicy.CATEGORY_CALL
import io.github.excusemi.pulsesquared.notifications.PhoneNotificationPolicy.FLAG_FOREGROUND_SERVICE
import io.github.excusemi.pulsesquared.notifications.PhoneNotificationPolicy.FLAG_GROUP_SUMMARY
import io.github.excusemi.pulsesquared.notifications.PhoneNotificationPolicy.FLAG_ONGOING_EVENT
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A ringing phone call reaches the watch once; an answered one, and other ongoing notifications, do not. Made-up values. */
class PhoneCallPolicyTest {
    private val dialer = "com.example.dialer"
    private val own = "io.example.app"
    private val ongoing = FLAG_ONGOING_EVENT or FLAG_FOREGROUND_SERVICE
    private val high = 4

    private fun skip(flags: Int, call: CallState, importance: Int = high, pkg: String = dialer) =
        PhoneNotificationPolicy.skipReason(true, true, setOf(pkg), PostedNotification(pkg, flags, importance, call = call), own)

    @Test fun theCallStateComesFromTheCallTypeElseTheFullScreenIntent() {
        assertEquals(CallState.RINGING, PhoneNotificationPolicy.callState(CATEGORY_CALL, CALL_TYPE_INCOMING, fullScreen = true))
        assertEquals(CallState.RINGING, PhoneNotificationPolicy.callState(CATEGORY_CALL, CALL_TYPE_INCOMING, fullScreen = false))
        // A dialer without CallStyle: ringing only with a full screen intent.
        assertEquals(CallState.RINGING, PhoneNotificationPolicy.callState(CATEGORY_CALL, CALL_TYPE_UNKNOWN, fullScreen = true))
        assertEquals(CallState.NOT_RINGING, PhoneNotificationPolicy.callState(CATEGORY_CALL, CALL_TYPE_UNKNOWN, fullScreen = false))
        // Answered, or screened by the phone: not ringing, also when it keeps a full screen intent.
        assertEquals(CallState.NOT_RINGING, PhoneNotificationPolicy.callState(CATEGORY_CALL, CALL_TYPE_ONGOING, fullScreen = true))
        assertEquals(CallState.NOT_RINGING, PhoneNotificationPolicy.callState(CATEGORY_CALL, CALL_TYPE_SCREENING, fullScreen = false))
        // Not a call at all.
        assertEquals(CallState.NONE, PhoneNotificationPolicy.callState("msg", CALL_TYPE_INCOMING, fullScreen = true))
        assertEquals(CallState.NONE, PhoneNotificationPolicy.callState(null, CALL_TYPE_UNKNOWN, fullScreen = true))
    }

    @Test fun aRingingCallPassesTheOngoingRule() {
        assertNull(skip(ongoing, CallState.RINGING))
        assertNull(skip(FLAG_FOREGROUND_SERVICE, CallState.RINGING))
        assertNull(skip(0, CallState.RINGING))
    }

    @Test fun anAnsweredCallAndOtherOngoingOnesAreStillSkipped() {
        assertEquals(PhoneNotificationPolicy.CALL_NOT_RINGING, skip(ongoing, CallState.NOT_RINGING))
        assertEquals("ongoing", skip(ongoing, CallState.NONE))
        assertEquals("ongoing", skip(FLAG_ONGOING_EVENT, CallState.NONE))
        assertEquals("ongoing", skip(FLAG_FOREGROUND_SERVICE, CallState.NONE))
    }

    @Test fun theOtherRulesHoldForARingingCall() {
        // A ringing call the dialer posts as silent is sent (the phone rings by itself); a summary or this app's own is never sent.
        assertNull(skip(ongoing, CallState.RINGING, importance = 2))
        assertEquals("silent", skip(0, CallState.NONE, importance = 2))
        assertEquals("group summary", skip(ongoing or FLAG_GROUP_SUMMARY, CallState.RINGING))
        assertEquals("this app's own", skip(ongoing, CallState.RINGING, pkg = own))
        assertEquals(PhoneNotificationPolicy.OFF,
            PhoneNotificationPolicy.skipReason(false, true, setOf(dialer), PostedNotification(dialer, ongoing, high, call = CallState.RINGING), own))
    }

    @Test fun oneAlertPerCallAndTheAnsweredCallComesOff() {
        val a = CallAlerts()
        val key = "0|$dialer|7|null|10"
        assertEquals(CallAlerts.Step.RING, a.posted(key, CallState.RINGING))
        // Posted again while it rings (a contact photo, a second line): not sent again.
        assertEquals(CallAlerts.Step.STILL_RINGING, a.posted(key, CallState.RINGING))
        assertEquals(CallAlerts.Step.STILL_RINGING, a.posted(key, CallState.RINGING))
        // Answered: off the watch once; the ongoing call's later posts are nothing.
        assertEquals(CallAlerts.Step.ANSWERED, a.posted(key, CallState.NOT_RINGING))
        assertEquals(CallAlerts.Step.NONE, a.posted(key, CallState.NOT_RINGING))
        // An ongoing call that never rang here (an outgoing call): nothing to take off.
        assertEquals(CallAlerts.Step.NONE, a.posted("0|$dialer|8|null|10", CallState.NOT_RINGING))
        assertEquals(CallAlerts.Step.NONE, a.posted(key, CallState.NONE))
    }

    @Test fun aCallRemovedOnThePhoneRingsAnewNextTime() {
        val a = CallAlerts()
        val key = "0|$dialer|7|null|10"
        assertEquals(CallAlerts.Step.RING, a.posted(key, CallState.RINGING))
        assertEquals(true, a.removed(key))
        assertEquals("over already", false, a.removed(key))
        assertEquals(CallAlerts.Step.RING, a.posted(key, CallState.RINGING))
    }

    /** The listener's wiring: every end of a call takes it off the watch and forgets its forward, in order with the forwards. */
    @Test fun theListenerTakesEveryEndedCallOffTheWatch() {
        val service = java.io.File("src/main/java/io/github/excusemi/pulsesquared/services/NotificationMonitorService.kt").readText()
        val connected = service.substringAfter("override fun onListenerConnected() {").substringBefore("\n    }\n")
        assertEquals("missed while unbound", true, connected.indexOf("PhoneForward.gone(this, key, call = true)") > connected.indexOf("CallAlerts.shared.retain(it)"))
        val off = java.io.File("src/main/java/io/github/excusemi/pulsesquared/routine/live/PhoneForward.kt").readText().substringAfter("fun gone(").substringBefore("\n    }\n")
        assertEquals("in the routines' queue", true, off.indexOf("AppSteps.callEnded(key)") > off.indexOf("LiveRoutines.submit("))
    }

    @Test fun missedRemovalsNeverFillItUp() {
        val a = CallAlerts(max = 2)
        a.posted("k1", CallState.RINGING); a.posted("k2", CallState.RINGING); a.posted("k3", CallState.RINGING)
        // The oldest went: it rings anew; the newest is still ringing.
        assertEquals(CallAlerts.Step.STILL_RINGING, a.posted("k3", CallState.RINGING))
        assertEquals(CallAlerts.Step.RING, a.posted("k1", CallState.RINGING))
    }

    @Test fun aCallOfAnInCallScreenWithoutALauncherEntryCountsAsTheDialer() {
        val screen = "com.example.incallscreen"
        assertEquals(dialer, PhoneNotificationPolicy.callApp(screen, call = true, hasLauncher = false, dialer = dialer))
        // An app the picker lists (a chat app's call), any other notification, or no dialer known: as it is.
        assertEquals("com.example.chat", PhoneNotificationPolicy.callApp("com.example.chat", call = true, hasLauncher = true, dialer = dialer))
        assertEquals(screen, PhoneNotificationPolicy.callApp(screen, call = false, hasLauncher = false, dialer = dialer))
        assertEquals(screen, PhoneNotificationPolicy.callApp(screen, call = true, hasLauncher = false, dialer = null))
        assertEquals(screen, PhoneNotificationPolicy.callApp(screen, call = true, hasLauncher = false, dialer = ""))
    }

    @Test fun anEndedCallIsOverUntilItsKeyRingsAgain() {
        var t = 0L
        val a = CallAlerts(clock = { t })
        val key = "0|$dialer|7|null|10"
        assertEquals(false, a.isOver(key))
        a.posted(key, CallState.RINGING)
        assertEquals(false, a.isOver(key))
        a.removed(key)
        assertEquals(true, a.isOver(key))
        // A next call under the same key is not over.
        a.posted(key, CallState.RINGING)
        assertEquals(false, a.isOver(key))
        a.posted(key, CallState.NOT_RINGING)
        assertEquals("answered is over too", true, a.isOver(key))
        t += CallAlerts.OVER_NS + 1
        assertEquals(false, a.isOver(key))
        // A notification that never rang is never over.
        a.removed("0|com.example.chat|1|null|10")
        assertEquals(false, a.isOver("0|com.example.chat|1|null|10"))
    }

    @Test fun aMissedRemovalIsReconciledWhenTheListenerConnects() {
        val a = CallAlerts()
        val gone = "0|$dialer|7|null|10"
        val still = "0|$dialer|8|null|10"
        a.posted(gone, CallState.RINGING)
        a.posted(still, CallState.RINGING)
        assertEquals("the ended call comes off the watch", listOf(gone), a.retain(setOf(still, "0|com.example.chat|1|null|10")))
        assertEquals("once", emptyList<String>(), a.retain(setOf(still)))
        assertEquals("its send still on its way is not sent", true, a.isOver(gone))
        // The key whose removal was missed rings again; the one still in the status bar is still ringing.
        assertEquals(CallAlerts.Step.RING, a.posted(gone, CallState.RINGING))
        assertEquals(CallAlerts.Step.STILL_RINGING, a.posted(still, CallState.RINGING))
    }

    /** A dialer without a call type or a full screen intent: the ringing phone tells it; a call type counts without the category. */
    @Test fun theRingingPhoneTellsACallWithoutLabels() {
        val p = PhoneNotificationPolicy
        assertEquals(CallState.RINGING, p.callState("call", 0, false, phoneRings = true))
        assertEquals(CallState.NOT_RINGING, p.callState("call", 0, false, phoneRings = false))
        assertEquals(CallState.NOT_RINGING, p.callState("call", 2, false, phoneRings = true))
        assertEquals(CallState.RINGING, p.callState(null, 1, false))
        assertEquals(CallState.NONE, p.callState("msg", 0, true, phoneRings = true))
    }

    @Test fun aSkippedPhoneAppNotificationSaysItsLabels() {
        val line = PhoneNotificationPolicy.callSkipLine("Call", "com.example.incallui", dialer, null, 0, false, true, 0x62, 2, "ongoing")
        assertEquals("Phone app notification not sent (Call): ongoing; category none, call type 0, full screen no, phone rings yes, flags 0x62, importance 2", line)
        assertNull(PhoneNotificationPolicy.callSkipLine("Chat", "com.example.chat", dialer, "msg", 0, false, false, 0, 2, "silent"))
    }
}
