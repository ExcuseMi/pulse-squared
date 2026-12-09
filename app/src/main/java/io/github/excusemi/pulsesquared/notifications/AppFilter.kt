package io.github.excusemi.pulsesquared.notifications

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser

/**
 * Who a phone notification is from, as the notification shows it: the sender's name, whether it is a group chat and
 * the group's name, and its words (title and text) for the word filters. Never printed: [toString] says only what is
 * there, not what it says.
 */
data class Who(
    val sender: String? = null, val group: Boolean = false, val conversation: String? = null, val text: String = "",
    /** The app names the sender itself: a chat's sender, or a conversation (not just a title that may be anything). */
    val named: Boolean = false,
) {
    override fun toString(): String = "Who(sender ${if (sender == null) "none" else "named"}, ${if (group) "group" else "direct"}, text ${text.length} chars)"

    companion object {
        val NONE = Who()
    }
}

/** Which group chats of an app go to the watch. */
enum class GroupMode {
    /** Every chat, groups too. */
    ALL,
    /** Direct messages only: no group chat. */
    DIRECT,
    /** Direct messages and the named groups ([AppFilter.groups]). */
    NAMED,
}

/**
 * The filters of one chosen app on one watch, all optional: only from [people] (none: everyone), [groupMode] with the
 * allowed [groups], [only] (any of these words must be there; none: any text) and [never] (none of these words); the
 * app's notification types (Android's channels, by id) that stay on the phone ([off]); the buzz pattern ([BuzzPattern]
 * id) of the app ([style]), of a type ([typeStyles]) and of a chosen person ([personStyles], by [Names.key]); and at
 * most [limitCount] buzzing ones per [limitMinutes] (0: no limit), the others go silently. A new app has none:
 * everything it sends goes on as Normal.
 */
data class AppFilter(
    val people: List<String> = emptyList(),
    val groupMode: GroupMode = GroupMode.ALL,
    val groups: List<String> = emptyList(),
    val only: List<String> = emptyList(),
    val never: List<String> = emptyList(),
    val off: List<String> = emptyList(),
    val style: String = BuzzPattern.NORMAL,
    val typeStyles: Map<String, String> = emptyMap(),
    val personStyles: Map<String, String> = emptyMap(),
    val limitCount: Int = 0,
    val limitMinutes: Int = 0,
) {
    /** True when nothing is filtered or changed: every notification of the app goes on, as Normal. */
    val isEmpty: Boolean get() = !filters && off.isEmpty() && style == BuzzPattern.NORMAL && typeStyles.isEmpty() && personStyles.isEmpty() && !limited

    /** People, groups or words are set. */
    val filters: Boolean get() = people.isNotEmpty() || groupMode != GroupMode.ALL || only.isNotEmpty() || never.isNotEmpty()

    /** A limit of buzzing ones is set. */
    val limited: Boolean get() = limitCount > 0 && limitMinutes > 0

    /** The alert style of a notification of the type [channel] from [sender]: the person's, else the type's, else the app's. */
    fun styleFor(channel: String?, sender: String?): String =
        sender?.let { personStyles[Names.key(it)] } ?: channel?.let { typeStyles[it] } ?: style

    /** [person]'s own style (null: none of its own). */
    fun personStyle(person: String): String? = personStyles[Names.key(person)]

    /** Never the names or words: a filter in a log line says only what kind of filter it is. */
    override fun toString(): String =
        "AppFilter(people ${people.size}, groups $groupMode ${groups.size}, only ${only.size}, never ${never.size}, types off ${off.size}, " +
            "style ${if (style.startsWith(BuzzPattern.OWN)) "own" else style}, ${typeStyles.size} types and ${personStyles.size} people styled, " +
            "limit ${if (limited) "$limitCount per $limitMinutes min" else "none"})"

    fun encode(): String = JsonObject().apply {
        add("people", JsonArray().apply { people.forEach(::add) })
        addProperty("groupMode", groupMode.name)
        add("groups", JsonArray().apply { groups.forEach(::add) })
        add("only", JsonArray().apply { only.forEach(::add) })
        add("never", JsonArray().apply { never.forEach(::add) })
        add("off", JsonArray().apply { off.forEach(::add) })
        addProperty("style", style)
        add("typeStyles", JsonObject().apply { typeStyles.forEach { (k, v) -> addProperty(k, v) } })
        add("personStyles", JsonObject().apply { personStyles.forEach { (k, v) -> addProperty(k, v) } })
        addProperty("limitCount", limitCount)
        addProperty("limitMinutes", limitMinutes)
    }.toString()

    companion object {
        fun decode(text: String?): AppFilter {
            val o = text?.let { runCatching { JsonParser.parseString(it).asJsonObject }.getOrNull() } ?: return AppFilter()
            fun list(k: String) = runCatching { o.getAsJsonArray(k)?.mapNotNull { e -> e.takeIf { it.isJsonPrimitive }?.asString?.takeIf { it.isNotBlank() } } }.getOrNull().orEmpty()
            return AppFilter(
                people = list("people"),
                groupMode = runCatching { GroupMode.valueOf(o.get("groupMode").asString) }.getOrDefault(GroupMode.ALL),
                groups = list("groups"),
                only = list("only"),
                never = list("never"),
                off = list("off"),
                style = runCatching { o.get("style").asString }.getOrNull()?.takeIf { it.isNotBlank() } ?: BuzzPattern.NORMAL,
                typeStyles = map(o, "typeStyles"),
                personStyles = map(o, "personStyles"),
                limitCount = runCatching { o.get("limitCount").asInt }.getOrDefault(0).coerceAtLeast(0),
                limitMinutes = runCatching { o.get("limitMinutes").asInt }.getOrDefault(0).coerceAtLeast(0),
            )
        }

        private fun map(o: JsonObject, k: String): Map<String, String> =
            runCatching { o.getAsJsonObject(k).entrySet().associate { it.key to it.value.asString } }.getOrNull().orEmpty()


        /** A list typed as one text ("urgent, alarm"): its parts, trimmed, each once (case ignored). */
        fun words(text: String): List<String> =
            text.split(',', '\n').map { Names.display(it) }.filter { it.isNotEmpty() }.distinctBy(Names::key)
    }
}

