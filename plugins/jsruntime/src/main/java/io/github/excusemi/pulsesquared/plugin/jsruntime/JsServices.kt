package io.github.excusemi.pulsesquared.plugin.jsruntime

import io.github.excusemi.pulsesquared.plugin.api.HistoryRecord
import io.github.excusemi.pulsesquared.plugin.api.PluginResult
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/** One served request: [ok] with its JSON [payload], else the reason; [line] for the run record (no URL path, no secret). */
data class Served(val ok: Boolean, val payload: String, val line: String)

/** The host's history query ([io.github.excusemi.pulsesquared.plugin.api.PluginHost.history]) for one watch. */
fun interface HistorySource {
    suspend fun read(watch: WatchId, request: HistoryRequest): PluginResult<List<HistoryRecord>>
}

/**
 * Serves what JS plugins ask the host for ([HostRequest]), off the runtime's lock: `fetch` through [transport],
 * `history` through [history] (null: none, the request fails) for [watch] (the watch of the call) unless it names one.
 */
class JsServices(private val transport: HttpsTransport = UrlTransport, var history: HistorySource? = null, var calendars: SharedCalendars? = null) {
    /** `bluetooth.nearby` ([JsBluetooth]): the runtime sets it; null: the request fails. */
    var bluetooth: (suspend (NearbyRequest) -> Served)? = null

    /** `workoutFile` ([JsWorkoutFile]): the app's files of a stored workout; null: the request fails. */
    var workoutFiles: WorkoutFileSource? = null

    /** `signIn` ([JsSignIn]): the runtime sets it; null: the request fails. */
    var signIn: (suspend (SignInRequest) -> Served)? = null

    /** `food.*` ([JsFood]): the host's food writes as the user plugin; null: the request fails. */
    var food: FoodSink? = null

    /** The answer to [r]. Never throws (but for a cancelled coroutine): a service that fails is an answer that says so, the plugin's promise rejects. */
    suspend fun serve(r: HostRequest, watch: WatchId? = null): Served = try {
        when (val w = r.what) {
            is FetchRequest -> fetch(w)
            is HistoryRequest -> history(w, watch)
            is CalendarRequest -> JsCalendar.serve(w, calendars)
            is NearbyRequest -> bluetooth?.invoke(w) ?: Served(false, "bluetooth: not available", w.describe() + ": not available")
            is WorkoutFileRequest -> JsWorkoutFile.serve(w, w.watch ?: watch, workoutFiles)
            is SignInRequest -> signIn?.invoke(w) ?: Served(false, "${JsSignIn.NAME}: not available", w.describe() + ": not available")
            is FoodRequest -> JsFood.serve(w, watch, food)
            else -> Served(false, "not served", r.describe())
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Served(false, "${r.name}: failed", r.describe() + ": ${e.javaClass.simpleName}")
    }

    private suspend fun history(h: HistoryRequest, callWatch: WatchId?): Served {
        val src = history ?: return Served(false, "history: not available", h.describe() + ": not available")
        // Food is the person's, of no watch: read without one too.
        val w = h.watch ?: callWatch ?: (if (h.kind == io.github.excusemi.pulsesquared.plugin.api.DataKind.Food) WatchId("") else null) ?: return Served(false, "history: no watch (name one with {watch})", h.describe() + ": no watch")
        return try {
            when (val res = src.read(w, h)) {
                is PluginResult.Ok -> if (res.value.size > JsHistory.MAX_RECORDS) Served(false, "history: more than ${JsHistory.MAX_RECORDS} records, ask for a shorter range", h.describe() + ": too many")
                    else Served(true, JsHistory.payload(res.value), h.describe() + ": ${res.value.size}")
                is PluginResult.Failed -> Served(false, "history: ${res.message}", h.describe() + ": ${res.reason}")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Served(false, "history: could not be read", h.describe() + ": ${e.javaClass.simpleName}")
        }
    }

    private suspend fun fetch(f: FetchRequest): Served = try {
        val res = withTimeoutOrNull(f.timeoutMs * 2L) { transport.send(f) }
        if (res == null) Served(false, "fetch: no answer in ${f.timeoutMs * 2 / 1000} s", "fetch ${f.describe()}: no answer")
        else Served(true, JsFetch.payload(res), "fetch ${f.describe()}: ${res.status}")
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        val why = JsFetch.failure(e, f.timeoutMs)
        Served(false, why, "fetch ${f.describe()}: $why")
    }
}
