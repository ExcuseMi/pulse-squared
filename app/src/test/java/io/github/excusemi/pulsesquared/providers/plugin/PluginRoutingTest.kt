package io.github.excusemi.pulsesquared.providers.plugin

import io.github.excusemi.pulsesquared.conditions.WhenChoice
import io.github.excusemi.pulsesquared.conditions.WhenFeature
import io.github.excusemi.pulsesquared.plugin.api.Control
import io.github.excusemi.pulsesquared.plugin.api.DataUse
import io.github.excusemi.pulsesquared.plugin.api.Delivered
import io.github.excusemi.pulsesquared.plugin.api.Delivery
import io.github.excusemi.pulsesquared.plugin.api.FailReason
import io.github.excusemi.pulsesquared.plugin.api.NotificationKind
import io.github.excusemi.pulsesquared.plugin.api.PluginAccess
import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import io.github.excusemi.pulsesquared.plugin.api.PluginHost
import io.github.excusemi.pulsesquared.plugin.api.PluginResult
import io.github.excusemi.pulsesquared.plugin.api.Provides
import io.github.excusemi.pulsesquared.plugin.api.RequestContext
import io.github.excusemi.pulsesquared.plugin.api.SourceMessage
import io.github.excusemi.pulsesquared.plugin.api.SourceSpec
import io.github.excusemi.pulsesquared.plugin.api.UserPlugin
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import io.github.excusemi.pulsesquared.plugin.api.WatchNotification
import io.github.excusemi.pulsesquared.plugin.api.WatchPlugin
import io.github.excusemi.pulsesquared.plugins.AppPluginHost
import io.github.excusemi.pulsesquared.plugins.CommandScheduler
import io.github.excusemi.pulsesquared.plugins.PluginHub
import io.github.excusemi.pulsesquared.plugins.PluginRuntime
import io.github.excusemi.pulsesquared.plugins.TestSources
import io.github.excusemi.pulsesquared.providers.core.Layer
import io.github.excusemi.pulsesquared.providers.core.ProviderId
import io.github.excusemi.pulsesquared.providers.core.ProviderState
import io.github.excusemi.pulsesquared.providers.core.RemindOn
import io.github.excusemi.pulsesquared.providers.core.SourceKeys
import io.github.excusemi.pulsesquared.providers.core.SourceSetup
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Every plugin notification through the source pipeline ([AppPluginHost] to [PluginSources]): an old `notify` with the
 * implicit default source gives the same result as before (delivered now, NOT_CONNECTED for a write that may not wait,
 * held for the next connection), the person's settings decline with `DECLINED "<layer>: <detail>"`, declared sources
 * take `message`, the plugin's own skips and its setups, one decision per rhythm, and the host never writes past it.
 */
class PluginRoutingTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val w = WatchId("gshock-aabbccddeeff")
    private var connected = true
    private val sent = mutableListOf<WatchNotification>()

    @After fun tearDown() = scope.cancel()

    private class P(override val access: PluginAccess = PluginAccess(reads = DataUse.entries.toSet(), controls = Control.entries.toSet()), override val provides: Provides? = null) : WatchPlugin {
        override val id = "p"
        override val name = "Pinger"
        override val version = "1"
        override val apiVersion = PluginApi.VERSION
        override suspend fun activate(host: PluginHost) {}
        override suspend fun deactivate() {}
        override suspend fun onEvent(event: WatchEvent) {}
    }

    private val t = TestSources().apply {
        connected = { this@PluginRoutingTest.connected }
        registry.register(PluginProviders({ listOf(KotlinPluginInfo("p", "Pinger", true, null, ProviderState.ON)) }, { null }, declared))
    }

    private val hub: PluginHub = mockk<PluginHub>(relaxed = true).also { h ->
        every { h.scheduler } returns CommandScheduler(scope, connected = { connected }, transferRunning = { false })
        t.install(h)
        every { h.runtime } returns PluginRuntime(scope, hostFor = { mockk(relaxed = true) }, log = { _, _ -> })
        every { h.capsOf(any()) } returns emptySet()
        every { h.isConnected(any()) } answers { connected }
        every { h.watchName(any()) } returns "CASIO GBX-H5600"
        coEvery { h.showNotification(any(), any()) } answers { sent += secondArg<WatchNotification>(); CommandScheduler.DONE }
        every { h.knowsWatch(any()) } returns true
        every { h.kv } returns TestSources.Mem().apply { put("per_watch_owner", w.key) }
    }

    private val note = WatchNotification(NotificationKind.MESSAGE, "Pinger", "Secret title", "body")
    private val defaultKey = SourceKeys.default(ProviderId.plugin("p"))

    private fun failed(r: PluginResult<*>) = r as PluginResult.Failed

    @Test fun anOldNotifyGivesTheSameResultWithTheDefaults() = runBlocking {
        val host = AppPluginHost(hub, P())
        assertEquals(PluginResult.Ok(Delivered.NOW), host.notify(w, note))
        assertEquals(listOf(note.title), sent.map { it.title })
        assertEquals(NotificationKind.MESSAGE, sent.single().kind)
        // Its implicit source, named after the plugin; the outcome keeps no title.
        val st = t.store.state(defaultKey, w.key)
        assertEquals(Layer.SENT_WATCH, st.outcomes.single().layer)
        assertTrue(t.lines.toString(), t.lines.single().startsWith("Pinger ($w, Pinger): a notification sent to the watch"))
        assertFalse(t.lines.toString(), t.lines.any { "Secret" in it })
        // Not connected: a write that may not wait is NOT_CONNECTED, as before; one that may is kept.
        connected = false
        assertEquals(FailReason.NOT_CONNECTED, failed(host.notify(w, note)).reason)
        assertEquals(PluginResult.Ok(Delivered.AT_NEXT_CONNECTION), host.notify(w, note, Delivery.NextConnection(keepMillis = 3_600_000L)))
        assertEquals(1, sent.size)
        // The watch is back: the held message goes out as the plugin's own write.
        connected = true
        t.sender = { p -> if (p == ProviderId.plugin("p")) hubSender(hub, "p", null, null) else null }
        t.sources.recheck(w.key)
        assertEquals(2, sent.size)
    }

    @Test fun aNewerHeldWriteOfTheSameKeyTakesThePlace() = runBlocking {
        val host = AppPluginHost(hub, P())
        connected = false
        host.notify(w, note, Delivery.NextConnection(key = "battery"))
        host.notify(w, note.copy(title = "newer"), Delivery.NextConnection(key = "battery"))
        assertEquals(1, t.store.state(defaultKey, w.key).held.size)
        connected = true
        t.sender = { hubSender(hub, "p", null, null) }
        t.sources.recheck(w.key)
        assertEquals(listOf("newer"), sent.map { it.title })
    }

    @Test fun thePersonsSettingsDeclineWithTheirLayer() = runBlocking {
        val host = AppPluginHost(hub, P())
        t.store.save(defaultKey, w.key, SourceSetup(on = false))
        assertEquals("off: the source is off", failed(host.notify(w, note)).let { assertEquals(FailReason.DECLINED, it.reason); it.message })
        t.store.save(defaultKey, w.key, SourceSetup(on = true, skipWords = "secret", waitMinutes = SourceSetup.UNTIL_DEADLINE))
        assertEquals("skip word: a skip word", failed(host.notify(w, note)).message)
        t.store.save(defaultKey, w.key, SourceSetup(on = true, waitMinutes = SourceSetup.UNTIL_DEADLINE))
        t.rules.saveChoice(io.github.excusemi.pulsesquared.providers.core.SourceStore.ALL, WhenFeature.SOURCE, WhenChoice(true, "awake"), SourceKeys.whenScope(defaultKey))
        t.snapshot = t.snapshot.copy(asleep = true)
        val rule = failed(host.notify(w, note))
        assertEquals(FailReason.DECLINED, rule.reason)
        assertTrue(rule.message, rule.message.startsWith("rule: "))
        // A write that may wait waits for the rule instead.
        assertEquals(PluginResult.Ok(Delivered.AT_NEXT_CONNECTION), host.notify(w, note, Delivery.NextConnection()))
        assertTrue(sent.isEmpty())
    }

    @Test fun aKeyIsGivenOnce() = runBlocking {
        val host = AppPluginHost(hub, P())
        val m = SourceMessage("t", "x", key = "pr:1")
        assertEquals(PluginResult.Ok(Delivered.NOW), host.message(SourceSpec.DEFAULT, w, m))
        assertEquals("already given: given before", failed(host.message(SourceSpec.DEFAULT, w, m)).message)
        assertEquals(1, sent.size)
    }

    @Test fun declaredSourcesTakeMessagesAndTheOldNotify() = runBlocking {
        val specs = listOf(SourceSpec("alerts", "Alerts", defaultWhen = SourceSpec.WHEN_ALWAYS), SourceSpec("digest", "Digest", urgent = true))
        val plugin = P(provides = Provides(specs))
        t.declared.declare(ProviderId.plugin("p"), specs)
        val host = AppPluginHost(hub, plugin)
        assertEquals(PluginResult.Ok(Delivered.NOW), host.message("digest", w, SourceMessage("t", "x", reason = "daily")))
        // Urgent: remind on both, so the phone has it too.
        assertEquals(listOf(Layer.SENT_PHONE, Layer.SENT_WATCH), t.store.state("plugin:p/digest", w.key).outcomes.map { it.layer })
        assertEquals(1, t.phone.size)
        // The old call goes to its first declared source.
        host.notify(w, note)
        assertEquals(Layer.SENT_WATCH, t.store.state("plugin:p/alerts", w.key).outcomes.single().layer)
        // Its settings and its own skips.
        assertEquals(RemindOn.BOTH.key, host.sourceSettings("digest", w)?.remindOn)
        assertEquals(null, host.sourceSettings("nope", w))
        host.sourceSkipped("alerts", w, "a muted repo")
        assertEquals(Layer.PLUGIN_FILTER to "a muted repo", t.store.state("plugin:p/alerts", w.key).outcomes.last().let { it.layer to it.detail })
    }

    @Test fun aDeclarationIsKeptAndListed() = runBlocking {
        val host = AppPluginHost(hub, P())
        host.declareSources(listOf(SourceSpec("a", "A"), SourceSpec("Bad id", "B")))
        t.registry.refresh()
        assertEquals(listOf("a"), t.registry.provider(ProviderId.plugin("p"))?.sources?.map { it.id })
        assertEquals(listOf("a"), DeclaredSources(t.kv).of(ProviderId.plugin("p"))?.map { it.id })
    }

    @Test fun aRhythmIsOneDecision() = runBlocking {
        val host = AppPluginHost(hub, P())
        val beat = SourceMessage("t", "♪", key = "rhythm:abc", deadline = System.currentTimeMillis())
        repeat(3) { assertEquals(PluginResult.Ok(Delivered.NOW), host.message(SourceSpec.DEFAULT, w, beat)) }
        assertEquals(3, sent.size)
        assertEquals("one outcome for the pattern", 1, t.store.state(defaultKey, w.key).outcomes.size)
        // Declined once: every beat of it is.
        t.store.save(defaultKey, w.key, SourceSetup(on = false))
        val off = beat.copy(key = "rhythm:def")
        repeat(2) { assertEquals(FailReason.DECLINED, failed(host.message(SourceSpec.DEFAULT, w, off)).reason) }
        assertEquals(3, sent.size)
    }

    @Test fun aWatchWithoutNotificationsIsNotSupportedAsBefore() = runBlocking {
        t.shows = { false }
        assertEquals(FailReason.NOT_SUPPORTED, failed(AppPluginHost(hub, P()).notify(w, note)).reason)
        assertTrue(sent.isEmpty())
    }

    @Test fun aJsPluginsMessagesAreItsOwnSource() = runBlocking {
        val runtime = AppPluginHost(hub, P(), id = "jsruntime")
        val js = runtime.userPlugin(UserPlugin("gh", "GitHub", "0.2.0"))
        assertEquals(PluginResult.Ok(Delivered.NOW), js.message("reviews", w, SourceMessage("t", "x"), RequestContext(reason = "review")))
        assertEquals("an unknown source of a provider not listed: its implicit default", Layer.SENT_WATCH, t.store.state(SourceKeys.default(ProviderId.js("gh")), w.key).outcomes.single().layer)
    }

    @Test fun theHostWritesTheWatchOnlyThroughThePipeline() {
        val src = java.io.File("src/main/java/io/github/excusemi/pulsesquared/plugins/AppPluginHost.kt").readText()
        assertFalse("AppPluginHost never calls showNotification itself", "showNotification" in src)
    }
}
