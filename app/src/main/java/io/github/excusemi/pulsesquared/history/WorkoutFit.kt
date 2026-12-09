package io.github.excusemi.pulsesquared.history

import java.io.ByteArrayOutputStream

/** A FIT field's base type: its number in the file, its size and the value that means "no value". */
enum class FitType(val code: Int, val size: Int, val invalid: Long) {
    ENUM(0x00, 1, 0xFF), UINT8(0x02, 1, 0xFF), UINT16(0x84, 2, 0xFFFF), SINT32(0x85, 4, 0x7FFFFFFF),
    UINT32(0x86, 4, 0xFFFFFFFFL), UINT32Z(0x8C, 4, 0),
}

/** One field of a message: its number in the FIT profile and its type. */
data class FitField(val num: Int, val type: FitType)

/**
 * A small FIT writer: a 14 byte header, definition and data messages (little endian), and the CRC over all of it.
 * Each local message type is defined once before its first data message. A null value is written as the type's "no value".
 */
class FitEncoder {
    private val body = ByteArrayOutputStream()
    private val defs = HashMap<Int, List<FitField>>()

    fun define(local: Int, global: Int, fields: List<FitField>) {
        require(local in 0..15)
        body.write(0x40 or local)
        body.write(0); body.write(0) // reserved, little endian
        put(global.toLong(), 2)
        body.write(fields.size)
        fields.forEach { body.write(it.num); body.write(it.type.size); body.write(it.type.code) }
        defs[local] = fields
    }

    fun write(local: Int, vararg values: Long?) {
        val fields = defs[local] ?: error("local message $local not defined")
        require(values.size == fields.size)
        body.write(local)
        fields.forEachIndexed { i, f -> put(values[i] ?: f.type.invalid, f.type.size) }
    }

    private fun put(v: Long, size: Int) { for (i in 0 until size) body.write(((v shr (8 * i)) and 0xFF).toInt()) }

    fun bytes(): ByteArray {
        val data = body.toByteArray()
        val header = ByteArray(14)
        header[0] = 14
        header[1] = 0x20 // protocol 2.0
        val profile = 2132 // profile 21.32
        header[2] = (profile and 0xFF).toByte(); header[3] = (profile shr 8).toByte()
        for (i in 0 until 4) header[4 + i] = ((data.size shr (8 * i)) and 0xFF).toByte()
        ".FIT".forEachIndexed { i, c -> header[8 + i] = c.code.toByte() }
        val hc = crc(header, 0, 12)
        header[12] = (hc and 0xFF).toByte(); header[13] = (hc shr 8).toByte()
        val out = ByteArrayOutputStream()
        out.write(header); out.write(data)
        val all = out.toByteArray()
        val fc = crc(all, 0, all.size)
        out.write(fc and 0xFF); out.write(fc shr 8)
        return out.toByteArray()
    }

    companion object {
        private val TABLE = intArrayOf(0x0000, 0xCC01, 0xD801, 0x1400, 0xF001, 0x3C00, 0x2800, 0xE401, 0xA001, 0x6C00, 0x7800, 0xB401, 0x5000, 0x9C01, 0x8801, 0x4400)

        /** The FIT CRC-16 of [len] bytes from [from]. */
        fun crc(bytes: ByteArray, from: Int, len: Int): Int {
            var crc = 0
            for (k in from until from + len) {
                val b = bytes[k].toInt() and 0xFF
                var tmp = TABLE[crc and 0xF]
                crc = (crc shr 4) and 0x0FFF
                crc = crc xor tmp xor TABLE[b and 0xF]
                tmp = TABLE[crc and 0xF]
                crc = (crc shr 4) and 0x0FFF
                crc = crc xor tmp xor TABLE[(b shr 4) and 0xF]
            }
            return crc
        }
    }
}

/**
 * A workout as a FIT activity file: file_id, timer start, one record per second with a value, timer stop, the laps,
 * the session and the activity. Positions in semicircles, distance in cm, times in s since 1989-12-31 UTC. Pure.
 */
object WorkoutFit {
    const val FILE_ID = 0
    const val SESSION = 18
    const val LAP = 19
    const val RECORD = 20
    const val EVENT = 21
    const val ACTIVITY = 34

    /** Unix seconds of the FIT epoch, 1989-12-31T00:00:00Z. */
    private const val EPOCH_S = 631_065_600L
    private const val TIMESTAMP = 253
    private const val MESSAGE_INDEX = 254

    fun stamp(ms: Long): Long = ms / 1000 - EPOCH_S

