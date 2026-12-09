package io.github.excusemi.pulsesquared.plugin.jsruntime

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.google.gson.Gson
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import kotlinx.coroutines.delay

/**
 * One Bluetooth LE advertisement the phone heard: the sender's [address] (upper case; many devices change it every
 * few minutes), its [name] when it sends one, the signal strength [rssi] in dBm and its manufacturer data [maker]
 * ("004c:0215..." company id and payload in hex) when it sends any. As a device of a scan ([JsBluetooth.nearest]):
 * [rssi] is its strongest advertisement and [mean] the mean of all of them.
 */
data class BleSeen(val address: String, val name: String?, val rssi: Int, val maker: String? = null, val mean: Double? = null)

/**
 * What a plugin names a device by (`id` of `bluetooth.nearby`): its address then, and what stays the same when the
 * address changes (its name, its manufacturer data). Its text form is [id]: "AA:BB:CC:DD:EE:FF;004c:0215...;Name".
 */
data class BleKey(val address: String, val maker: String?, val name: String?) {
    val id: String get() = listOf(address, maker.orEmpty(), name.orEmpty()).joinToString(";")

    /**
     * Whether [d] under another address is this device again: the same name and maker, or (without a name) the same
     * manufacturer data of some length. A device that sends neither (or data that changes with its address) is not
     * found again: it stays lost.
     */
    fun sameDevice(d: BleSeen): Boolean = when {
        name != null -> d.name == name && d.maker?.take(4) == maker?.take(4)
        maker != null -> maker.length >= MIN_MAKER && d.name == null && d.maker == maker
        else -> false
    }

    companion object {
        private val ADDRESS = Regex("([0-9A-F]{2}:){5}[0-9A-F]{2}")
        /** "004c:" and 6 bytes: shorter manufacturer data is shared by too many devices to tell one by. */
        const val MIN_MAKER = 17

        fun of(d: BleSeen) = BleKey(d.address, d.maker, d.name)

        fun parse(id: String): BleKey? {
            val p = id.split(";", limit = 3)
            if (p.size != 3 || !ADDRESS.matches(p[0])) return null
            return BleKey(p[0], p[1].ifEmpty { null }, p[2].ifEmpty { null })
        }
    }
}

/** The phone's Bluetooth LE scanner; a test has its own. */
fun interface BleScanner {
    /**
     * Scans until the result is closed: every advertisement heard goes to [onSeen] (any thread). [only]: the one
     * device wanted (a filtered scan, which also runs with the screen off); null: every device. Throws [JsRefused]
     * with the reason when it cannot scan (Bluetooth off, no permission).
     */
    fun open(only: BleKey?, onSeen: (BleSeen) -> Unit): AutoCloseable
}

/**
 * The smoothed signal of one tracked device: the samples of each second as their mean, then an exponential average
 * over the seconds ([ALPHA]), so one weak or strong advertisement does not move it much. Not heard for
 * [JsBluetooth.LOST_MS]: no value (and the next one starts fresh). Pure; the caller gives the time.
 */
class RssiSmoother(private val lostMs: Long = JsBluetooth.LOST_MS) {
    private var sum = 0L
    private var count = 0
    private var value: Double? = null
    var lastHeard: Long? = null; private set

    @Synchronized fun add(rssi: Int, now: Long) { sum += rssi; count++; lastHeard = now }

    /** The value at [now], for one update: takes the samples since the last call in. Null when lost or never heard. */
    @Synchronized fun take(now: Long): Double? {
        if (count > 0) {
            val mean = sum.toDouble() / count
            value = value?.let { it + ALPHA * (mean - it) } ?: mean
            sum = 0; count = 0
        }
        val heard = lastHeard
        if (heard == null || now - heard >= lostMs) value = null
        return value
    }

    companion object {
        const val ALPHA = 0.4
    }
}

/** One `bluetooth.nearby` scan a plugin asked for, checked. */
data class NearbyRequest(val ms: Long) {
    fun describe(): String = "${JsBluetooth.NEARBY} ${ms / 1000.0} s"
}

/** What a call asked of `bluetooth.track`: follow [key], or (null) stop. */
data class TrackCommand(val key: BleKey?)

/**
 * `bluetooth.*` for JS plugins (`permissions.bluetooth: true`, the permission `bluetooth`): which Bluetooth LE devices
 * are near the phone and how strong one's signal is. The phone scans only while a plugin asked: [nearby] for a few
 * seconds, a track until `bluetooth.untrack()` and at most [TRACK_MAX_MS]; each scan is a line in the App log. Only
 * devices that advertise show: a classic-only device (many speakers, earbuds in a closed case) never does.
 */
