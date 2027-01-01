package io.github.excusemi.pulsesquared.notifications

import android.content.Context
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import io.github.excusemi.pulsesquared.insights.InsightsSettings
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider
import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.Companion as B
import io.github.excusemi.pulsesquared.routine.live.PhoneRoutines
import io.github.excusemi.pulsesquared.routine.store.RoutineStore
import io.github.excusemi.pulsesquared.surf.SurfStore
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.watch.KeyValueStore

/**
 * What versions before 0.1.525 saved as Important or Urgent is rewritten to Buzz ([BuzzPattern.current]), so what is
 * kept is what plays: the routines' steps, the surf alert, the insights and the choice for Do Not Disturb. At the app's
 * start before anything reads them, and after a restore. Only those values change; nothing to change writes nothing.
 * A forward step from before calls had their own choice gets it, as its calls were ([calls]).
 * Each file whole or not at all: one that fails stays as it was, and its older ids still read as Buzz.
 */
object SavedAlerts {
    /** What was rewritten: how many of each older id, and the choices for Do Not Disturb made one. */
    class Count {
        val ids = java.util.TreeMap<String, Int>()
        var dnd: DndChoice? = null
        /** The forward steps that got a choice for calls, by that choice. */
        val calls = java.util.TreeMap<String, Int>()
        val failed = mutableListOf<String>()
        val any: Boolean get() = ids.isNotEmpty() || calls.isNotEmpty() || dnd != null || failed.isNotEmpty()

        fun add(other: Count) {
            other.ids.forEach { (k, n) -> ids.merge(k, n, Int::plus) }
            other.calls.forEach { (k, n) -> calls.merge(k, n, Int::plus) }
            other.dnd?.let { dnd = it }
            failed += other.failed
        }

        fun line(): String = "Alerts saved by an older version: " + (listOfNotNull(
            ids.entries.joinToString(", ") { "${it.value} ${it.key}" }.ifEmpty { null }?.let { "$it now buzz" },
            dnd?.let { "during Do Not Disturb now ${it.key}" },
            calls.entries.joinToString(", ") { "${it.value} ${it.key}" }.ifEmpty { null }?.let { "the calls of routines as they were: $it" }) + failed.map { "$it not rewritten, read as buzz" }).joinToString("; ")
    }

    /** Whether a step's param holds one of these ids: the app's own steps. A plugin's are known once it runs ([plugins]). */
    private val own: (String, String) -> Boolean = { key, param -> key.startsWith("app:") && param in AutomationsProvider.PATTERN_FIELDS }

    /**
     * The choice for calls ([B.CALLS]) of a forward step that has none yet: a call rang whatever the step's one choice
     * said, and only Only in the list kept it silent ([PhoneRoutines.callsOf]). Having one marks it as done, so it is never
     * set again. On "Incoming call" it takes the place of the choice for messages, which nothing reads there.
     */
    private fun calls(trigger: String?, args: JsonObject, count: Count) {
        if (args.has(B.CALLS)) return
        val to = PhoneRoutines.callsOf(args.get(B.PATTERN)?.takeIf { it.isJsonPrimitive }?.asString)
        args.addProperty(B.CALLS, to)
        if (trigger == B.CALL) args.remove(B.PATTERN)
        count.calls.merge(to, 1, Int::plus)
    }

    /** The routines file [text] with the older ids rewritten, [calls] filled in and nothing else; null when there is nothing to do, or it does not read. Pure. */
    fun routines(text: String, count: Count, isPattern: (String, String) -> Boolean = own): String? = runCatching {
        val root = JsonParser.parseString(text).asJsonObject
        val found = Count()
        root.getAsJsonArray("routines")?.forEach { r ->
            val trigger = ((r as? JsonObject)?.get("trigger") as? JsonObject)?.get("key")?.takeIf { it.isJsonPrimitive }?.asString
            (r as? JsonObject)?.get("steps")?.takeIf { it.isJsonArray }?.asJsonArray?.forEach { s ->
                val key = (s as? JsonObject)?.get("key")?.takeIf { it.isJsonPrimitive }?.asString ?: return@forEach
                val args = s.get("args") as? JsonObject ?: if (key == B.FORWARD) JsonObject().also { s.add("args", it) } else return@forEach
                if (key == B.FORWARD) calls(trigger, args, found)
                for (param in args.keySet().toList()) if (isPattern(key, param)) value(args.get(param), found)?.let { args.add(param, it) }
            }
        }
        if (!found.any) null else root.toString().also { count.add(found) }
    }.getOrNull()

