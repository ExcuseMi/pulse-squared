package io.github.excusemi.pulsesquared.events

/**
 * Secrets never reach the event store: every text of an event (field values and their words, the reason, the outcome's
 * words) passes [text] when it is written, and a field whose name says secret keeps no value. Pure.
 */
object EventRedaction {
    const val MARK = "[redacted]"

    private const val SECRET_WORDS = "password|passwd|pwd|pass|token|access_token|refresh_token|secret|api[_-]?key|apikey|key|auth|authorization|sig|signature|code"

    /** Words that make a field's name a secret's ("token", "mqtt_password", "apiKey"). */
    private val SECRET_NAMES = listOf("password", "passwd", "token", "secret", "apikey", "api_key", "credential", "authorization")

    private val RULES: List<Pair<Regex, (MatchResult) -> String>> = listOf(
        // user:password@ in a URL.
        Regex("""(?i)\b([a-z][a-z0-9+.\-]*://)[^\s/@:]+:[^\s/@]+@""") to { m -> "${m.groupValues[1]}$MARK@" },
        // A key in a URL's query: ?token=..., &api_key=...
        Regex("""(?i)([?&#](?:$SECRET_WORDS)=)[^&\s#]+""") to { m -> "${m.groupValues[1]}$MARK" },
        // "Bearer xyz", "Basic xyz".
        Regex("""(?i)\b(Bearer|Basic)\s+[A-Za-z0-9._~+/=\-]{6,}""") to { m -> "${m.groupValues[1]} $MARK" },
        // password: x, token=x, "secret": "x".
        Regex("""(?i)\b(password|passwd|token|secret|api[_-]?key|apikey)("?\s*[:=]\s*"?)[^\s",;]+""") to { m -> "${m.groupValues[1]}${m.groupValues[2]}$MARK" },
        // A JSON web token.
        Regex("""\beyJ[A-Za-z0-9_\-]+\.[A-Za-z0-9_\-]+\.[A-Za-z0-9_\-]+""") to { _ -> MARK },
        // A long opaque string of letters and digits (an access token, a key): 32 or more, with both.
        Regex("""\b(?=[A-Za-z0-9_\-]*[0-9])(?=[A-Za-z0-9_\-]*[A-Za-z])[A-Za-z0-9_\-]{32,}\b""") to { _ -> MARK },
    )

    /** [s] with anything secret-looking replaced by [MARK]. */
    fun text(s: String): String = RULES.fold(s) { acc, (re, to) -> re.replace(acc, to) }

    fun isSecretName(name: String): Boolean = name.lowercase().let { n -> SECRET_NAMES.any { it in n } }

    fun field(name: String, f: EventField): EventField = when {
        isSecretName(name) -> EventField(MARK)
        f.value is String -> EventField(text(f.value), f.text?.let(::text), f.unit)
        else -> f.copy(text = f.text?.let(::text))
    }

    /** [e] with every text redacted. */
    fun event(e: Event): Event = e.copy(
        reason = e.reason?.let(::text),
        outcome = e.outcome?.let { o -> o.copy(why = o.why?.let(::text)) },
        fields = e.fields.mapValues { (k, v) -> field(k, v) },
        actor = e.actor.copy(name = text(e.actor.name), via = e.actor.via.map(::text)),
    )
}
