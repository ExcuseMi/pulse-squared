package io.github.excusemi.pulsesquared.remotehelp

import android.content.Context
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import dagger.hilt.android.EntryPointAccessors
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.catalog.Source
import io.github.excusemi.pulsesquared.catalog.WriteOutcome
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.EventText
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.logupload.LogUpload
import io.github.excusemi.pulsesquared.logupload.PostResult
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsRuntimePlugin
import io.github.excusemi.pulsesquared.plugin.jsruntime.RemoteSwitch
import io.github.excusemi.pulsesquared.plugins.PluginHub
import io.github.excusemi.pulsesquared.smartalarm.SmartAlarmRunner
import io.github.excusemi.pulsesquared.smartalarm.SmartAlarmStore
import io.github.excusemi.pulsesquared.wakeup.Held
import io.github.excusemi.pulsesquared.wakeup.WakeEvent
import io.github.excusemi.pulsesquared.wakeup.WakeUpRuntime
import io.github.excusemi.pulsesquared.wakeup.WakeUpStore
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.watchvalues.SettingReasons
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.avmedia.gshockapi.io.SettingWriteResult

/**
 * Runs one checked command through the app's own paths: a setting through the catalog's write (actor Remote help,
 * reason [REASON], after any plugin's write of it, checked against the codec), the wake-up alarms through their store
 * and a new plan, a plugin through its switch (never one whose access the person has not seen yet). Each command is
 * one App log line and one Recent line.
 */
object RemoteRun {
    const val REASON = "remote help"
    val ACTOR = Actor.app("Remote help")

    internal class Done(val ok: Boolean, val output: JsonElement, val summary: String)

    private fun ok(summary: String, output: JsonElement = JsonPrimitive(summary)) = Done(true, output, summary)
    private fun failed(summary: String) = Done(false, JsonPrimitive(summary), summary)

    suspend fun run(context: Context, c: RemoteCommand): RemoteResult {
        val app = context.applicationContext
        val d = runCatching { kind(app, c) }.getOrElse { failed("${it.javaClass.simpleName}: ${it.message}") }
        val why = c.reason.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
        AppLog.log(LogSource.App, "Remote help: ${c.kind}: ${d.summary.take(300)}$why" + if (d.ok) "" else ", failed")
        // A testing session's screen and log commands come many a minute: the App log has them, Recent does not.
        if (c.kind !in RemoteGate.QUIET_KINDS) {
            val line = app.getString(if (d.ok) R.string.remote_help_recent else R.string.remote_help_recent_failed, "${c.kind}: ${d.summary.take(200)}$why")
            Events.emit(EventKind.PLUGIN_STATUS_CHANGED, ACTOR, mapOf(EventText.MESSAGE to EventField(line)))
        }
        return RemoteResult(c.id, c.kind, d.ok, d.output, System.currentTimeMillis() / 1000)
    }