    /** A step's id, alone or in a list of one; null: nothing to rewrite. */
    private fun value(e: JsonElement, count: Count): JsonElement? = when {
        e.isJsonPrimitive -> old(e.asString, count)?.let(::JsonPrimitive)
        e.isJsonArray && e.asJsonArray.size() == 1 && e.asJsonArray[0].isJsonPrimitive ->
            old(e.asJsonArray[0].asString, count)?.let { com.google.gson.JsonArray().apply { add(it) } }
        else -> null
    }

    private fun old(id: String?, count: Count): String? {
        if (id == null || id !in BuzzPattern.OLD) return null
        count.ids.merge(id, 1, Int::plus)
        return BuzzPattern.current(id)
    }

    /** The surf alert's choice per spot, and the choices for Do Not Disturb of before as the one they are now; one write. */
    fun settings(kv: KeyValueStore, count: Count) {
        val found = Count()
        val out = LinkedHashMap<String, String?>()
        runCatching {
            JsonParser.parseString(kv.get(SurfStore.PREFS) ?: return@runCatching).asJsonObject.let { all ->
                var changed = false
                for (spot in all.keySet()) (all.get(spot) as? JsonObject)?.let { o ->
                    old(o.get("pattern")?.takeIf { it.isJsonPrimitive }?.asString, found)?.let { o.addProperty("pattern", it); changed = true }
                }
                if (changed) out[SurfStore.PREFS] = all.toString()
            }
        }
        kv.get(BuzzPatterns.DND_KEY)?.takeIf { DndChoice.named(it) == null }?.let {
            val now = BuzzPatterns(kv).dnd()
            // Said on the Alerts page until the person picks.
            out[BuzzPatterns.QUIETER_KEY] = "on".takeIf { BuzzPatterns(kv).dndQuieter() }
            out[BuzzPatterns.DND_KEY] = now.key.takeIf { now != DndChoice.ALWAYS }
            found.dnd = now
        }
        if (out.isEmpty()) return
        runCatching { kv.putAll(out) }.onSuccess { count.add(found) }.onFailure { count.failed += "the settings (${it.javaClass.simpleName})" }
    }

    /** The morning readiness' and the week's choice; one write. */
    fun insights(prefs: android.content.SharedPreferences, count: Count) {
        val found = Count()
        val edit = prefs.edit()
        for (k in listOf(InsightsSettings.KEY_PATTERN, InsightsSettings.KEY_WEEKLY_PATTERN))
            old(runCatching { prefs.getString(k, null) }.getOrNull(), found)?.let { edit.putString(k, it) }
        if (found.ids.isEmpty()) return
        if (runCatching { edit.commit() }.getOrDefault(false)) count.add(found) else count.failed += "the insights"
    }

    /** All of them; the App log line, null when nothing was to do. */
    fun run(context: Context, kv: KeyValueStore = AppStores.LocalKeyValueStore(context.applicationContext)): String? {
        val count = Count()
        // The store rewrites its file before it reads it: this one's counts are from there.
        runCatching { count.add(RoutineStore.of(context).takeUpgraded()) }.onFailure { count.failed += "the routines (${it.javaClass.simpleName})" }
        runCatching { settings(kv, count) }.onFailure { count.failed += "the settings (${it.javaClass.simpleName})" }
        runCatching { insights(context.applicationContext.getSharedPreferences(InsightsSettings.FILE, Context.MODE_PRIVATE), count) }
            .onFailure { count.failed += "the insights (${it.javaClass.simpleName})" }
        return if (count.any) count.line() else null
    }

    /** The steps of plugins, once their params are known ([isPattern]). */
    fun plugins(store: RoutineStore, isPattern: (String, String) -> Boolean) {
        val count = store.upgradePlugins(isPattern)
        if (count.any) AppLog.log(LogSource.App, count.line())
    }
}
