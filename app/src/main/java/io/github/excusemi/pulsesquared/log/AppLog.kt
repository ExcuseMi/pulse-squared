package io.github.excusemi.pulsesquared.log

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.ActorType
import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import org.avmedia.gshockapi.log.LibraryLog
import org.avmedia.gshockapi.log.LibraryLogSink
import timber.log.Timber

/** Who wrote a line. [label] is what the file and the screen show. */
enum class LogSource(val label: String, private val aliases: Set<String> = emptySet()) {
    // A plugin logs with its id as the Timber tag ("home_assistant_mqtt"): the same source.
    Watch("Watch"), HomeAssistant("Home Assistant", setOf("home_assistant_mqtt")), Health("Health"), Workouts("Workouts"), App("App");

    companion object {
        /** The source of tag [label]: one of ours, an alias, or a registered plugin's id ([PluginTags], shown as App). */
        fun ofLabel(label: String): LogSource? =
            entries.firstOrNull { it.label == label || label in it.aliases } ?: App.takeIf { PluginTags.nameOf(label) != null }

        /**
         * A line's source and shown text from its tag: a plugin's line (tagged with its id) is an App line that starts
         * with the plugin's name ("Health Connect: wrote ..."), unless it starts with it already.
         */
        fun ofTag(tag: String, text: String): Pair<LogSource?, String> {
            entries.firstOrNull { it.label == tag || tag in it.aliases }?.let { return it to text }
            val name = PluginTags.nameOf(tag) ?: return null to text
            return App to if (text.startsWith(name)) text else "$name: $text"
        }
    }
}

/**
 * The registered plugins' ids and names (the plugin hub sets them): their lines, tagged with the id, are the app's own
 * (upload, remote log, App log screen). An id once registered in this run stays known. Android-free.
 */
object PluginTags {
    private val names = java.util.concurrent.ConcurrentHashMap<String, String>()

    fun register(id: String, name: String) { names[id] = name.ifBlank { id } }

    fun nameOf(id: String): String? = names[id]

    /** For tests. */
    fun clear() = names.clear()
}

/** One parsed line of the app log. */
data class LogLine(val time: String, val source: LogSource?, val text: String)

/**
 * The app's log lines: everything goes through Timber with the source as tag ("Watch", "Home Assistant", a plugin's
 * id, ...), to logcat (a debug build plants Timber's DebugTree, a release [InfoLogTree]). The App log screen and Share
 * read the app's own log store when the build keeps one, else its own logcat ([Logcat]). A line that repeats is written once, then "repeated N times" ([RepeatFilter]).
 * Callers never pass secrets: a line holds names, hosts and short reasons only.
 */
object AppLog {
    @Volatile var clock: () -> Long = System::currentTimeMillis

    private val repeats = RepeatFilter({ clock() })

    /** The last lines in memory, as logcat would show them: the screen's fallback when logcat gives nothing. */
    private val recent = ArrayDeque<String>()
    private const val KEEP_RECENT = 300

    /** Called after each line ([StartupLine] keeps the time of the last one: the process's last sign of life). */
    @Volatile var onLine: (() -> Unit)? = null

    /** Lines before this time are hidden on the screen (Clear); 0 = none. */
    @Volatile var clearedAt: Long = 0

    fun log(source: LogSource, text: String) = write(source.label, text.replace('\n', ' ').replace('\r', ' '), warn = false)

    /** A failure: an event ([EventKind.APP_ERROR_RECEIVED]) with [text] and the exception class only (its message can hold a URL or a value). */
    fun failure(source: LogSource, text: String, t: Throwable? = null) {
        val message = if (t == null) text else "$text (${t.javaClass.simpleName})"
        Events.emit(EventKind.APP_ERROR_RECEIVED, Actor.app(source.label), mapOf(EventText.MESSAGE to EventField(message)))
    }

    /** An event's words ([EventText.words]) as its App log line, tagged with its actor; none for an event without words. */
    fun eventLine(e: Event) {
        val text = EventText.logWords(e) ?: return
        val tag = when (e.actor.type) {
            ActorType.WATCH -> LogSource.Watch.label
            ActorType.PLUGIN -> e.actor.id
            ActorType.APP -> e.actor.name
            else -> LogSource.App.label
        }
        write(tag, text.removePrefix("$tag: ").replace('\n', ' ').replace('\r', ' '), warn = EventText.isProblem(e))
    }

    private fun write(tag: String, raw: String, warn: Boolean) {
        // A watch is named in a line, never by its key (which holds its Bluetooth address) nor by its address.
        val text = io.github.excusemi.pulsesquared.session.WatchLabel.run { addressesNamed(keysNamed(raw)) }
        val lines = repeats.filter(tag, text)
        lines.forEachIndexed { i, (lineTag, line) ->
            // A repeats' count comes first, at info under the repeated line's source; the new line keeps its level.
            val w = warn && i == lines.lastIndex
            if (w) Timber.tag(lineTag).w(line) else Timber.tag(lineTag).i(line)
            remember(lineTag, if (w) 'W' else 'I', line)
        }
        if (lines.isNotEmpty()) onLine?.let { runCatching { it() } }
    }

