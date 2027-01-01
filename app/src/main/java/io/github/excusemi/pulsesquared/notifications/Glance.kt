package io.github.excusemi.pulsesquared.notifications

import java.time.Duration
import java.time.LocalDateTime
import java.time.LocalTime
import org.avmedia.gshockapi.AppNotification
import org.avmedia.gshockapi.NotificationIds
import org.avmedia.gshockapi.NotificationType

/**
 * What the watch shows at a glance. The GBX-H5600's pop-up shows the frame's app field as its first line (about 15
 * characters) and its title field as the second (about 14, then "..."); the text field is only in the detail view
 * (a button press). [of] puts the most specific short label on the first line and the start of the message on the
 * second; the whole message stays in the text. Every notification the app sends to the watch goes through it. Pure.
 */
object Glance {
    /** Who sends it: says which name is a label and which is only the feature's own. */
    enum class Kind { NTFY, EMAIL, CALENDAR, WEATHER, HEALTH, ROUTINE, INSIGHTS, SURF, PLUGIN, PHONE, PHONE_PERSON }

    data class Input(
        val kind: Kind,
        /** The source line the feature has: the ntfy topic or subscription name, the email account, the app's or plugin's name. */
        val source: String,
        val title: String,
        val text: String,
        /** The person it is from (a chat's latest sender), when the app names one. */
        val sender: String? = null,
        /** A group chat's name. */
        val group: String? = null,
        /** Names that tell nothing on the first line: the app's own name, the feature's name. */
        val ownNames: Collection<String> = emptyList(),
        /** A calendar reminder: the phone's time now, for "in 10 min" before a start time at the text's start. */
        val now: LocalTime? = null,
        /** "in %d min" in the user's language. */
        val inMinutes: ((Int) -> String)? = null,
        /** An email: "Re:" and "Fwd:" off the subject. */
        val mail: Boolean = false,
        /** A chat's or email's app before the person or group on the first line ("Signal: Anna"). */
        val appName: Boolean = false,
    )

    /** The frame's app field ([line1]), title field ([line2]) and text ([text], the detail view). */
    data class Shown(val line1: String, val line2: String, val text: String)

    /** The watch's size of the app and title fields (0x3D 30 on the GBX-H5600). */
    const val LINE_BYTES = 40

    /** The library's limits of the text, the short text and both (AppNotification.create). */
    const val TEXT_BYTES = 193
    const val SHORT_TEXT_BYTES = 40
    const val COMBINED_BYTES = 206

    /** About what the pop-up's first line shows. */
    const val LINE1_CHARS = 15

    /** Within this many minutes a calendar reminder says "in N min". */
    const val SOON_MINUTES = 120

    private val SPACES = Regex("\\s+")
    private val BOILERPLATE = Regex("^(?:notification|notificatie|melding)\\s*:\\s*", RegexOption.IGNORE_CASE)
    private val MAIL_PREFIX = Regex("^(?:(?:re|fw|fwd|aw|wg|antw|tr|sv|vs)\\s*(?:\\[\\d+])?\\s*:\\s*)+", RegexOption.IGNORE_CASE)
    private val SEPARATOR = Regex("^[\\s:;,.|·•\\-–—]+")
    private val START_TIME = Regex("^(\\d{1,2}):(\\d{2})(?:\\s?([AaPp])\\.?\\s?[Mm]\\.?)?(?![\\d:])")

