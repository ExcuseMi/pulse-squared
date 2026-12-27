package io.github.excusemi.pulsesquared.plugin.healthconnect

import io.github.excusemi.pulsesquared.plugin.api.PluginStorage
import java.time.LocalDate

/**
 * What was written for one watch: per record key the version, fingerprint and clientRecordId prefix. A record seen
 * again unchanged is not written; a changed one is written with the next version under the same clientRecordId, so
 * Health Connect replaces it instead of adding one. An entry from before the rename ("<version>:<fingerprint>", no
 * prefix) is a record under [HcRecords.OLD_ID_PREFIX]: it keeps that id.
 *
 * A day's heart rate pieces share one entry ([Pieces]); one entry each would fill the plugin's storage in two weeks.
 *
 * A version is the time of the write ([now], ms), always above the one before. Health Connect drops an update with a
 * lower version than it has, without an error, and it keeps the records of an app that was deleted: counted from 0, the
 * changes of an app installed again (an empty ledger) were lost until the count passed the old one. The first write of
 * a [Planned.bare] session has [BARE]: Health Connect may have it with its route or stages, from before the ledger. A
 * phone clock that was once far in the future leaves versions that later writes after a reinstall do not reach; left so.
 */
class WriteLedger(private val storage: PluginStorage, private val now: () -> Long = System::currentTimeMillis) {
    private data class Entry(val version: Long, val fingerprint: String, val prefix: String)

    /**
     * The heart rate pieces written of one local day: the highest version of any (0: none yet), and [CODE] characters per
     * piece ([NONE]: not written), after those of the day the ones after a journey in the same 10 minutes. [zone]: [DayZone].
     */
    private class Pieces(val version: Long, val codes: String, val zone: String) {
        fun code(piece: Int): String = codes.drop(piece * CODE).take(CODE).ifEmpty { NONE }
    }

    /** The records of [planned] that are new or changed, each with the version and id prefix to write. */
    fun pending(planned: List<Planned>): List<Pending> {
        val days = HashMap<LocalDate, Pieces?>()
        return planned.distinctBy { it.key }.mapNotNull { p ->
            if (p is PlannedHeartRate) {
                val day = days.getOrPut(p.begin.toLocalDate()) { pieces(p.begin.toLocalDate()) }
                return@mapNotNull if (day?.code(pieceOf(p))?.drop(1) == code(p).drop(1)) null else Pending(p, maxOf((day?.version ?: 0) + 1, now()))
            }
            val old = entry(p.key)
            val fp = p.fingerprint()
            when {
                old == null -> Pending(p, if (p.bare) BARE else now())
                old.fingerprint == fp -> null
                else -> Pending(p, maxOf(old.version + 1, now()), old.prefix)
            }
        }
    }

    /**
     * True when Health Connect may have samples of [p]'s 10 minutes that [p] has not: more were written, some the app did
     * not have itself, or other ones. False without an entry: only a ledger that is known to be the last can say that.
     */
    fun mayHaveMore(p: PlannedHeartRate): Boolean {
        val had = codeOf(p).takeIf { it != NONE } ?: return false
        return DIGITS.indexOf(had[0]) >= MORE || !continues(p)
    }

    /** True when [p] begins with the samples written last of its 10 minutes, or none were. */
    fun continues(p: PlannedHeartRate): Boolean {
        val had = codeOf(p).takeIf { it != NONE } ?: return true
        val size = DIGITS.indexOf(had[0]) % MORE
        return (size..if (size == MORE - 1) p.samples.size else size).any { it <= p.samples.size && bits(p.samples.take(it)) == had.drop(1) }
    }

    /** True when the heart rate of local day [day] was written, or looked up. */
    fun knows(day: LocalDate): Boolean = (pieces(day)?.version ?: 0) > 0

    private fun codeOf(p: PlannedHeartRate): String = pieces(p.begin.toLocalDate())?.code(pieceOf(p)) ?: NONE

    /** The time zones of local day [day]; null when it was not seen (or is forgotten). */
    fun zone(day: LocalDate): DayZone? = pieces(day)?.zone?.takeIf { it.isNotEmpty() }?.let(DayZone::parse)