    private suspend fun kind(app: Context, c: RemoteCommand): Done = when (c.kind) {
        "state" -> ok("state read", RemoteState.collect(app))
        "set_setting" -> setSetting(app, c)
        "wake_alarms" -> wakeAlarms(app, c)
        "one_off" -> oneOff(app, c)
        "resync_watch_alarms" -> resync(app)
        "send_logs" -> { LogUpload.sendNow(app); ok("log and data upload asked") }
        "replan" -> ok("planned: " + replan(app))
        "stop_alarm" -> ok(withContext(Dispatchers.Main) { "now: " + WakeUpRuntime.controller(app).handle(WakeEvent.TurnOff(remote = true)) })
        "plugin_on" -> plugin(app, c)
        "update_channel" -> updateChannel(app, c)
        "buzz" -> buzz(app, c)
        "probe" -> probe(app, c)
        "raw_read" -> rawRead(app, c)
        "raw_write" -> rawWrite(app, c)
        "stride_reset" -> strideReset(app, c)
        "transfer_ending" -> transferEnding(app, c)
        RemoteReadSpeed.KIND -> c.args.str("choice").let { choice ->
            runCatching { RemoteReadSpeed.set(app, choice.orEmpty()) }
                .fold({ ok("settings reads: $choice (old: every read asks for the short connection interval)") }, { failed("needs choice: ${RemoteReadSpeed.CHOICES.joinToString()}") })
        }
        RemoteListTest.KIND -> listTest(app, c)
        "session_start" -> RemoteSession.start(app, "command" + c.reason.takeIf { it.isNotBlank() }?.let { ": $it" }.orEmpty())?.let { w ->
            val until = java.time.Instant.ofEpochMilli(w.until)
            ok("testing session on until $until", JsonObject().apply { addProperty("until", until.toString()); addProperty("untilMs", w.until) })
        } ?: failed("Remote help is off")
        "session_stop" -> { RemoteSession.stop(app, "command"); ok("testing session off") }
        RemoteSecrets.KIND_LIST -> withContext(Dispatchers.IO) {
            RemoteSecrets.list(AppSecretPorts(app).list(), RemoteSecrets.keys(app).public).let { Done(it.ok, it.output, it.summary) }
        }
        RemoteSecrets.KIND_SET -> withContext(Dispatchers.IO) {
            RemoteSecrets.set(c.args, RemoteSecrets.keys(app), AppSecretPorts(app)).let { Done(it.ok, it.output, it.summary) }
        }
        RemoteSetup.KIND -> withContext(Dispatchers.IO) {
            RemoteSetup.run(app, c.args, RemoteSecrets.keys(app)).let { Done(it.ok, it.output, it.summary) }
        }
        RemoteCleanup.KIND -> withContext(Dispatchers.IO) {
            RemoteCleanup.run(app, c.args).let { Done(it.ok, it.output, it.summary) }
        }
        RemoteLogTail.KIND -> RemotePrivacy.logTailRefused(LogUpload.sharing(app).log)?.let { failed(it) } ?: logTail(app, c)
        in RemoteGate.UI_KINDS -> if (RemoteSession.isOn()) RemoteUi.run(c) else failed("only during a testing session (session_start first)")
        else -> failed("unknown kind")
    }

    /**
     * Read-only: asks the watch for each request in "requests" (hex, the code alone or with its option bytes, e.g. "5A",
     * "54 01 02") on the read-request channel and gives the raw answers. Nothing is ever written: the read-request channel
     * only asks, and a code the watch lacks answers a refusal (status 81). Up to [RAW_READ_MAX] requests, one at a time.
     */
    private suspend fun rawRead(app: Context, c: RemoteCommand): Done {
        val list = c.args.get("requests")?.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNull { e -> e.takeIf { it.isJsonPrimitive }?.asString }
            ?: return failed("needs requests: a list of hex requests, e.g. [\"5A\", \"54 01 02\"]")
        if (list.isEmpty() || list.size > RAW_READ_MAX) return failed("1 to $RAW_READ_MAX requests")
        val requests = list.map { r -> parseHex(r) ?: return failed("not hex bytes: $r") }
        val asked = c.args.str("watch")?.uppercase()
        val api = (if (asked != null) io.github.excusemi.pulsesquared.data.repository.Watches.of(asked) else io.github.excusemi.pulsesquared.data.repository.Watches.open().singleOrNull()?.let { io.github.excusemi.pulsesquared.data.repository.Watches.of(it) })
            ?: return failed(asked?.let { "$it is not connected" } ?: "needs watch (the address) when not exactly one watch is connected")
        val timeout = (c.args.get("timeout_ms")?.takeIf { it.isJsonPrimitive }?.asLong ?: 5_000L).coerceIn(500L, 15_000L)
        val reads = com.google.gson.JsonArray()
        var answered = 0
        val logShared = LogUpload.sharing(app).log
        for (req in requests) {
            if (!RemotePrivacy.frameShown(req, null, logShared)) {
                reads.add(JsonObject().apply { addProperty("request", hex(req)); addProperty("failure", RemotePrivacy.NOT_SHARED) })
                continue
            }
            val sent = System.currentTimeMillis()
            val reply = runCatching { api.readSetting(req, timeout, fresh = true) }.getOrNull()
            val o = JsonObject()
            o.addProperty("request", hex(req))
            o.addProperty("rttMs", System.currentTimeMillis() - sent)
            val frame = reply?.frame
            if (frame != null && !RemotePrivacy.frameShown(req, frame, logShared)) { answered++; o.addProperty("failure", RemotePrivacy.NOT_SHARED) }
            else if (frame != null) { answered++; o.addProperty("raw", shown(frame, emptySet())) } else o.addProperty("failure", reply?.failure ?: "read failed")
            reads.add(o)
        }
        val who = api.info.name.ifBlank { asked ?: "watch" }
        val out = JsonObject().apply { addProperty("watch", who); add("reads", reads) }
        return Done(true, out, "$who: $answered of ${requests.size} answered")
    }

