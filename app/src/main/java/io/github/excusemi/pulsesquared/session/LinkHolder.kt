package io.github.excusemi.pulsesquared.session

import android.os.Build
import androidx.annotation.StringRes
import io.github.excusemi.pulsesquared.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/** Whether Android's companion device presence can keep the app running for a watch. */
sealed interface CompanionPresence {
    data object Available : CompanionPresence
    data class Unavailable(val why: Why) : CompanionPresence

    enum class Why { OLD_ANDROID, NOT_ASSOCIATED, OBSERVING_FAILED }
}

/** What keeps the process (and so the watch link) alive. */
enum class LinkHolder {
    /** A foreground service with its notification. */
    FOREGROUND_SERVICE,
    /** The companion device service Android binds while the watch is present: no notification. */
    COMPANION_BINDING,
}

/**
 * Who holds the link of a connected watch: the "Connection notification" setting and the watch's companion presence.
 * Off (the default) with presence: the bound companion service holds it and no foreground service runs. On, or no
 * presence (old Android, a watch not associated, observing refused): the foreground service with its notification.
 */
object LinkHolders {
    fun holder(notificationOn: Boolean, presence: CompanionPresence): LinkHolder =
        if (notificationOn || presence is CompanionPresence.Unavailable) LinkHolder.FOREGROUND_SERVICE
        else LinkHolder.COMPANION_BINDING

    private val _presence = MutableStateFlow<Map<String, CompanionPresence>>(emptyMap())

    /** Per watch address (upper case), as the last association sync found it. */
    val presence: StateFlow<Map<String, CompanionPresence>> = _presence

    fun record(address: String, presence: CompanionPresence) {
        _presence.update { it + (address.uppercase() to presence) }
    }

    /** A watch the sync has not seen: only an old Android is known to lack presence; else not associated. */
    fun presenceOf(address: String?, sdk: Int = Build.VERSION.SDK_INT): CompanionPresence =
        address?.let { _presence.value[it.uppercase()] }
            ?: CompanionPresence.Unavailable(
                if (sdk < Build.VERSION_CODES.S) CompanionPresence.Why.OLD_ANDROID else CompanionPresence.Why.NOT_ASSOCIATED
            )

    private fun missing(presences: Collection<CompanionPresence>, sdk: Int): CompanionPresence.Unavailable? =
        presences.filterIsInstance<CompanionPresence.Unavailable>().firstOrNull()
            ?: CompanionPresence.Unavailable(CompanionPresence.Why.OLD_ANDROID).takeIf { sdk < Build.VERSION_CODES.S }

    /** Whether the notification shows while a watch is connected: on, or a watch without presence. */
    fun shownWhileConnected(notificationOn: Boolean, presences: Collection<CompanionPresence>, sdk: Int = Build.VERSION.SDK_INT) =
        notificationOn || missing(presences, sdk) != null

    /** The setting's note (a string resource): what happens now and, without presence, why the notification stays. */
    @StringRes
    fun settingReason(notificationOn: Boolean, presences: Collection<CompanionPresence>, sdk: Int = Build.VERSION.SDK_INT): Int {
        val missing = missing(presences, sdk)
        if (missing != null) return when (missing.why) {
            CompanionPresence.Why.OLD_ANDROID -> R.string.conn_reason_old_android
            CompanionPresence.Why.NOT_ASSOCIATED -> R.string.conn_reason_not_associated
            CompanionPresence.Why.OBSERVING_FAILED -> R.string.conn_reason_observing_failed
        }
        return if (notificationOn) R.string.conn_reason_on else R.string.conn_reason_off
    }

    internal fun resetForTest() {
        _presence.value = emptyMap()
    }
}
