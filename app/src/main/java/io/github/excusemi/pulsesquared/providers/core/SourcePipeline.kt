package io.github.excusemi.pulsesquared.providers.core

import io.github.excusemi.pulsesquared.conditions.ConditionsSnapshot
import io.github.excusemi.pulsesquared.conditions.ReasonKind
import io.github.excusemi.pulsesquared.conditions.When
import io.github.excusemi.pulsesquared.conditions.WhenChoice
import io.github.excusemi.pulsesquared.conditions.WhenFeature
import io.github.excusemi.pulsesquared.conditions.WhenRunner
import io.github.excusemi.pulsesquared.conditions.WhenStore
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** What the pipeline needs from Android; a fake in tests. */
interface SourceEnv {
    fun now(): Long
    fun zone(): ZoneId = ZoneId.systemDefault()

    /** The "When" facts of [watch] now. */
    fun snapshot(watch: String): ConditionsSnapshot

    /** Whether [watch] shows notifications (its driver lists them). */
    fun showsNotifications(watch: String): Boolean

    fun connected(watch: String): Boolean

    /**
     * Sends [msg] to [watch] (through the hub's scheduler: busy gate and queue) with the source's alert [pattern] (an
     * id); null when it reached the watch, else why not.
     */
    suspend fun sendWatch(watch: String, source: SourceRef, msg: SourceMessage, pattern: String = io.github.excusemi.pulsesquared.notifications.BuzzPattern.NORMAL): String?

    /** Shows [msg] on the phone ([PhoneReminders]); null when shown, else why not. */
    fun sendPhone(watch: String, source: SourceRef, msg: SourceMessage): String?

    fun log(line: String)

    /** [watch] (its id) as the App log names it: the watch's name; the id when it has none. */
    fun watchLabel(watch: String): String = watch
}

/** A known source: its provider and its spec. */
data class SourceRef(val provider: Provider, val spec: SourceSpec) {
    val key: String get() = spec.key(provider.id)

    /** The rule that gates it: its own, or the one a built-in kept. */
    val whenRef: WhenRef get() = spec.whenRef ?: WhenRef(WhenFeature.SOURCE, SourceKeys.whenScope(key))

    /** "Calendar reminders (W1, Family)". */
    fun label(watch: String) = "${provider.logLabel} ($watch, ${spec.logName ?: spec.name})"
}

/**
 * Every notification of every source, built in or plugin, goes through here. Pure (Android in [SourceEnv]), in the
 * shape of the calendar's ReminderEngine. [submit] runs the layers in order:
 *  1. a known source (an unknown one goes to its provider's default source)
 *  2. on for this watch
 *  3. the watch shows notifications (only for Remind on watch)
 *  4. skip words
 *  5. dedupe (keys given are kept 24 h)
 *  6. the source's "When" rule
 *  7. the watch connected (and worn)
 *  8. delivery to the watch and/or the phone
 * A message that may wait is held (per source and watch) until its deadline and tried again by [recheck]. Every
 * decision is an outcome ([Outcomes]) and an App log line, never with a title or a text.
 */
