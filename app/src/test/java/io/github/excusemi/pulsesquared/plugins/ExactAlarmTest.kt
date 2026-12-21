package io.github.excusemi.pulsesquared.plugins

import kotlinx.coroutines.async
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The exact alarm is set for the time a plugin asked for, moved when it changes, cancelled when none is wanted, and not used without Android's permission. */
class ExactAlarmTest {
    @Test fun theReceiverIsClosedToOtherAppsAndStillNamesTheSystemsBroadcasts() {
        val manifest = java.io.File("src/main/AndroidManifest.xml").readText()
        val receiver = Regex("""<receiver\s[^>]*?android:name="\.plugins\.PluginAlarmReceiver".*?</receiver>""", RegexOption.DOT_MATCHES_ALL).find(manifest)!!.value
        // Android delivers its own broadcasts (boot, clock, time zone, update, the permission) and the app's alarm to a
        // receiver that is not exported; another app can then not send it the alarm's action.
        assertTrue(receiver, "android:exported=\"false\"" in receiver)
        for (action in PluginAlarmReceiver.ACTIONS - ExactAlarm.ACTION) assertTrue(action, "<action android:name=\"$action\" />" in receiver)
        assertEquals("android.intent.action.TIME_SET", android.content.Intent.ACTION_TIME_CHANGED)
    }

    private class FakePort(var allowed: Boolean = true) : ExactAlarm.Port {
        val calls = ArrayList<String>()
        override fun canSchedule() = allowed
        override fun set(at: Long) { calls += "set $at" }
        override fun cancel() { calls += "cancel" }
    }

    private class FakeMemory(var at: Long? = null) : ExactAlarm.Memory {
        override fun load() = at
        override fun save(at: Long?) { this.at = at }
    }

    /** After a reboot the alarm is set again from the kept time, before any plugin has planned; it stays until one plans or it goes off. */
    @Test fun afterARebootTheAlarmIsSetAgainFromTheKeptTimeWithoutThePlugins() {
        val memory = FakeMemory()
        ExactAlarm(FakePort(), memory).plan(5_000L)
        assertEquals(5_000L, memory.at)
        // The reboot: a new process, Android dropped the alarm, no plugin runs yet.
        val port = FakePort()
        val alarm = ExactAlarm(port, memory)
        assertTrue(alarm.restore(now = 1_000L))
        assertEquals(listOf("set 5000"), port.calls)
        // The plugins start and have not planned yet (nothing wanted so far): the restored alarm stays.
        assertTrue(alarm.plan(null))
        assertEquals(listOf("set 5000"), port.calls)
        assertEquals(5_000L, memory.at)
        // The JS runtime planned: its time counts from here on, and "none" cancels again.
        assertTrue(alarm.plan(7_000L))
        assertFalse(alarm.plan(null))
        assertEquals(listOf("set 5000", "set 7000", "cancel"), port.calls)
        assertEquals(null, memory.at)
    }

    @Test fun aKeptTimeThatPassedDuringTheRebootGoesOffAtOnceAndNothingKeptSetsNothing() {
        val port = FakePort()
        val alarm = ExactAlarm(port, FakeMemory(5_000L))
        assertTrue(alarm.restore(now = 9_000L))
        assertEquals(listOf("set 9000"), port.calls)
        // It went off: the plugins plan the next one; with none wanted nothing stays set.
        alarm.fired()
        assertFalse(alarm.plan(null))
        assertFalse(ExactAlarm(FakePort(), FakeMemory()).restore(1_000L))
        // Without Android's permission nothing is set, the kept time stays for later.
        val denied = FakePort(allowed = false)
        assertFalse(ExactAlarm(denied, FakeMemory(5_000L)).restore(1_000L))
        assertTrue(denied.calls.isEmpty())
    }

    @Test fun setsTheAlarmAndMovesItWhenThePlanChanges() {
        val port = FakePort()
        val alarm = ExactAlarm(port)
        assertTrue(alarm.plan(1_000L))
        assertTrue(alarm.plan(1_000L))
        assertTrue(alarm.plan(500L))
        assertEquals(listOf("set 1000", "set 500"), port.calls)
    }

    /** Review 12-18 04-M5: a time that went off and was not moved was set again in the past: a wake loop. */
    @Test fun aTimeThatWentOffAndDidNotMoveWaitsInsteadOfLooping() {
        val port = FakePort()
        val alarm = ExactAlarm(port)
        alarm.plan(10_000L, now = 1_000L)
        alarm.fired()
        // The plugin's wake failed: it still asks for 10 000 at 10 500.
        alarm.plan(10_000L, now = 10_500L)
        alarm.plan(10_000L, now = 11_000L)
        assertEquals(listOf("set 10000", "set ${10_500L + ExactAlarm.RETRY_MS}"), port.calls)
        // That one goes off too, still not moved: again a while later.
        alarm.fired()
        alarm.plan(10_000L, now = 10_500L + ExactAlarm.RETRY_MS)
        assertEquals("set ${10_500L + 2 * ExactAlarm.RETRY_MS}", port.calls.last())
        // Moved on: its own time again.
        alarm.plan(900_000L, now = 700_000L)
        assertEquals("set 900000", port.calls.last())
    }

