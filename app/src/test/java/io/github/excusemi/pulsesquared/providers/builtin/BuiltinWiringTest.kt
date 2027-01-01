package io.github.excusemi.pulsesquared.providers.builtin

import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.backup.ExportRules
import io.github.excusemi.pulsesquared.battery.WatchBattery
import io.github.excusemi.pulsesquared.providers.builtin.health.HealthRunner
import io.github.excusemi.pulsesquared.providers.builtin.health.HealthSignalKind
import io.github.excusemi.pulsesquared.providers.builtin.health.HealthSupplier
import io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfyRequest
import io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfyResponse
import io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfyRunner
import io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfyState
import io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfyStop
import io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfySubscription
import io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfyTransport
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.watch.WatchIds
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * The app's wiring of ntfy and the health signals: the 15-minute poll set while a subscription exists, the instant
 * streams started and stopped with the services that hold the link, the poll handing messages on with the urgent
 * switch, secrets kept out of the app's store (so out of exports and backups), and the battery's own low notification
 * stepping aside while the health source is on.
 */
@RunWith(RobolectricTestRunner::class)
class BuiltinWiringTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    /** Records requests; a stream returns at once (stopped). */
    private class Transport(var body: String = "") : NtfyTransport {
        val urls = mutableListOf<String>()
        val headers = mutableListOf<Map<String, String>>()
        override fun get(url: String, headers: Map<String, String>): NtfyResponse { urls += url; this.headers += headers; return NtfyResponse(200, body) }
        override fun stream(url: String, headers: Map<String, String>, stop: NtfyStop, onLine: (String) -> Unit): NtfyResponse = NtfyResponse(-1)
    }

    private val transport = Transport()
    private val started = mutableListOf<String>()
    private val submitted = mutableListOf<Pair<String, BuiltinMessage>>()

    /** The app's store outlives a test: what these tests write goes again. */
    private fun clean() {
        kotlinx.coroutines.runBlocking { LocalDataStorage.deleteMatching(context) { it.startsWith("ntfy.") || it.startsWith("src.app:health") || it.startsWith("src.app:ntfy") } }
        context.getSharedPreferences(NtfyRunner.SECRETS, Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Before fun setUp() {
        clean()
        NtfyRunner.resetForTest()
        NtfyRunner.transport = transport
        NtfyRunner.background = { it.run() }
        NtfyRunner.startThread = { name, _ -> started += name }
        NtfyRunner.submit = { _, key, m -> submitted += key to m }
        NtfyRunner.log = {}
        NtfyRunner.routineWants = { _, _ -> true }
    }

    private val realWants = NtfyRunner.routineWants

    @After fun tearDown() {
        NtfyRunner.resetForTest(); NtfyRunner.routineWants = realWants
        io.github.excusemi.pulsesquared.providers.core.FactUse.resetForTest()
        clean()
    }

    /** Review 01-01 routines 3: only routines take ntfy's messages; without one that waits, no job, no request, no stream. */
    @Test fun aSubscriptionNoRoutineWaitsForCostsNothingAndStartsAtOnce() {
        NtfyRunner.routineWants = { _, _ -> false }
        NtfyRunner.install(context)
        NtfyRunner.add(context, listOf(owner))
        assertFalse(NtfyRunner.pollWanted(context))
        NtfyRunner.serviceUp(context, "link-foreground-service")
        assertTrue("no stream", started.isEmpty())
        val now = System.currentTimeMillis() / 1000
        transport.body = """{"id":"m1","time":${now - 60},"event":"message","topic":"pulse-squared","message":"before"}"""
        NtfyRunner.poll(context)
        assertTrue("no request", transport.urls.isEmpty())
        // A routine on it is turned on: the stream and the poll at once.
        NtfyRunner.routineWants = { _, id -> id == "s1" }
        io.github.excusemi.pulsesquared.providers.core.FactUse.changed(context)
        assertEquals(listOf("ntfy-s1"), started)
        assertTrue(NtfyRunner.pollWanted(context))
        NtfyRunner.poll(context)
        assertEquals(1, transport.urls.size)
        assertTrue("what came while nobody waited is not handed on", submitted.isEmpty())
        transport.body += "\n" + """{"id":"m2","time":${now + 60},"event":"message","topic":"pulse-squared","message":"after"}"""
        NtfyRunner.poll(context)
        assertEquals(listOf("m2"), submitted.map { it.second.key })
        // Turned off again: the stream stops.
        NtfyRunner.routineWants = { _, _ -> false }
        io.github.excusemi.pulsesquared.providers.core.FactUse.changed(context)
        assertTrue(NtfyRunner.streaming().isEmpty())
        NtfyRunner.serviceDown(context, "link-foreground-service")
    }

    private val owner = NtfySubscription("s1", "pulse-squared", "https://ntfy.example.org", token = "tk_AbCdEf0123456789AbCdEf012345", instant = true, createdAtSec = 1)

    @Test fun thePollIsSetWhileASubscriptionExists() {
        assertFalse(NtfyRunner.pollWanted(context))
        NtfyRunner.add(context, listOf(owner))
        assertTrue(NtfyRunner.pollWanted(context))
        NtfyRunner.remove(context, "s1")
        assertFalse(NtfyRunner.pollWanted(context))
    }

    @Test fun thePollSendsTheBearerTokenAndHandsMessagesOn() {
        NtfyRunner.add(context, listOf(owner.copy(instant = false)))
        transport.body = """{"id":"m1","time":5,"event":"message","topic":"pulse-squared","message":"down","priority":5}"""
        NtfyRunner.poll(context)
        assertEquals("https://ntfy.example.org/pulse-squared/json?poll=1&since=1", transport.urls.single())
        assertEquals(mapOf("Authorization" to "Bearer tk_AbCdEf0123456789AbCdEf012345"), transport.headers.single())
        val (key, m) = submitted.single()
        assertEquals("app:ntfy/s1", key)
        assertEquals("m1", m.key)
        assertTrue(m.urgent)
    }

    @Test fun instantRunsOnlyWhileAServiceHoldsTheLink() {
        NtfyRunner.add(context, listOf(owner, owner.copy(id = "s2", topic = "other", instant = false)))
        assertTrue("no service: no stream", started.isEmpty())
        NtfyRunner.serviceUp(context, "link-foreground-service")
        assertEquals(listOf("ntfy-s1"), started)
        assertEquals(setOf("s1"), NtfyRunner.streaming())
        NtfyRunner.serviceUp(context, "companion-service")
        assertEquals("one stream per subscription", 1, started.size)
        NtfyRunner.serviceDown(context, "link-foreground-service")
        assertEquals("the other holder still runs", setOf("s1"), NtfyRunner.streaming())
        NtfyRunner.serviceDown(context, "companion-service")
        assertTrue(NtfyRunner.streaming().isEmpty())
        // Instant turned off while a service runs: the stream stops.
        NtfyRunner.serviceUp(context, "link-foreground-service")
        NtfyRunner.update(context, NtfyRunner.store(context).subscriptions().first { it.id == "s1" }.copy(instant = false), "instant off")
        assertTrue(NtfyRunner.streaming().isEmpty())
        NtfyRunner.serviceDown(context, "link-foreground-service")
    }

    @Test fun credentialsStayOutOfTheAppStoreAndExports() {
        NtfyRunner.add(context, listOf(owner, owner.copy(id = "s2", token = null, user = "alex", password = "pw-very-secret")))
        NtfyRunner.store(context).saveState("s1", NtfyState(lastId = "m1", seen = listOf("m1")))
        val all = LocalDataStorage.toJsonObject(context).let { o -> o.keys().asSequence().associateWith { o.get(it).toString() } }
        assertFalse(all.values.any { "tk_AbCdEf" in it || "pw-very-secret" in it || "alex" in it })
        val (exported, _) = ExportRules.split(all)
        assertFalse("the state stays on the phone", exported.keys.any { it.startsWith("ntfy.state.") })
        val back = NtfyRunner.store(context).subscriptions()
        assertEquals("tk_AbCdEf0123456789AbCdEf012345", back.first { it.id == "s1" }.token)
        assertEquals("alex", back.first { it.id == "s2" }.user)
        // Removed: the secrets go too.
        NtfyRunner.remove(context, "s1")
        assertFalse(context.getSharedPreferences(NtfyRunner.SECRETS, Context.MODE_PRIVATE).all.keys.any { it.contains("s1") })
        assertEquals("https://ntfy.example.org", NtfyRequest.server("ntfy.example.org/"))
    }

    @Test fun theRedLineSendsNoNotificationOfItsOwn() {
        val nm = context.getSystemService(NotificationManager::class.java)
        val a = "AA:BB:CC:DD:EE:31"
        listOf(40, 14).forEach { WatchBattery.record(context, a, it, "CASIO DW-B5600") }
        assertEquals(0, shadowOf(nm).allNotifications.size)
    }
}
