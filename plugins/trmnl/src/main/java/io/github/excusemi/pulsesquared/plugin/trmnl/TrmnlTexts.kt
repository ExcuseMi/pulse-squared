package io.github.excusemi.pulsesquared.plugin.trmnl

import io.github.excusemi.pulsesquared.plugin.api.PluginHost
import io.github.excusemi.pulsesquared.plugin.api.PluginStrings

/** The plugin's own texts in English and Dutch ([io.github.excusemi.pulsesquared.plugin.api.WatchPlugin.strings]). */
internal object TrmnlTexts {
    val EN = mapOf(
        "back" to "Back",
        "turn_on_first" to "Turn the plugin on to set it up.",
        "intro" to "Sends steps, heart rate, battery and last sync to a TRMNL private plugin (webhook). Only changed values are sent, at most every {min} minutes (TRMNL allows {perHour} per hour).", // never 1
        "shared" to "One URL for all watches",
        "per_watch" to "One URL per watch",
        "url" to "Webhook URL",
        "url_for" to "Webhook URL: {watch}",
        "interval" to "Minimum minutes between sends ({min} to {max})",
        "bad_url" to "An https URL, from the plugin's Webhook URL field on TRMNL",
        "status.failing" to "Not sent: {why}",
        "status.next_try" to "{line}, next try {time}",
        "status.sent" to "Last sent {time}",
        "status.nothing" to "On, nothing sent yet",
        "plugin.summary" to "Shows the watch's steps, heart rate and battery on a TRMNL.",
        "plugin.description" to "Pushes each watch's steps, heart rate, battery and more to a TRMNL private plugin, so a TRMNL e-paper display shows the watch without Home Assistant. It sends only what changed and stays under TRMNL's webhook limits.",
        "plugin.setup_needs" to "A TRMNL private plugin with the webhook strategy, and its webhook URL",
        "fail.rate_limited" to "rate limited",
        "fail.refused" to "refused",
        "fail.unavailable" to "not reachable",
        "plugin.sends_to.0" to "your TRMNL private plugin (webhook)",
        "plugin.stores.0" to "TRMNL webhook URLs and what was sent last",
    )
    val NL = mapOf(
        "back" to "Terug",
        "turn_on_first" to "Zet de plug-in aan om hem in te stellen.",
        "intro" to "Stuurt stappen, hartslag, batterij en laatste synchronisatie naar een privé-plug-in van TRMNL (webhook). Alleen gewijzigde waarden gaan mee, hoogstens elke {min} minuten (TRMNL laat {perHour} per uur toe).", // never 1
        "shared" to "Eén URL voor alle horloges",
        "per_watch" to "Eén URL per horloge",
        "url" to "Webhook-URL",
        "url_for" to "Webhook-URL: {watch}",
        "interval" to "Minuten tussen twee keer sturen ({min} tot {max})",
        "bad_url" to "Een https-URL, uit het veld Webhook URL van de plug-in op TRMNL",
        "status.failing" to "Niet gestuurd: {why}",
        "status.next_try" to "{line}, volgende poging {time}",
        "status.sent" to "Laatst gestuurd {time}",
        "status.nothing" to "Aan, nog niets gestuurd",
        "plugin.summary" to "Toont de stappen, hartslag en batterij van het horloge op een TRMNL.",
        "plugin.description" to "Stuurt de stappen, hartslag, batterij en meer van elk horloge naar een eigen plug-in op TRMNL, zodat een TRMNL-scherm van e-paper het horloge toont zonder Home Assistant. Het stuurt alleen wat veranderde en blijft onder de limieten die TRMNL voor binnenkomende gegevens stelt.",
        "plugin.setup_needs" to "Een eigen plug-in op TRMNL (Private Plugin, strategie Webhook) en het adres waar die gegevens ontvangt (Webhook URL)",
        "fail.rate_limited" to "te veel verzoeken",
        "fail.refused" to "geweigerd",
        "fail.unavailable" to "niet bereikbaar",
        "plugin.sends_to.0" to "je eigen plug-in op TRMNL (Private Plugin)",
        "plugin.stores.0" to "de adressen van je TRMNL-plug-in (Webhook URL) en wat het laatst gestuurd werd",
    )
    val TABLE = mapOf("en" to EN, "nl" to NL)

    /** In the app's language: the host's when the plugin is on, else the phone's. */
    fun of(host: PluginHost?): (String, Map<String, Any?>) -> String = { k, a ->
        host?.t(k, a)?.takeIf { it != k } ?: PluginStrings(TABLE, listOf(java.util.Locale.getDefault().toLanguageTag())).t(k, a)
    }
}