    @Test fun cancelsWhenNothingIsWanted() {
        val port = FakePort()
        val alarm = ExactAlarm(port)
        alarm.plan(1_000L)
        assertFalse(alarm.plan(null))
        assertFalse(alarm.plan(null))
        assertEquals(listOf("set 1000", "cancel"), port.calls)
    }

    @Test fun withoutThePermissionNothingIsSetAndTheFallbackStays() {
        val port = FakePort(allowed = false)
        val alarm = ExactAlarm(port)
        assertFalse(alarm.plan(1_000L))
        assertTrue(port.calls.isEmpty())
        // Allowed later: the next plan sets it.
        port.allowed = true
        assertTrue(alarm.plan(1_000L))
        assertEquals(listOf("set 1000"), port.calls)
        // Taken away again: the alarm is cancelled.
        port.allowed = false
        assertFalse(alarm.plan(1_000L))
        assertEquals(listOf("set 1000", "cancel"), port.calls)
    }

    // The receiver's time: Android gives a receiver about 10 seconds.

    private class FakeWork(val gate: kotlinx.coroutines.CompletableDeferred<Unit>? = null) : PluginAlarmWork.Port {
        val calls = java.util.concurrent.CopyOnWriteArrayList<String>()
        override fun arrived(fired: Boolean) { if (fired) calls += "fired" }
        override suspend fun ready() { calls += "ready"; gate?.await() }
        override suspend fun alarm(fired: Boolean) { calls += if (fired) "alarm fired" else "alarm" }
        override fun replan() { calls += "replan" }
        override fun holdLater(permissionOnly: Boolean, fired: Boolean) { calls += "job $permissionOnly" + if (fired) " fired" else "" }
    }

    /** Every step, with what it was told about the broadcast. */
    private class Told(val gate: kotlinx.coroutines.CompletableDeferred<Unit>? = null) : PluginAlarmWork.Port {
        val calls = java.util.concurrent.CopyOnWriteArrayList<String>()
        override fun arrived(fired: Boolean) { calls += "arrived $fired" }
        override suspend fun ready() { calls += "ready"; gate?.await() }
        override suspend fun alarm(fired: Boolean) { calls += "alarm $fired" }
        override fun replan() { calls += "replan" }
        override fun holdLater(permissionOnly: Boolean, fired: Boolean) { calls += "job $permissionOnly $fired" }
    }

    /**
     * The alarm starts the app and a change of the clock comes while it starts: the alarm's work still knows it is
     * the alarm (one value for the process was overwritten by the later broadcast, and nobody was woken).
     */
    @Test fun aLaterBroadcastDoesNotTakeFiredFromTheAlarmBeforeIt() = kotlinx.coroutines.runBlocking {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val port = Told(gate)
        // The second work starts long after the first woke the plugins.
        val clock = java.util.concurrent.atomic.AtomicLong()
        val work = PluginAlarmWork(port, now = { clock.addAndGet(60_000L) })
        assertFalse(work.fromReceiver(permissionOnly = false, fired = true, budgetMs = 50))
        assertFalse(work.fromReceiver(permissionOnly = false, fired = false, budgetMs = 50))
        assertEquals(listOf("arrived true", "ready", "job false true", "job false false"), port.calls.toList())
        gate.complete(Unit)
        kotlinx.coroutines.withTimeout(5_000) { work.finish(permissionOnly = false, fired = false) }
        assertEquals(
            listOf("arrived true", "ready", "job false true", "job false false", "alarm true", "arrived false", "ready", "alarm false"),
            port.calls.toList(),
        )
    }

    /** The job in a process that never got the broadcast does all of it: the alarm is marked as gone off, or set again. */
    @Test fun inANewProcessTheJobKnowsWhetherTheAlarmFired() = kotlinx.coroutines.runBlocking {
        val fired = Told()
        PluginAlarmWork(fired).finish(permissionOnly = false, fired = true)
        assertEquals(listOf("arrived true", "ready", "alarm true"), fired.calls.toList())
        val other = Told()
        PluginAlarmWork(other).finish(permissionOnly = false, fired = false)
        assertEquals(listOf("arrived false", "ready", "alarm false"), other.calls.toList())
        val permission = Told()
        PluginAlarmWork(permission).finish(permissionOnly = true, fired = false)
        assertEquals(listOf("arrived false", "ready", "replan"), permission.calls.toList())
    }

