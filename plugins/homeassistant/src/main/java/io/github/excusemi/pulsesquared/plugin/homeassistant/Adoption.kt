package io.github.excusemi.pulsesquared.plugin.homeassistant

/**
 * Finding a watch's Home Assistant device again after the app lost its storage (a reinstall): the retained discovery
 * configs the broker still holds name each device this plugin published, its node and the prefix of its ids. A watch
 * without kept ids ([HaIds]) takes over the one device of its model, so Home Assistant keeps the device and every
 * entity id. Only configs with this plugin's markers count; nothing found here is ever emptied unless adopted.
 */
object Adoption {
    /** One device this plugin published: its ids, its name and model as Home Assistant shows them, its config topics. */
    data class Candidate(val ids: HaIds.Ids, val name: String, val model: String, val entities: Int, val topics: Set<String>)

    /** One retained config of this plugin, as much as the choice needs. */
    data class Entry(val topic: String, val ids: HaIds.Ids, val name: String, val model: String, val entity: Boolean)

    /** Every config topic under [discoveryPrefix]: `<prefix>/<component>/<node>/<object>/config`. */
    fun filter(discoveryPrefix: String) = "$discoveryPrefix/+/+/+/config"

    /** [payload] of [topic] when it is one of this plugin's discovery configs; else null. */
    fun entry(discoveryPrefix: String, topic: String, payload: String): Entry? {
        val parts = topic.removePrefix("$discoveryPrefix/").split('/')
        if (!topic.startsWith("$discoveryPrefix/") || parts.size != 4 || parts[3] != "config") return null
        val node = parts[1]
        // A cheap look first: the broker may hold thousands of configs of other integrations.
        if (payload.length > MAX_PAYLOAD || ExternalIds.PREFIXES.none { "\"${it}_$node\"" in payload }) return null
        val m = JsonReader.obj(payload) ?: return null
        val origin = (m["origin"] as? Map<*, *>)?.get("name") as? String
        if (origin != null && origin !in ORIGINS) return null
        val device = m["device"] as? Map<*, *> ?: return null
        if (device["manufacturer"] != MANUFACTURER) return null
        val id = (device["identifiers"] as? List<*>)?.singleOrNull() as? String ?: return null
        val prefix = ExternalIds.PREFIXES.firstOrNull { id == "${it}_$node" } ?: return null
        val unique = m["unique_id"] as? String
        if (unique != null && !unique.startsWith(id + "_")) return null
        return Entry(topic, HaIds.Ids(prefix, node), device["name"] as? String ?: "", device["model"] as? String ?: "", unique != null)
    }

    /**
     * The devices of [entries] that may be the watch [name] of [model]: same model (or the same device name), and no
     * node in [taken] (a node another watch of this install has).
     */
    fun candidates(entries: Collection<Entry>, name: String, model: String, taken: Set<String>): List<Candidate> =
        entries.groupBy { it.ids }.filterKeys { it.node !in taken }.map { (ids, es) ->
            val first = es.first()
            Candidate(ids, first.name, first.model, es.count { it.entity }, es.map { it.topic }.toSet())
        }.filter { it.model.equals(model, ignoreCase = true) || (name.isNotBlank() && it.name == name) }
            .sortedWith(compareByDescending<Candidate> { it.entities }.thenBy { it.ids.node })

    /** Kept while scanning: more than any home has of this plugin's configs, little memory. */
    const val MAX_ENTRIES = 5_000
    private const val MAX_PAYLOAD = 16_384
    private const val MANUFACTURER = "CASIO"

    /** The origin names this plugin published under, the name it has now included; the old ones read only. */
    val ORIGINS = setOf(Discovery.ORIGIN_NAME, "Squarewave Home Assistant plugin", "Smart Sync Home Assistant plugin")
}
