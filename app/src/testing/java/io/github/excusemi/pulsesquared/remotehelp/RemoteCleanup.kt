package io.github.excusemi.pulsesquared.remotehelp

import android.content.Context
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import io.github.excusemi.pulsesquared.watch.StaleData
import io.github.excusemi.pulsesquared.watch.StaleDataCleanup

/**
 * Remote help's `cleanup_stale`: the data of no watch linked now ([StaleData]). By default a dry run that lists it by
 * category (key and file names, never a value); with apply true it is deleted ([StaleDataCleanup.apply]: an old
 * history's rows the linked watch lacks join its history first) and the command's App log line counts it.
 */
object RemoteCleanup {
    const val KIND = "cleanup_stale"

    fun run(app: Context, args: JsonObject): RemoteSecrets.Answer {
        val apply = args.get("apply")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean ?: false
        if (StaleDataCleanup.linked(app).isEmpty()) return RemoteSecrets.Answer(false, JsonObject().apply { addProperty("error", NO_WATCH) }, NO_WATCH)
        val items = StaleDataCleanup.scan(app)
        if (!apply) return listing(items)
        val done = StaleDataCleanup.apply(app, items)
        // The summary is the command's one App log line ([RemoteRun.run] writes it).
        return applied(items, done, logLine(done))
    }

    const val NO_WATCH = "no watch is linked: nothing tells old data from current, nothing done"

    /** The dry run's answer: per category the count and the names. Pure. */
    fun listing(items: List<StaleData.Item>): RemoteSecrets.Answer {
        val out = JsonObject()
        out.addProperty("dryRun", true)
        out.add("categories", categories(items))
        val counts = StaleData.Category.entries.mapNotNull { c -> items.count { it.category == c && it.kept == null }.takeIf { it > 0 }?.let { "$it ${c.label}" } }
        val kept = items.count { it.kept != null }
        val summary = "dry run: " + (counts.joinToString(", ").ifEmpty { "nothing stale" }) +
            (if (kept > 0) "; $kept kept" else "") + "; cleanup apply removes it"
        return RemoteSecrets.Answer(true, out, summary)
    }

    private fun applied(items: List<StaleData.Item>, d: StaleDataCleanup.Done, line: String): RemoteSecrets.Answer {
        val out = JsonObject()
        out.addProperty("dryRun", false)
        out.add("removed", JsonObject().apply { d.removed.forEach { (c, n) -> addProperty(c.label, n) } })
        out.addProperty("historyRowsMerged", d.merged)
        out.add("kept", JsonArray().apply { d.kept.forEach { (i, why) -> add(JsonObject().apply { addProperty("category", i.category.label); addProperty("name", i.name); addProperty("why", why) }) } })
        out.add("categories", categories(items))
        return RemoteSecrets.Answer(d.kept.none { it.first.kept == null }, out, line)
    }

    /** The one App log line of an apply, in English, counts only. Pure. */
    fun logLine(d: StaleDataCleanup.Done): String {
        val parts = StaleData.Category.entries.mapNotNull { c -> d.removed[c]?.takeIf { it > 0 }?.let { "$it ${c.label}" } }
        return "Stale data cleanup: removed " + parts.joinToString(", ").ifEmpty { "nothing" } +
            (if (d.merged > 0) "; ${d.merged} history rows merged into the linked watch's history first" else "") +
            (if (d.kept.isNotEmpty()) "; ${d.kept.size} kept" else "")
    }

    private fun categories(items: List<StaleData.Item>): JsonObject = JsonObject().apply {
        for (c in StaleData.Category.entries) {
            val of = items.filter { it.category == c }
            if (of.isEmpty()) continue
            add(c.label, JsonObject().apply {
                addProperty("count", of.count { it.kept == null })
                add("items", JsonArray().apply {
                    of.forEach { i ->
                        if (i.file == null && i.rows == 0 && i.into == null && i.kept == null) add(i.name)
                        else add(JsonObject().apply {
                            addProperty("name", i.name)
                            i.file?.let { addProperty("file", it) }
                            if (i.category == StaleData.Category.HISTORY) { addProperty("rows", i.rows); addProperty("merge", i.merge) }
                            i.into?.let { addProperty("into", it) }
                            i.kept?.let { addProperty("kept", it) }
                        })
                    }
                })
            })
        }
    }
}
