package io.github.excusemi.pulsesquared.backup

import io.github.excusemi.pulsesquared.events.EventRedaction
import java.net.URI

/**
 * Which stored keys Export data writes. A secret never leaves the phone: a key whose name says secret (a token, a
 * password), a URL that holds more than an address (a webhook path, a query, a user name), or a value that is a token
 * on its own. A key only this phone needs (an update in progress, the last background read) stays too. Pure.
 */
object ExportRules {
    /** Keys of this phone only: they mean nothing on another. */
    private val PHONE_ONLY = setOf(
        "update_status", "log_upload_on", "log_upload_device", "log_upload_cursor", "log_upload_status", "log_upload_triggered",
        "log_upload_after_read", "watch_data_on", "watch_data_cursor", "watch_data_status",
        // The Troubleshooting switches: each is turned on on this phone, after its dialog.
        "share_log_on", "share_data_on", "remote_help_enabled",
        "health_bg_last_ok_ms", "health_bg_last_fail_ms", "health_bg_last_line", "phone_notifications.recent",
        // The ids of the phone calendars shared with plugins mean nothing on another phone; the ICS links (names) do travel, their addresses are secrets.
        "plugin.jsruntime.calendar.phone.enabled",
    )

    /** State of the built-in sources: ntfy's ids taken per subscription, the health signals' sends per watch, Email's UIDs per folder. */
    private val PHONE_ONLY_PREFIXES = listOf("ntfy.state.", "health.signals.state.", "email.state.")

    /**
     * A JS plugin comes back off and not approved: an imported file never runs code with permissions by itself.
     * Its code is exported as written ([isJsCode]).
     */
    private val JS_STATE = Regex("""^plugin\.jsruntime\.[^.]+\.(on|approved)$""")
    private val JS_CODE = Regex("""^plugin\.jsruntime\.[^.]+\.files$""")

    private val URL = Regex("""(?i)^[a-z][a-z0-9+.\-]*://\S+$""")

    /** A whole value that is a token: a JSON web token, or 32 or more letters and digits with both. */
    private val TOKEN = Regex("""^(eyJ[A-Za-z0-9_\-]+\.[A-Za-z0-9_\-]+\.[A-Za-z0-9_\-]+|(?=[A-Za-z0-9_\-]*[0-9])(?=[A-Za-z0-9_\-]*[A-Za-z])[A-Za-z0-9_\-]{32,})$""")

    enum class Verdict { EXPORT, SECRET, LEFT_OUT }

    fun verdict(key: String, value: String): Verdict = when {
        // A source's state (what it gave, the messages it holds with their texts) stays on this phone.
        key in PHONE_ONLY || JS_STATE.matches(key) || io.github.excusemi.pulsesquared.providers.core.SourceStore.isState(key) ||
            PHONE_ONLY_PREFIXES.any { key.startsWith(it) } -> Verdict.LEFT_OUT
        isSecret(key, value) -> Verdict.SECRET
        else -> Verdict.EXPORT
    }

    fun isJsCode(key: String): Boolean = JS_CODE.matches(key)

    fun isSecret(key: String, value: String): Boolean {
        if (EventRedaction.isSecretName(key.substringBefore('@'))) return true
        val v = value.trim()
        if (URL.matches(v)) return urlHoldsMore(v)
        if (TOKEN.matches(v)) return true
        // A secret inside a longer value (a "Bearer ..." header, a URL with a key in a list); code is the person's own.
        return !isJsCode(key) && EventRedaction.text(v) != v
    }

    /** True for a URL with a user, a path past "/", a query or a fragment: such a URL is an id of its own. */
    private fun urlHoldsMore(v: String): Boolean {
        val u = runCatching { URI(v) }.getOrNull() ?: return true
        return u.rawUserInfo != null || (u.rawPath ?: "").trimEnd('/').isNotEmpty() || u.rawQuery != null || u.rawFragment != null
    }

    /** The settings Export data writes, and the names (never the values) of the secrets left out. */
    fun split(all: Map<String, String>): Pair<Map<String, String>, List<String>> {
        val out = LinkedHashMap<String, String>()
        val secrets = ArrayList<String>()
        for ((k, v) in all.toSortedMap()) when (verdict(k, v)) {
            Verdict.EXPORT -> out[k] = v
            Verdict.SECRET -> secrets += k
            Verdict.LEFT_OUT -> Unit
        }
        return out to secrets
    }

    /** "home_assistant_mqtt: ha.token" for a plugin's key; another key as it is. What the person enters again. */
    fun describe(key: String): String {
        val k = key.substringBefore('@')
        return if (k.startsWith("plugin.")) k.removePrefix("plugin.").let { "${it.substringBefore('.')}: ${it.substringAfter('.')}" } else k
    }
}