    @Test fun theJobCarriesFired() {
        val source = java.io.File("src/main/java/io/github/excusemi/pulsesquared/plugins/ExactAlarm.kt").readText()
        assertTrue("the receiver hands the job its values", "PluginAlarmWorker.enqueue(app, permissionOnly, fired)" in source)
        assertTrue("the job reads them", "inputData.getBoolean(FIRED, false)" in source)
        assertFalse("no value shared by all broadcasts", Regex("""@Volatile\s+private var fired""").containsMatchIn(source))
        // The receiver itself touches no alarm state: the work does, also when the job runs it.
        val receiver = source.substringAfter("override fun onReceive").substringBefore("companion object")
        assertFalse(receiver, "alarmFired()" in receiver || "restoreAlarm()" in receiver)
    }

    /** After a reboot the start of the phone and the alarm that was due come together: the plugins wake once. */
    @Test fun aSecondBroadcastRightAfterAWakeOnlySetsTheAlarmAgain() = kotlinx.coroutines.runBlocking {
        val port = Told()
        var now = 1_000L
        val work = PluginAlarmWork(port, now = { now })
        assertTrue(work.fromReceiver(permissionOnly = false, fired = false))
        now += 2_000L
        assertTrue(work.fromReceiver(permissionOnly = false, fired = true))
        assertEquals(listOf("arrived false", "ready", "alarm false", "arrived true", "ready", "replan"), port.calls.toList())
        // Only one in a row: an alarm that was still due goes off again at once, and then the plugins wake.
        now += 1_000L
        assertTrue(work.fromReceiver(permissionOnly = false, fired = true))
        assertEquals(listOf("arrived true", "ready", "alarm true"), port.calls.toList().takeLast(3))
        // Later the alarm wakes them as before.
        now += PluginAlarmWork.SAME_WAKE_MS
        assertTrue(work.fromReceiver(permissionOnly = false, fired = true))
        assertEquals(listOf("arrived true", "ready", "alarm true"), port.calls.toList().takeLast(3))
    }

    @Test fun theReceiverWaitsForWorkThatIsQuick() = kotlinx.coroutines.runBlocking {
        assertTrue(PluginAlarmWork.RECEIVER_MS in 1_000L..8_000L)
        val port = FakeWork()
        assertTrue(PluginAlarmWork(port).fromReceiver(permissionOnly = false, fired = false))
        assertEquals(listOf("ready", "alarm"), port.calls.toList())
        // The person allowed exact alarms: the alarm is only set again.
        val permission = FakeWork()
        assertTrue(PluginAlarmWork(permission).fromReceiver(permissionOnly = true, fired = false))
        assertEquals(listOf("ready", "replan"), permission.calls.toList())
    }

    @Test fun workThatTakesLongGoesOnInAJobAndTheReceiverEndsInTime() = kotlinx.coroutines.runBlocking {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val port = FakeWork(gate)
        val work = PluginAlarmWork(port)
        val started = System.nanoTime()
        assertFalse(work.fromReceiver(permissionOnly = false, fired = false, budgetMs = 100))
        assertTrue("the receiver waited ${(System.nanoTime() - started) / 1_000_000} ms", System.nanoTime() - started < 5_000_000_000L)
        assertEquals(listOf("ready", "job false"), port.calls.toList())
        // The job waits for the same work: the plugins are not woken a second time.
        val job = async(kotlinx.coroutines.Dispatchers.Default) { work.finish(permissionOnly = false, fired = false) }
        kotlinx.coroutines.delay(100)
        assertFalse(job.isCompleted)
        gate.complete(Unit)
        kotlinx.coroutines.withTimeout(5_000) { job.await() }
        assertEquals(listOf("ready", "job false", "alarm"), port.calls.toList())
    }

    @Test fun inANewProcessTheJobDoesTheWorkAndAlarmsNeverRunSideBySide() = kotlinx.coroutines.runBlocking {
        val fresh = FakeWork()
        PluginAlarmWork(fresh).finish(permissionOnly = false, fired = false)
        assertEquals(listOf("ready", "alarm"), fresh.calls.toList())
        // A second broadcast while the first is at work waits for it.
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val port = FakeWork(gate)
        val work = PluginAlarmWork(port)
        assertFalse(work.fromReceiver(permissionOnly = false, fired = false, budgetMs = 50))
        assertFalse(work.fromReceiver(permissionOnly = true, fired = false, budgetMs = 50))
        assertEquals(listOf("ready", "job false", "job true"), port.calls.toList())
        gate.complete(Unit)
        kotlinx.coroutines.withTimeout(5_000) { work.finish(permissionOnly = true, fired = false) }
        assertEquals(listOf("ready", "job false", "job true", "alarm", "ready", "replan"), port.calls.toList())
    }
}
