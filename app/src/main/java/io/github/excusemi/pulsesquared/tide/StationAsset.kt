package io.github.excusemi.pulsesquared.tide

import java.io.DataInputStream
import java.io.InputStream
import java.util.zip.GZIPInputStream
import org.avmedia.gshockapi.io.TideConstant
import org.avmedia.gshockapi.io.TideStation
import org.avmedia.gshockapi.io.TideStations

/**
 * The TICON-4 tide gauges shipped as an app asset ([PATH], made by tools/tide-stations/make_stations.py; format there).
 * Read once on first use, never on the main thread; when the asset cannot be read, the stations bundled in the library.
 * Android-free: the caller opens the asset.
 */
object StationAsset {
    const val PATH = "tide/stations.bin.gz"

    @Volatile private var cached: List<TideStation>? = null

    /** All stations; the first call reads the asset (about 3500 gauges, some 50 ms), later calls return the same list. */
    fun all(open: () -> InputStream): List<TideStation> = cached ?: synchronized(this) {
        cached ?: (runCatching { open().use(::read) }.getOrNull()?.takeIf { it.isNotEmpty() } ?: TideStations.ALL).also { cached = it }
    }

    fun read(input: InputStream): List<TideStation> {
        val d = DataInputStream(GZIPInputStream(input.buffered()))
        val magic = ByteArray(4).also { d.readFully(it) }
        require(String(magic, Charsets.US_ASCII) == "TIC4") { "not a station asset" }
        require(d.readUnsignedByte() == 1) { "unknown station asset version" }
        val names = List(d.readUnsignedByte()) { d.readUTF() }
        return List(d.readUnsignedShort()) {
            val name = d.readUTF()
            val lat = d.readInt() / 1e5
            val lon = d.readInt() / 1e5
            val zone = d.readByte().toInt()
            val scale = Math.pow(10.0, d.readUnsignedByte().toDouble())
            val constants = LinkedHashMap<String, TideConstant>()
            repeat(d.readUnsignedByte()) {
                val c = names[d.readUnsignedByte()]
                val amp = (d.readUnsignedByte() shl 16) or (d.readUnsignedByte() shl 8) or d.readUnsignedByte()
                val ph = ((d.readUnsignedByte() shl 24) or (d.readUnsignedByte() shl 16) or (d.readUnsignedByte() shl 8)) shr 8
                constants[c] = TideConstant(amp / scale, ph / scale)
            }
            TideStation(name, lat, lon, zone, constants)
        }
    }
}
