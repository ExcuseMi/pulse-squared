package io.github.excusemi.pulsesquared.plugin.healthconnect

import io.github.excusemi.pulsesquared.plugin.api.PluginHost
import io.github.excusemi.pulsesquared.plugin.api.PluginStrings

/** The plugin's own texts in English and Dutch ([io.github.excusemi.pulsesquared.plugin.api.WatchPlugin.strings]). */
internal object HcTexts {
    val EN = mapOf(
        "back" to "Back",
        "turn_on_first" to "Turn the plugin on first.",
        "update_hc" to "Update Health Connect",
        "allow" to "Allow",
        "row.last_write" to "Last write",
        "row.written" to "Written",
        "never" to "never",
        "nothing_yet" to "nothing yet",
        "perm.not_installed" to "not installed on this phone",
        "perm.update" to "needs an update",
        "perm.no_watch" to "no paired watch records health data",
        "perm.allowed" to "allowed",
        "perm.none" to "no permission: nothing is written",
        "perm.missing" to "missing for {types}",
        "type.STEPS" to "steps",
        "type.HEART_RATE" to "heart rate",
        "type.RESTING_HEART_RATE" to "resting heart rate",
        "type.OXYGEN_SATURATION" to "blood oxygen",
        "type.SLEEP" to "sleep",
        "type.EXERCISE" to "workouts",
        "type.TOTAL_CALORIES" to "workout energy",
        "type.DISTANCE" to "workout distance",
        "type.RESPIRATORY_RATE" to "breathing rate",
        "type.NUTRITION" to "nutrition",
        "type.ROUTE" to "workout routes",
        "plugin.summary" to "Writes the watch's steps, heart rate, sleep and workouts to Health Connect.",
        "plugin.description" to "Writes the health data of watches with a health log to Android Health Connect, so apps such as Google Fit can show it: steps, heart rate, blood oxygen, sleep with its stages and breathing, and workouts with energy and distance. Each record is written once and replaced when its value changes.",
        "plugin.setup_needs" to "A watch with a health log and Health Connect's write permissions",
        "status.last_write" to "Last write {time}",
        "status.problem" to "Health Connect {problem}",
        "problem.not_installed" to "is not installed",
        "problem.needs_update" to "needs an update",
        "problem.no_permission" to "has no write permission for this app",
        "problem.unreadable" to "did not say which permissions it has",
        "problem.write_failed" to "write failed",
        "plugin.sends_to.0" to "Health Connect on this phone",
        "plugin.stores.0" to "which records it wrote, so none is written twice",
    )
    val NL = mapOf(
        "back" to "Terug",
        "turn_on_first" to "Zet de plug-in eerst aan.",
        "update_hc" to "Health Connect bijwerken",
        "allow" to "Toestaan",
        "row.last_write" to "Laatst geschreven",
        "row.written" to "Geschreven",
        "never" to "nooit",
        "nothing_yet" to "nog niets",
        "perm.not_installed" to "niet geïnstalleerd op deze telefoon",
        "perm.update" to "heeft een update nodig",
        "perm.no_watch" to "geen gekoppeld horloge houdt gezondheidsgegevens bij",
        "perm.allowed" to "toegestaan",
        "perm.none" to "geen toestemming: er wordt niets geschreven",
        "perm.missing" to "ontbreekt voor {types}",
        "type.STEPS" to "stappen",
        "type.HEART_RATE" to "hartslag",
        "type.RESTING_HEART_RATE" to "rusthartslag",
        "type.OXYGEN_SATURATION" to "bloedzuurstof",
        "type.SLEEP" to "slaap",
        "type.EXERCISE" to "trainingen",
        "type.TOTAL_CALORIES" to "energie van trainingen",
        "type.DISTANCE" to "afstand van trainingen",
        "type.RESPIRATORY_RATE" to "ademhaling",
        "type.NUTRITION" to "voeding",
        "type.ROUTE" to "routes van trainingen",
        "plugin.summary" to "Schrijft de stappen, hartslag, slaap en trainingen van het horloge naar Health Connect.",
        "plugin.description" to "Schrijft de gezondheidsdata van horloges met een gezondheidslog naar Android Health Connect, zodat apps zoals Google Fit ze tonen: stappen, hartslag, bloedzuurstof, slaap met de fases en ademhaling, en trainingen met energie en afstand. Elk record wordt een keer geschreven en vervangen als de waarde verandert.",
        "plugin.setup_needs" to "Een horloge met een gezondheidslog en de schrijfrechten van Health Connect",
        "status.last_write" to "Laatst geschreven {time}",
        "status.problem" to "Health Connect {problem}",
        "problem.not_installed" to "is niet geïnstalleerd",
        "problem.needs_update" to "moet bijgewerkt worden",
        "problem.no_permission" to "heeft geen schrijfrecht voor deze app",
        "problem.unreadable" to "zei niet welke rechten het heeft",
        "problem.write_failed" to "schrijven mislukt",
        "plugin.sends_to.0" to "Health Connect op deze telefoon",
        "plugin.stores.0" to "welke records het schreef, zodat geen enkel twee keer geschreven wordt",
    )
    val TABLE = mapOf("en" to EN, "nl" to NL)

    /** English, for the pure parts and their tests. */
    val english: (String, Map<String, Any?>) -> String = { k, a -> PluginStrings(TABLE, listOf("en")).t(k, a) }

    /** In the app's language: the host's when the plugin is on, else the phone's. */
    fun of(host: PluginHost?): (String, Map<String, Any?>) -> String = { k, a ->
        host?.t(k, a)?.takeIf { it != k } ?: PluginStrings(TABLE, listOf(java.util.Locale.getDefault().toLanguageTag())).t(k, a)
    }
}
