package io.github.excusemi.pulsesquared.plugin.homeassistant

import io.github.excusemi.pulsesquared.plugin.api.PairedWatch
import io.github.excusemi.pulsesquared.plugin.api.PluginStrings
import io.github.excusemi.pulsesquared.plugin.api.SettingInfo
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import kotlin.coroutines.cancellation.CancellationException

/**
 * What a dashboard action did, for the settings screen: a text key of [HaTexts] with its arguments. [failure]: Home
 * Assistant could not be asked or refused (the plugin's status shows it), not a dashboard left alone on purpose.
 */
data class DashboardResult(
    val ok: Boolean,
    val key: String,
    val args: Map<String, Any?> = emptyMap(),
    val yaml: String = "",
    val failure: Boolean = false,
) {
    /** In English, for the log. */
    val message: String get() = PluginStrings(HaTexts.TABLE, listOf("en")).t(key, args)
}

/** What the dashboard of a watch is made from: the entities it may show and the texts' language for a new one. */
data class DashboardInput(
    val watch: PairedWatch,
    val catalog: List<SettingInfo>,
    val stepGoal: Int?,
    /** "Share health data with Home Assistant". */
    val health: Boolean,
    /** Value keys of measurements the watch's family does not have ([Entities.unsupportedKeys]). */
    val unsupported: Set<String>,
    /** The app's language now; a dashboard keeps the one it was made in. */
    val lang: String,
)

/**
 * Creates, updates and removes the dashboard of one watch over Home Assistant's websocket API (an administrator's
 * token), only ever a dashboard this plugin made ([Dashboard.isOurs]) and only while nobody else changed it: each save
 * stores the config's fingerprint ([Dashboard.hash]); a config with another one, or a "Take over", stops all updates.
 * Also writes the same dashboard as YAML, which needs no administrator.
 */