object JsBluetooth {
    const val PERMISSION = "bluetooth"
    const val NEARBY = "bluetooth.nearby"
    const val TRACK = "bluetooth.track"
    const val UNTRACK = "bluetooth.untrack"
    const val NEARBY_MIN_MS = 1_000L
    const val NEARBY_DEFAULT_MS = 3_000L
    const val NEARBY_MAX_MS = 10_000L
    const val NEARBY_MAX_DEVICES = 20
    /** Scans a plugin starts (`nearby` and `track` together). Android refuses an app that starts more than 5 scans in 30 s. */
    const val PER_MINUTE = 6
    const val PER_HOUR = 60
    /** A track gives one update each this long. */
    const val UPDATE_MS = 1_000L
    /** Not heard this long: the update's rssi is null. */
    const val LOST_MS = 6_000L
    /** Not heard this long under its address: an advertisement of the same device under another address takes over. */
    const val ADOPT_MS = 2_500L
    const val TRACK_MAX_MS = 15 * 60_000L
    /** After a track that ended by itself (its time was up, or the phone could not scan) a new one waits this long. */
    const val RETRACK_MS = 30_000L

    private val gson = Gson()

    /** The address in a watch's id ("gshock-aabbccddeeff" gives "AA:BB:CC:DD:EE:FF"); null when it holds none. */
    fun addressOf(watchKey: String): String? = watchKey.substringAfterLast('-').uppercase()
        .takeIf { Regex("[0-9A-F]{12}").matches(it) }?.chunked(2)?.joinToString(":")

    /**
     * The addresses of the app's companion devices (its paired watches), upper case: live, a watch paired again is
     * there under its new address. Empty without a context or when Android cannot say.
     */
    fun companionAddresses(context: Context?): Set<String> {
        val cdm = context?.getSystemService(android.companion.CompanionDeviceManager::class.java) ?: return emptySet()
        return runCatching {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                cdm.myAssociations.mapNotNull { it.deviceMacAddress?.toString()?.uppercase() }.toSet()
            } else {
                @Suppress("DEPRECATION") cdm.associations.map { it.uppercase() }.toSet()
            }
        }.getOrDefault(emptySet())
    }

    /** [argsJson] of `bluetooth.nearby(ms)` as a request, else [JsRefused]. */
    fun parseNearby(argsJson: String): NearbyRequest {
        val ms = runCatching { JsonParser.parseString(argsJson).asJsonObject.get("ms") }.getOrNull()
        if (ms == null || ms.isJsonNull) return NearbyRequest(NEARBY_DEFAULT_MS)
        val v = ms.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asDouble
        if (v == null || v.isNaN() || v < NEARBY_MIN_MS || v > NEARBY_MAX_MS) throw JsRefused("bluetooth.nearby(ms): $NEARBY_MIN_MS to $NEARBY_MAX_MS ms")
        return NearbyRequest(v.toLong())
    }

    /** [argsJson] of `bluetooth.track(id, fn)` as the device to follow, else [JsRefused]. */
    fun parseTrack(argsJson: String): BleKey {
        val id = runCatching { JsonParser.parseString(argsJson).asJsonObject.get("id")?.asString }.getOrNull()
        return id?.let(BleKey::parse) ?: throw JsRefused("bluetooth.track(id, fn): an id from bluetooth.nearby()")
    }

    /**
     * The devices of one scan as the plugin gets them: each address once with its strongest signal and the mean of
     * all its advertisements ([BleSeen.mean]: what a track's smoothed signal compares with), strongest first, without
     * [exclude] (the addresses of the paired watches); at most [NEARBY_MAX_DEVICES].
     */
    fun nearest(seen: List<BleSeen>, exclude: Set<String>): List<BleSeen> = seen.filter { it.address !in exclude }
        .groupBy { it.address }.values
        .map { all -> all.maxBy { it.rssi }.let { best -> best.copy(name = best.name ?: all.firstNotNullOfOrNull { it.name }, maker = best.maker ?: all.firstNotNullOfOrNull { it.maker }, mean = all.map { it.rssi }.average()) } }
        .sortedByDescending { it.rssi }.take(NEARBY_MAX_DEVICES)

    /** `{devices: [{id, name?, rssi, mean}]}` for the prelude ([BleSeen.mean] to a tenth of a dB). */
    fun payload(devices: List<BleSeen>): String = gson.toJson(
        mapOf("devices" to devices.map { d -> buildMap { put("id", BleKey.of(d).id); d.name?.let { put("name", it) }; put("rssi", d.rssi); d.mean?.let { put("mean", Math.round(it * 10) / 10.0) } } }),
    )

    /** One update of a track: `{rssi, age, ended}` ([rssi] rounded, null when lost; [age] ms since it was last heard). */
    fun update(rssi: Double?, age: Long?, ended: Boolean): String = JsonObject().apply {
        add("rssi", rssi?.let { JsonPrimitive(Math.round(it).toInt()) } ?: JsonNull.INSTANCE)
        add("age", age?.let { JsonPrimitive(it) } ?: JsonNull.INSTANCE)
        addProperty("ended", ended)
    }.toString()

    /** Scans [ms] with [scanner] and answers with the devices heard ([nearest]); [wait] is how the time passes. */
    suspend fun nearby(scanner: BleScanner, ms: Long, exclude: Set<String>, wait: suspend (Long) -> Unit = { delay(it) }): List<BleSeen> {
        val seen = java.util.concurrent.ConcurrentLinkedQueue<BleSeen>()
        val scan = scanner.open(null) { seen += it }
        try { wait(ms) } finally { runCatching { scan.close() } }
        return nearest(seen.toList(), exclude)
    }
}