    fun semicircles(deg: Double): Long = Math.round(deg * (1L shl 31) / 180.0).coerceIn(-0x7FFFFFFFL, 0x7FFFFFFEL)

    fun write(t: WorkoutTrack): ByteArray {
        val w = t.workout
        val sport = t.sport
        val e = FitEncoder()
        val u8 = FitType.UINT8; val u16 = FitType.UINT16; val u32 = FitType.UINT32; val en = FitType.ENUM; val s32 = FitType.SINT32
        e.define(0, FILE_ID, listOf(FitField(0, en), FitField(1, u16), FitField(2, u16), FitField(3, FitType.UINT32Z), FitField(4, u32)))
        // type activity, manufacturer development, product 0, serial, created at the start
        e.write(0, 4, 255, 0, 1, stamp(w.startMs))

        e.define(1, EVENT, listOf(FitField(TIMESTAMP, u32), FitField(0, en), FitField(1, en)))
        e.write(1, stamp(w.startMs), 0, 0) // timer start

        e.define(2, RECORD, listOf(FitField(TIMESTAMP, u32), FitField(0, s32), FitField(1, s32), FitField(3, u8), FitField(4, u8), FitField(5, u32)))
        t.points.distinctBy { stamp(it.timeMs) }.forEach { p ->
            e.write(2, stamp(p.timeMs), p.lat?.let(::semicircles), p.lon?.let(::semicircles), p.hr?.takeIf { it in 1..254 }?.toLong(),
                p.cadence?.let { sport.cadence(it).coerceAtMost(254).toLong() }, p.distanceM?.let { Math.round(it * 100) })
        }
        // A workout without samples still gets a record at its start and end: a time line for the sites that read the file.
        if (t.points.isEmpty()) {
            e.write(2, stamp(w.startMs), null, null, null, null, w.distance?.takeIf { it > 0 }?.let { 0L })
            e.write(2, stamp(t.endMs), null, null, null, null, w.distance?.takeIf { it > 0 }?.let { Math.round(it * 100_000) })
        }

        e.write(1, stamp(t.endMs), 0, 4) // timer stop all

        val totals = t.lapTotals()
        e.define(3, LAP, listOf(FitField(TIMESTAMP, u32), FitField(MESSAGE_INDEX, u16), FitField(0, en), FitField(1, en), FitField(2, u32),
            FitField(7, u32), FitField(8, u32), FitField(9, u32), FitField(11, u16), FitField(15, u8), FitField(16, u8), FitField(17, u8), FitField(25, en)))
        t.laps.forEachIndexed { i, l ->
            val s = totals[i]
            e.write(3, stamp(l.toMs), i.toLong(), 9, 1, stamp(l.fromMs), s.elapsedSec * 1000L, s.timerSec * 1000L, s.distanceM?.let { Math.round(it * 100) },
                s.kcal?.coerceAtMost(65534), hr(s.hrAvg), hr(s.hrMax), s.cadence?.let { sport.cadence(it).coerceAtMost(254).toLong() }, sport.fitSport.toLong())
        }

        val elapsedMs = t.endMs - w.startMs
        val timerMs = w.totalSec?.let { it * 1000L } ?: elapsedMs
        e.define(4, SESSION, listOf(FitField(TIMESTAMP, u32), FitField(MESSAGE_INDEX, u16), FitField(0, en), FitField(1, en), FitField(2, u32),
            FitField(5, en), FitField(6, en), FitField(7, u32), FitField(8, u32), FitField(9, u32), FitField(11, u16), FitField(16, u8), FitField(17, u8),
            FitField(18, u8), FitField(25, u16), FitField(26, u16)))
        e.write(4, stamp(t.endMs), 0, 8, 1, stamp(w.startMs), sport.fitSport.toLong(), sport.fitSub.toLong(), elapsedMs, timerMs,
            w.distance?.takeIf { it > 0 }?.let { Math.round(it * 100_000) }, w.kcal?.coerceAtMost(65534), hr(w.hrAvg), hr(w.hrMax),
            w.cadenceAvg?.takeIf { it > 0 }?.let { sport.cadence(it).coerceAtMost(254).toLong() }, 0, t.laps.size.toLong())

        e.define(5, ACTIVITY, listOf(FitField(TIMESTAMP, u32), FitField(0, u32), FitField(1, u16), FitField(2, en), FitField(3, en), FitField(4, en)))
        e.write(5, stamp(t.endMs), timerMs, 1, 0, 26, 1) // manual, event activity, stop
        return e.bytes()
    }

    private fun hr(v: Int?): Long? = v?.takeIf { it in 1..254 }?.toLong()
}