class SourcePipeline(
    private val store: SourceStore,
    private val rules: WhenStore,
    private val lookup: (String) -> SourceRef?,
    private val env: SourceEnv,
) {
    private fun label(ref: SourceRef, watch: String) = ref.label(runCatching { env.watchLabel(watch) }.getOrDefault(watch))

    private fun hm(ms: Long) = DateTimeFormatter.ofPattern("HH:mm").format(Instant.ofEpochMilli(ms).atZone(env.zone()))

    /** "15:00", or "2026-12-03 15:00" when not today. */
    private fun whenText(ms: Long): String {
        val d = Instant.ofEpochMilli(ms).atZone(env.zone()).toLocalDate()
        return if (d == Instant.ofEpochMilli(env.now()).atZone(env.zone()).toLocalDate()) hm(ms) else "$d ${hm(ms)}"
    }

    /** The source [key] names; an unknown one of a known provider is that provider's default source. */
    fun resolve(key: String): SourceRef? = lookup(key) ?: lookup(SourceKeys.default(SourceKeys.provider(key)))

    fun setup(ref: SourceRef, watch: String): SourceSetup =
        store.setup(ref.key, watch, ref.spec, runCatching { env.showsNotifications(watch) }.getOrDefault(false))

    /** The rule choice in force for [ref] on [watch] (its scope: shared or the watch's own). */
    fun choice(ref: SourceRef, watch: String): WhenChoice = choiceOf(store, rules, ref, watch)

    /** Submits [msg] of source [sourceKey] for [watch]: delivered, held or declined, with its outcome and log line. */
    suspend fun submit(sourceKey: String, watch: String, msg: SourceMessage): SubmitResult {
        val w = msg.watch ?: watch
        val ref = resolve(sourceKey) ?: return SubmitResult.Declined(Layer.NOT_SUPPORTED, "unknown source $sourceKey").also {
            env.log("Sources ($w, $sourceKey): a message not sent (${Layer.NOT_SUPPORTED.log}: unknown source)")
        }
        val key = msg.key ?: "m:${java.util.UUID.randomUUID()}"
        var st = store.state(ref.key, w)
        st = prune(st, env.now())
        // An urgent message: no wait (its rule is skipped in the gate).
        val s = setup(ref, w).let { if (msg.urgent) it.copy(waitMinutes = 0) else it }
        val what = msg.summary ?: "a message"
        fun decline(layer: Layer, detail: String): SubmitResult {
            env.log("${label(ref, w)}: $what not sent (${layer.log}: $detail)")
            store.saveState(ref.key, w, st.copy(held = st.held - key, outcomes = Outcomes.add(st.outcomes, Outcome(env.now(), w, layer, detail, Outcomes.hash(key)))))
            return SubmitResult.Declined(layer, detail)
        }
        if (!s.on) return decline(Layer.OFF, "the source is off")
        var on = s.remindOn
        if (on.watch && !runCatching { env.showsNotifications(w) }.getOrDefault(false)) {
            if (on == RemindOn.WATCH) return decline(Layer.NOT_SUPPORTED, "the watch shows no notifications")
            on = RemindOn.PHONE
        }
        val words = words(s.skipWords)
        val text = (msg.skipText ?: (msg.title + " " + msg.text)).lowercase()
        if (words.any { text.contains(it) }) return decline(Layer.SKIP_WORD, "a skip word")
        if (key in st.done) return decline(Layer.DUPLICATE, "given before")
        val before = st.held[key]
        if (before != null && before.until <= env.now()) {
            store.saveState(ref.key, w, expire(ref, w, key, before, st))
            return SubmitResult.Declined(Layer.WAIT_EXPIRED, before.detail)
        }
        val until = before?.until ?: holdUntil(s, msg)
        val untilText = before?.untilText ?: untilText(s, msg)
        val held = HeldMessage(msg, before?.at ?: env.now(), until, before?.layer ?: Layer.WAITING, before?.detail ?: "", before?.phoneDone ?: false, untilText)
        val (result, next) = attempt(ref, w, key, held, on, s, st)
        store.saveState(ref.key, w, next)
        return result
    }

    /**
     * The provider skipped a message itself (its own filter: an all-day event, a day off), with why; [layer]
     * [Layer.SKIP_WORD] for the provider's skip words. An outcome and a log line.
     */
    fun skipped(sourceKey: String, watch: String, detail: String, summary: String? = null, key: String? = null, layer: Layer = Layer.PLUGIN_FILTER) {
        val ref = resolve(sourceKey) ?: return
        val st = store.state(ref.key, watch)
        env.log("${label(ref, watch)}: ${summary ?: "a message"} skipped ($detail)")
        store.saveState(ref.key, watch, st.copy(outcomes = Outcomes.add(st.outcomes, Outcome(env.now(), watch, layer, detail, Outcomes.hash(key)))))
    }

    /** Marks [keys] as given for [watch] until [until] (a provider's own: a skipped event is not offered again). */
    fun markDone(sourceKey: String, watch: String, keys: Map<String, Long>) {
        val ref = resolve(sourceKey) ?: return
        val st = store.state(ref.key, watch)
        store.saveState(ref.key, watch, st.copy(done = st.done + keys))
    }

    /** The keys given on [watch] (for a provider's own planning). */
    fun done(sourceKey: String, watch: String): Set<String> = store.state(sourceKey, watch).done.keys

    /**
     * Tries the held messages of [sources] on [watch] again: given once the rule and the watch let them, given up at
     * their deadline (a line each). Returns the earliest deadline still held, null for none.
     */
    suspend fun recheck(watch: String, sources: Collection<String>, except: Set<String> = emptySet()): Long? {
        var next: Long? = null
        for (k in sources) {
            val ref = resolve(k) ?: continue
            var st = store.state(ref.key, watch)
            if (st.held.isEmpty()) continue
            val now = env.now()
            for ((key, h) in st.held.toSortedMap()) {
                if (key in except && h.until > now) continue
                if (h.until <= now) { st = expire(ref, watch, key, h, st); continue }
                val s = setup(ref, watch).let { if (h.msg.urgent) it.copy(waitMinutes = 0) else it }
                if (!s.on) {
                    env.log("${label(ref, watch)}: ${h.msg.summary ?: "a message"} not sent (${Layer.OFF.log}: the source was turned off)")
                    st = st.copy(held = st.held - key, outcomes = Outcomes.add(st.outcomes, Outcome(now, watch, Layer.OFF, "the source was turned off", Outcomes.hash(key))))
                    continue
                }
                var on = s.remindOn
                if (on.watch && !runCatching { env.showsNotifications(watch) }.getOrDefault(false)) on = if (on == RemindOn.BOTH) RemindOn.PHONE else on
                st = attempt(ref, watch, key, h, on, s, st).second
            }
            store.saveState(ref.key, watch, st)
            st.held.values.minOfOrNull { it.until }?.let { next = minOf(next ?: it, it) }
        }
        return next
    }

    /** [h] waited until its limit and is given up: a line, an outcome, and its key given (not offered again). */
    private fun expire(ref: SourceRef, watch: String, key: String, h: HeldMessage, st: SourceState): SourceState {
        env.log("${label(ref, watch)}: ${h.msg.summary ?: "a message"} not sent, it waited until ${h.untilText ?: "its deadline"} (${hm(h.until)}) and still ${h.detail}")
        return st.copy(held = st.held - key, done = st.done + (key to h.until),
            outcomes = Outcomes.add(st.outcomes, Outcome(env.now(), watch, Layer.WAIT_EXPIRED, h.detail, Outcomes.hash(key))))
    }

    /** The earliest deadline held for [watch] over [sources]. */
    fun nextAt(watch: String, sources: Collection<String>): Long? =
        sources.mapNotNull { k -> store.state(k, watch).held.values.minOfOrNull { it.until } }.minOrNull()

    /** The gate: null when the rule holds (and for [toWatch], the watch is worn and connected), else why it waits; second, the rule for the log. */
    private fun gate(ref: SourceRef, watch: String, toWatch: Boolean, urgent: Boolean = false): Triple<Layer?, String, String> {
        val w = ref.whenRef
        if (urgent) {
            if (toWatch && !env.connected(watch)) return Triple(Layer.WATCH_AWAY, "the watch is not connected", "urgent, always")
            return Triple(null, "", "urgent, always")
        }
        val rule = choice(ref, watch).rule(w.feature)
        val why: String
        if (rule != null) {
            val snap = env.snapshot(watch).let { if (toWatch) it else it.copy(worn = null) }
            val e = When.evaluate(rule, snap)
            why = e.reason.logText(e.value)
            if (e.reason.kind == ReasonKind.NOT_WORN) return Triple(Layer.WATCH_AWAY, "the watch is not worn", why)
            if (!e.value) return Triple(Layer.WAITING, why, why)
        } else why = "no rule"
        if (toWatch && !env.connected(watch)) return Triple(Layer.WATCH_AWAY, "the watch is not connected", why)
        return Triple(null, "", why)
    }

    /** One try of [h]: its phone part, then its watch part; held while a part waits (or fails) and the wait allows it. */
    private suspend fun attempt(ref: SourceRef, w: String, key: String, h0: HeldMessage, on: RemindOn, s: SourceSetup, st0: SourceState): Pair<SubmitResult, SourceState> {
        var h = h0
        var st = st0
        val what = h.msg.summary ?: "a message"
        val now = env.now()
        fun hold(layer: Layer, detail: String): Pair<SubmitResult, SourceState> {
            if (h.until <= now) {
                if (key in st.held) return SubmitResult.Declined(Layer.WAIT_EXPIRED, detail) to expire(ref, w, key, h.copy(detail = detail), st)
                val l = if (layer == Layer.WAITING) Layer.WHEN else layer
                env.log("${label(ref, w)}: $what not sent (${l.log}: $detail)")
                return SubmitResult.Declined(l, detail) to st.copy(held = st.held - key, done = st.done + (key to now),
                    outcomes = Outcomes.add(st.outcomes, Outcome(now, w, l, detail, Outcomes.hash(key))))
            }
            val changed = h0.detail != detail || key !in st.held
            if (changed) env.log("${label(ref, w)}: $what due, waits ($detail) until ${whenText(h.until)}")
            val next = h.copy(layer = layer, detail = detail)
            return SubmitResult.Held(layer, detail, h.until) to st.copy(held = st.held + (key to next),
                outcomes = if (changed) Outcomes.add(st.outcomes, Outcome(now, w, layer, detail, Outcomes.hash(key))) else st.outcomes)
        }
        // The reason once: a summary that already says it ("event at 10:15 (10 min before)") does not get it again.
        fun parts(rule: String) = listOfNotNull(h.msg.reason?.takeUnless { h.msg.summary?.contains("($it)") == true }, "rule $rule",
            if (s.isDefault) "default setup" else null).joinToString("; ")
        var phone = false
        if (on.phone && !h.phoneDone) {
            val (layer, detail, rule) = gate(ref, w, toWatch = false, urgent = h.msg.urgent)
            if (layer != null) return hold(layer, detail)
            val failed = runCatching { env.sendPhone(w, ref, h.msg) }.getOrElse { "failed: ${it.javaClass.simpleName}" }
            if (failed != null) return hold(Layer.FAILED, "not shown on the phone ($failed)")
            env.log("${label(ref, w)}: $what sent to the phone (${parts(rule)})")
            h = h.copy(phoneDone = true)
            phone = true
            st = st.copy(last = LastGiven(now, h.msg.summary, "phone"), outcomes = Outcomes.add(st.outcomes, Outcome(now, w, Layer.SENT_PHONE, rule, Outcomes.hash(key))))
        }
        var watch = false
        // Notifications to the watch paused (Watch controls): its watch part is dropped, not held for after the pause.
        val paused = if (on.watch) io.github.excusemi.pulsesquared.notifications.NotificationPause.reason() else null
        if (paused != null) {
            env.log(io.github.excusemi.pulsesquared.notifications.NotificationPause.heldLine(paused, ref.key))
            val given = st.copy(held = st.held - key, done = st.done + (key to now),
                outcomes = Outcomes.add(st.outcomes, Outcome(now, w, Layer.PAUSED, paused, Outcomes.hash(key))))
            return (if (phone) SubmitResult.Delivered(false, true) else SubmitResult.Declined(Layer.PAUSED, paused)) to given
        }
        if (on.watch) {
            val (layer, detail, rule) = gate(ref, w, toWatch = true, urgent = h.msg.urgent)
            if (layer != null) return hold(layer, detail)
            val failed = runCatching { env.sendWatch(w, ref, h.msg, s.pattern) }.getOrElse { "failed: ${it.javaClass.simpleName}" }
            if (failed != null) return hold(Layer.FAILED, "not delivered ($failed)")
            env.log("${label(ref, w)}: $what sent to the watch (${parts(rule)}; pattern ${patternLog(s.pattern)})")
            watch = true
            st = st.copy(last = LastGiven(now, h.msg.summary, "watch"), outcomes = Outcomes.add(st.outcomes, Outcome(now, w, Layer.SENT_WATCH, rule, Outcomes.hash(key))))
        }
        // Kept a day after its deadline, or a day after it was given.
        val keep = h.msg.deadline?.takeIf { it > now } ?: now
        return SubmitResult.Delivered(watch, phone) to st.copy(held = st.held - key, done = st.done + (key to keep))
    }

    /** Until when [msg] may wait: its deadline, cut by the source's wait limit. */
    private fun holdUntil(s: SourceSetup, msg: SourceMessage): Long {
        val now = env.now()
        val deadline = msg.deadline ?: (now + SourceSetup.MAX_HOLD_MS)
        return if (s.waitMinutes == SourceSetup.UNTIL_DEADLINE) deadline else minOf(deadline, now + s.waitMinutes * 60_000L)
    }

    private fun untilText(s: SourceSetup, msg: SourceMessage): String {
        val deadline = msg.deadline ?: Long.MAX_VALUE
        if (s.waitMinutes != SourceSetup.UNTIL_DEADLINE && env.now() + s.waitMinutes * 60_000L < deadline) return "${s.waitMinutes} min"
        return msg.deadlineText ?: "its deadline"
    }

    /** Forgets what was given more than a day before [now]. */
    private fun prune(st: SourceState, now: Long) = st.copy(done = st.done.filterValues { it > now - 86_400_000L })

    companion object {
        /** The rule choice in force for [ref] on [watch]; shared and no shared rule yet: the watch's own of before (a calendar's), never moved. */
        fun choiceOf(store: SourceStore, rules: WhenStore, ref: SourceRef, watch: String): WhenChoice {
            val w = ref.whenRef
            val scope = store.scopeOf(ref.key, watch)
            return rules.saved(scope, w.feature, w.scope) ?: (if (scope == SourceStore.ALL) rules.saved(watch, w.feature, w.scope) else null)
                ?: WhenChoice(on = true, preset = SourceSetup.defaultWhen(ref.spec))
        }

        /** A pattern id for the log: a built-in's id, "own" for the person's own (never its name). */
        fun patternLog(id: String): String = if (id.startsWith(io.github.excusemi.pulsesquared.notifications.BuzzPattern.OWN)) "own" else id

        /** The skip words: comma separated, trimmed, lower case. */
        fun words(text: String): List<String> = text.split(",").map { it.trim().lowercase() }.filter { it.isNotEmpty() }

        /** A source's rule in the log's words. */
        fun describe(c: WhenChoice, f: WhenFeature) = "${c.preset ?: "custom"}: " + (c.rule(f)?.let(WhenRunner::describe) ?: "no rule")
    }
}
