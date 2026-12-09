package io.github.excusemi.pulsesquared.providers.core

import io.github.excusemi.pulsesquared.backup.AppDataTransfer
import io.github.excusemi.pulsesquared.backup.ExportRules
import io.github.excusemi.pulsesquared.conditions.ConditionsSnapshot
import io.github.excusemi.pulsesquared.conditions.FreeKind
import io.github.excusemi.pulsesquared.conditions.WhenChoice
import io.github.excusemi.pulsesquared.conditions.WhenFeature
import io.github.excusemi.pulsesquared.conditions.WhenPresets
import io.github.excusemi.pulsesquared.conditions.WhenStore
import io.github.excusemi.pulsesquared.plugins.PluginWatchData
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.WatchStore
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val MIN = 60_000L

/**
 * The source pipeline on its own: each layer in order (unknown, off, the watch shows no notifications, skip words,
 * dedupe, the rule, the watch connected, delivery), holding until the deadline or the wait limit and trying again,
 * the urgent defaults, Same on all watches against each watch its own, the outcomes (never a title), and the pseudo
 * watch `_all` that no watch list, removal or export sees.
 */
class SourcePipelineTest {
    private val zone = ZoneId.of("Europe/Brussels")
    private val w = "W1"

    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys() = m.keys.toSet()
    }

    private inner class Env : SourceEnv {
        var now = LocalDateTime.of(2026, 12, 2, 14, 0).atZone(zone).toInstant().toEpochMilli()
        var asleep: Boolean? = false
        var driving: Boolean? = false
        var connected = true
        var shows = true
        var watchFails: String? = null
        val watch = mutableListOf<SourceMessage>()
        val patterns = mutableListOf<String>()
        val phone = mutableListOf<SourceMessage>()
        val lines = mutableListOf<String>()
        override fun now() = now
        override fun zone(): ZoneId = zone
        override fun snapshot(watch: String) = ConditionsSnapshot(LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(now), zone), FreeKind.WORK, asleep, driving, setOf("home"), worn = true)
        override fun showsNotifications(watch: String) = shows
        override fun connected(watch: String) = connected
        override suspend fun sendWatch(watch: String, source: SourceRef, msg: SourceMessage, pattern: String): String? { watchFails?.let { return it }; this.watch += msg; patterns += pattern; return null }
        override fun sendPhone(watch: String, source: SourceRef, msg: SourceMessage): String? { phone += msg; return null }
        override fun log(line: String) { lines += line }
    }

    private val kv = Mem()
    private val store = SourceStore(WatchStore(kv))
    private val rules = WhenStore(WatchStore(kv))
    private val gh = ProviderId.js("github")
    // On when never set up, as the person's own source is (new sources start off: OffByDefaultTest).
    private val reviews = SourceSpec("reviews", "Reviews", defaultOn = true)
    private val ci = SourceSpec("ci", "CI", urgent = true, defaultOn = true)
    private val def = SourceSpec(SourceKeys.DEFAULT, "GitHub", defaultWhen = WhenPresets.ALWAYS, defaultWait = 60, defaultOn = true)
    private val registry = ProviderRegistry().apply {
        register { listOf(Provider(gh, "GitHub", setOf(Role.SOURCE), listOf(reviews, ci, def), Origin.JS_PLUGIN)) }
    }
    private val env = Env()
    private val pipeline = SourcePipeline(store, rules, registry::source, env)
    private val key = reviews.key(gh)

    private fun msg(key: String? = "pr:1", title: String = "Secret PR title", text: String = "body", deadline: Long? = null) =
        SourceMessage(title, text, key = key, deadline = deadline, summary = "a review")

    private fun submit(k: String = key, m: SourceMessage = msg()) = runBlocking { pipeline.submit(k, w, m) }

    private fun on(s: SourceSetup = SourceSetup(on = true)) = store.save(key, w, s)

    @Test fun anUnknownSourceGoesToItsProvidersDefaultOne() {
        val r = submit(SourceKeys.of(gh, "nope"))
        assertEquals(SubmitResult.Delivered(watch = true, phone = false), r)
        assertTrue(env.lines.toString(), env.lines.single().let { it.startsWith("GitHub (W1, GitHub): a review sent to the watch (rule ") && it.endsWith("; default setup; pattern normal)") })
        assertEquals(SubmitResult.Declined(Layer.NOT_SUPPORTED, "unknown source plugin:x/y"), submit("plugin:x/y"))
    }

    @Test fun theSourcesPatternIsKeptAndUsedWhenSent() {
        assertEquals(io.github.excusemi.pulsesquared.notifications.BuzzPattern.NORMAL, pipeline.setup(registry.source(key)!!, w).pattern)
        on(SourceSetup(on = true, pattern = "important"))
        assertEquals("important", store.saved(key, w)?.pattern)
        assertEquals(SubmitResult.Delivered(watch = true, phone = false), submit())
        assertEquals(listOf("important"), env.patterns)
        assertTrue(env.lines.toString(), env.lines.last().endsWith("; pattern important)"))
        // The person's own pattern: never its name in the log.
        on(SourceSetup(on = true, pattern = "own:ab12"))
        submit(m = msg("pr:2"))
        assertEquals("own:ab12", env.patterns.last())
        assertTrue(env.lines.toString(), env.lines.last().endsWith("; pattern own)"))
    }

    @Test fun theLogNamesTheWatchAndTheSourceInEnglish() {
        // A built-in source's name in the app's language stays out of the log; the watch is named, not its id.
        val health = ProviderId("app:health")
        val still = SourceSpec("still", "Geen beweging", logName = "No movement")
        val reg = ProviderRegistry().apply { register { listOf(Provider(health, "Beweging", setOf(Role.SOURCE), listOf(still), logLabel = "Health signals")) } }
        val named = object : SourceEnv by env { override fun watchLabel(watch: String) = "GBX-H5600" }
        val r = runBlocking { SourcePipeline(store, rules, reg::source, named).submit(still.key(health), "gshock-c59306726024", SourceMessage("t", "x", key = "s1", summary = "a message (no movement for 2 h: 26 steps)")) }
        assertEquals(Layer.OFF, (r as SubmitResult.Declined).layer)
        assertEquals(listOf("Health signals (GBX-H5600, No movement): a message (no movement for 2 h: 26 steps) not sent (off: the source is off)"), env.lines)
    }

    @Test fun offIsTheFirstLayer() {
        on(SourceSetup(on = false))
        assertEquals(Layer.OFF, (submit() as SubmitResult.Declined).layer)
        assertTrue(env.watch.isEmpty())
    }

    @Test fun aWatchWithoutNotificationsTakesOnlyThePhonePart() {
        env.shows = false
        on()
        assertEquals(Layer.NOT_SUPPORTED, (submit() as SubmitResult.Declined).layer)
        on(SourceSetup(on = true, remindOn = RemindOn.BOTH))
        assertEquals(SubmitResult.Delivered(watch = false, phone = true), submit(m = msg("pr:2")))
        assertEquals(1, env.phone.size)
    }

    @Test fun skipWordsMatchTitleAndText() {
        on(SourceSetup(on = true, skipWords = "dependabot, wip"))
        assertEquals(Layer.SKIP_WORD, (submit(m = msg(title = "WIP: thing")) as SubmitResult.Declined).layer)
        assertEquals(Layer.SKIP_WORD, (submit(m = msg("pr:2", text = "by dependabot")) as SubmitResult.Declined).layer)
        assertTrue(submit(m = msg("pr:3")) is SubmitResult.Delivered)
    }

    @Test fun aKeyIsGivenOnceFor24Hours() {
        on()
        assertTrue(submit() is SubmitResult.Delivered)
        assertEquals(Layer.DUPLICATE, (submit() as SubmitResult.Declined).layer)
        // Without a key: no dedupe.
        assertTrue(submit(m = msg(null)) is SubmitResult.Delivered)
        env.now += 25 * 60 * MIN
        assertTrue(submit(m = msg(null)) is SubmitResult.Delivered)
        assertTrue(submit() is SubmitResult.Delivered)
        assertEquals(4, env.watch.size)
    }

    @Test fun theRuleHoldsAMessageUntilItHoldsThenItGoesOut() {
        on()
        env.asleep = true
        val r = submit() as SubmitResult.Held
        assertEquals(Layer.WAITING, r.layer)
        assertEquals("off: asleep", r.detail)
        assertEquals(env.now + 30 * MIN, r.until)
        assertTrue(env.lines.toString(), env.lines.single() == "GitHub (W1, Reviews): a review due, waits (off: asleep) until 14:30")
        // Again, the same reason: no new line.
        runBlocking { pipeline.recheck(w, listOf(key)) }
        assertEquals(1, env.lines.size)
        env.asleep = false
        env.now += 10 * MIN
        assertEquals(null, runBlocking { pipeline.recheck(w, listOf(key)) })
        assertEquals("Secret PR title", env.watch.single().title)
        assertEquals(listOf(Layer.WAITING, Layer.SENT_WATCH), store.state(key, w).outcomes.map { it.layer })
    }

    @Test fun aHeldMessageGivesUpAtItsWaitLimitOrDeadline() {
        on(SourceSetup(on = true, waitMinutes = 15))
        env.driving = true
        assertTrue(submit() is SubmitResult.Held)
        assertEquals(env.now + 15 * MIN, pipeline.nextAt(w, listOf(key)))
        env.now += 15 * MIN
        runBlocking { pipeline.recheck(w, listOf(key)) }
        assertTrue(env.watch.isEmpty())
        assertTrue(env.lines.toString(), env.lines.last() == "GitHub (W1, Reviews): a review not sent, it waited until 15 min (14:15) and still off: driving")
        assertEquals(Layer.WAIT_EXPIRED, store.state(key, w).outcomes.last().layer)
        // Until the deadline: the message's own.
        on(SourceSetup(on = true, waitMinutes = SourceSetup.UNTIL_DEADLINE))
        val r = submit(m = msg("pr:2", deadline = env.now + 5 * MIN).copy(deadlineText = "the review is due")) as SubmitResult.Held
        assertEquals(env.now + 5 * MIN, r.until)
        env.now += 5 * MIN
        runBlocking { pipeline.recheck(w, listOf(key)) }
        assertTrue(env.lines.last(), env.lines.last().contains("it waited until the review is due"))
    }

    @Test fun noWaitDeclinesAtOnce() {
        on(SourceSetup(on = true, waitMinutes = 0))
        env.asleep = true
        assertEquals(SubmitResult.Declined(Layer.WHEN, "off: asleep"), submit())
        assertEquals(0, store.state(key, w).held.size)
    }

    @Test fun theWatchAwayHoldsTheWatchPartAndThePhonePartGoesFirst() {
        on(SourceSetup(on = true, remindOn = RemindOn.BOTH))
        env.connected = false
        val r = submit() as SubmitResult.Held
        assertEquals(Layer.WATCH_AWAY, r.layer)
        assertEquals(1, env.phone.size)
        env.connected = true
        runBlocking { pipeline.recheck(w, listOf(key)) }
        assertEquals(1, env.watch.size)
        // The phone part is not given twice.
        assertEquals(1, env.phone.size)
    }

    @Test fun aFailedSendIsTriedAgain() {
        on()
        env.watchFails = "busy"
        val r = submit() as SubmitResult.Held
        assertEquals(Layer.FAILED, r.layer)
        env.watchFails = null
        runBlocking { pipeline.recheck(w, listOf(key)) }
        assertEquals(1, env.watch.size)
    }

    @Test fun urgentDefaultsAreAlwaysNoWaitAndBoth() {
        val s = SourceSetup.defaults(ci, showsNotifications = true)
        assertEquals(RemindOn.BOTH, s.remindOn)
        assertEquals(0, s.waitMinutes)
        assertTrue(s.on && s.isDefault)
        assertEquals(WhenPresets.ALWAYS, SourceSetup.defaultWhen(ci))
        env.asleep = true
        env.driving = true
        assertEquals(SubmitResult.Delivered(watch = true, phone = true), submit(ci.key(gh)))
        // A normal source: not asleep or driving, 30 min, the watch.
        val n = SourceSetup.defaults(reviews, showsNotifications = true)
        assertEquals(listOf(RemindOn.WATCH, 30), listOf(n.remindOn, n.waitMinutes))
        assertEquals("not_asleep_driving", SourceSetup.defaultWhen(reviews))
        assertFalse(SourceSetup.defaults(reviews, showsNotifications = false).on)
    }

    @Test fun sameOnAllWatchesIsTheDefaultAndOffCopiesItToEachWatch() {
        assertTrue(store.shared(key))
        store.save(key, w, SourceSetup(on = true, skipWords = "bot"))
        assertEquals("bot", store.saved(key, "W2")?.skipWords)
        rules.saveChoice(SourceStore.ALL, WhenFeature.SOURCE, WhenChoice(true, "awake"), SourceKeys.whenScope(key))
        store.setShared(key, false, w, listOf(w, "W2")) { a, b ->
            rules.saved(a, WhenFeature.SOURCE, SourceKeys.whenScope(key))?.let { rules.saveChoice(b, WhenFeature.SOURCE, it, SourceKeys.whenScope(key)) }
        }
        assertFalse(store.shared(key))
        store.save(key, "W2", SourceSetup(on = false))
        assertEquals("bot", store.saved(key, w)?.skipWords)
        assertFalse(store.saved(key, "W2")!!.on)
        assertEquals("awake", rules.saved("W2", WhenFeature.SOURCE, SourceKeys.whenScope(key))?.preset)
        // On again: the page's watch becomes everyone's.
        store.setShared(key, true, "W2", listOf(w, "W2"))
        assertFalse(store.saved(key, w)!!.on)
    }

    @Test fun outcomesKeepTheLastTenAndNeverATitle() {
        on()
        repeat(12) { submit(m = msg("pr:$it")) }
        val st = store.state(key, w)
        assertEquals(Outcomes.KEEP, st.outcomes.size)
        assertTrue(st.outcomes.all { it.hash != null && !it.detail.contains("Secret") })
        assertTrue(env.lines.none { it.contains("Secret") || it.contains("body") })
    }

    @Test fun thePseudoWatchNeverLeaks() {
        store.save(key, w, SourceSetup(on = true))
        on()
        env.asleep = true
        submit()
        val keys = kv.keys()
        assertTrue(keys.toString(), keys.any { it.endsWith("@${SourceStore.ALL}") })
        // No watch list sees it.
        assertTrue(SourceStore.ALL !in PluginWatchData.known(kv))
        assertTrue(SourceStore.ALL !in AppDataTransfer.watches(keys + "history.db@${SourceStore.ALL}"))
        assertEquals(SourceState(), store.state(key, SourceStore.ALL))
        // Removing a watch never touches the shared setups.
        PluginWatchData.remove(kv, w)
        assertTrue(kv.keys().any { it.endsWith("@${SourceStore.ALL}") })
        // The state holds the held message's text: it stays on the phone.
        val state = keys.first { SourceStore.isState(it) }
        assertEquals(ExportRules.Verdict.LEFT_OUT, ExportRules.verdict(state, kv.m.getValue(state)))
        val setup = keys.first { it.startsWith("src.") && !SourceStore.isState(it) && !it.contains(".shared") }
        assertEquals(ExportRules.Verdict.EXPORT, ExportRules.verdict(setup, kv.m.getValue(setup)))
    }

    @Test fun theRegistryListsPhoneThenCalendarsThenTheOthers() {
        val r = ProviderRegistry()
        r.register { listOf(Provider(ProviderId.plugin("ha"), "Home Assistant", setOf(Role.SOURCE))) }
        r.register { listOf(Provider(ProviderId.CALENDAR, "Calendars", setOf(Role.SOURCE))) }
        r.register { listOf(Provider(ProviderId.PHONE, "Phone", setOf(Role.SOURCE))) }
        assertEquals(listOf(ProviderId.PHONE, ProviderId.CALENDAR, ProviderId.plugin("ha")), r.all.value.map { it.id })
        assertTrue(Role.CONTENT.exclusive)
        assertFalse(Role.SOURCE.exclusive)
    }
}