    private const val RAW_READ_MAX = 20

    /**
     * raw_write: tries changes of one settings frame and reads each back. [read] is the read request ("54 00 01 41 00" for
     * an activity's item, "41" for a bare frame); each of [tries] ("3:14 4:02", frame index:hex byte) is a checked write
     * of only those bytes (read fresh, write, read back), and unless restore is false the bytes as first read are
     * written back after each try. Only the codes in [RAW_WRITE_CODES]. The profile (0x45) only while the App log is
     * shared, and its personal bytes are masked in the answer ([shown]) except the ones a try changes.
     */
    private suspend fun rawWrite(app: Context, c: RemoteCommand): Done {
        val request = c.args.str("read")?.let { parseHex(it) } ?: return failed("needs read: the read request in hex, e.g. \"54 00 01 41 00\" or \"41\"")
        val code = request[0].toInt() and 0xFF
        if (code !in RAW_WRITE_CODES) return failed("0x%02X is not a code raw_write may change".format(code))
        val list = c.args.get("tries")?.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNull { e -> e.takeIf { it.isJsonPrimitive }?.asString }
            ?: return failed("needs tries: a list like [\"3:14\", \"3:18 4:02\"] (frame index:hex byte)")
        if (list.isEmpty() || list.size > RAW_WRITE_MAX) return failed("1 to $RAW_WRITE_MAX tries")
        val tries = list.map { t -> parsePatch(t) ?: return failed("not index:hex pairs: $t") }
        if (!RemotePrivacy.frameShown(request, null, LogUpload.sharing(app).log)) return failed(RemotePrivacy.NOT_SHARED)
        val changing = tries.flatMap { it.keys }.toSet()
        val restore = c.args.get("restore")?.takeIf { it.isJsonPrimitive }?.asBoolean ?: true
        val asked = c.args.str("watch")?.uppercase()
        val address = asked ?: io.github.excusemi.pulsesquared.data.repository.Watches.open().singleOrNull()
        val api = address?.let { io.github.excusemi.pulsesquared.data.repository.Watches.of(it) }
            ?: return failed(asked?.let { "$it is not connected" } ?: "needs watch (the address) when not exactly one watch is connected")
        // A settings frame is not changed inside the night window (the night guard), not even by remote help.
        io.github.excusemi.pulsesquared.utils.NightGuard.holdsNow(io.github.excusemi.pulsesquared.watch.WatchIds.of(address.orEmpty()))?.let { return failed("not written: $it") }
        val accept: (ByteArray) -> Boolean = when {
            code == 0x54 && request.size >= 4 -> { a -> a.size > 2 && a[1] == request[2] && a[2] == request[3] }
            request.size >= 2 -> { a -> a.size > 1 && a[1] == request[1] }
            else -> { _ -> true }
        }
        val readNow: suspend () -> ByteArray? = { runCatching { api.readSetting(request, 5_000L, fresh = true, accept = accept).frame }.getOrNull() }
        val original = readNow() ?: return failed("the watch did not answer the read")
        val writer = api.settingWriter()
        val out = com.google.gson.JsonArray()
        var kept = 0
        for (patch in tries) {
            val o = JsonObject()
            o.addProperty("try", patch.entries.joinToString(" ") { "%d:%02X".format(it.key, it.value) })
            if (patch.keys.any { it == 0 || it >= original.size || (code == 0x54 && it < 3) }) {
                o.addProperty("failure", "index outside the value (frame is ${original.size} bytes)"); out.add(o); continue
            }
            val result = writer.updateWith(code, readNow, patch.keys) { f -> f.copyOf().also { n -> patch.forEach { (i, v) -> n[i] = v.toByte() } } }
            val back = readNow()
            o.addProperty("result", result.toString())
            back?.let { o.addProperty("after", shown(it, patch.keys)) }
            val ok = back != null && patch.all { (i, v) -> i < back.size && (back[i].toInt() and 0xFF) == v }
            o.addProperty("kept", ok)
            if (ok) kept++
            if (restore && back != null && !back.contentEquals(original)) {
                val idx = original.indices.filter { it < back.size && back[it] != original[it] }.toSet()
                val r = writer.updateWith(code, readNow, idx) { f -> f.copyOf().also { n -> idx.forEach { i -> n[i] = original[i] } } }
                o.addProperty("restored", r.toString())
            }
            out.add(o)
        }
        val who = api.info.name.ifBlank { asked ?: "watch" }
        val res = JsonObject().apply { addProperty("watch", who); addProperty("before", shown(original, changing)); add("tries", out); readNow()?.let { addProperty("end", shown(it, changing)) } }
        return Done(true, res, "$who: $kept of ${tries.size} kept")
    }

