package io.github.excusemi.pulsesquared.session

import android.content.Context
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * What each watch is to the app, per address:
 * - [Role.ALWAYS_CONNECTED]: kept connected, with every feature (notifications, wake-up buzz, automatic face, ...).
 * - [Role.SYNC_WHEN_NEARBY] ("Connects when the watch asks"): connects briefly when the watch asks (time, health read, waiting setting writes), then lets
 *   go ([io.github.excusemi.pulsesquared.sync.SyncVisits]); no notifications.
 * The watch's capability decides first: a watch that cannot hold a long connection
 * ([org.avmedia.gshockapi.WatchInfo.keepsConnection]: all but the H5600 family) always syncs, never held in a long
 * connection. A watch that can is always connected unless the person chose sync only. Any number of watches can have
 * either role, one watch at a time too. A watch whose model is not known (no stored name, no
 * model kept at an earlier connection, no link) is never taken for a visiting watch ([isSync]): its role is decided
 * once its link says its model.
 */
object WatchRoles {
    enum class Role(val stored: String) { ALWAYS_CONNECTED("always"), SYNC_WHEN_NEARBY("sync") }

    /** Why a watch has its role, for the log. */
    enum class Why { CAPABILITY, CHOICE, DEFAULT, UNKNOWN }

    private const val PREFIX = "WatchRole_"

    private val _stored = MutableStateFlow<Map<String, Role>>(emptyMap())

    /** The roles the person chose, by address (upper case). */
    val stored: StateFlow<Map<String, Role>> = _stored

    /** The stored name of a watch (its model decides what it can do); set at [load], tests set their own. */
    @Volatile var nameOf: (String) -> String? = { null }

    /** The addresses of every known watch (for [WatchLabel.named]); set at [load], tests set their own. */
    @Volatile var addresses: () -> Collection<String> = { emptyList() }

    /**
     * The model of a watch whose stored name is missing: its link's own while it has one, else the name kept at its
     * last connection ([io.github.excusemi.pulsesquared.watchvalues.ModelCaps]); set at [load], tests set their own.
     */
    @Volatile var modelOf: (String) -> String? = { null }

    /** Whether the watch named [name] can hold a long connection; tests set their own. */
    @Volatile var canKeep: (String) -> Boolean = { name -> runCatching { org.avmedia.gshockapi.WatchInfo.keepsConnection(name) }.getOrDefault(false) }

    /** Reads the chosen roles of every known watch, and where their names are. */
    fun load(context: Context) {
        val app = context.applicationContext
        nameOf = { address -> runCatching { LocalDataStorage.getDeviceName(app, address) ?: LocalDataStorage.getDeviceName(app, address.uppercase()) }.getOrNull() }
        addresses = { runCatching { LocalDataStorage.getDeviceAddresses(app) }.getOrDefault(emptyList()) }
        _stored.value = LocalDataStorage.getDeviceAddresses(context).mapNotNull { address ->
            val a = address.uppercase()
            Role.entries.firstOrNull { it.stored == LocalDataStorage.get(context, PREFIX + a) }?.let { a to it }
        }.toMap()
        modelOf = { address ->
            runCatching {
                io.github.excusemi.pulsesquared.data.repository.Watches.of(address)?.info?.name?.takeIf { it.isNotBlank() }
                    ?: io.github.excusemi.pulsesquared.watchvalues.ModelCaps.of(
                        io.github.excusemi.pulsesquared.watch.AppStores.watchStore(app), io.github.excusemi.pulsesquared.watch.WatchIds.of(address))["name"]
            }.getOrNull()?.takeIf { it.isNotBlank() }
        }
    }

    /** The model name of [address]: [name] (its stored name), else [modelOf]; null when none is known. */
    private fun model(address: String, name: String?): String? =
        name?.takeIf { it.isNotBlank() } ?: runCatching { modelOf(address) }.getOrNull()?.takeIf { it.isNotBlank() }

    /** Whether the role of [address] is known: its model is, or the person chose its role. */
    fun known(address: String, name: String? = nameOf(address)): Boolean =
        model(address, name) != null || address.uppercase() in _stored.value

    /** Whether [address]'s watch may be always connected (its model can hold a long connection). */
    fun canBeKept(address: String, name: String? = nameOf(address)): Boolean = model(address, name)?.let(canKeep) == true

    /**
     * The role of [address] and why. Pure apart from [nameOf], [modelOf] and [canKeep]. Without a known model the
     * person's choice stands; without either it is [Why.UNKNOWN] (shown as connecting when asked, never a visit).
     */
    fun decide(address: String, name: String? = nameOf(address)): Pair<Role, Why> {
        val choice = _stored.value[address.uppercase()]
        val model = model(address, name)
        return when {
            model == null -> choice?.let { it to Why.CHOICE } ?: (Role.SYNC_WHEN_NEARBY to Why.UNKNOWN)
            !canKeep(model) -> Role.SYNC_WHEN_NEARBY to Why.CAPABILITY
            else -> choice?.let { it to Why.CHOICE } ?: (Role.ALWAYS_CONNECTED to Why.DEFAULT)
        }
    }

    fun of(address: String): Role = decide(address).first

    /**
     * True for a watch that only visits, by its capability (and the person's choice) alone: one watch at a time too.
     * A watch whose role is not known yet ([Why.UNKNOWN]) is not: it is never handled as a visit, nor let go, before
     * its model is known.
     */
    fun isSync(address: String): Boolean =
        decide(address).let { (role, why) -> role == Role.SYNC_WHEN_NEARBY && why != Why.UNKNOWN }

    /** "always connected (its model can hold a long connection)", for the log line of a session's start. */
    fun describe(address: String, name: String? = nameOf(address)): String {
        val (role, why) = decide(address, name)
        return role.text() + when (why) {
            Why.CAPABILITY -> " (its model connects briefly and lets go)"
            Why.CHOICE -> " (chosen)"
            Why.DEFAULT -> " (its model can stay connected)"
            Why.UNKNOWN -> " (its model is not known yet)"
        }
    }

    /** The person's choice for a watch that can do both; a watch that cannot keep a connection keeps syncing. */
    suspend fun set(context: Context, address: String, role: Role) {
        val a = address.uppercase()
        val before = of(a)
        _stored.value = _stored.value + (a to role)
        LocalDataStorage.putAndWait(context, PREFIX + a, role.stored)
        if (before != of(a)) AppLog.log(LogSource.App, "Watch role: ${WatchLabel.of(a)} ${describe(a)} (was ${before.text()})")
    }

    suspend fun forget(context: Context, address: String) {
        val a = address.uppercase()
        _stored.value = _stored.value - a
        LocalDataStorage.deleteAsync(context, PREFIX + a)
    }

    private fun Role.text() = if (this == Role.ALWAYS_CONNECTED) "always connected" else "connects when the watch asks"

    internal fun resetForTest(vararg roles: Pair<String, Role>) {
        _stored.value = roles.associate { it.first.uppercase() to it.second }
        nameOf = { null }
        addresses = { emptyList() }
        modelOf = { null }
        canKeep = { name -> runCatching { org.avmedia.gshockapi.WatchInfo.keepsConnection(name) }.getOrDefault(false) }
    }
}
