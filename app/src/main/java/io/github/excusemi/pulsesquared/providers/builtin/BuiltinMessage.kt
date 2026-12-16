package io.github.excusemi.pulsesquared.providers.builtin

/**
 * A message a built-in provider core hands on, before the provider framework exists in this tree. Field for field the
 * design's `SourceMessage`, plus three extras the pipeline can use or drop.
 * See README.md next to this file for the mapping.
 */
data class BuiltinMessage(
    val title: String,
    val text: String,
    /** Dedupe key, unique per occurrence (ntfy: the message id; health: "health:<signal>:<occurrence>"). */
    val key: String,
    /** What kind of message ("ntfy", "health.rhr_high", ...), for the log and the watch's icon choice. */
    val kind: String,
    /** The app or service it stands for, shown as the sender. */
    val app: String,
    /** Epoch ms after which the message is no use any more; null: the source's own wait limit. */
    val deadlineMs: Long? = null,
    /** Why it was sent, in plain words for the log (never the title or text). */
    val reason: String? = null,
    /** The watch it is for; null: every watch the source is on for. */
    val watch: String? = null,
    /** Extra: this one message is urgent (ntfy priority 5), whatever the source's own default. */
    val urgent: Boolean = false,
    /** Extra: words to match the source's skip words against besides title and text (ntfy tags). */
    val words: List<String> = emptyList(),
    /** Extra: a link the message points at (ntfy `click`); the watch cannot open it, the phone can. */
    val link: String? = null,
    /** Extra: the sender's priority (ntfy 1 to 5, 3 normal). */
    val priority: Int = 3,
)
