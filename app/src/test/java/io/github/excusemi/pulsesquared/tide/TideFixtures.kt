package io.github.excusemi.pulsesquared.tide

import io.github.excusemi.pulsesquared.watch.KeyValueStore

/** Recorded Open-Meteo answers for public places (Biarritz on the coast, Madrid inland), in src/test/resources/tide. */
object TideFixtures {
    fun text(name: String): String = requireNotNull(TideFixtures::class.java.getResource("/tide/$name")) { "missing fixture $name" }.readText()

    val BIARRITZ = Place("Biarritz, New Aquitaine, France", 43.48, -1.56)
    val MADRID = Place("Madrid, Madrid, Spain", 40.42, -3.70)

    /** The time of the stored answers (10:45 at the sea point, UTC+1). */
    const val NOW_SEC = 1795599900L
}

class MemStore : KeyValueStore {
    val map = mutableMapOf<String, String>()
    override fun get(key: String) = map[key]
    override fun put(key: String, value: String) { map[key] = value }
    override fun delete(key: String) { map.remove(key) }
    override fun keys() = map.keys.toSet()
}
