package io.github.excusemi.pulsesquared.watchvalues

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.avmedia.gshockapi.driver.BoundWatch
import org.avmedia.gshockapi.driver.DataDriver
import org.avmedia.gshockapi.driver.DriverResult
import org.avmedia.gshockapi.driver.Drivers
import org.avmedia.gshockapi.driver.Key
import org.avmedia.gshockapi.driver.WatchConnection
import org.avmedia.gshockapi.io.SettingWriteResult
import org.avmedia.gshockapi.link.LinkState

/** The screens' checked write: read, change only [touched], write, read back, compared by [matches] with [expectedBack]. */
typealias SettingUpdate = suspend (
    code: Int,
    touched: Set<Int>,
    change: (ByteArray) -> ByteArray?,
    expectedBack: (ByteArray, ByteArray) -> ByteArray,
    matches: (ByteArray, ByteArray) -> Boolean,
) -> SettingWriteResult

/**
 * The one place the coded settings meet the watch. A watch the library has a driver for (the H5600 family) is read
 * and written through the driver's get and set; any other watch keeps the frame path (read the code, decode it here).
 * Both go through the app's own [readFrame] and [update] (the busy wait, the reasons, the later read-back), so the
 * screens and the plugins see the same values, results and texts either way. Android-free.
 */
class SettingsSeam(
    private val watchName: () -> String,
    private val readFrame: suspend (code: Int) -> ByteArray?,
    private val update: SettingUpdate,
) {
    /** One connection per read or write: each code is read once (as before, a read that gave nothing is tried again). */
    private inner class Connection(override val name: String) : WatchConnection {
        override val state: StateFlow<LinkState> = MutableStateFlow(LinkState.READY)
        private val frames = HashMap<Int, ByteArray>()

        /** The checked write's own result: finer than the driver's (Unchanged, Written). */
        var written: SettingWriteResult? = null

        override suspend fun readFrame(code: Int): ByteArray? = frames[code] ?: readFrame.invoke(code)?.also { frames[code] = it }

        override suspend fun modify(
            code: Int,
            touched: Set<Int>,
            expectedBack: (ByteArray, ByteArray) -> ByteArray,
            matches: (ByteArray, ByteArray) -> Boolean,
            change: (ByteArray) -> ByteArray?,
        ): SettingWriteResult = update(code, touched, change, expectedBack, matches).also {
            written = it
            frames.remove(code)
        }
    }

    /** The connected watch bound to its driver, null when it has none (the frame path). */
    private fun bind(): Pair<BoundWatch, Connection>? {
        val name = runCatching(watchName).getOrDefault("").takeIf { it.isNotBlank() } ?: return null
        val conn = Connection(name)
        // Only a data-file driver has the coded settings and the alarm records (a protocol driver needs the link).
        val bound = runCatching { BoundWatch(conn, Drivers.driverFor(name)) }.getOrNull()?.takeIf { it.driver is DataDriver } ?: return null
        return bound to conn
    }

    @Suppress("UNCHECKED_CAST")
    private fun any(key: Key<*>): Key<Any> = key as Key<Any>

    /** The values of [settings] by key; null for one that was not read or not understood. Each code is read once. */
    suspend fun read(settings: List<WatchSetting>): Map<String, Any?> {
        val out = LinkedHashMap<String, Any?>()
        val bound = bind()
        val frames = HashMap<Int, ByteArray?>()
        for (s in settings) {
            val key = s.driverKey
            out[s.key] = if (bound != null && key != null) {
                runCatching { bound.first.get(any(key)).let { (it as? DriverResult.Ok)?.value?.let(s.fromDriver) } }.getOrNull()
            } else {
                frames.getOrPut(s.code) { readFrame(s.code) }?.let { runCatching { s.read(it) }.getOrNull() }
            }
        }
        return out
    }

    /** Writes [value] (already checked) to [setting]: the driver's set for a watch with a driver, else the frame path. */
    suspend fun write(setting: WatchSetting, value: Any): SettingWriteResult {
        val key = setting.driverKey
        val (bound, conn) = bind()?.takeIf { key != null } ?: return update(setting.code, setting.touched, { f -> setting.change(f, value) }, setting.expectedBack, setting.matches)
        val result = runCatching { bound.set(any(key!!), setting.toDriver(value)) }.getOrElse { DriverResult.Failed(key!!.id, SettingReasons.WRITE_FAILED) }
        return conn.written ?: when (result) {
            is DriverResult.Ok -> SettingWriteResult.Unchanged
            is DriverResult.Unconfirmed -> SettingWriteResult.Unconfirmed
            // Refused before anything was sent (a model without it, a face it does not have).
            is DriverResult.Unsupported -> SettingWriteResult.Failed(SettingReasons.NOT_TAKEN)
            is DriverResult.Failed -> SettingWriteResult.Failed(result.message)
        }
    }

    /**
     * Writes [values] (already checked), settings of one code, as ONE checked write: the frame read once, each
     * setting's bytes changed in turn, written once. A packet written whole by each of its settings (0x13) then never
     * holds a half state on the watch. The codecs are the driver's ([WatchSetting.change]), so a watch with a driver
     * gets the same bytes as through its set.
     */
    suspend fun writeTogether(values: List<Pair<WatchSetting, Any>>): SettingWriteResult {
        require(values.isNotEmpty() && values.all { it.first.code == values[0].first.code }) { "settings of one code" }
        if (values.size == 1) return write(values[0].first, values[0].second)
        val code = values[0].first.code
        return update(
            code, values.flatMap { it.first.touched }.toSet(),
            { frame -> values.fold<Pair<WatchSetting, Any>, ByteArray?>(frame) { f, (s, v) -> f?.let { s.change(it, v) } } },
            { before, written -> values.fold(written) { e, (s, _) -> s.expectedBack(before, e) } },
            { back, expected -> values.all { (s, _) -> s.matches(back, expected) } },
        )
    }

    /** True when the connected watch's driver has [key]. */
    fun has(key: Key<*>): Boolean = bind()?.first?.has(key) == true

    /**
     * [key] through the connected watch's driver, over this seam's reads and checked write; null when the watch has no
     * driver or its driver does not have [key] (the caller's own path).
     */
    suspend fun <T : Any> get(key: Key<T>): DriverResult<T>? = bind()?.first?.takeIf { it.has(key) }?.get(key)

    /** Sets [key] through the driver, as [get]; null without a driver that has it (nothing was sent). */
    suspend fun <T : Any> set(key: Key<T>, value: T): DriverResult<Unit>? = bind()?.first?.takeIf { it.has(key) }?.set(key, value)

    companion object {
        /**
         * True when the library has a data-file driver for the watch named [watchName] (the H5600 family today). The other
         * families' protocol drivers need the link: the app reaches them through GShockRepository, never this seam.
         */
        fun hasDriver(watchName: String): Boolean = watchName.isNotBlank() && runCatching { Drivers.driverFor(watchName) is DataDriver }.getOrDefault(false)

        /** The driver's capability ids of [watchName] (`face.tide`, `smart_alarm.on`, ...); empty without a driver. */
        fun capabilities(watchName: String): Set<String> = if (watchName.isBlank()) emptySet() else runCatching { Drivers.capabilities(watchName) }.getOrDefault(emptySet())
    }
}
