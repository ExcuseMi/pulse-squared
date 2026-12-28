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
        "update_status", "log_upload_device", "log_upload_cursor", "log_upload_seq", "log_upload_status", "log_upload_triggered",
        "log_upload_after_read", "watch_data_cursor", "watch_data_status",
        "health_bg_last_ok_ms", "health_bg_last_fail_ms", "health_bg_last_line", "phone_notifications.recent",
        // The ids of the phone calendars shared with plugins mean nothing on another phone; the ICS links (names) do travel, their addresses are secrets.
        "plugin.jsruntime.calendar.phone.enabled",
        // The Troubleshooting switches, remote help's outbox and marks, the update downloaded: what Android's restore drops too.
    ) + RestoreCleanup.PHONE_KEYS

    /** State of the built-in sources: ntfy's ids taken per subscription, the health signals' sends per watch, Email's UIDs per folder. */
    private val PHONE_ONLY_PREFIXES = listOf("ntfy.state.", "health.signals.state.", "email.state.",
        // Which watches came with a restore and are not linked here yet: this phone's own.
        io.github.excusemi.pulsesquared.watch.RestoredWatches.PREFIX,
        // Which file holds a watch's history: this install's choice (a file name, no secret); the history itself travels.
        HISTORY_FILE,
        // What each placed home screen widget shows, by this phone's ids of them.
        io.github.excusemi.pulsesquared.widget.HomeWidgetValues.PREFIX, io.github.excusemi.pulsesquared.widget.HomeWidgetValues.ASIDE)

    /** The store key that names a watch's history file ([io.github.excusemi.pulsesquared.history.HistoryDb.fileFor]). */
    const val HISTORY_FILE = "history.db@"

    /**
     * A JS plugin's switch and approvals: exported, but an import never writes them as they are ([restoredKey]): an
     * imported file never runs code with permissions by itself. The runtime takes them only for the official
     * repository's code; any other plugin comes back off and waits for approval. Its code is exported as written ([isJsCode]).
     */
    private val JS_STATE = Regex("""^(plugin\.jsruntime\.[^.]+\.)(on|approved)$""")
    private val JS_CODE = Regex("""^plugin\.jsruntime\.[^.]+\.files$""")

    private val URL = Regex("""(?i)^[a-z][a-z0-9+.\-]*://\S+$""")

    /** A whole value that is a token: a JSON web token, or 32 or more letters and digits with both. */
    private val TOKEN = Regex("""^(eyJ[A-Za-z0-9_\-]+\.[A-Za-z0-9_\-]+\.[A-Za-z0-9_\-]+|(?=[A-Za-z0-9_\-]*[0-9])(?=[A-Za-z0-9_\-]*[A-Za-z])[A-Za-z0-9_\-]{32,})$""")

    enum class Verdict { EXPORT, SECRET, LEFT_OUT }

    /**
     * Where an import writes a JS plugin's switch or approvals ([JS_STATE]): `plugin.jsruntime.<id>.restored_on` or
     * `.restored_approved` (UserPluginStore.RESTORED_ON, RESTORED_APPROVED), for the runtime to judge; null for another key.
     */
    fun restoredKey(key: String): String? = JS_STATE.matchEntire(key)?.let { m -> "${m.groupValues[1]}restored_${m.groupValues[2]}" }

    fun verdict(key: String, value: String): Verdict = when {
        JS_STATE.matches(key) -> Verdict.EXPORT
        key in PHONE_ONLY ||
            PHONE_ONLY_PREFIXES.any { key.startsWith(it) } -> Verdict.LEFT_OUT
        isSecret(key, value) -> Verdict.SECRET
        else -> Verdict.EXPORT
    }

    fun isJsCode(key: String): Boolean = JS_CODE.matches(key)

    /**
     * A UUID as the app makes ids (an area "area:<uuid>" [io.github.excusemi.pulsesquared.phoneevents.PhonePlaces], a
     * waypoint, a subscription) inside a longer value: a routine or rule names things by it. It is no token, so the
     * app's own setting naming one is never left out for it. A plugin's value is judged so only for an area (its
     * other UUIDs can be keys); a UUID alone as the value, or in a URL's path or query, stays a token: there it can be
     * the secret part of a webhook address.
     */
    private val ID_UUID = Regex("""(?<=[":,\[{(\s])[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}(?![A-Za-z0-9_\-])""")
    private val PLACE_ID = Regex("""\barea:[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}\b""")

    /** A JSON field that holds a public name, however random it looks: an ntfy or MQTT topic. */
    private val PUBLIC_NAME = Regex("""("topic"\s*:\s*")[^"\\]*(")""")

    /** A fingerprint (SHA-1 or SHA-256 in hex) under a key that says so: a declined plugin version, a dashboard's hash. */
    private val HASH_KEY = Regex("""(^|\.)(hash|declined)(\.|$)""")
    private val HEX_DIGEST = Regex("""[0-9a-f]{40}|[0-9a-f]{64}""")

    /**
     * What a full backup ([FullBackup], sealed with a password) carries besides a normal one: the secrets, the JS
     * plugins' on and approved state and the phone calendars shared, so a restore needs nothing entered again. This
     * phone's ids and moments (log upload, updates, sources' state) still stay.
     */
    fun takenInFull(key: String, value: String): Boolean =
        JS_STATE.matches(key) || key == PHONE_CALENDARS || verdict(key, value) != Verdict.LEFT_OUT

    private const val PHONE_CALENDARS = "plugin.jsruntime.calendar.phone.enabled"

    /** The settings of a full backup, all values; the count of secrets among them (for the App log, never their names or values). */
    fun splitFull(all: Map<String, String>): Pair<Map<String, String>, Int> {
        val out = all.toSortedMap().filter { (k, v) -> takenInFull(k, v) }
        return LinkedHashMap(out) to out.count { (k, v) -> verdict(k, v) == Verdict.SECRET }
    }

    fun isSecret(key: String, value: String): Boolean {
        if (EventRedaction.isSecretName(key.substringBefore('@'))) return true
        val trimmed = value.trim()
        if (HASH_KEY.containsMatchIn(key.substringBefore('@')) && HEX_DIGEST.matches(trimmed)) return false
        val ids = if (key.startsWith("plugin.")) trimmed.replace(PLACE_ID, "area:id") else trimmed.replace(ID_UUID, "id")
        val v = ids.replace(PUBLIC_NAME, "$1name$2")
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