    /** Keeps the time zones of days, written or not. */
    fun keep(zones: Map<LocalDate, DayZone>) {
        val out = zones.filter { (d, z) -> z != zone(d) }.map { (d, z) -> storageKey(piecesKey(d)) to pieces(d).let { "${it?.version ?: 0}:${it?.codes.orEmpty()}:$z" } }.toMap()
        if (out.isNotEmpty()) storage.putAll(out)
    }

    /**
     * Call after Health Connect took [written]: all of it in one write of the storage. The oldest entries leave when there would be more than [KEEP_KEYS].
     */
    fun commit(written: List<Pending>) {
        val out = LinkedHashMap<String, String?>()
        for (p in written) if (p.record !is PlannedHeartRate) out[storageKey(p.record.key)] = "${p.version}:${p.record.fingerprint()}:${p.idPrefix}"
        val byDay = written.filter { it.record is PlannedHeartRate }.groupBy { (it.record as PlannedHeartRate).begin.toLocalDate() }
        for ((day, list) in byDay) {
            val before = pieces(day)
            val new = list.associate { p -> (p.record as PlannedHeartRate).let { pieceOf(it) to code(it, sure = p.version >= 0) } }
            val count = maxOf((before?.codes?.length ?: 0) / CODE, (new.keys.maxOrNull() ?: -1) + 1)
            val codes = (0 until count).joinToString("") { new[it] ?: before?.code(it) ?: NONE }
            // The zone last: an offset has a ':' of its own.
            out[storageKey(piecesKey(day))] = "${maxOf(before?.version ?: 0, list.maxOf { it.version }, 1)}:$codes:${before?.zone.orEmpty()}"
        }
        if (out.isEmpty()) return
        makeRoom(out)
        storage.putAll(out)
    }

    /** Forgets all heart rate pieces: what Health Connect has of them is not known (any more). */
    fun forgetPieces() {
        val keys = storage.keys().filter { it.startsWith("$PREFIX${PIECES}_2F") }
        if (keys.isNotEmpty()) storage.putAll(keys.associateWith { null })
    }

    /** Adds to [out] the removal of the oldest entries over [KEEP_KEYS], never of the last [RECENT_DAYS]; those only the entry knows go last. */
    private fun makeRoom(out: MutableMap<String, String?>) {
        val after = storage.keys() + out.filterValues { it != null }.keys - out.filterValues { it == null }.keys
        if (after.size <= KEEP_KEYS) return
        val recent = LocalDate.ofEpochDay(now() / DAY_MS - RECENT_DAYS)
        // Each entry is read once here, not at every comparison of the sort.
        after.mapNotNull { k -> dayOf(k)?.second?.takeIf { it < recent }?.let { Triple(k, DAILY.matches(k) || entryAt(k)?.prefix == HcRecords.OLD_ID_PREFIX, it) } }
            .sortedWith(compareBy({ it.second }, { it.third }))
            .take(after.size - KEEP_KEYS).forEach { (k) -> out[k] = null }
    }

    /**
     * Forgets the entries of days before [before], so the storage does not grow with every hour and piece for ever. A
     * record read again after that is written again once under its own id, with a higher version ([now]): never twice in
     * Health Connect. Nights and workout sessions stay [SENT_YEARS] years (the app shows that they were sent), and
     * records under the old id prefix always, as only the entry knows their id. [also] as in [commit].
     */
    fun prune(before: LocalDate, also: Map<String, String?>) {
        val out = LinkedHashMap<String, String?>(also)
        for (k in storage.keys()) {
            val (kind, day) = dayOf(k) ?: continue
            if (kind == DAILY_KIND) continue
            val until = if (kind == "sleep" || kind == "exercise") before.minusYears(SENT_YEARS) else before
            if (day < until && (kind == PIECES || entryAt(k)?.prefix == HcRecords.ID_PREFIX)) out[k] = null
        }
        storage.putAll(out)
    }

    /** The kind and the day of a dated entry. */
    private fun dayOf(storageKey: String): Pair<String, LocalDate>? {
        val (kind, date, ms) = DATED.find(storageKey)?.destructured ?: return null
        return kind to if (date.isNotEmpty()) LocalDate.parse(date) else LocalDate.ofEpochDay(ms.toLong() / DAY_MS)
    }

    /** True when [key] was written before. */
    fun has(key: String): Boolean = entry(key) != null

