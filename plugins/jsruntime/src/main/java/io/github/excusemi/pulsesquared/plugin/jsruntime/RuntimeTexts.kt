package io.github.excusemi.pulsesquared.plugin.jsruntime

import io.github.excusemi.pulsesquared.plugin.api.EnglishEcho
import io.github.excusemi.pulsesquared.plugin.api.PluginLocale
import io.github.excusemi.pulsesquared.plugin.api.PluginStrings

/**
 * The runtime's own report and summary lines (the repositories' checks, the changes waiting for the OK) in
 * English and Dutch ([io.github.excusemi.pulsesquared.plugin.api.WatchPlugin.strings]). Validation errors of a plugin's
 * files (file, line, field) stay English: they are read by the plugin's author or an AI.
 */
object RuntimeTexts {
    val EN = mapOf(
        "report_waits" to "Waiting for your OK: {name}",
        "report_installed" to "{name} installed",
        "report_trusted_installed" to "{name} installed, off until you turn it on (trusted repository)",
        "report_trusted_installed_more" to "{name} installed (trusted repository), new: {permissions}; a new plugin stays off until you turn it on",
        "report_trusted_removed" to "{name} uninstalled: its folder is gone from {repo} (trusted repository)",
        "notice_installed" to "Installed {names}",
        "notice_installed_more" to "Installed {names} (new: {permissions})",
        "notice_removed" to "Uninstalled {names}",
        "notice_and" to "{list} and {last}",
        "github_not_reached" to "{repo}: GitHub cannot be reached",
        "github_limited" to "{repo}: GitHub refused for now (too many requests); tried again later",
        "github_not_public" to "{repo}: not reachable (repositories must be public), or it has no branch {branch}",
        "github_zip_not_fetched" to "{repo}: the repository could not be downloaded",
        "github_too_big" to "{repo}: the repository is too big to download (over {mb} MB)",
        "github_state_not_public" to "Not reachable: private or no {branch} branch. Tried again once a day; remove it if it stays so",
        "github_state_limited" to "GitHub refused for now (too many requests). Tried again in an hour",
        "github_state_failed" to "Could not be read at the last check",
        "github_state_too_big" to "Too big to download. Tried again once a day",
        "github_unreadable" to "{repo}: the download cannot be read ({reason})",
        "github_no_plugin" to "{repo}: no plugin in it (no folder holds a manifest.yaml)",
        "github_other_repo" to "{repo}: this name now belongs to another repository; nothing is taken from it (remove it and add it again to follow the new one)",
        "github_renamed" to "{repo} is now called {name}: its plugins come from there",
        "github_bad_repo" to "Not a repository: owner/name, or its github.com link",
        "github_bad_branch" to "Not a branch name",
        "refused_official_id" to "{id} is the id of a plugin from {source}: give your copy an id of its own",
        "refused_other_channel" to "{id} is already installed: {source}",
        "summary_new" to "New: {name} {version}",
        "summary_update" to "{name} {from} → {to}",
        "summary_from" to "From: {source}",
        "summary_from_path" to "From: {source} ({path})",
        "summary_added" to "Added {file}",
        "summary_removed" to "Removed {file}",
        "summary_changed" to "Changed {file} (+{added} -{removed})",
        "summary_no_longer" to "No longer asks: {permission}",
        "summary_remove" to "Remove: {name} {version}",
        "summary_folder_gone" to "Its folder {folder} is gone from where it came from",
        "summary_kept" to "Kept 7 days after, to restore",
        "source_official" to "Official",
        "source_user" to "User",
        "source_example" to "Example",
        "source_channel" to "From {channel}",
        "root" to "(root)",
        "status_waiting.one" to "{count} waiting for your OK",
        "status_waiting.other" to "{count} waiting for your OK",
        "plugin.stores.0" to "your JavaScript plugins, their approvals",
        "plugin.name" to "JavaScript runtime",
        "plugin.summary" to "Runs your own plugins written in JavaScript",
        "status_on" to "On",
        "mqtt_connected" to "MQTT connected",
        "mqtt_not_subscribed" to "MQTT: could not subscribe to {filter}",
        "mqtt_lost" to "MQTT: {why}",
        "status_off" to "Off",
        "status_on_not_running" to "On, not running",
        "status_on_no_watch" to "On, but for no watch: turn it on for a watch",
        "status_on_old_interface" to "On, not running: made for plugin interface {spi}, this app runs {api}; it runs again once its update is in",
        "status_on_check" to "On, not running: Check finds errors ({error})",
        "status_on_no_code" to "On, not running: {file} is missing",
        "status_off_why" to "Off: {why}",
        "status_off_time_limit" to "Off: took too long, stopped by the app",
        "status_off_memory_limit" to "Off: used too much memory, stopped by the app",
        "status_off_error" to "Off: stopped after an error in the plugin",
        "status_off_approval" to "Off: needs your approval again, turn it on to approve it",
        "required_fill_in" to "Fill in {name} first",
        "required_fill_in_watch" to "Fill in {name} for {watch} first",
        "status_new_version" to "a new version waits for your OK",
        "check_no_errors" to "No errors",
        "check_listens" to "Listens to: {list}",
        "check_calls" to "May call: {list}",
        "check_nothing" to "nothing",
        "check_undeclared" to "Not in manifest.yaml (refused when run): {what}",
        "stats_none" to "No runs today",
        "stats_runs.one" to "{count} run today, {avg} avg, {max} max",
        "stats_runs.other" to "{count} runs today, {avg} avg, {max} max",
        "run_no_watch" to "not done: the event is about no watch",
        "run_pinned" to "not done: you pinned it in the app for now",
        "run_done" to "done",
        "run_phone_off" to "not shown: the app may not post notifications",
        "run_failed" to "failed: {reason} {message}",
        "calendar_not_https" to "The address must start with https:// or webcal://",
    )