    /** A fresh process holds no repeats yet (tests that start the app again in one JVM). */
    internal fun resetRepeats() = repeats.reset()

    private fun remember(tag: String, level: Char, text: String) = synchronized(recent) {
        recent.addLast(SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date(clock())) + "  0  0 $level $tag: $text")
        while (recent.size > KEEP_RECENT) recent.removeFirst()
    }

    fun recentLines(): List<String> = synchronized(recent) { recent.toList() }

    /** The library's lines go to Timber tagged with their source (Watch, Health, Workouts), like every other line. */
    val librarySink = LibraryLogSink { source, text ->
        Timber.tag(source.name).i(io.github.excusemi.pulsesquared.session.WatchLabel.run { addressesNamed(keysNamed(text)) })
    }

    fun install() {
        LibraryLog.sink = librarySink
    }

    /** Hides what was logged so far from the screen (logcat itself is the system's). */
    fun clear() {
        clearedAt = clock()
        synchronized(recent) { recent.clear() }
    }
}

/**
 * A line that repeats is let through once; the repeats are counted and said in one line ("repeated N times") when
 * another line comes or after [windowMs], under the repeated line's tag (the App log screen shows one source at a
 * time: there the line before is the repeated one). Android-free.
 */
class RepeatFilter(private val clock: () -> Long = System::currentTimeMillis, private val windowMs: Long = 10 * 60_000L) {
    private var lastTag: String? = null
    private var last: String? = null
    private var lastAt = 0L
    private var repeats = 0

    /** The lines to write, each with its tag: [text] under [tag] (none while it repeats), after its repeats' count. */
    @Synchronized
    fun filter(tag: String, text: String): List<Pair<String, String>> {
        val now = clock()
        if (tag == lastTag && text == last && now - lastAt < windowMs) {
            repeats++
            return emptyList()
        }
        val out = ArrayList<Pair<String, String>>(2)
        if (repeats > 0) out += (lastTag ?: tag) to "(the line before repeated $repeats times)"
        out += tag to text
        lastTag = tag
        last = text
        lastAt = now
        repeats = 0
        return out
    }

    /** Forgets the last line and its repeats (nothing is said for them). */
    @Synchronized
    fun reset() {
        lastTag = null
        last = null
        lastAt = 0L
        repeats = 0
    }
}

/** A release build's tree: info and above to logcat, with the line's tag (debug builds use Timber's DebugTree). */
class InfoLogTree : Timber.Tree() {
    override fun isLoggable(tag: String?, priority: Int): Boolean = priority >= android.util.Log.INFO

    override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
        val text = if (t == null) message else "$message (${t.javaClass.simpleName})"
        android.util.Log.println(priority, tag ?: "PulseSquared", LogMask.addresses(text))
    }
}

/** A debug build's tree: Timber's DebugTree, with each Bluetooth address masked ([LogMask]) like a release build. */
class MaskedDebugTree : Timber.DebugTree() {
    override fun log(priority: Int, tag: String?, message: String, t: Throwable?) = super.log(priority, tag, LogMask.addresses(message), t)
}

/**
 * The last guard of every Timber line (the app's, the library's, a plugin's): a full Bluetooth address keeps its last
 * two bytes only ("..EE:FF"), and so does a watch key ("gshock-..eeff"). Lines through [AppLog] name the watch
 * before this. Android-free.
 */
object LogMask {
    private val KEY = Regex("""gshock-[0-9a-f]{8}([0-9a-f]{4})(?![0-9a-fA-F])""")

    /** Words joined by single colons ("device:C4:BC:6A:92:8F:86:133"): an address is looked for inside each. */
    private val CHAIN = Regex("""[0-9A-Za-z]+(?::[0-9A-Za-z]+)+""")

    private fun pair(part: String) = part.length == 2 && part.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }

    /**
     * [text] with each full Bluetooth address replaced by [named] (its address as found): exactly six two-hex pairs in a
     * row of a colon chain, so a word or a code joined to it by a colon ("device:", "removed:", ":connect failed",
     * ":133") or punctuation after it still marks it, while a dump of seven or more pairs stays untouched. Pure.
     */
    fun eachAddress(text: String, named: (String) -> String): String = if (':' !in text) text else CHAIN.replace(text) { m ->
        val parts = m.value.split(':')
        val out = StringBuilder()
        var i = 0
        while (i < parts.size) {
            var j = i
            while (j < parts.size && pair(parts[j])) j++
            if (j - i == 6) {
                if (out.isNotEmpty()) out.append(':')
                out.append(named(parts.subList(i, j).joinToString(":")))
                i = j
            } else if (j > i) {
                parts.subList(i, j).forEach { if (out.isNotEmpty()) out.append(':'); out.append(it) }
                i = j
            } else {
                if (out.isNotEmpty()) out.append(':')
                out.append(parts[i])
                i++
            }
        }
        out.toString()
    }

    fun addresses(text: String): String {
        var out = eachAddress(text) { a -> ".." + a.takeLast(5).uppercase() }
        if ("gshock-" in out) out = KEY.replace(out) { m -> "gshock-.." + m.groupValues[1] }
        return out
    }
}
