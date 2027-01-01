package io.github.excusemi.pulsesquared.search

import java.text.Normalizer

/** How a result looks: the icon of its kind. */
enum class SearchIcon { SETTING, NOTIFICATION, ROUTINE, CONDITION, PLUGIN, CONNECTION, PLACE, WATCH, PAGE }

/**
 * One thing search finds: a row of a page as it looks there ([title], [subtitle]), where it is ([path], the names a
 * person taps through), and how to get there: [route] (filled in) in [tab] (a watch page; null: an app page above the
 * tabs), the row's [key] (its `Modifier.searchTarget`) and the closed [block] it sits in. [words]: what else finds it
 * (its option values, other names).
 */
data class SearchEntry(
    val key: String,
    val title: String,
    val subtitle: String? = null,
    val path: List<String> = emptyList(),
    val route: String,
    val tab: String? = null,
    val block: String? = null,
    val words: List<String> = emptyList(),
    val icon: SearchIcon = SearchIcon.SETTING,
    /** A Pulse Squared plugin not installed: its id; the result has Get (installs it off and opens its page). */
    val get: String? = null,
    /** A routine: what its icon box shows (what it sets or what starts it), in place of [icon]'s. */
    val routineIcon: io.github.excusemi.pulsesquared.routines.RoutineIcon? = null,
)


/**
 * Other words for the same thing, in English, Dutch and German: a word of a group finds what has any word of the group. Kept
 * short and plain; a search for "trillen" finds "Vibration", "DND" finds "Do Not Disturb", "vrije dag" the weekend.
 */
object SearchSynonyms {
    val GROUPS: List<List<String>> = listOf(
        listOf("buzz", "vibrate", "vibration", "vibrates", "trillen", "trilling", "trilt", "vibratie", "vibrieren"),
        listOf("dnd", "do not disturb", "niet storen", "quiet", "silent", "stil", "stilte", "nicht stören", "lautlos", "ruhe"),
        listOf("weekend", "day off", "days off", "free day", "vrije dag", "vrije dagen", "holiday", "vakantie", "feestdag", "weekends", "wochenende", "freier tag", "freie tage", "urlaub", "feiertag"),
        listOf("light", "backlight", "illumination", "licht", "verlichting", "lamp", "beleuchtung"),
        listOf("notification", "notifications", "alert", "alerts", "melding", "meldingen", "notificatie", "benachrichtigung", "benachrichtigungen", "hinweis", "hinweise"),
        listOf("alarm", "alarms", "wake", "wake-up", "wekker", "wekkers", "wekken", "wecker", "weckalarm", "wecken"),
        listOf("calendar", "calendars", "agenda", "agenda's", "kalender", "event", "events", "afspraak", "afspraken", "ics", "webcal", "ical", "termin", "termine"),
        listOf("bins", "bin", "trash", "garbage", "waste", "afval", "vuilnis", "container", "kliko", "müll", "abfall", "mülltonne"),
        listOf("rain", "weather", "regen", "weer", "forecast", "voorspelling", "wetter", "vorhersage"),
        listOf("battery", "batterij", "accu", "power", "charge", "laden", "akku", "batterie"),
        listOf("steps", "step", "stappen", "stap", "pedometer", "stappenteller", "schritte", "schritt", "schrittzähler"),
        listOf("heart", "heart rate", "pulse", "hartslag", "hart", "bpm", "herz", "herzfrequenz", "puls"),
        listOf("sleep", "asleep", "slaap", "slapen", "night", "nacht", "schlaf", "schlafen"),
        listOf("home", "thuis", "place", "places", "location", "locatie", "plaats", "plaatsen", "area", "gebied", "zuhause", "ort", "orte", "standort"),
        listOf("phone", "telefoon", "gsm", "mobile", "smartphone", "handy", "telefon"),
        listOf("call", "calls", "phone call", "phone calls", "caller", "ringing", "oproep", "oproepen", "bellen", "beller", "gebeld", "telefoontje", "anruf", "anrufe", "anrufer", "telefonat"),
        listOf("watch face", "face", "wijzerplaat", "display", "scherm", "zifferblatt", "anzeige"),
        listOf("time", "clock", "tijd", "klok", "24h", "12h", "hour", "uur", "uhrzeit", "zeit", "stunde"),
        listOf("units", "unit", "km", "kilometres", "miles", "eenheden", "mijlen", "kilometers", "einheiten", "einheit", "meilen"),
        listOf("language", "taal", "english", "nederlands", "dutch", "engels", "sprache", "deutsch", "englisch"),
        listOf("backup", "back up", "restore", "export", "reservekopie", "back-up", "herstellen", "exporteren", "sicherung", "wiederherstellen", "exportieren"),
        listOf("routine", "routines", "automation", "automations", "rule", "rules", "regel", "regels", "automatisering", "regeln", "automatisierung"),
        listOf("plugin", "plugins", "plug-in", "plug-ins", "add-on", "extension", "uitbreiding", "erweiterung"),
        listOf("log", "logs", "logboek", "debug", "troubleshooting", "problemen", "probleem", "protokoll", "protokolle", "problem"),
        listOf("sound", "tone", "beep", "geluid", "toon", "piep", "ton", "töne", "piepton", "klang"),
        listOf("button", "knop", "press", "drukken", "taste", "knopf", "drücken"),
        listOf("timer", "countdown", "count down", "aftellen", "kookwekker"),
        listOf("find my phone", "find phone", "phone finder", "ring", "telefoon zoeken", "zoek mijn telefoon", "overgaan", "telefon suchen", "handy suchen", "telefon finden", "klingeln"),
        listOf("workout", "workouts", "sport", "training", "trainingen", "exercise", "sportart"),
        listOf("goal", "goals", "doel", "doelen", "target", "ziel", "ziele"),
        listOf("connection", "connections", "koppeling", "koppelingen", "integration", "home assistant", "tasker", "mqtt", "verbindung", "verbindungen", "kopplung"),
        listOf("mail", "email", "e-mail", "inbox", "gmail"),
        listOf("driving", "car", "rijden", "auto", "android auto", "fahren"),
        listOf("profile", "profiel", "you", "jij", "weight", "gewicht", "height", "lengte", "profil", "größe"),
        listOf("pattern", "patterns", "alerts", "patroon", "patronen", "waarschuwingen", "muster", "signalmuster", "signale"),
        listOf("pause", "paused", "pauze", "pauzeren", "gepauzeerd", "meeting", "vergadering", "quiet", "stil", "pausieren", "pausiert", "besprechung"),
        listOf("skip", "overslaan", "sla over", "überspringen"),
        listOf("tomorrow", "morgen"),
        listOf("sync", "synchronise", "synchronize", "synchroniseren", "sync now", "nu synchroniseren", "synchronisieren", "synchronisierung"),
        listOf("one-off", "once", "eenmalig", "exception", "exceptions", "uitzondering", "uitzonderingen", "einmalig", "ausnahme", "ausnahmen"),
    )
}

