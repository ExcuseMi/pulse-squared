package io.github.excusemi.pulsesquared.plugins

import io.github.excusemi.pulsesquared.conditions.ConditionsSnapshot
import io.github.excusemi.pulsesquared.conditions.WhenStore
import io.github.excusemi.pulsesquared.providers.core.ProviderId
import io.github.excusemi.pulsesquared.providers.core.ProviderRegistry
import io.github.excusemi.pulsesquared.providers.core.SourceMessage
import io.github.excusemi.pulsesquared.providers.core.SourceRef
import io.github.excusemi.pulsesquared.providers.core.SourceStore
import io.github.excusemi.pulsesquared.providers.plugin.DeclaredSources
import io.github.excusemi.pulsesquared.providers.plugin.PluginRouteEnv
import io.github.excusemi.pulsesquared.providers.plugin.PluginSources
import io.github.excusemi.pulsesquared.providers.plugin.WatchSend
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.WatchStore
import io.mockk.every
import java.time.LocalDateTime

/**
 * The plugins' source route for a test hub ([PluginHub] mocked): an in-memory store, its own registry, the watch
 * connected as the hub says, every watch showing notifications, held messages sent again by [sender].
 */
class TestSources(
    val kv: KeyValueStore = Mem(),
    val registry: ProviderRegistry = ProviderRegistry(),
    var shows: (String) -> Boolean = { true },
    var connected: (String) -> Boolean = { true },
    var sender: (ProviderId) -> WatchSend? = { null },
    var watchList: List<String> = emptyList(),
    /** Sources never set up are on, as before the "off by default" update: these tests are about the route. */
    sourcesOn: Boolean = true,
) {
    val lines = mutableListOf<String>()
    val phone = mutableListOf<SourceMessage>()
    var clock: () -> Long = System::currentTimeMillis
    var snapshot: ConditionsSnapshot = ConditionsSnapshot(LocalDateTime.now(), asleep = false, driving = false, worn = true)

    val env = object : PluginRouteEnv {
        override fun now() = clock()
        override fun snapshot(watch: String) = snapshot
        override fun showsNotifications(watch: String) = shows(watch)
        override fun connected(watch: String) = this@TestSources.connected(watch)
        override fun sendPhone(watch: String, source: SourceRef, msg: SourceMessage): String? { phone += msg; return null }
        override fun sender(provider: ProviderId) = this@TestSources.sender(provider)
        override fun watches() = watchList
        override fun log(line: String) { lines += line }
    }
    val store = SourceStore(WatchStore(kv), allOnByDefault = sourcesOn)
    val rules = WhenStore(WatchStore(kv))
    val sources = PluginSources(store, rules, registry, env)
    val declared = DeclaredSources(kv)

    /** Stubs [hub]'s route with this one (every watch connected unless a test says otherwise). */
    fun install(hub: PluginHub): TestSources {
        every { hub.sources } returns sources
        every { hub.declaredSources } returns declared
        return this
    }

    class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys(): Set<String> = m.keys.toSet()
    }
}
