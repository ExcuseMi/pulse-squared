package io.github.excusemi.pulsesquared.session

import android.content.Context
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import org.avmedia.gshockapi.io.LinkIdleShape
import org.avmedia.gshockapi.io.TransferEndLink

/**
 * The link shape asked of the watch at the end of each transfer, for trying other idle shapes without a release; when not
 * "default" it is also asked after a LifeLog read's END echo and at the end of a settings read or the setup. Not on
 * a page; Remote help sets it (`set link_idle_after_transfer 300,300,0,15000`). Text "min_ms,max_ms,latency,timeout_ms"
 * or "default" (380 to 400 ms, latency 4, timeout 15 s). The library checks the BLE limits again and logs what it asks.
 */
object LinkIdleSetting {
    const val ID = "link_idle_after_transfer"
    const val DEFAULT = "default"
    private const val KEY = "linkIdleAfterTransfer"

    /** The shape of [text], null for "default"; a failure says what is wrong. Pure. */
    fun parse(text: String): Result<LinkIdleShape?> = runCatching {
        val t = text.trim()
        if (t.equals(DEFAULT, ignoreCase = true) || t.isEmpty()) return@runCatching null
        val parts = t.split(',').map { it.trim() }
        require(parts.size == 4) { "takes min_ms,max_ms,latency,timeout_ms or default" }
        val min = parts[0].toDoubleOrNull()
        val max = parts[1].toDoubleOrNull()
        val latency = parts[2].toIntOrNull()
        val timeout = parts[3].toDoubleOrNull()
        require(min != null && max != null && latency != null && timeout != null) { "takes numbers: min_ms,max_ms,latency,timeout_ms" }
        require(min.isFinite() && max.isFinite() && timeout.isFinite() && min > 0 && max > 0 && timeout > 0) { "takes numbers over 0" }
        val shape = LinkIdleShape.ofMs(min, max, latency, timeout)
        shape.problem()?.let { error(it) }
        shape
    }

    /** Why [text] is refused, null when it is taken. */
    fun problem(text: String): String? = parse(text).exceptionOrNull()?.let { it.message ?: "not taken" }

    /** The kept text in canonical form ("default" or the four numbers as typed, trimmed). */
    fun canonical(text: String): String = if (parse(text).getOrNull() == null) DEFAULT else text.split(',').joinToString(",") { it.trim() }

    /** The kept text, as last loaded or set. */
    @Volatile var current: String = DEFAULT
        private set

    fun get(context: Context): String = LocalDataStorage.get(context, KEY, DEFAULT) ?: DEFAULT

    suspend fun set(context: Context, text: String) {
        current = canonical(text)
        LocalDataStorage.putAndWait(context, KEY, current)
    }

    /** The library asks the kept value at each transfer end; a value it cannot read gives the default. */
    fun install(context: Context) {
        current = get(context.applicationContext)
        TransferEndLink.shape = { parse(current).getOrNull() ?: LinkIdleShape.DEFAULT }
    }
}