/** Finding entries for a query: every word of it must match, in the entry or through a word of its synonym group. Pure. */
object SearchIndex {
    /** Lower case, without accents, single spaces: "Agenda's" and "agenda's", "Één" and "een" are alike. */
    fun norm(s: String): String = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
        .replace(Regex("[^\\p{L}\\p{N}'+\\- ]"), " ").replace(Regex("\\s+"), " ").trim()

    private val groups: List<List<String>> by lazy { SearchSynonyms.GROUPS.map { g -> g.map(::norm) } }

    /** The words that stand for [word]: itself, and every word of a group with a word it starts (or a phrase it is). */
    fun alike(word: String): Set<String> {
        val w = norm(word)
        if (w.isEmpty()) return emptySet()
        val out = linkedSetOf(w)
        for (g in groups) if (g.any { it == w || (w.length >= 3 && it.startsWith(w)) }) out += g
        return out
    }

    /** How well [e] fits [query]; 0: not at all. Title first, then its line and words, then a synonym, then the path. */
    fun score(e: SearchEntry, query: String): Int {
        val q = norm(query)
        if (q.isEmpty()) return 0
        val title = norm(e.title)
        val rest = norm(listOfNotNull(e.subtitle).plus(e.words).joinToString(" | "))
        val path = norm(e.path.joinToString(" | "))
        // The whole query in the title first.
        if (title == q) return 1000
        if (title.startsWith(q)) return 900
        if (has(title, q)) return 800
        var total = 0
        // Every word: in the title, the line or words, through a synonym, in the path.
        val parts = phrases(q)
        for (p in parts) {
            val alike = alike(p) - p
            total += when {
                has(title, p) -> 100
                has(rest, p) -> 60
                alike.any { has(title, it) } -> 50
                alike.any { has(rest, it) } -> 40
                // Inside a word: "patroon" in "Meldingspatronen" (through patronen), "bediening" in "Horlogebediening".
                inWord(title, p) -> 30
                inWord(rest, p) -> 20
                alike.any { inWord(title, it) } -> 15
                alike.any { inWord(rest, it) } -> 12
                has(path, p) -> 10
                alike.any { has(path, it) } -> 5
                else -> return 0
            }
        }
        return total
    }

    /** The query's words, a known phrase kept whole ("niet storen", "do not disturb"). */
    private fun phrases(q: String): List<String> {
        val phrases = groups.flatten().filter { ' ' in it && q.contains(it) }.sortedByDescending { it.length }
        var rest = q
        val out = mutableListOf<String>()
        for (p in phrases) if (rest.contains(p)) { out += p; rest = rest.replace(p, " ") }
        return out + rest.split(' ').filter { it.isNotBlank() }
    }

    /** [text] has [word] at the start of one of its words (or the whole phrase). */
    private fun has(text: String, word: String): Boolean {
        var i = text.indexOf(word)
        while (i >= 0) {
            if (i == 0 || !text[i - 1].isLetterOrDigit()) return true
            i = text.indexOf(word, i + 1)
        }
        return false
    }

    /** [text] has [word] inside one of its words; only words of [INSIDE_MIN] letters or more, so a short one finds no noise. */
    private fun inWord(text: String, word: String): Boolean = word.length >= INSIDE_MIN && text.contains(word)

    private const val INSIDE_MIN = 4

    /**
     * The entries of [all] that fit [query], best first; at most [limit]. One result per name: of the results with the
     * same title (a setting found on two pages, "Watch face", "Alarm") only the best is kept. The person's own routines
     * and places are each their own thing: two routines named alike, or one named like a setting, are all found.
     */
    fun search(all: List<SearchEntry>, query: String, limit: Int = 60): List<SearchEntry> =
        all.map { it to score(it, query) }.filter { it.second > 0 }
            .sortedWith(compareByDescending<Pair<SearchEntry, Int>> { it.second }.thenBy { it.first.path.size }.thenBy { it.first.title.length })
            .map { it.first }.distinctBy { e -> if (SearchKeys.ownRow(e.key)) e.key else norm(e.title) }.take(limit)
}