    fun of(i: Input): Shown {
        // An email's title is its sender; "Re:" is only taken off the subject.
        val title = trimPrefix(clean(i.title), false)
        val fullText = clean(i.text)
        val text = trimPrefix(fullText, i.mail || i.kind == Kind.EMAIL)
        val source = clean(i.source)
        val sender = i.sender?.let(::clean)?.takeIf { it.isNotEmpty() }
        val group = i.group?.let(::clean)?.takeIf { it.isNotEmpty() }
        val own = (i.ownNames.map(::norm) + if (i.kind in FEATURE_SOURCE) listOf(norm(source)) else emptyList()).filter { it.isNotEmpty() }.toSet()
        fun useful(s: String) = s.isNotEmpty() && norm(s) !in own && norm(s) != norm(source)
        // The source as a name: a topic slug made readable, or the title's own spelling of it.
        val sourceName = if (title.isNotEmpty() && norm(title) == norm(source)) title else pretty(source)

        val label: String? = when (i.kind) {
            Kind.PHONE_PERSON -> group ?: sender ?: title.takeIf(::useful)
            // An app that names no one: its name first, the title second.
            Kind.PHONE -> null
            else -> title.takeIf(::useful) ?: sender
        }
        var body = dropLead(text, listOfNotNull(label, title, source, sourceName, sender.takeIf { group == null }) + i.ownNames)
        var detail = fullText
        // A group: who wrote it before the message, unless the app put it there.
        if (i.kind == Kind.PHONE_PERSON && group != null && sender != null && norm(sender) != norm(group) && !body.startsWith("$sender:", ignoreCase = true)) {
            body = "$sender: $body".trim().removeSuffix(":")
            if (!fullText.startsWith("$sender:", ignoreCase = true)) detail = "$sender: $fullText".trim().removeSuffix(":")
        }
        if (i.kind == Kind.CALENDAR) body = soon(body, i.now, i.inMinutes)

        val (line1, line2) = when {
            i.kind == Kind.PHONE -> sourceName.ifEmpty { title } to (title.takeIf(::useful) ?: body)
            label != null -> label to body.ifEmpty { if (sourceName.isNotEmpty() && norm(sourceName) !in own && norm(sourceName) != norm(label)) sourceName else "" }
            body.isEmpty() -> sourceName.ifEmpty { title } to (if (sourceName.isEmpty() || norm(title) == norm(sourceName)) "" else title)
            // Nothing names it but the feature itself (weather): the message starts on the first line.
            i.kind !in NAMED_SOURCE || sourceName.isEmpty() -> textFirst(body, sourceName)
            else -> sourceName to body
        }
        val l1 = cut(line1, LINE_BYTES)
        val l2 = cut(line2, LINE_BYTES)
        val rest = once(detail.ifEmpty { title }, l1, l2, whole = l2 == line2)
        // Only the first line gets the app: the rest is compared with the person or group alone, as without it.
        val named = i.appName && i.kind == Kind.PHONE_PERSON && label != null && !names(label, sourceName)
        return Shown(if (named) cut("$sourceName: $label", LINE_BYTES) else l1, l2, rest)
    }

    /** Whether [label] already has [app]'s name in it, as whole words (or [app] has none to show). */
    private fun names(label: String, app: String): Boolean {
        fun words(s: String) = s.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
        val a = words(app)
        return a.isEmpty() || norm(label) == norm(app) || words(label).windowed(a.size).any { it == a }
    }

    /**
     * The detail view shows the two lines above the text: a text that only repeats one or both is left out, one that starts
     * with the whole second line keeps what follows it ([whole]: the second line was not cut).
     */
    internal fun once(text: String, line1: String, line2: String, whole: Boolean): String {
        val t = norm(text)
        if (t.isEmpty() || t == norm(line1) || t == norm(line2) || t == norm("$line1 $line2")) return ""
        if (whole && line2.isNotEmpty() && text.startsWith(line2, ignoreCase = true)) {
            return text.substring(line2.length).replace(SEPARATOR, "").trim()
        }
        return text
    }

    /** [n] as the watch shows it best; the key, id and alert stay. */
    fun apply(n: AppNotification, i: Input): AppNotification {
        val s = of(i)
        // The library cuts the text on bytes, which can split a character: cut here on whole ones.
        val short = cut(n.shortText, SHORT_TEXT_BYTES)
        val text = cut(s.text, minOf(TEXT_BYTES, COMBINED_BYTES - short.toByteArray(Charsets.UTF_8).size))
        return AppNotification.create(n.type, n.timestamp, s.line1, s.line2, text, short)
            .copy(id = n.id, alert = n.alert, key = n.key)
    }

