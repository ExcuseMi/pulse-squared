package io.github.excusemi.pulsesquared.remotehelp

import android.content.Context
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import io.github.excusemi.pulsesquared.setupimport.PartKind
import io.github.excusemi.pulsesquared.setupimport.SetupChange
import io.github.excusemi.pulsesquared.setupimport.SetupFormat
import io.github.excusemi.pulsesquared.setupimport.SetupImport
import io.github.excusemi.pulsesquared.setupimport.SetupPlan
import io.github.excusemi.pulsesquared.setupimport.SetupRead
import io.github.excusemi.pulsesquared.setupimport.SkipWhy
import io.github.excusemi.pulsesquared.setupimport.Skipped
import io.github.excusemi.pulsesquared.watch.CurrentWatch
import java.security.KeyPair

/**
 * Remote help's `setup_import`: a setup file (docs/IMPORT.md) sealed in a [SecretBox] (it holds home coordinates),
 * applied whole as the preview's Apply applies it, with its Undo offered in the app. The answer names each part
 * applied or skipped (names of places and routines, never coordinates). No screen needed.
 */
object RemoteSetup {
    const val KIND = "setup_import"

    /** A file may be up to [SetupFormat.MAX_CHARS]: as many blocks as that takes. */
    val MAX_BLOCKS = SetupFormat.MAX_CHARS / SecretBox.BLOCK + 2

    fun run(app: Context, args: JsonObject, keys: KeyPair): RemoteSecrets.Answer {
        val box = args.get("box")?.takeIf { it.isJsonObject }?.asJsonObject ?: return failed("no box: the file comes sealed to this app's key")
        val text = SecretBox.open(box, keys, MAX_BLOCKS).getOrElse { return failed("the box does not open: ${it.message}") }
        val watch = SetupImport.shownWatch() ?: CurrentWatch.keyOrLast(app).ifBlank { null }
        val plan = when (val r = SetupFormat.read(text, SetupImport.state(app, watch))) {
            is SetupRead.Rejected -> return failed("not an import file this app takes: ${r.why.name.lowercase()}" + r.detail.let { if (it.isEmpty()) "" else " ($it)" })
            is SetupRead.Ok -> r.plan
        }
        val done = if (plan.changes.isEmpty()) null else SetupImport.apply(app, plan, plan.all(), log = false).also(SetupImport::appliedElsewhere)
        return answer(plan, done?.done.orEmpty())
    }

    fun answer(plan: SetupPlan, done: List<SetupChange>): RemoteSecrets.Answer {
        val applied = done.map(::name)
        val skipped = plan.skipped.map { s -> s to why(s) }
        val out = JsonObject().apply {
            plan.title?.let { addProperty("title", it) }
            add("applied", JsonArray().apply { applied.forEach(::add) })
            add("skipped", JsonArray().apply {
                skipped.forEach { (s, why) ->
                    add(JsonObject().apply { addProperty("part", part(s.kind)); addProperty("index", s.index); s.name?.let { addProperty("name", it) }; addProperty("why", why) })
                }
            })
            addProperty("undo", "the app offers Undo when it shows")
        }
        val summary = "applied ${applied.size}" + (if (applied.isEmpty()) "" else ": " + applied.joinToString(", ")) +
            "; skipped ${skipped.size}" + (if (skipped.isEmpty()) "" else ": " + skipped.joinToString(", ") { (s, why) -> "${shown(s)} ($why)" })
        return RemoteSecrets.Answer(skipped.isEmpty() && applied.isNotEmpty(), out, summary)
    }

    private fun name(c: SetupChange): String = when (c) {
        is SetupChange.PlaceChange -> "place ${c.place.name}"
        is SetupChange.WatchSettings -> "watch settings ${c.routine.name}"
        is SetupChange.AlertPatterns -> "the alert patterns"
        is SetupChange.RoutineChange -> "routine ${c.routine.name ?: c.routine.id}"
    }

    private fun part(k: PartKind) = when (k) {
        PartKind.FILE -> "file"
        PartKind.PLACE -> "place"
        PartKind.WATCH_SETTINGS -> "watch settings"
        PartKind.ALERT_PATTERNS -> "alert patterns"
        PartKind.ROUTINE -> "routine"
    }

    private fun shown(s: Skipped) = part(s.kind) + " " + (s.name ?: "${s.index}")

    /** Why, in English; the detail names a field or a name, never a coordinate (a bad one is named by its key). */
    private fun why(s: Skipped): String {
        val d = s.detail.take(80)
        val w = when (s.why) {
            SkipWhy.UNKNOWN_PART -> "unknown part"
            SkipWhy.NOT_AN_OBJECT -> "not an object"
            SkipWhy.NO_NAME -> "no name"
            SkipWhy.BAD_VALUE -> "bad value"
            SkipWhy.MISSING -> "missing"
            SkipWhy.DUPLICATE -> "given twice"
            SkipWhy.UNKNOWN_PLACE -> "unknown place"
            SkipWhy.UNKNOWN_CONDITION -> "unknown condition"
            SkipWhy.CONDITION_NOT_HERE -> "condition not allowed here"
            SkipWhy.UNKNOWN_SETTING -> "unknown setting"
            SkipWhy.SETTING_TAKEN -> "setting kept by another routine"
            SkipWhy.NO_WATCH -> "no watch known yet"
        }
        return if (d.isEmpty()) w else "$w: $d"
    }

    private fun failed(why: String) = RemoteSecrets.Answer(false, JsonObject().apply { addProperty("error", why) }, why)
}