/** How names and words are compared: case and spacing do not count, nor the invisible marks some apps put around names. */
object Names {
    /** The name as shown, without invisible format marks (direction marks around a phone number), spaces collapsed. */
    fun display(s: String): String =
        s.filterNot { Character.getType(it) == Character.FORMAT.toInt() }.replace(Regex("\\s+"), " ").trim()

    /** The form names and words are matched by. */
    fun key(s: String): String = display(s).lowercase(java.util.Locale.ROOT)
}

/**
 * "At most N buzzes per X minutes" of one app on one watch: whether a notification may buzz now. A notification
 * counts once, however many buzzes it has; one past the limit goes silently and does not count. In memory only.
 */
class BuzzLimiter(private val clock: () -> Long = System::currentTimeMillis) {
    private val times = HashMap<String, ArrayDeque<Long>>()

    /** True when a notification of [key] (watch and app) may buzz now under [filter]'s limit; it is then counted. */
    @Synchronized
    fun allow(key: String, filter: AppFilter): Boolean {
        if (!filter.limited) return true
        val now = clock()
        val q = times.getOrPut(key) { ArrayDeque() }
        while (q.isNotEmpty() && now - q.first() >= filter.limitMinutes * 60_000L) q.removeFirst()
        if (q.size >= filter.limitCount) return false
        q.addLast(now)
        return true
    }
}

/** The per-app filters as plain decisions. Pure. */
object AppFilterPolicy {
    /** A group chat that is not let through ([GroupMode.DIRECT], or a group not named in [GroupMode.NAMED]). */
    const val GROUP = "a group chat"
    /** "Only from these people" and the sender is not one of them (or the app shows no name). */
    const val NOT_PERSON = "not from a chosen person"
    /** One of the "never" words is in it. */
    const val BLOCKED_WORD = "contains a blocked word"
    /** None of the "only if it contains" words is in it. */
    const val NO_WORD = "without a chosen word"

    /**
     * Why [filter] keeps [who] on the phone, in plain words without the name or the text; null: it goes on. A group
     * named in [GroupMode.NAMED] lets everyone in it through: it was chosen by name, as a person is.
     */
    fun skipReason(filter: AppFilter, who: Who): String? {
        if (!filter.filters) return null
        var groupChosen = false
        if (who.group) when (filter.groupMode) {
            GroupMode.ALL -> Unit
            GroupMode.DIRECT -> return GROUP
            GroupMode.NAMED -> {
                val name = who.conversation?.let(Names::key)
                if (name == null || filter.groups.none { Names.key(it) == name }) return GROUP
                groupChosen = true
            }
        }
        if (filter.people.isNotEmpty() && !groupChosen) {
            val sender = who.sender?.let(Names::key)
            if (sender.isNullOrEmpty() || filter.people.none { Names.key(it) == sender }) return NOT_PERSON
        }
        val text = Names.key(who.text)
        if (filter.never.any { w -> Names.key(w).let { it.isNotEmpty() && it in text } }) return BLOCKED_WORD
        if (filter.only.isNotEmpty() && filter.only.none { w -> Names.key(w).let { it.isNotEmpty() && it in text } }) return NO_WORD
        return null
    }
}
