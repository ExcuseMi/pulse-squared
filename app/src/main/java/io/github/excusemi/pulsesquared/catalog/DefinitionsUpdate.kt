package io.github.excusemi.pulsesquared.catalog

import com.google.gson.JsonParser
import io.github.excusemi.pulsesquared.plugin.jsruntime.Channels
import io.github.excusemi.pulsesquared.plugin.jsruntime.Fetch

/** What one check of the definitions channel found. */
sealed interface DefinitionsCheck {
    /** A newer valid set: [text] replaces the official file. */
    data class Taken(val version: Int, val text: String) : DefinitionsCheck
    data class UpToDate(val version: Int) : DefinitionsCheck
    /** The channel answered with something not taken; the set in use stays. */
    data class Refused(val reason: String) : DefinitionsCheck
    /** The channel could not be reached (no network, server down); the set in use stays. */
    data class Unreachable(val reason: String) : DefinitionsCheck
}

/**
 * The official watch definitions channel, signed like the plugin channel ([Channels.verify], the same key):
 * `index.json` (`{"kind": "watch-definitions", "version": n, "url": file, "sha256": hex}`), `index.json.sig` and
 * the families file it names. Taken only with a good signature, the sha256 the index names, a version above the set
 * in use and no [FamilyProfiles.refusal]. Written by tools/plugin-channel/publish.py --definitions.
 */
class DefinitionsUpdate(
    private val fetch: Fetch,
    private val url: String = URL,
    private val key: String = Channels.OFFICIAL_KEY,
) {
    /** One check against [builtIn] and the official set in use ([current], null when there is none). */
    fun check(builtIn: String, current: String?): DefinitionsCheck {
        val inUse = listOfNotNull(builtIn, current).maxOf { FamilyProfiles.version(it) }
        val index = fetch.get(url, MAX_INDEX) ?: return DefinitionsCheck.Unreachable("the channel cannot be reached")
        val sig = fetch.get("$url.sig", 4096)?.decodeToString() ?: return DefinitionsCheck.Refused("the index is not signed")
        if (!Channels.verify(index, sig, key)) return DefinitionsCheck.Refused("the index's signature is not the official key's")
        val (version, file, sha) = runCatching {
            val o = JsonParser.parseString(index.decodeToString()).asJsonObject
            require(o.get("kind")?.asString == KIND) { "not a watch definitions index" }
            Triple(o.get("version").asInt, o.get("url").asString, o.get("sha256").asString.lowercase())
        }.getOrElse { return DefinitionsCheck.Refused("the index cannot be read (${it.message ?: it.javaClass.simpleName})") }
        if (version == inUse) return DefinitionsCheck.UpToDate(version)
        if (version < inUse) return DefinitionsCheck.Refused("version $version is older than $inUse in use")
        val data = fetch.get(Channels.resolve(url, file), MAX_FILE) ?: return DefinitionsCheck.Unreachable("the set cannot be fetched")
        if (Channels.sha256(data) != sha) return DefinitionsCheck.Refused("the set is not the one the signed index names")
        val text = data.decodeToString()
        FamilyProfiles.refusal(text, version, builtIn, current)?.let { return DefinitionsCheck.Refused(it) }
        return DefinitionsCheck.Taken(version, text)
    }

    companion object {
        /**
         * The public channel: a folder of the app's repository on GitHub, read raw (channel/definitions/ on main:
         * index.json, index.json.sig and the families file; publish.py --definitions --github writes it there to be
         * committed). The build's own is Flavor.definitionsUrl.
         */
        const val URL = "https://raw.githubusercontent.com/ExcuseMi/pulse-squared/main/channel/definitions/index.json"
        const val KIND = "watch-definitions"
        const val MAX_INDEX = 16 * 1024
        const val MAX_FILE = 512 * 1024
    }
}