    /**
     * A phone notification [n] (app, title, text as the phone has them) with who it is from ([who]). [appName]: a chat's or
     * email's first line starts with its app (the forward step's "Show the app name"); a call and an event keep theirs.
     */
    fun phone(n: AppNotification, who: Who?, ownNames: Collection<String> = emptyList(), appName: Boolean = false): AppNotification {
        // An app that names a person, or a chat, mail, call or calendar app: the person or event first, not the app.
        val person = who?.named == true || n.type != NotificationType.GENERIC
        return apply(n, Input(
            kind = if (person) Kind.PHONE_PERSON else Kind.PHONE, source = n.app, title = n.title, text = n.text,
            sender = who?.sender?.takeIf { who.named }, group = who?.conversation?.takeIf { who.group }, ownNames = ownNames,
            mail = n.type == NotificationType.EMAIL_SMS,
            // An email, or a chat: a message app, or any other app that names the person.
            appName = appName && n.type in setOf(NotificationType.MESSAGE, NotificationType.GENERIC, NotificationType.EMAIL_SMS),
        ))
    }

    /**
     * The app's own short message (a buzz, a test): [title] on the first line and [text] on the second, never an empty
     * line. Without a text the second is the time of [timestamp]; the app's name ([appName]) only when nothing else is there.
     */
    fun own(type: NotificationType, title: String, text: String, appName: String, shortText: String = "",
        timestamp: String = NotificationIds.timestamp(LocalDateTime.now())): AppNotification {
        val said = listOf(title, text).filter { s -> clean(s).let { it.isNotEmpty() && (norm(it).isEmpty() || norm(it) != norm(appName)) } }
        val first = said.firstOrNull() ?: appName
        val n = apply(AppNotification.create(type, timestamp, appName, first, said.getOrElse(1) { "" }, shortText),
            Input(Kind.ROUTINE, source = appName, title = first, text = said.getOrElse(1) { "" }, ownNames = listOf(appName)))
        // "20261201T183005": 18:30.
        return if (n.title.isNotBlank() || timestamp.length != 15) n else n.copy(title = timestamp.substring(9, 11) + ":" + timestamp.substring(11, 13))
    }

    /**
     * The app's test messages: [title], [line] and [text] each in a field of its own, as given and only cut to fit, so a
     * Full pop-up shows more than a Simple one. Real messages go through [of], which fills the text only with what is left.
     */
    fun test(type: NotificationType, title: String, line: String, text: String, shortText: String = "",
        timestamp: String = NotificationIds.timestamp(LocalDateTime.now())): AppNotification {
        val short = cut(shortText, SHORT_TEXT_BYTES)
        return AppNotification.create(type, timestamp, cut(clean(title), LINE_BYTES), cut(clean(line), LINE_BYTES),
            cut(clean(text), minOf(TEXT_BYTES, COMBINED_BYTES - short.toByteArray(Charsets.UTF_8).size)), short)
    }

    /** The built-in provider [providerId]'s kind ("app:ntfy"); any other: a plugin's. */
    fun kindOf(providerId: String): Kind = when (providerId) {
        "app:ntfy" -> Kind.NTFY
        "app:email" -> Kind.EMAIL
        // The official weather plugin: its messages read like a feature of the app.
        "js:weather" -> Kind.WEATHER
        "app:health" -> Kind.HEALTH
        "app:automations" -> Kind.ROUTINE
        else -> Kind.PLUGIN
    }

    /** Kinds whose source line is only the feature's name ("Weather", "Pulse Squared"): never a label. */
    private val FEATURE_SOURCE = setOf(Kind.WEATHER, Kind.HEALTH, Kind.ROUTINE, Kind.INSIGHTS)

    /** Kinds whose source names where it came from (a topic, an account, an app): the first line when nothing else does. */
    private val NAMED_SOURCE = setOf(Kind.NTFY, Kind.EMAIL, Kind.PLUGIN, Kind.PHONE, Kind.PHONE_PERSON, Kind.CALENDAR, Kind.SURF)

