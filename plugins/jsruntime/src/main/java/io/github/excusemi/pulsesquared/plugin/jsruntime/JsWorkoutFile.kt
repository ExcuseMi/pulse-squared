package io.github.excusemi.pulsesquared.plugin.jsruntime

import com.google.gson.Gson
import com.google.gson.JsonParser
import io.github.excusemi.pulsesquared.plugin.api.PluginResult
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import kotlinx.coroutines.CancellationException

/** One `workoutFile` a JS plugin asked for, checked ([JsWorkoutFile.parse]); [watch] null: the watch of the call. */
data class WorkoutFileRequest(val id: String, val format: String, val watch: WatchId?) {
    /** "workoutFile fit 1764400000000-1" for a run line: the workout's start and sport, nothing else. */
    fun describe(): String = "${JsWorkoutFile.NAME} $format $id"
}

/** A stored workout as a file: its [name] ("pulse-squared-running-2026-11-22-0826.fit"), media [type] and bytes. */
class WorkoutFile(val name: String, val type: String, val bytes: ByteArray)

/** The app's files of its stored workouts ([JsRuntimePlugin.workoutFiles]): FIT, GPX (with a route only) or TCX. */
fun interface WorkoutFileSource {
    suspend fun read(watch: WatchId, id: String, format: String): PluginResult<WorkoutFile>
}

/**
 * `workoutFile(id, format)` for JS plugins: the file the app makes of a stored workout (the same as Export and Save
 * for Strava), as base64, for a plugin that sends it somewhere itself (`upload`). Needs `permissions.files: [workouts]`
 * with `workouts` under `permissions.history` (the ids come from `history("workouts")`), both approved.
 */
object JsWorkoutFile {
    const val NAME = "workoutFile"
    const val PREFIX = "files:"
    const val KIND = "workouts"
    const val PERMISSION = PREFIX + KIND
    /** What `permissions.files` may list. */
    val KINDS = listOf(KIND)
    val FORMATS = listOf("fit", "gpx", "tcx")
    /** As large as `upload` takes. */
    const val MAX_BYTES = JsFetch.MAX_UPLOAD_BYTES
    const val MAX_WAITING = 2
    const val PER_MINUTE = 10
    const val PER_HOUR = 120
    /** A workout's id in `history("workouts")`: its start (epoch ms) and the watch's sport number. */
    private val ID = Regex("^[0-9]{1,15}-[0-9]{1,4}$")

    private val gson = Gson()

    /** The answer while the app gives no files (a test, an older app). */
    val NOT_AVAILABLE = PluginResult.Failed(io.github.excusemi.pulsesquared.plugin.api.FailReason.NOT_SUPPORTED, "not available")

    /** [argsJson] from the prelude as a request [refused] lets through (null: allowed), else [JsRefused]. */
    fun parse(argsJson: String, refused: () -> String?): WorkoutFileRequest {
        val a = runCatching { JsonParser.parseString(argsJson).asJsonObject }.getOrNull() ?: throw JsRefused("$NAME: bad arguments")
        fun text(k: String): String? = a.get(k)?.takeIf { it.isJsonPrimitive }?.asString
        refused()?.let { throw JsRefused(it) }
        val id = text("id")?.takeIf { ID.matches(it) } ?: throw JsRefused("$NAME(id, format): id of a workout of history(\"workouts\")")
        val format = text("format")?.lowercase()?.takeIf { it in FORMATS } ?: throw JsRefused("$NAME(id, format): format one of ${FORMATS.joinToString()}")
        val watch = text("watch")?.takeIf { it.isNotBlank() }?.let { WatchId(it) }
        return WorkoutFileRequest(id, format, watch)
    }

    /** The answer to [r] for [watch], read from [source]. */
    suspend fun serve(r: WorkoutFileRequest, watch: WatchId?, source: WorkoutFileSource?): Served {
        val src = source ?: return Served(false, "$NAME: not available", r.describe() + ": not available")
        val w = watch ?: return Served(false, "$NAME: no watch (name one with {watch})", r.describe() + ": no watch")
        return try {
            when (val res = src.read(w, r.id, r.format)) {
                is PluginResult.Ok -> if (res.value.bytes.size > MAX_BYTES) Served(false, "$NAME: the file is over ${JsFetch.size(MAX_BYTES)}", r.describe() + ": too large")
                    else Served(true, payload(res.value), r.describe() + ": ${JsFetch.size(res.value.bytes.size)}")
                is PluginResult.Failed -> Served(false, "$NAME: ${res.message}", r.describe() + ": ${res.message}")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Served(false, "$NAME: could not be made", r.describe() + ": ${e.javaClass.simpleName}")
        }
    }

    /** `{name, type, size, base64}`, as the prelude reads it. */
    fun payload(f: WorkoutFile): String = gson.toJson(mapOf("name" to f.name, "type" to f.type, "size" to f.bytes.size, "base64" to java.util.Base64.getEncoder().encodeToString(f.bytes)))
}
