package io.github.excusemi.pulsesquared.remotehelp

import com.google.gson.JsonArray
import com.google.gson.JsonObject

/**
 * One node of a screen as the testing session sees it (the merged semantics tree): [id] is its index path from the
 * window's root ("0.3.1", the first number the window), stable within one snapshot. Pure: the Android side
 * ([RemoteUi]) fills it in, matching and the text form are here.
 */
data class UiNode(
    val id: String,
    val text: String? = null,
    val desc: String? = null,
    /** What an edit field holds. */
    val value: String? = null,
    val tag: String? = null,
    val role: String? = null,
    /** On, Off or Indeterminate for a switch or check box. */
    val toggle: String? = null,
    val selected: Boolean? = null,
    val stateText: String? = null,
    val editable: Boolean = false,
    val clickable: Boolean = false,
    val longClickable: Boolean = false,
    val scrollable: Boolean = false,
    val disabled: Boolean = false,
    /** Outside the window's visible part (scrolled away). */
    val offscreen: Boolean = false,
    /** left, top, right, bottom in screen pixels. */
    val bounds: IntArray = IntArray(4),
) {
    val width get() = bounds[2] - bounds[0]
    val height get() = bounds[3] - bounds[1]

    /** True when [other] is this node's ancestor (its id is a prefix path). */
    fun isUnder(other: UiNode) = id.startsWith(other.id + ".")

    fun json(): JsonObject = JsonObject().apply {
        addProperty("id", id)
        text?.let { addProperty("text", it) }
        desc?.let { addProperty("desc", it) }
        value?.let { addProperty("value", it) }
        tag?.let { addProperty("tag", it) }
        role?.let { addProperty("role", it) }
        toggle?.let { addProperty("toggle", it) }
        selected?.let { addProperty("selected", it) }
        stateText?.let { addProperty("state", it) }
        val flags = listOfNotNull("click".takeIf { clickable }, "long".takeIf { longClickable }, "scroll".takeIf { scrollable },
            "edit".takeIf { editable }, "disabled".takeIf { disabled }, "offscreen".takeIf { offscreen })
        if (flags.isNotEmpty()) addProperty("flags", flags.joinToString(","))
        add("b", JsonArray().apply { bounds.forEach { add(it) } })
    }

    /** One short line for a list of candidates. */
    fun short(): String = buildString {
        append(id)
        tag?.let { append(" #").append(it) }
        role?.let { append(" [").append(it).append(']') }
        (text ?: desc)?.let { append(" \"").append(it.take(60)).append('"') }
    }

    /**
     * The node as the App log names it: its path with slashes (a dotted one reads as an IP address to the log's
     * masking), its test tag and role; never its screen text, which is in the person's language and may be theirs.
     */
    fun logShort(): String = buildString {
        append("node ").append(id.replace('.', '/'))
        tag?.let { append(" #").append(it) }
        role?.let { append(" [").append(it).append(']') }
    }

    override fun equals(other: Any?) = other is UiNode && other.json() == json()
    override fun hashCode() = json().hashCode()
}

/** What a target names among a screen's nodes. */
sealed class UiMatch {
    data class Found(val node: UiNode) : UiMatch()
    data class Ambiguous(val candidates: List<UiNode>) : UiMatch()
    data class None(val why: String) : UiMatch()

    /** The words for a failed match; null when found. */
    fun failure(target: String): String? = when (this) {
        is Found -> null
        is None -> why
        is Ambiguous -> "\"$target\" is ambiguous, say which by id: " + candidates.take(12).joinToString("; ") { it.short() }
    }
}

/**
 * Finds the node a target names. "id:0.3.1", "tag:x" and "text:x" say how; a bare target is tried as an id, then a
 * test tag, then the exact text or description (case first as written, then ignoring case), then text that contains
 * it (ignoring case). The first step with any match decides: one is found, more are ambiguous. Only nodes that [can]
 * do the action count; when only others match, the answer says so.
 */
object UiTarget {
    fun find(nodes: List<UiNode>, target: String, what: String = "act on", can: (UiNode) -> Boolean = { true }): UiMatch {
        val t = target.trim()
        if (t.isEmpty()) return UiMatch.None("no target")
        val steps: List<(UiNode) -> Boolean> = when {
            t.startsWith("id:") -> listOf { n -> n.id == t.drop(3) }
            t.startsWith("tag:") -> listOf { n -> n.tag == t.drop(4) }
            t.startsWith("text:") -> t.drop(5).let { s -> textSteps(s) }
            else -> listOf<(UiNode) -> Boolean>({ n -> n.id == t }, { n -> n.tag == t }) + textSteps(t)
        }
        for (step in steps) {
            val all = nodes.filter(step)
            if (all.isEmpty()) continue
            val able = all.filter(can)
            return when {
                able.size == 1 -> UiMatch.Found(able[0])
                able.size > 1 -> UiMatch.Ambiguous(able)
                else -> UiMatch.None("\"$t\" matches only what cannot be used to $what: " + all.take(6).joinToString("; ") { it.short() })
            }
        }
        return UiMatch.None("nothing on the screen matches \"$t\"")
    }

    private fun textSteps(s: String): List<(UiNode) -> Boolean> = listOf(
        { n -> n.text == s || n.desc == s },
        { n -> n.text.equals(s, ignoreCase = true) || n.desc.equals(s, ignoreCase = true) },
        { n -> n.text?.contains(s, ignoreCase = true) == true || n.desc?.contains(s, ignoreCase = true) == true },
    )
}

/** One screen: the activity, the page's route when the main screens show, and the nodes. */
data class UiScreen(val activity: String, val route: String?, val nodes: List<UiNode>, val windows: Int = 1) {
    fun json(): JsonObject = JsonObject().apply {
        addProperty("activity", activity)
        route?.let { addProperty("route", it) }
        addProperty("windows", windows)
        add("nodes", JsonArray().apply { nodes.forEach { add(it.json()) } })
    }

    /** Equal for two snapshots that show the same (the settle check). */
    fun signature(): Int = json().hashCode()

    /** The scrollable node a page scroll moves by default: the largest one on screen. */
    fun mainScrollable(): UiNode? = nodes.filter { it.scrollable && !it.offscreen }.maxByOrNull { it.width.toLong() * it.height }

    /** The nearest scrollable ancestor of [n]. */
    fun scrollerOf(n: UiNode): UiNode? = nodes.filter { it.scrollable && n.isUnder(it) }.maxByOrNull { it.id.length }
}

/** The testing session's window: 30 minutes from its start. Pure; [RemoteSession] keeps one. */
data class SessionWindow(val started: Long, val until: Long) {
    fun isOn(nowMs: Long) = nowMs in started until until

    /** The seconds a long poll may wait now: at most [MAX_WAIT_S], never past the end, at least 1. */
    fun waitSeconds(nowMs: Long): Int = ((until - nowMs + 999) / 1000).coerceIn(1L, MAX_WAIT_S.toLong()).toInt()

    companion object {
        const val LENGTH_MS = 30 * 60_000L
        const val MAX_WAIT_S = 25

        fun from(nowMs: Long) = SessionWindow(nowMs, nowMs + LENGTH_MS)
    }
}