/**
 * Follows one device ([key]) through the advertisements a scan gives ([seen]): its own address, or, once that was
 * silent for [JsBluetooth.ADOPT_MS], the same device under a new address ([BleKey.sameDevice]). Pure.
 */
class BleFollower(private val key: BleKey, private val adoptMs: Long = JsBluetooth.ADOPT_MS) {
    @Volatile var address: String = key.address; private set
    val smoother = RssiSmoother()
    /** How often it went on under another address. */
    @Volatile var adopted = 0; private set

    @Synchronized fun seen(d: BleSeen, now: Long) {
        if (d.address != address) {
            val heard = smoother.lastHeard
            if (!key.sameDevice(d) || (heard != null && now - heard < adoptMs)) return
            address = d.address
            adopted++
        }
        smoother.add(d.rssi, now)
    }
}

/** The scanner of the phone: Android's Bluetooth LE scan, low latency (a game of minutes, never left running). */
class AndroidBleScanner(private val context: () -> Context?) : BleScanner {
    @SuppressLint("MissingPermission")
    override fun open(only: BleKey?, onSeen: (BleSeen) -> Unit): AutoCloseable {
        val c = context() ?: throw JsRefused("bluetooth: not available")
        val needed = if (Build.VERSION.SDK_INT >= 31) android.Manifest.permission.BLUETOOTH_SCAN else android.Manifest.permission.ACCESS_FINE_LOCATION
        if (c.checkSelfPermission(needed) != PackageManager.PERMISSION_GRANTED) throw JsRefused("bluetooth: the app may not scan (allow Nearby devices for the app)")
        val adapter = (c.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
        val scanner = adapter?.takeIf { it.isEnabled }?.bluetoothLeScanner ?: throw JsRefused("bluetooth: Bluetooth is off")
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) = onSeen(seen(result))
            override fun onBatchScanResults(results: MutableList<ScanResult>) = results.forEach { onSeen(seen(it)) }
        }
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        try {
            scanner.startScan(only?.let(::filters), settings, callback)
        } catch (e: Exception) {
            throw JsRefused("bluetooth: the scan did not start (${e.javaClass.simpleName})")
        }
        return AutoCloseable { runCatching { scanner.stopScan(callback) } }
    }

    private fun seen(r: ScanResult): BleSeen {
        val data = r.scanRecord?.manufacturerSpecificData
        val maker = data?.takeIf { it.size() > 0 }?.let { "%04x:".format(it.keyAt(0)) + it.valueAt(0).joinToString("") { b -> "%02x".format(b) } }
        return BleSeen(r.device.address.uppercase(), r.scanRecord?.deviceName?.takeIf { it.isNotBlank() }, r.rssi, maker)
    }

    /**
     * Filters for [key] (Android gives an unfiltered scan nothing while the screen is off): its address, its name
     * and its maker, so the device is still heard after its address changed. [BleFollower] picks the right one.
     */
    private fun filters(key: BleKey): List<ScanFilter> = buildList {
        add(ScanFilter.Builder().setDeviceAddress(key.address).build())
        key.name?.let { add(ScanFilter.Builder().setDeviceName(it).build()) }
        key.maker?.take(4)?.toIntOrNull(16)?.let { add(ScanFilter.Builder().setManufacturerData(it, ByteArray(0)).build()) }
    }
}