class DashboardSync(
    private val channel: () -> HaChannel?,
    private val store: DashboardStore,
    /** Each watch's Home Assistant ids. */
    private val ids: (WatchId) -> HaIds.Ids = HaIds::fresh,
) {
    /** "Create dashboard": makes it, or brings the plugin's own one up to date; twice is the same as once. */
    suspend fun create(input: DashboardInput): DashboardResult = guarded { write(input, creating = true) }

    /** After the entities may have changed: the dashboard the plugin keeps, only while it does; null when it keeps none. */
    suspend fun update(input: DashboardInput): DashboardResult? =
        if (store.get(input.watch.id)?.state != DashboardStore.State.MANAGED) null else guarded { write(input, creating = false) }

    /** "Take over": the dashboard is the person's from now on; the plugin never changes or removes it by itself. */
    fun takeOver(watch: WatchId): DashboardResult {
        val e = store.get(watch) ?: return DashboardResult(true, "dash_r_none")
        store.put(watch, e.copy(state = DashboardStore.State.TAKEN_OVER))
        return DashboardResult(true, "dash_r_taken")
    }

    /**
     * Removes the dashboard of [watch] when this plugin made it. [asked]: the person pressed "Remove dashboard" (also
     * one taken over or edited, it still carries the plugin's marker); otherwise (the watch was removed) only one the
     * plugin still keeps unchanged.
     */
    suspend fun remove(watch: WatchId, asked: Boolean): DashboardResult = guarded {
        val ch = channel()?.takeIf { it.ready } ?: return@guarded notConnected()
        val list = ch.call(mapOf("type" to "lovelace/dashboards/list"))
        if (!list.success) return@guarded fail(list)
        // At its address, or still at the one of the version before the rename.
        val dashboards = objects(list.result)
        val path = listOf(Dashboard.urlPath(watch), Dashboard.oldUrlPath(watch)).firstOrNull { p -> dashboards.any { it["url_path"] == p } }
            ?: Dashboard.urlPath(watch)
        val present = dashboards.firstOrNull { it["url_path"] == path }
        if (present == null) {
            store.delete(watch)
            return@guarded DashboardResult(true, "dash_r_none")
        }
        val old = ch.call(mapOf("type" to "lovelace/config", "url_path" to path)).takeIf { it.success }?.result
        if (!Dashboard.isOurs(old, watch)) {
            store.delete(watch)
            return@guarded DashboardResult(true, "dash_r_foreign", mapOf("path" to path))
        }
        val e = store.get(watch)
        if (!asked && (e?.state != DashboardStore.State.MANAGED || e.hash != Dashboard.hash(old))) {
            store.delete(watch)
            return@guarded DashboardResult(true, "dash_r_kept")
        }
        val gone = ch.call(mapOf("type" to "lovelace/dashboards/delete", "dashboard_id" to present["id"]))
        if (!gone.success) return@guarded fail(gone)
        store.delete(watch)
        DashboardResult(true, "dash_r_removed")
    }

    /** The dashboard as YAML, from the entities Home Assistant has now (any token can read the states). */
    suspend fun yaml(input: DashboardInput): DashboardResult = guarded {
        val ch = channel()?.takeIf { it.ready } ?: return@guarded notConnected()
        val states = ch.call(mapOf("type" to "get_states"))
        if (!states.success) return@guarded fail(states)
        val have = objects(states.result).mapNotNull { it["entity_id"] as? String }.toSet()
        val allowed = Dashboard.allowed(input.watch, input.catalog, input.health, input.unsupported)
        val found = Dashboard.predictedEntities(input.watch, input.catalog).filter { (obj, entity) -> obj in allowed && entity in have }
        if (found.isEmpty()) return@guarded DashboardResult(false, "dash_r_no_entities")
        val lang = store.get(input.watch.id)?.lang ?: input.lang
        DashboardResult(true, "dash_r_copied", yaml = Yaml.dump(Dashboard.build(input.watch.id, input.watch.name, found, input.stepGoal, lang)))
    }

    private suspend fun write(input: DashboardInput, creating: Boolean): DashboardResult {
        val watch = input.watch
        val entry = store.get(watch.id)
        if (entry?.state == DashboardStore.State.TAKEN_OVER) return DashboardResult(true, "dash_r_taken")
        val ch = channel()?.takeIf { it.ready } ?: return notConnected()
        val reg = ch.call(mapOf("type" to "config/entity_registry/list"))
        if (!reg.success) return fail(reg)
        val allowed = Dashboard.allowed(watch, input.catalog, input.health, input.unsupported)
        val found = registered(reg.result, watch.id).filterKeys { it in allowed }
        if (found.isEmpty()) return DashboardResult(false, "dash_r_no_entities")
        val lang = entry?.lang ?: input.lang
        val config = Dashboard.build(watch.id, watch.name, found, input.stepGoal, lang)
        val hash = Dashboard.hash(config)
        val path = Dashboard.urlPath(watch.id)
        val list = ch.call(mapOf("type" to "lovelace/dashboards/list"))
        if (!list.success) return fail(list)
        val present = objects(list.result).firstOrNull { it["url_path"] == path }
        // The one the plugin keeps at the address of the version before the rename moves: removed, made anew here.
        val moved = if (present != null) false else moveOld(ch, objects(list.result), watch.id, entry)
            ?: return fail(HaReply(false, error = "the old dashboard could not be removed"))
        val key = if (present != null) {
            val old = ch.call(mapOf("type" to "lovelace/config", "url_path" to path)).takeIf { it.success }?.result
            if (!Dashboard.isOurs(old, watch.id)) {
                if (entry != null) store.put(watch.id, entry.copy(state = DashboardStore.State.TAKEN_OVER))
                return DashboardResult(false, "dash_r_foreign", mapOf("path" to path))
            }
            // Not the config the plugin saved last (edited in Home Assistant, or no fingerprint kept): the person's now.
            if (entry?.hash == null || Dashboard.hash(old) != entry.hash) {
                store.put(watch.id, DashboardStore.Entry(DashboardStore.State.TAKEN_OVER, entry?.hash, lang))
                return DashboardResult(true, "dash_r_edited")
            }
            if (hash == entry.hash) return DashboardResult(true, "dash_r_up_to_date")
            "dash_r_updated"
        } else {
            if (!creating && !moved) {
                // Deleted in Home Assistant: the person did not want it any more.
                store.delete(watch.id)
                return DashboardResult(true, "dash_r_gone")
            }
            val made = ch.call(
                mapOf(
                    "type" to "lovelace/dashboards/create", "url_path" to path, "title" to watch.name, "icon" to "mdi:watch",
                    "show_in_sidebar" to true, "require_admin" to false,
                ),
            )
            if (!made.success) return fail(made)
            "dash_r_created"
        }
        val saved = ch.call(mapOf("type" to "lovelace/config/save", "url_path" to path, "config" to config))
        if (!saved.success) return fail(saved)
        store.put(watch.id, DashboardStore.Entry(DashboardStore.State.MANAGED, hash, lang))
        return DashboardResult(true, key)
    }

    /**
     * Removes the dashboard at [watch]'s old address ([Dashboard.oldUrlPath]) when the plugin keeps it unchanged
     * ([entry] managed, its fingerprint): true then, so the caller makes it at the new address. False when there is
     * none or it is the person's (edited or taken over: it stays where it is); null when Home Assistant refused.
     */
    private suspend fun moveOld(ch: HaChannel, dashboards: List<Map<*, *>>, watch: WatchId, entry: DashboardStore.Entry?): Boolean? {
        if (entry?.state != DashboardStore.State.MANAGED || entry.hash == null) return false
        val oldPath = Dashboard.oldUrlPath(watch)
        val old = dashboards.firstOrNull { it["url_path"] == oldPath } ?: return false
        val config = ch.call(mapOf("type" to "lovelace/config", "url_path" to oldPath)).takeIf { it.success }?.result
        if (!Dashboard.isOurs(config, watch) || Dashboard.hash(config) != entry.hash) return false
        return if (ch.call(mapOf("type" to "lovelace/dashboards/delete", "dashboard_id" to old["id"])).success) true else null
    }

    /** Any failure on the way (a socket gone mid-call, an answer of another shape) is a clean result, never a crash. */
    private inline fun guarded(block: () -> DashboardResult): DashboardResult = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        DashboardResult(false, "dash_r_error", mapOf("error" to (e.message ?: e.javaClass.simpleName)), failure = true)
    }

    /** Object id to entity id of the plugin's enabled entities of [watch] in the entity registry. */
    private fun registered(result: Any?, watch: WatchId): Map<String, String> {
        val prefix = ids(watch).let { "${it.prefix}_${it.node}_" }
        val out = LinkedHashMap<String, String>()
        for (e in objects(result)) {
            if (e["platform"] != "mqtt" || e["disabled_by"] != null) continue
            val unique = e["unique_id"] as? String ?: continue
            val entity = e["entity_id"] as? String ?: continue
            if (unique.startsWith(prefix)) out[unique.removePrefix(prefix)] = entity
        }
        return out
    }

    private fun objects(result: Any?): List<Map<*, *>> = (result as? List<*>).orEmpty().filterIsInstance<Map<*, *>>()

    private fun notConnected() = DashboardResult(false, NOT_CONNECTED, failure = true)

    private fun fail(r: HaReply) =
        if (r.code == "unauthorized") DashboardResult(false, NO_ADMIN, failure = true)
        else DashboardResult(false, "dash_r_ha_said", mapOf("error" to (r.error ?: r.code ?: "error")), failure = true)

    companion object {
        const val NOT_CONNECTED = "dash_r_not_connected"
        const val NO_ADMIN = "dash_r_no_admin"
    }
}
