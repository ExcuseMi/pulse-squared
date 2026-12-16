package io.github.excusemi.pulsesquared.plugins

import io.github.excusemi.pulsesquared.watch.KeyValueStore

/** An in-memory key-value store for tests. */
class TestMem : KeyValueStore {
    val m = HashMap<String, String>()
    override fun get(key: String) = m[key]
    override fun put(key: String, value: String) { m[key] = value }
    override fun delete(key: String) { m.remove(key) }
    override fun keys(): Set<String> = m.keys.toSet()
}
