package io.github.excusemi.pulsesquared.notifications

import io.github.excusemi.pulsesquared.watch.KeyValueStore
import java.time.ZoneId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.avmedia.gshockapi.AppNotification
import org.avmedia.gshockapi.NotificationType
import org.avmedia.gshockapi.casio.NotificationSender.Outcome
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * A chat app's call from its notification's labels to the watch: rings as one incoming call (1), its delete goes out
 * when it is answered, declined or over. The labels are the ways Android has for a call notification; which one each
 * app uses is not known here.
 */
class ChatCallPathTest {
    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
    }

    private class Labels(val pkg: String, val callType: Int, val fullScreen: Boolean)

    private val apps = listOf(
        Labels("com.whatsapp", PhoneNotificationPolicy.CALL_TYPE_INCOMING, true),
        Labels("org.thoughtcrime.securesms", PhoneNotificationPolicy.CALL_TYPE_INCOMING, false),
        Labels("com.microsoft.teams", PhoneNotificationPolicy.CALL_TYPE_UNKNOWN, true),
    )

    /** The listener's steps, each by the app's own rule. */
    private inner class Phone(val app: Labels, private val setup: Boolean = false) {
        val alerts = CallAlerts()
        val key = "0|${app.pkg}|7|null|10"
        val wire = mutableListOf<String>()
        var gate: CompletableDeferred<Unit>? = null
        val watch = WatchNotifications(
            WatchNotificationList(Mem()), sendRaw = { gate?.await(); wire += "${it.type.value} ${it.alert}"; Outcome.SENT }, deleteRaw = { wire += "delete"; Outcome.SENT },
            connected = { true }, log = {}, zone = { ZoneId.of("UTC") }, gapMs = 0, callOver = alerts::isOver, held = { setup },
        )

        fun state(type: Int, fullScreen: Boolean) = PhoneNotificationPolicy.callState(PhoneNotificationPolicy.CATEGORY_CALL, type, fullScreen)

        suspend fun post(state: CallState) {
            val skip = PhoneNotificationPolicy.skipReason(true, true, setOf(app.pkg), PostedNotification(app.pkg, PhoneNotificationPolicy.FLAG_ONGOING_EVENT, 4, call = state), "own")
            val step = if (skip == null || state == CallState.NOT_RINGING) alerts.posted(key, state) else CallAlerts.Step.NONE
            if (step == CallAlerts.Step.STILL_RINGING) return
            if (step == CallAlerts.Step.ANSWERED) watch.removed(key)
            if (skip == null) send(state)
        }

        suspend fun send(state: CallState) = watch.send(AppNotification(PhoneNotificationType.of(app.pkg, PhoneNotificationPolicy.CATEGORY_CALL, state == CallState.RINGING),
            "20261201T090000", "Chat", "Sam", "Call", key = key), BuzzPattern.DEFAULTS.first { it.ring })

        suspend fun ring() = post(state(app.callType, app.fullScreen))
        suspend fun answer() = post(state(if (app.callType == PhoneNotificationPolicy.CALL_TYPE_UNKNOWN) app.callType else PhoneNotificationPolicy.CALL_TYPE_ONGOING, false))
        suspend fun gone() { alerts.removed(key); watch.removed(key) }
    }

    @Test fun ringsOnceAndAnsweredTakesItOff(): Unit = runBlocking {
        apps.forEach { a ->
            val p = Phone(a)
            p.ring(); p.ring(); p.ring()
            assertEquals(a.pkg, listOf("1 true"), p.wire)
            p.answer()
            assertEquals(a.pkg, listOf("1 true", "delete"), p.wire)
            // The going call posts itself again and again, then ends: nothing more.
            p.answer(); p.gone()
            assertEquals(a.pkg, listOf("1 true", "delete"), p.wire)
        }
    }

    @Test fun declinedOrOverTakesItOff(): Unit = runBlocking {
        apps.forEach { a ->
            val p = Phone(a)
            p.ring(); p.gone()
            assertEquals(a.pkg, listOf("1 true", "delete"), p.wire)
            // Called again under the same key.
            p.ring()
            assertEquals(a.pkg, listOf("1 true", "delete", "1 true"), p.wire)
        }
    }

    @Test fun overWithinTheFirstSecondNothingKeepsBuzzing(): Unit = runBlocking {
        apps.forEach { a ->
            // Over while its text is on its way: a delete goes out behind whatever went.
            val p = Phone(a).apply { gate = CompletableDeferred() }
            val ring = async { p.ring() }
            yield()
            p.gone()
            p.gate!!.complete(Unit)
            ring.await()
            assertEquals(a.pkg, listOf("delete"), p.wire)
            // Over while the routines still decide: never sent.
            val q = Phone(a)
            q.alerts.posted(q.key, CallState.RINGING)
            q.gone()
            assertEquals(Outcome.EMPTY, q.send(CallState.RINGING))
            assertEquals(a.pkg, emptyList<String>(), q.wire)
        }
    }

    /** As it is now: a call does not wait for the link's setup, and nothing sends it again when the watch was not listening yet. */
    @Test fun onALinkJustUpItGoesOutAtOnceAndItsEndToo(): Unit = runBlocking {
        apps.forEach { a ->
            val p = Phone(a, setup = true)
            withTimeout(1_000) { p.ring() }
            assertEquals(a.pkg, listOf("1 true"), p.wire)
            p.gone()
            assertEquals(a.pkg, listOf("1 true", "delete"), p.wire)
        }
    }
}
