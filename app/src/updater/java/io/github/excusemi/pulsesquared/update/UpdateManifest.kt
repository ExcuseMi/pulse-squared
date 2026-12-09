package io.github.excusemi.pulsesquared.update

import com.google.gson.JsonObject
import com.google.gson.JsonParser

/** One build on the update channel, as its update.json describes it. */
data class UpdateInfo(val versionCode: Int, val versionName: String, val url: String, val sha256: String, val notes: String)

/** Reads update.json: {versionCode, versionName, url, sha256, notes}. Anything missing or malformed gives null. */
object UpdateManifest {
    private val SHA256 = Regex("^[0-9a-f]{64}$")
    private const val MAX_TEXT = 300

    fun parse(json: String?): UpdateInfo? {
        if (json.isNullOrBlank()) return null
        val o: JsonObject = runCatching { JsonParser.parseString(json).asJsonObject }.getOrNull() ?: return null
        fun text(name: String): String? = runCatching { o.get(name)?.takeIf { it.isJsonPrimitive }?.asString }.getOrNull()
        val code = runCatching { o.get("versionCode")?.asInt }.getOrNull() ?: return null
        val url = text("url") ?: return null
        val sha = text("sha256")?.trim()?.lowercase() ?: return null
        if (code <= 0 || !url.startsWith("https://") || !SHA256.matches(sha)) return null
        return UpdateInfo(code, (text("versionName") ?: code.toString()).take(MAX_TEXT), url, sha, (text("notes") ?: "").take(MAX_TEXT))
    }

    /** Only a higher versionCode is an update: the same build or an older one never is. */
    fun isUpdate(info: UpdateInfo, installedVersionCode: Int): Boolean = info.versionCode > installedVersionCode
}
