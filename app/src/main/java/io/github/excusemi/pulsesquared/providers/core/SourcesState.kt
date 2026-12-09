package io.github.excusemi.pulsesquared.providers.core

import android.content.Context
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import io.github.excusemi.pulsesquared.conditions.WhenRunner
import io.github.excusemi.pulsesquared.conditions.WhenStore
import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.watch.AppStores
import java.time.Instant

/**
 * Remote help's "sources" part: per source and per watch its setup (shared or the watch's own), its rule, how many
 * messages it holds and its last outcomes. Never a title, a text or a held message itself.
 */
object SourcesState {
    fun json(store: SourceStore, rules: WhenStore, providers: List<Provider>, watches: List<String>, shows: (String) -> Boolean): JsonObject = JsonObject().apply {
        fun at(ms: Long) = Instant.ofEpochMilli(ms).toString()
        for (p in providers) for (spec in p.sources) {
            val ref = SourceRef(p, spec)
            val key = ref.key
            add(key, JsonObject().apply {
                addProperty("provider", p.name)
                addProperty("state", p.state.name.lowercase())
                addProperty("origin", p.origin.name.lowercase())
                addProperty("sameOnAllWatches", store.shared(key))
                if (p.ownPage != null) { addProperty("settings", "its own page"); return@apply }
                add("watches", JsonObject().apply {
                    for (w in watches.filter { it != SourceStore.ALL && it.isNotBlank() }) add(w, JsonObject().apply {
                        val saved = store.saved(key, w)
                        val s = store.setup(key, w, spec, runCatching { shows(w) }.getOrDefault(false))
                        addProperty("setup", if (saved == null) "default" else "set")
                        addProperty("on", s.on)
                        addProperty("remindOn", s.remindOn.log)
                        addProperty("pattern", SourcePipeline.patternLog(s.pattern))
                        addProperty("wait", if (s.waitMinutes == SourceSetup.UNTIL_DEADLINE) "until its deadline" else "${s.waitMinutes} min")
                        addProperty("skipWords", SourcePipeline.words(s.skipWords).size)
                        addProperty("fields", s.fields.size)
                        val c = SourcePipeline.choiceOf(store, rules, ref, w)
                        addProperty("rule", SourcePipeline.describe(c, ref.whenRef.feature))
                        val st = store.state(key, w)
                        addProperty("held", st.held.size)
                        st.held.values.minOfOrNull { it.until }?.let { addProperty("heldUntil", at(it)) }
                        add("outcomes", JsonArray().apply {
                            st.outcomes.takeLast(Outcomes.KEEP).forEach { o ->
                                add(JsonObject().apply { addProperty("at", at(o.at)); addProperty("layer", o.layer.name.lowercase()); addProperty("detail", o.detail); o.hash?.let { addProperty("hash", it) } })
                            }
                        })
                    })
                })
            })
        }
    }

    /** The live part, for Remote help. Not on the main thread. */
    fun json(context: Context): JsonObject {
        val c = context.applicationContext
        val hub = runCatching { c.appEntry().pluginHub() }.getOrNull()
        return json(SourceStore(AppStores.watchStore(c)), WhenRunner.store(c), ProviderRegistry.app.refresh(), WhenRunner.watches(c)) { w ->
            io.github.excusemi.pulsesquared.TabCaps.of(hub?.watchName(io.github.excusemi.pulsesquared.plugin.api.WatchId(w)).orEmpty()).notifications
        }
    }
}