    private const val RAW_WRITE_MAX = 16

    /**
     * Workout settings (0x40, 0x41, 0x54, 0x55), the activity list (0x53), the interval timer (0x2A) and its timer names (0x44, read as "44 01" to "44 05"), the connection parameters (0x3A), the watch face with its custom items (0x51),
     * the step and monthly running goals (0x43) and the profile (0x45: flags at index 1, values 2 to 9 bit-inverted) only.
     * Each try is the frame at its read length (17 bytes for 0x2A and 0x43, 20 for 0x44, 10 for 0x3A), never padded.
     */
    internal val RAW_WRITE_CODES = setOf(0x2A, 0x3A, 0x40, 0x41, 0x43, 0x44, 0x45, 0x51, 0x53, 0x54, 0x55)

    /** The profile frame: from this index on it holds height, weight and the birth date (index 1 is the flag byte). */
    private const val PROFILE_PERSONAL_FROM = 2

    /**
     * [frame] in hex for an answer. The profile (0x45) shows the code and the flag byte; every later byte is "**" unless
     * it is in [changing] (the bytes a try writes). Other frames as they are. Pure.
     */
    internal fun shown(frame: ByteArray, changing: Set<Int>): String {
        if (frame.isEmpty() || (frame[0].toInt() and 0xFF) != org.avmedia.gshockapi.io.ProfileCodec.CODE) return hex(frame)
        return frame.withIndex().joinToString(" ") { (i, b) -> if (i >= PROFILE_PERSONAL_FROM && i !in changing) "**" else "%02X".format(b) }
    }

    /** list_test: one frame to the watch's notification list, or the hold of the app's own resend ([RemoteListTest]). */
    private suspend fun listTest(app: Context, c: RemoteCommand): Done {
        val a = RemoteListTest.parse(c.args).getOrElse { return failed(it.message ?: "bad args") }
        val address = io.github.excusemi.pulsesquared.data.repository.Watches.open().singleOrNull()
        val lists = io.github.excusemi.pulsesquared.notifications.WatchNotifications
        when (a.op) {
            RemoteListTest.Op.HOLD -> { lists.holdUntil = System.currentTimeMillis() + RemoteListTest.HOLD_MS; return ok("nothing is sent again for ${RemoteListTest.HOLD_MS / 60_000} min") }
            RemoteListTest.Op.RELEASE -> { lists.holdUntil = 0L; address?.let(lists::signalStart); return ok("the app sends its list again") }
            RemoteListTest.Op.PUT_BACK -> {
                a.floorMs?.let { lists.putBackFloorMs = it }
                a.pairs?.let { lists.putBackPairs = it }
                return ok("put back after a new link: " + (if (lists.putBackPairs) "each with its mark, ${lists.putBackFloorMs} ms between two frames" else "all, then all marks") + ", until the app starts again")
            }
            else -> {}
        }
        val api = address?.let { io.github.excusemi.pulsesquared.data.repository.Watches.of(it) } ?: return failed("needs one connected watch")
        if (!api.setupOver) return failed(RemoteListTest.NOT_YET)
        val now = org.avmedia.gshockapi.NotificationIds.timestamp(java.time.LocalDateTime.now())
        val delete = a.op == RemoteListTest.Op.DELETE
        val out = if (!delete) api.sendNotificationFrame(RemoteListTest.message(a, now), a.event, a.flags)
            else RemoteListTest.delete(a, now)?.let { (n, flags) -> api.sendNotificationFrame(n, 2, flags) } ?: api.deleteAppNotification(a.id)
        val said = "list test: ${a.op.name.lowercase()} id ${a.id}, " + (if (delete) "form ${a.form.name.lowercase()}" else "event ${a.event}, flags ${a.flags}") + (a.type?.let { ", type ${it.value}" } ?: "") + ": $out"
        return if (out == org.avmedia.gshockapi.casio.NotificationSender.Outcome.SENT) ok(said) else failed(said)
    }

