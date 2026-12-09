package io.github.excusemi.pulsesquared.sync

import android.content.Context
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.watch.WatchIds
import org.avmedia.gshockapi.WatchApi
import org.avmedia.gshockapi.io.GmwFrames
import org.avmedia.gshockapi.io.GmwProbe
import org.avmedia.gshockapi.io.RawAnswer

/**
 * The GMW-B5000 family's fact checks ([GmwProbe]): one App log line per raw frame, naming the watch, once per sync
 * visit and on Remote help's `probe`. The firmware and the connection time-out are kept for the watch's About rows.
 */
object GmwProbeLog {
    const val KEY_FIRMWARE = "gmw_firmware"
    const val KEY_CONNECTION_TIMEOUT = "gmw_connection_timeout_min"

    /** Runs the probe on [api], logs each line as "GMW probe: <who> ..." and keeps the firmware and time-out of [address]. */
    suspend fun run(context: Context, address: String, who: String, api: WatchApi): GmwProbe.Result {
        val r = api.gmwProbe()
        r.lines().forEach { AppLog.log(LogSource.App, "GMW probe: $who $it") }
        keep(context, address, r)
        return r
    }

    private fun keep(context: Context, address: String, r: GmwProbe.Result) {
        val values = mapOf(KEY_FIRMWARE to r.firmware, KEY_CONNECTION_TIMEOUT to r.connectionTimeoutMinutes?.toString()).filterValues { it != null }
        if (values.isNotEmpty()) runCatching { AppStores.watchStore(context).putAll(WatchIds.of(address), values) }
    }

    /** The kept firmware and connection time-out of the watch with key [watch]; nulls when no probe read them. */
    fun kept(context: Context, watch: String): Pair<String?, Int?> = runCatching {
        val s = AppStores.watchStore(context)
        s.get(watch, KEY_FIRMWARE)?.value to s.get(watch, KEY_CONNECTION_TIMEOUT)?.value?.toIntOrNull()
    }.getOrDefault(null to null)

    /** The probe as Remote help's answer: every raw frame and what it says. Pure. */
    fun json(r: GmwProbe.Result): JsonObject = JsonObject().apply {
        fun raw(a: RawAnswer) = JsonObject().apply {
            addProperty("request", GmwFrames.hex(a.request))
            a.frame?.let { addProperty("frame", GmwFrames.hex(it)); addProperty("length", it.size) }
            a.error?.let { addProperty("error", it) }
        }
        addProperty("watch", r.watch)
        add("x28", raw(r.condition))
        add("status", JsonObject().apply {
            r.status.reply?.let { addProperty("frame", GmwFrames.hex(it)); addProperty("length", it.size) }
            r.status.bars?.let { addProperty("battery_bars", it) }
            r.status.timestamp?.let { addProperty("timestamp", it) }
            r.status.error?.let { addProperty("error", it) }
        })
        add("x18", raw(r.timer).apply { r.timerStatus?.let { addProperty("status", it.name.lowercase()) } })
        add("x1d", JsonArray().apply { r.dst.forEach { add(raw(it)) } })
        add("x11", raw(r.ble).apply { r.connectionTimeoutMinutes?.let { addProperty("connection_timeout_min", it) } })
        add("x20", raw(r.version).apply { r.firmware?.let { addProperty("firmware", it) } })
        add("lines", JsonArray().apply { r.lines().forEach { add(it) } })
    }
}