    val NL = mapOf(
        "report_waits" to "{name} wacht op je OK",
        "report_installed" to "{name} geïnstalleerd",
        "report_trusted_installed" to "{name} geïnstalleerd, uit tot je het aanzet (vertrouwde repository)",
        "report_trusted_installed_more" to "{name} geïnstalleerd (vertrouwde repository), nieuw: {permissions}; een nieuwe plug-in blijft uit tot je hem aanzet",
        "report_trusted_removed" to "{name} verwijderd: de map staat niet meer in {repo} (vertrouwde repository)",
        "notice_installed" to "{names} geïnstalleerd",
        "notice_installed_more" to "{names} geïnstalleerd (nieuw: {permissions})",
        "notice_removed" to "{names} verwijderd",
        "notice_and" to "{list} en {last}",
        "github_not_reached" to "{repo}: GitHub is niet bereikbaar",
        "github_limited" to "{repo}: GitHub weigert voorlopig (te veel verzoeken); later opnieuw",
        "github_not_public" to "{repo}: niet bereikbaar (repository's moeten openbaar zijn), of er is geen branch {branch}",
        "github_zip_not_fetched" to "{repo}: de repository kon niet gedownload worden",
        "github_too_big" to "{repo}: de repository is te groot om te downloaden (meer dan {mb} MB)",
        "github_state_not_public" to "Niet bereikbaar: privé of geen branch {branch}. Eens per dag opnieuw geprobeerd; verwijder hem als dat zo blijft",
        "github_state_limited" to "GitHub weigert voorlopig (te veel verzoeken). Over een uur opnieuw",
        "github_state_failed" to "Kon bij de laatste controle niet gelezen worden",
        "github_state_too_big" to "Te groot om te downloaden. Eens per dag opnieuw geprobeerd",
        "github_unreadable" to "{repo}: de download is niet leesbaar ({reason})",
        "github_no_plugin" to "{repo}: geen plug-in erin (geen map met een manifest.yaml)",
        "github_other_repo" to "{repo}: deze naam hoort nu bij een andere repository; er wordt niets uit genomen (verwijder hem en voeg hem opnieuw toe om de nieuwe te volgen)",
        "github_renamed" to "{repo} heet nu {name}: de plug-ins komen voortaan daarvandaan",
        "github_bad_repo" to "Geen repository: eigenaar/naam, of de github.com-link",
        "github_bad_branch" to "Geen geldige branchnaam",
        "refused_official_id" to "{id} is de id van een plug-in van {source}: geef je kopie een eigen id",
        "refused_other_channel" to "{id} is al geïnstalleerd: {source}",
        "summary_new" to "Nieuw: {name} {version}",
        "summary_update" to "{name} {from} → {to}",
        "summary_from" to "Van: {source}",
        "summary_from_path" to "Van: {source} ({path})",
        "summary_added" to "{file} toegevoegd",
        "summary_removed" to "{file} verwijderd",
        "summary_changed" to "{file} gewijzigd (+{added} -{removed})",
        "summary_no_longer" to "Vraagt niet meer: {permission}",
        "summary_remove" to "Verwijderen: {name} {version}",
        "summary_folder_gone" to "De map {folder} is weg waar hij vandaan kwam",
        "summary_kept" to "Daarna 7 dagen bewaard, om terug te zetten",
        "source_official" to "Officieel",
        "source_user" to "Gebruiker",
        "source_example" to "Voorbeeld",
        "source_channel" to "Van {channel}",
        "root" to "(hoofdmap)",
        "status_waiting.one" to "{count} wacht op je OK",
        "status_waiting.other" to "{count} wachten op je OK",
        "plugin.stores.0" to "je JavaScript-plug-ins en hun goedkeuringen",
        "plugin.name" to "JavaScript-runtime",
        "plugin.summary" to "Voert je eigen plug-ins in JavaScript uit",
        "status_on" to "Aan",
        "mqtt_connected" to "MQTT verbonden",
        "mqtt_not_subscribed" to "MQTT: abonneren op {filter} lukte niet",
        "mqtt_lost" to "MQTT: {why}",
        "status_off" to "Uit",
        "status_on_not_running" to "Aan, draait niet",
        "status_on_no_watch" to "Aan, maar voor geen horloge: zet hem aan voor een horloge",
        "status_on_old_interface" to "Aan, draait niet: gemaakt voor plug-in-interface {spi}, deze app gebruikt {api}; hij draait weer zodra zijn update binnen is",
        "status_on_check" to "Aan, draait niet: Controleren vindt fouten ({error})",
        "status_on_no_code" to "Aan, draait niet: {file} ontbreekt",
        "status_off_why" to "Uit: {why}",
        "status_off_time_limit" to "Uit: deed er te lang over, door de app gestopt",
        "status_off_memory_limit" to "Uit: gebruikte te veel geheugen, door de app gestopt",
        "status_off_error" to "Uit: gestopt na een fout in de plug-in",
        "status_off_approval" to "Uit: wacht opnieuw op je toestemming, zet hem aan om toe te staan",
        "required_fill_in" to "Vul eerst {name} in",
        "required_fill_in_watch" to "Vul eerst {name} in voor {watch}",
        "status_new_version" to "een nieuwe versie wacht op je OK",
        "check_no_errors" to "Geen fouten",
        "check_listens" to "Luistert naar: {list}",
        "check_calls" to "Mag aanroepen: {list}",
        "check_nothing" to "niets",
        "check_undeclared" to "Staat niet in manifest.yaml (wordt geweigerd bij het draaien): {what}",
        "stats_none" to "Vandaag niet gedraaid",
        "stats_runs.one" to "{count} keer gedraaid vandaag, gemiddeld {avg}, max {max}",
        "stats_runs.other" to "{count} keer gedraaid vandaag, gemiddeld {avg}, max {max}",
        "run_no_watch" to "niet gedaan: het event gaat over geen horloge",
        "run_pinned" to "niet gedaan: je zette het voorlopig vast in de app",
        "run_done" to "gedaan",
        "run_phone_off" to "niet getoond: de app mag geen meldingen tonen",
        "run_failed" to "mislukt: {reason} {message}",
        "calendar_not_https" to "Het adres moet met https:// of webcal:// beginnen",
    )