    /** transfer_ending: how a health or workout transfer ends from the next one on ("choice": default, close or echo). */
    private suspend fun transferEnding(app: Context, c: RemoteCommand): Done {
        val choice = c.args.str("choice") ?: return failed("needs choice: ${io.github.excusemi.pulsesquared.session.TransferEnding.CHOICES.joinToString()}")
        return runCatching { io.github.excusemi.pulsesquared.session.TransferEnding.set(app, choice) }
            .fold({ ok("transfers end: $choice (now ${org.avmedia.gshockapi.io.TransferEndLink.endingNow()})") }, { failed(it.message ?: "not taken") })
    }

    /**
     * stride_reset: the stride the watch learned goes back to the one worked out from the height (0x57 byte 1 = 2), by
     * the library's checked write ([org.avmedia.gshockapi.io.StrideResetCodec]: read fresh, write, read back, all bytes
     * but the command compared). A one-shot command: nothing to restore. Not inside the night window.
     */
    private suspend fun strideReset(app: Context, c: RemoteCommand): Done {
        val codec = org.avmedia.gshockapi.io.StrideResetCodec
        val asked = c.args.str("watch")?.uppercase()
        val address = asked ?: io.github.excusemi.pulsesquared.data.repository.Watches.open().singleOrNull()
        val api = address?.let { io.github.excusemi.pulsesquared.data.repository.Watches.of(it) }
            ?: return failed(asked?.let { "$it is not connected" } ?: "needs watch (the address) when not exactly one watch is connected")
        io.github.excusemi.pulsesquared.utils.NightGuard.holdsNow(io.github.excusemi.pulsesquared.watch.WatchIds.of(address))?.let { return failed("not written: $it") }
        val request = byteArrayOf(codec.CODE.toByte())
        val readNow: suspend () -> ByteArray? = { runCatching { api.readSetting(request, 5_000L, fresh = true).frame }.getOrNull() }
        val before = readNow() ?: return failed("the watch did not answer the read of 0x57")
        val result = api.settingWriter().updateWith(codec.CODE, readNow, codec.BYTES, matches = codec::matches, change = codec::withReset)
        // As the stride screen's reset: runs before it no longer count for the stride hint.
        if (result == SettingWriteResult.Done) io.github.excusemi.pulsesquared.ui.watchhealth.StrideStore.markReset(app)
        val after = readNow()
        val who = api.info.name.ifBlank { address }
        val out = JsonObject().apply {
            addProperty("watch", who); addProperty("before", hex(before)); addProperty("result", result.toString())
            after?.let { addProperty("after", hex(it)) }
        }
        return Done(result == SettingWriteResult.Done || result == SettingWriteResult.Written, out, "$who: stride reset $result")
    }

    /** "3:14 4:02" as index to byte; null when it is not index:hex pairs. */
    internal fun parsePatch(s: String): Map<Int, Int>? {
        val parts = s.trim().split(Regex("[\\s,]+")).filter { it.isNotEmpty() }
        if (parts.isEmpty() || parts.size > 16) return null
        val m = LinkedHashMap<Int, Int>()
        for (p in parts) {
            val (i, v) = p.split(":").takeIf { it.size == 2 } ?: return null
            val idx = i.toIntOrNull()?.takeIf { it in 1..63 } ?: return null
            val b = v.toIntOrNull(16)?.takeIf { it in 0..255 && v.length <= 2 } ?: return null
            m[idx] = b
        }
        return m
    }

    private fun hex(b: ByteArray) = b.joinToString(" ") { "%02X".format(it) }