    /** The message on both lines: what fits the first (cut at a word), the rest on the second, or the feature's name. */
    private fun textFirst(body: String, name: String): Pair<String, String> {
        if (body.length <= LINE1_CHARS) return body to name
        val h = body.substring(0, LINE1_CHARS + 1)
        val head = h.lastIndexOf(' ').takeIf { it >= LINE1_CHARS / 2 }?.let { h.substring(0, it) } ?: body.substring(0, LINE1_CHARS)
        return head.trimEnd() to body.substring(head.length).trim()
    }

    /** "14:30 · place" 10 minutes before 14:30: "in 10 min · 14:30 · place". */
    internal fun soon(text: String, now: LocalTime?, inMinutes: ((Int) -> String)?): String {
        if (now == null || inMinutes == null) return text
        val m = START_TIME.find(text) ?: return text
        var hour = m.groupValues[1].toInt()
        val minute = m.groupValues[2].toInt()
        m.groupValues[3].takeIf { it.isNotEmpty() }?.let { ap -> hour = hour % 12 + if (ap.equals("p", true)) 12 else 0 }
        if (hour > 23 || minute > 59) return text
        val mins = Math.floorMod(Duration.between(now.withSecond(0).withNano(0), LocalTime.of(hour, minute)).toMinutes(), 24 * 60L).toInt()
        return if (mins in 1..SOON_MINUTES) "${inMinutes(mins)} · $text" else text
    }

    /** Whitespace and newlines as one space, without invisible format marks. */
    fun clean(s: String): String = s.filterNot { Character.getType(it) == Character.FORMAT.toInt() }.replace(SPACES, " ").trim()

    private fun trimPrefix(s: String, mail: Boolean): String {
        var t = s.replace(BOILERPLATE, "")
        if (mail) t = t.replace(MAIL_PREFIX, "")
        return t.trim()
    }

    /** The words only, lower case: "Pulse Squared" and "pulse-squared" are the same name. */
    private fun norm(s: String): String = s.lowercase().filter { it.isLetterOrDigit() }

    /** A topic slug as a name: "pulse-squared" is "Pulse squared"; a name with capitals or spaces stays. */
    fun pretty(s: String): String {
        if (s.isEmpty() || s != s.lowercase() || s.contains(' ') || '@' in s) return s
        return s.replace(Regex("[-_.]+"), " ").trim().replaceFirstChar { it.uppercase() }
    }

    /** [text] without a leading repeat of any of [heads] and the separator after it (a text that only repeats one: empty). */
    private fun dropLead(text: String, heads: List<String>): String {
        val patterns = heads.filter { it.isNotBlank() }.distinct().sortedByDescending { it.length }.mapNotNull { h ->
            val words = h.split(Regex("[\\s\\-_.]+")).filter { it.isNotEmpty() }
            if (words.isEmpty()) null else Regex("^" + words.joinToString("[\\s\\-_.]+") { Regex.escape(it) } + "(?=$|[\\s:;,.|·•\\-–—])", RegexOption.IGNORE_CASE)
        }
        var t = text
        while (t.isNotEmpty()) {
            val m = patterns.firstNotNullOfOrNull { it.find(t) } ?: break
            t = t.substring(m.range.last + 1).replace(SEPARATOR, "")
        }
        return t
    }

    /** [s] cut to [maxBytes] of UTF-8 on whole characters. */
    fun cut(s: String, maxBytes: Int): String {
        if (s.toByteArray(Charsets.UTF_8).size <= maxBytes) return s
        var bytes = 0
        var end = 0
        while (end < s.length) {
            val cp = s.codePointAt(end)
            val n = when { cp < 0x80 -> 1; cp < 0x800 -> 2; cp < 0x10000 -> 3; else -> 4 }
            if (bytes + n > maxBytes) break
            bytes += n
            end += Character.charCount(cp)
        }
        return s.substring(0, end).trimEnd()
    }
}
