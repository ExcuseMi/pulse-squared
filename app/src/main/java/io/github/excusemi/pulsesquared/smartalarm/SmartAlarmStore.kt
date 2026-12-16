package io.github.excusemi.pulsesquared.smartalarm

import io.github.excusemi.pulsesquared.watch.WatchStore
import io.github.excusemi.pulsesquared.wakeup.Held
import io.github.excusemi.pulsesquared.wakeup.SlotValue
import io.github.excusemi.pulsesquared.wakeup.SmartValue

/**
 * What the app knows of one watch's alarms while wake-up alarms set them: the smart alarm, the backup slot (its index
 * on the watch), and whether the last write failed. [handled]: the backup slot was claimed.
 */
data class WatchAlarmState(
    val smart: Held<SmartValue> = Held(),
    val slot: Int? = null,
    val backup: Held<SlotValue> = Held(),
    val failed: Boolean = false,
    /** When the app last read the smart alarm (ms); null: not known. */
    val seenAt: Long? = null,
    /** When the app last read the watch's wake-up alarms and compared them with the plan (ms); null: not known. */
    val checkedAt: Long? = null,
)

/** The per-watch store (Export data carries it): the watch alarms' state. */
class SmartAlarmStore(private val watches: WatchStore) {
    fun load(watch: String): WatchAlarmState = WatchAlarmState(
        heldOf(watches.get(watch, SYNC_SMART)?.value, ::smartOf),
        watches.get(watch, SYNC_SLOT)?.value?.toIntOrNull(),
        heldOf(watches.get(watch, SYNC_BACKUP)?.value, ::slotOf),
        watches.get(watch, SYNC_FAILED)?.value == "1",
        watches.get(watch, SYNC_SEEN)?.value?.toLongOrNull(),
        watches.get(watch, SYNC_CHECKED)?.value?.toLongOrNull(),
    )

    fun save(watch: String, s: WatchAlarmState) = watches.putAll(
        watch, mapOf(
            SYNC_SMART to heldText(s.smart) { "${if (it.on) 1 else 0},${it.minutes},${it.window}" },
            SYNC_SLOT to s.slot?.toString(),
            SYNC_BACKUP to heldText(s.backup) { "${if (it.on) 1 else 0},${it.minutes}" },
            SYNC_FAILED to if (s.failed) "1" else null,
            SYNC_SEEN to s.seenAt?.toString(),
            SYNC_CHECKED to s.checkedAt?.toString(),
        ),
    )

    companion object {
        const val SYNC_SMART = "wake_watch.smart"
        const val SYNC_SLOT = "wake_watch.slot"
        const val SYNC_BACKUP = "wake_watch.backup"
        const val SYNC_FAILED = "wake_watch.failed"
        const val SYNC_SEEN = "wake_watch.seen"
        const val SYNC_CHECKED = "wake_watch.checked"

        private fun smartOf(t: String): SmartValue? = t.split(',').takeIf { it.size == 3 }?.let { p ->
            val m = p[1].toIntOrNull() ?: return null
            SmartValue(p[0] == "1", m, p[2].toIntOrNull() ?: 30)
        }

        private fun slotOf(t: String): SlotValue? = t.split(',').takeIf { it.size == 2 }?.let { p -> p[1].toIntOrNull()?.let { SlotValue(p[0] == "1", it) } }

        /** "known|respect|attempted", each "-" when none. */
        fun <T> heldText(h: Held<T>, enc: (T) -> String): String? =
            if (h.known == null && h.respect == null && h.attempted == null) null
            else listOf(h.known, h.respect, h.attempted).joinToString("|") { it?.let(enc) ?: "-" }

        fun <T> heldOf(text: String?, dec: (String) -> T?): Held<T> {
            val p = text?.split('|')?.takeIf { it.size == 3 } ?: return Held()
            fun v(s: String) = if (s == "-") null else dec(s)
            return Held(v(p[0]), v(p[1]), v(p[2]))
        }
    }
}