    /** "54 01 02", "540102" or "0x5A" as bytes; null when it is not 1 to 16 hex bytes. */
    internal fun parseHex(s: String): ByteArray? {
        val t = s.replace("0x", "", ignoreCase = true).replace(Regex("[\\s,]"), "")
        if (t.isEmpty() || t.length % 2 != 0 || t.length > 32 || !t.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) return null
        return ByteArray(t.length / 2) { t.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }

    /**
     * [RemoteBuzz]: to the watch asked, else each connected always-connected watch. Each buzz and delete is one App
     * log line with its id; sent straight, never kept for sending again.
     */
    private suspend fun buzz(app: Context, c: RemoteCommand): Done {
        val a = RemoteBuzz.parse(c.args).getOrElse { return failed(it.message ?: "bad args") }
        val repo = EntryPointAccessors.fromApplication(app, SmartAlarmRunner.WatchEntry::class.java).repository()
        val watches: List<String?> = a.watch?.let { listOf(it) } ?: io.github.excusemi.pulsesquared.watch.PerWatch.live().toList()
        if (watches.isEmpty()) return failed("no watch connected")
        val out = com.google.gson.JsonArray()
        val lines = mutableListOf<String>()
        for (w in watches) {
            val name = w ?: "the connected watch"
            val steps = mutableListOf<RemoteBuzz.Step>()
            suspend fun <T> on(block: suspend () -> T): T? = if (w == null) block() else repo.onWatch(w) { block() }
            val ids = RemoteBuzz.ids(a.mode, a.n, org.avmedia.gshockapi.NotificationIds::next)
            for ((i, id) in ids.withIndex()) {
                if (i > 0) kotlinx.coroutines.delay(a.gapMs)
                val n = RemoteBuzz.message(i, a, id, org.avmedia.gshockapi.NotificationIds.timestamp(java.time.LocalDateTime.now()))
                val ok = runCatching { on { repo.sendNotificationNow(n) } }.getOrNull() == org.avmedia.gshockapi.casio.NotificationSender.Outcome.SENT
                steps += RemoteBuzz.Step("buzz", id, System.currentTimeMillis(), ok)
                AppLog.log(LogSource.App, "Remote help: buzz ${i + 1} of ${a.n} to $name, id $id, ${if (ok) "written" else "not written"}")
            }
            for (id in ids.distinct()) {
                val ok = runCatching { on { repo.deleteNotificationNow(id) } }.getOrNull() == org.avmedia.gshockapi.casio.NotificationSender.Outcome.SENT
                steps += RemoteBuzz.Step("delete", id, System.currentTimeMillis(), ok)
                AppLog.log(LogSource.App, "Remote help: buzz delete of id $id on $name, ${if (ok) "written" else "not written"}")
            }
            out.add(RemoteBuzz.output(w ?: "connected", steps))
            lines += "$name: ${steps.count { it.what == "buzz" && it.written }} of ${a.n} buzzes written (${a.mode.name.lowercase()}), ${steps.count { it.what == "delete" && it.written }} deletes"
        }
        return ok(lines.joinToString("; "), out)
    }

    /**
     * The GMW-B5000 family's fact checks now ([io.github.excusemi.pulsesquared.sync.GmwProbeLog]) on the watch asked (its
     * address), else the only connected one of that family: every raw frame, also in the App log.
     */
    private suspend fun probe(app: Context, c: RemoteCommand): Done {
        val asked = c.args.str("watch")?.uppercase()?.also { if (!Regex("^([0-9A-F]{2}:){5}[0-9A-F]{2}$").matches(it)) return failed("watch must be a Bluetooth address") }
        val open = io.github.excusemi.pulsesquared.data.repository.Watches.open()
        val address = asked ?: open.filter { io.github.excusemi.pulsesquared.data.repository.Watches.of(it)?.isGmwB5000 == true }.singleOrNull()
            ?: return failed("needs watch (the address of a connected GMW-B5000 family watch)")
        val api = io.github.excusemi.pulsesquared.data.repository.Watches.of(address) ?: return failed("$address is not connected")
        if (!api.isGmwB5000) return failed("$address (${api.info.name}) is not a GMW-B5000 family watch")
        val who = "${api.info.name.ifBlank { address }} ($address)"
        val r = io.github.excusemi.pulsesquared.sync.GmwProbeLog.run(app, address, who, api)
        return ok("$who: battery ${r.status.bars?.let { "$it of 5 bars" } ?: "not read by the status transfer"}, timer ${r.timerLength ?: "?"} bytes, firmware ${r.firmware ?: "?"}, time-out ${r.connectionTimeoutMinutes ?: "?"} min",
            io.github.excusemi.pulsesquared.sync.GmwProbeLog.json(r))
    }

    /** The newest App log lines, chosen and masked by [RemoteLogTail] as the upload masks them. Read-only. */
    private suspend fun logTail(app: Context, c: RemoteCommand): Done = withContext(Dispatchers.IO) {
        val a = RemoteLogTail.parse(c.args).getOrElse { return@withContext failed(it.message ?: "bad args") }
        val t = RemoteLogTail.select(io.github.excusemi.pulsesquared.ui.settings.AppLogModel.ownLines(), LogUpload.settings(app), a, java.time.LocalDateTime.now())
        Done(true, JsonPrimitive(t.text), t.summary)
    }

    private suspend fun replan(app: Context): String = withContext(Dispatchers.Main) { WakeUpRuntime.replan(app, why = "remote help").toString() }

    /**
     * The updater's channel (no row in the app): args url, an https link to update.json, or blank for no checks. A build
     * whose source is fixed (its GitHub pre-release) has none: refused, nothing is saved.
     */
    private fun updateChannel(app: Context, c: RemoteCommand): Done {
        if (!io.github.excusemi.pulsesquared.update.UpdateSources.CHANNEL_SETTING) return failed("this build has no update channel: it reads its GitHub pre-release")
        val url = c.args.str("url")?.trim() ?: return failed("needs url")
        if (url.isNotEmpty() && !url.startsWith("https://")) return failed("url must start with https://")
        io.github.excusemi.pulsesquared.update.Updater.setChannelUrl(app, url)
        return ok(if (url.isEmpty()) "update channel cleared: no checks" else "update channel set")
    }

    private suspend fun setSetting(app: Context, c: RemoteCommand): Done {
        val id = c.args.str("id") ?: return failed("needs id")
        val setting = SettingsCatalog.find(id) ?: return failed("no setting $id")
        val value = RemoteEdits.settingValue(setting, c.args.get("value")).getOrElse { return failed(it.message ?: "bad value") }
        if (setting.source !is Source.Phone && SmartAlarmRunner.live == null) return failed("$id: the watch is not connected")
        val entry = EntryPointAccessors.fromApplication(app, SmartAlarmRunner.WatchEntry::class.java)
        // Only what this watch has: another family's twin of a setting would write that family's bits.
        if (setting.source !is Source.Phone && !io.github.excusemi.pulsesquared.catalog.available(setting,
                io.github.excusemi.pulsesquared.ui.catalog.watchCapabilities(entry.features()))) return failed("$id: this watch does not have it")
        val catalog = entry.catalog()
        // The quiet night: kept as a waiting change, written after the night is read.
        catalog.queue.holdForNight(setting, value)?.let { return heldAnswer(id, value, it) }
        catalog.takeResult(setting.id)
        val w = catalog.writeForApp(setting, value, ACTOR, REASON)
        // Written now: a change of it held for an earlier night is over.
        if (w == WriteOutcome.Done) catalog.queue.clearFor(setting.id)
        return setAnswer(id, value, w, catalog.takeResult(setting.id))
    }

    /** The answer of a set held for the quiet night ([why]): not written yet, it goes after the night is read. */
    internal fun heldAnswer(id: String, value: Any, why: String): Done = ok("$id = ${io.github.excusemi.pulsesquared.log.BodyValues.logged(id, value)} held for the quiet night, written after the night is read ($why)")

    /**
     * The answer of a set: the write's outcome on the watch ([result] of a coded setting): confirmed, sent without a
     * write result, refused by the watch (not ok), or queued until the watch allows it.
     */
    internal fun setAnswer(id: String, value: Any, w: WriteOutcome, result: SettingWriteResult?): Done = when (w) {
        WriteOutcome.Done -> when (result) {
            null -> ok("$id = ${io.github.excusemi.pulsesquared.log.BodyValues.logged(id, value)} done")
            SettingWriteResult.Done -> ok("$id = ${io.github.excusemi.pulsesquared.log.BodyValues.logged(id, value)} confirmed")
            SettingWriteResult.Written -> ok("$id = ${io.github.excusemi.pulsesquared.log.BodyValues.logged(id, value)} confirmed by the write result, the read-back did not answer")
            SettingWriteResult.Unconfirmed -> ok("$id = ${io.github.excusemi.pulsesquared.log.BodyValues.logged(id, value)} sent, not confirmed: no write result, checked again later")
            SettingWriteResult.Unchanged -> ok("$id = ${io.github.excusemi.pulsesquared.log.BodyValues.logged(id, value)} already on the watch")
            is SettingWriteResult.Failed -> failed("$id = ${io.github.excusemi.pulsesquared.log.BodyValues.logged(id, value)} not written: ${result.message}")
        }
        is WriteOutcome.Failed ->
            if (w.reason == SettingReasons.LIB_REFUSED) failed("$id = ${io.github.excusemi.pulsesquared.log.BodyValues.logged(id, value)} refused by the watch: ${w.reason}")
            else failed("$id = ${io.github.excusemi.pulsesquared.log.BodyValues.logged(id, value)} not written: ${w.reason}")
        WriteOutcome.Waiting -> ok("$id = ${io.github.excusemi.pulsesquared.log.BodyValues.logged(id, value)} queued: waits for the watch")
    }

    private suspend fun wakeAlarms(app: Context, c: RemoteCommand): Done {
        val store = WakeUpStore(app)
        val now = WakeUpRuntime.alarms(app)
        val next = RemoteEdits.alarms(now, c.args).getOrElse { return failed(it.message ?: "bad alarms") }
        store.saveAlarms(next, io.github.excusemi.pulsesquared.wakeup.WakeAlarmBy.REMOTE_HELP)
        store.saveOneOffs(RemoteEdits.oneOffsOf(store.oneOffs(), next))
        val plan = replan(app)
        return ok("${next.size} alarm(s) saved: " + next.joinToString("; ") { "${it.id} ${if (it.on) "on" else "off"} ${it.time}" } + "; planned: $plan")
    }

    private suspend fun oneOff(app: Context, c: RemoteCommand): Done {
        val store = WakeUpStore(app)
        val today = LocalDate.now()
        val next = RemoteEdits.oneOff(store.oneOffs(today), WakeUpRuntime.alarms(app), c.args, today).getOrElse { return failed(it.message ?: "bad one-off day") }
        store.saveOneOffs(next)
        val plan = replan(app)
        return ok("one-off ${c.args.str("date")} ${c.args.str("alarm") ?: "all alarms"} ${c.args.str("time")}; planned: $plan")
    }

    /**
     * The watch sync forgets an edit it respects and a write it tried, then writes the plan now (or at the next
     * connection). With wake-up alarms the last seen values go too, so a change on the watch since then is not taken
     * for a new edit; without them the last seen values stay, so what the app set can still be turned off.
     */
    private suspend fun resync(app: Context): Done {
        val watch = SmartAlarmRunner.watchKey(app).ifBlank { return failed("no watch yet") }
        val st = SmartAlarmStore(AppStores.watchStore(app))
        val s = st.load(watch)
        val managed = WakeUpRuntime.alarms(app).isNotEmpty()
        fun <T> clear(h: Held<T>): Held<T> = if (managed) Held() else Held(h.known)
        st.save(watch, s.copy(smart = clear(s.smart), backup = clear(s.backup), failed = false))
        if (SmartAlarmRunner.live == null) return ok("cleared; the plan is written at the next connection")
        SmartAlarmRunner.connected(app, "Remote help")
        val after = st.load(watch)
        return ok("cleared and written" + if (after.failed) ", but the write failed" else "", RemoteState.wake(emptyList(), emptyList(), emptyList(), after, null).get("watch"))
    }

    private suspend fun plugin(app: Context, c: RemoteCommand): Done {
        val id = c.args.str("id") ?: return failed("needs id")
        val on = c.args.get("on")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean ?: return failed("needs on: true or false")
        val hub = WakeUpRuntime.hub(app) ?: return failed("plugins not ready")
        if (id !in hub.runtime.ids()) return jsPlugin(hub, id, on)
        // What a plugin may access is shown to the person before its first start: that stays theirs to see.
        if (on && !hub.accessShown(id)) return failed("$id was never turned on on the phone: its access has to be seen there first")
        val why = hub.switchTo(id, on)
        return if (why == null) ok("$id ${if (on) "on" else "off"}") else failed("$id: $why")
    }

    /** A JS plugin (QuickJS): it lives in the JavaScript runtime, not in the app's own plugin list. */
    private suspend fun jsPlugin(hub: PluginHub, id: String, on: Boolean): Done {
        val runtime = JsRuntimePlugin.RUNTIME_ID
        val r = JsRuntimePlugin.switchUserPlugin(id, on)
            ?: return failed(if (runtime in hub.runtime.ids() && !hub.isOn(runtime)) "no plugin $id (the JavaScript runtime is off)" else "no plugin $id")
        return jsOutcome(id, on, r)
    }

    /** The answer to a JS plugin's switch. Pure. */
    internal fun jsOutcome(id: String, on: Boolean, r: RemoteSwitch): Done = when (r) {
        RemoteSwitch.Missing -> failed("no plugin $id")
        RemoteSwitch.NotSeen -> failed("$id was never approved on the phone: what it may do has to be seen there first")
        is RemoteSwitch.Done ->
            if (r.notRunning == null) ok("$id (${r.name}, JS) ${if (on) "on" else "off"}") else failed("$id (${r.name}, JS) on but not running: ${r.notRunning}")
    }
}