    /** The clientRecordId prefix [key] was written under; [HcRecords.ID_PREFIX] for a key not written. */
    fun idPrefix(key: String): String = entry(key)?.prefix ?: HcRecords.ID_PREFIX

    /** Forgets [keys] (their records were deleted from Health Connect). */
    fun forget(keys: Collection<String>) {
        if (keys.isNotEmpty()) storage.putAll(keys.associate { storageKey(it) to null })
    }

    private fun pieces(day: LocalDate): Pieces? {
        val parts = (storage.get(storageKey(piecesKey(day))) ?: return null).split(':', limit = 3)
        return Pieces(parts[0].toLongOrNull() ?: return null, parts.getOrElse(1) { "" }, parts.getOrElse(2) { "" })
    }

    private fun entry(key: String): Entry? = entryAt(storageKey(key))

    private fun entryAt(storageKey: String): Entry? {
        val parts = (storage.get(storageKey) ?: return null).split(':')
        val version = parts[0].toLongOrNull() ?: return null
        return Entry(version, parts.getOrElse(1) { "" }, parts.getOrNull(2)?.takeIf { it.isNotBlank() } ?: HcRecords.OLD_ID_PREFIX)
    }

    companion object {
        const val PREFIX = "written."

        private const val PIECES = "hrp"
        private const val DAILY_KIND = "hr"
        private const val DAY_MS = 86_400_000L

        /** Below every version ever written (they began at 0). */
        private const val BARE = -1L

        /** The entries kept at most, under the 2000 keys plugin storage takes, and the last days that never leave for it. */
        const val KEEP_KEYS = 1800
        const val RECENT_DAYS = 14L

        /**
         * Characters per heart rate piece: how many samples the app had of it (under [MORE]; from [MORE] on: and Health
         * Connect has more than those), then 18 bits of their fingerprint. A day of 144 pieces is 600 characters.
         */
        private const val CODE = 4
        private const val MORE = 32
        private const val DIGITS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
        private const val NONE = "...."
        private val DAILY = Regex("written\\.hr_2F(\\d{4}-\\d{2}-\\d{2})")

        /** The entries of a day (its date) or of a workout (its id begins with its start in ms). */
        private val DATED = Regex("^written\\.(steps|spo2|rhr|resp|sleep|exercise|kcal|distance|$DAILY_KIND|$PIECES)_2F(?:(\\d{4}-\\d{2}-\\d{2})|(\\d{12,14})-)")
        private const val SENT_YEARS = 2L

        private fun piecesKey(day: LocalDate) = "$PIECES/$day"

        private fun pieceOf(p: PlannedHeartRate): Int = p.begin.hour * 6 + p.begin.minute / 10 + if (p.second) 144 else 0

        /** Not [sure]: written without a look, so Health Connect may have kept another one. */
        private fun code(p: PlannedHeartRate, sure: Boolean = true): String {
            val of = p.known.ifEmpty { p.samples }
            val size = minOf(of.size, MORE - 1) + if (p.known == p.samples && sure) 0 else MORE
            return DIGITS[size] + bits(of)
        }

        private fun bits(samples: List<BpmSample>): String {
            val bits = sha1(samples.toString()).take(5).toInt(16) shr 2
            return charArrayOf(DIGITS[bits shr 12 and 63], DIGITS[bits shr 6 and 63], DIGITS[bits and 63]).concatToString()
        }

        /**
         * The storage key of record [key] ("sleep/2026-11-28", "steps/2026-11-28T09:00"). Plugin storage takes only
         * A-Z, a-z, 0-9, '.', '_' and '-', so every other character and '_' itself become '_' and the two hex digits
         * of each of its UTF-8 bytes ("written.sleep_2F2026-11-28"): one storage key per record key. The record key
         * itself (part of the clientRecordId) stays as it is. A key with '/' or ':' was always refused by the storage,
         * so no entry under the plain key exists.
         */
        fun storageKey(key: String): String = buildString {
            append(PREFIX)
            for (b in key.toByteArray(Charsets.UTF_8)) {
                val c = (b.toInt() and 0xFF).toChar()
                if (c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c == '.' || c == '-') append(c) else append('_').append("%02X".format(c.code))
            }
        }
    }
}
