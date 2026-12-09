package io.github.excusemi.pulsesquared.watchface

import android.content.Context
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsRuntimePlugin
import io.github.excusemi.pulsesquared.plugin.jsruntime.SettingPin
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import java.time.ZonedDateTime
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The watch face pinned by the person: while pinned, plugins do not change the face or its item. Kept on the phone
 * until a time, or until unpinned ([FOREVER]). Nothing to undo when it ends: the plugins set the face again at their
 * next change.
 */
object FacePin {
    /** The settings the pin holds. */
    val KEYS = setOf("watch_face", "custom_slot")

    const val FOREVER = Long.MAX_VALUE
    private const val KEY = "face.pinned_until"

    private val _until = MutableStateFlow<Long?>(null)
    /** Until when (epoch ms, [FOREVER]) the face is pinned; null: not pinned. Ended pins read as null. */
    val until: StateFlow<Long?> = _until.asStateFlow()

    private fun kv(context: Context): KeyValueStore = AppStores.LocalKeyValueStore(context.applicationContext)

    /** Whether a pin kept as [until] holds at [now]. */
    fun holds(until: Long?, now: Long): Boolean = until != null && until > now

    /** At the app's start: the kept pin, and the runtime asks here before a plugin sets one of [KEYS]. */
    fun install(context: Context) {
        val app = context.applicationContext
        _until.value = kv(app).get(KEY)?.toLongOrNull()?.takeIf { holds(it, System.currentTimeMillis()) }
        JsRuntimePlugin.settingPin = SettingPin { key -> key in KEYS && holds(_until.value, System.currentTimeMillis()) }
    }

    fun pin(context: Context, until: Long) {
        kv(context).put(KEY, until.toString())
        _until.value = until
    }

    fun unpin(context: Context) {
        kv(context).delete(KEY)
        _until.value = null
    }

    /** The choices: an hour, three hours, the rest of today, until unpinned. */
    enum class For { HOUR, THREE_HOURS, TODAY, UNPINNED }

    /** When a pin of [f] from [now] ends (epoch ms). */
    fun end(f: For, now: ZonedDateTime): Long = when (f) {
        For.HOUR -> now.plusHours(1).toInstant().toEpochMilli()
        For.THREE_HOURS -> now.plusHours(3).toInstant().toEpochMilli()
        For.TODAY -> now.toLocalDate().plusDays(1).atStartOfDay(now.zone).toInstant().toEpochMilli()
        For.UNPINNED -> FOREVER
    }
}