    val TABLE = mapOf("en" to EN, "nl" to NL)
}

/** The runtime's texts in a language: [locale] is asked at each call, so a language change shows at the next line. */
class Words(private val locale: () -> PluginLocale = { PluginLocale(listOf("en")) }) {
    private val echo = EnglishEcho()

    fun tr(key: String, vararg args: Pair<String, Any?>, count: Number? = null): String {
        val shown = PluginStrings(RuntimeTexts.TABLE, locale()).t(key, args.toMap(), count)
        if (this !== ENGLISH) echo.remember(shown, PluginStrings(RuntimeTexts.TABLE, ENGLISH_LOCALE).t(key, args.toMap(), count))
        return shown
    }

    /** [text], made of this one's texts, in English: the App log's language. */
    fun english(text: String): String = if (this === ENGLISH) text else echo.english(text)

    /** The language's own number format ("0,3" in Dutch): the first language the app asks for. */
    val numbers: java.util.Locale get() = locale().languageTags.firstOrNull()?.let(java.util.Locale::forLanguageTag) ?: java.util.Locale.ENGLISH

    /** Where a plugin came from, as a change summary names it. */
    fun source(s: PluginSource): String = when (s.kind) {
        PluginSource.Kind.EXAMPLE -> tr("source_example")
        PluginSource.Kind.FOLDER, PluginSource.Kind.IMPORT -> tr("source_user")
        PluginSource.Kind.CHANNEL -> if (s.channelUrl == Channels.OFFICIAL_ID) tr("source_official") else tr("source_channel", "channel" to (s.channel ?: s.channelUrl))
    }

    companion object {
        private val ENGLISH_LOCALE = PluginLocale(listOf("en"))
        val ENGLISH = Words()
    }
}
