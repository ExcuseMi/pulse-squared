package io.github.excusemi.pulsesquared.sync

import android.content.Context
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.watch.WatchIds
import org.avmedia.gshockapi.driver.Drivers
import org.avmedia.gshockapi.driver.H5600Driver
import org.avmedia.gshockapi.io.H5600Version

/**
 * The H5600 family's software versions for About this watch: the version answer (0x20) the watch gives at each
 * connection, decoded ([H5600Version]) and kept per watch. Read only; no update.
 */
object H5600Firmware {
    const val KEY = "h5600_firmware"

    /** "18,9,4": main, second processor, Bluetooth (an empty part when the answer had none). */
    fun encode(v: H5600Version.Version): String = listOf(v.main, v.sub, v.bluetooth).joinToString(",") { it?.toString().orEmpty() }

    fun decode(text: String?): H5600Version.Version? {
        val parts = text?.split(",")?.takeIf { it.size == 3 } ?: return null
        val main = parts[0].toIntOrNull() ?: return null
        return H5600Version.Version(main, parts[1].toIntOrNull(), parts[2].toIntOrNull())
    }

    /** The kept versions of the watch with key [watch]; null when none was read. */
    fun kept(context: Context, watch: String): H5600Version.Version? =
        runCatching { decode(AppStores.watchStore(context).get(watch, KEY)?.value) }.getOrNull()

    /**
     * The answer the watch gave at its connection (the link keeps it; read again only when it has none), decoded and
     * kept, for the watch with key [watch] while it is connected. Nothing in the quiet night or for another family.
     */
    suspend fun refresh(context: Context, watch: String): H5600Version.Version? = runCatching {
        if (io.github.excusemi.pulsesquared.utils.NightGuard.holdsNow(watch) != null) return null
        val address = io.github.excusemi.pulsesquared.watch.PerWatch.live().firstOrNull { WatchIds.of(it) == watch } ?: return null
        val api = io.github.excusemi.pulsesquared.data.repository.Watches.of(address) ?: return null
        if (Drivers.driverFor(api.info.name) !is H5600Driver) return null
        val frame = kotlinx.coroutines.withTimeoutOrNull(5_000) { api.readSettingFrame(0x20) } ?: return null
        val v = H5600Version.decode(frame) ?: return null
        if (kept(context, watch) != v) AppStores.watchStore(context).put(watch, KEY, encode(v))
        v
    }.getOrNull()
}
