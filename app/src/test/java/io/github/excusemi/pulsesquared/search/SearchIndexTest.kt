package io.github.excusemi.pulsesquared.search

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.MainRoutes
import io.github.excusemi.pulsesquared.Screens
import io.github.excusemi.pulsesquared.TabCaps
import io.github.excusemi.pulsesquared.catalog.TestCaps
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The search index: every settings page registers rows, the words and their synonyms in English and Dutch, per watch. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-420dpi")
class SearchIndexTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private val data = SearchData(
        conditions = listOf(SearchCondition("js:weather/rain_within_30", "Rain within 30 min", "Weather", "js:weather"),
            SearchCondition("plugin:home_assistant/door", "Front door open", "Home Assistant", "plugin:home_assistant")),
        plugins = listOf(SearchPlugin("home_assistant", "Home Assistant", connection = true),
            SearchPlugin("gh", "GitHub notifications", listOf("Token", "Repositories"), host = "jsruntime")),
        places = listOf("home" to "Home", "a1" to "Gym"),
        whiles = listOf(Triple("w1", "At night", listOf("Light"))),
        slots = listOf("FACE" to "Watch face", "TIDE_PORT:1" to "Tide port 1"),
        temperature = true,
    )
    private val h5600 = SearchWatch("GBX-H5600", 1, TabCaps(tide = true, worldCities = true), TestCaps.H5600_PLAIN, button = true)
    private fun index(watch: SearchWatch = h5600) = SearchRegistry.build(SearchContext(context, watch, data))
    private fun find(q: String, watch: SearchWatch = h5600) = SearchIndex.search(index(watch), q)

    /** A settings page that registers nothing fails here, and so does a new route that is neither a settings page nor said not to be. */
    @Test fun everySettingsPageRegistersRows() {
        val c = SearchContext(context, h5600, data)
        for (p in SearchRegistry.pages) assertTrue("${p.javaClass.simpleName} registers nothing", p.entries(c).isNotEmpty())
        val all = index()
        val routes = (MainRoutes.tabRoots + MainRoutes.subPages + MainRoutes.appPages).map { SearchRegistry.base(it.route) }.toSet() - SearchRegistry.NOT_SETTINGS
        val found = all.map { SearchRegistry.base(it.route) }.toSet()
        assertEquals("settings pages without a row in search", emptySet<String>(), routes - found)
        val declared = SearchRegistry.pages.flatMap { it.routes }.map(SearchRegistry::base).toSet()
        assertEquals("settings pages no contributor declares", emptySet<String>(), routes - declared)
        // Keys are unique per page: a result opens one row.
        for (p in SearchRegistry.pages) p.entries(c).let { e -> assertEquals(p.javaClass.simpleName, e.size, e.distinctBy { it.key + "@" + it.route }.size) }
    }

    /** A setting is found once by its name, at its own place: no second row of that name that starts a routine. */
    @Test fun aSettingIsFoundOnceAndNotAsANewRoutine() {
        for ((q, id) in listOf("Step reminder" to "step_reminder", "Hourly signal" to "hourly_signal")) {
            val named = find(q).filter { it.title.equals(q, ignoreCase = true) }
            assertTrue(q + named, named.any { it.key == SearchKeys.catalog(id) })
            assertTrue(q + named, named.none { it.route == Screens.Routines.route })
        }
        assertTrue(find("Face").none { it.title == "Face" && it.route == Screens.Routines.route })
        assertTrue(find("automatic").any { it.key == "routines/mine" })
        assertTrue(find("automatisch").any { it.key == "routines/mine" })
    }

    @Test fun theTestNotificationIsOnTheWatchTab() {
        val row = find("Send a test notification").first()
        assertEquals("device/test_notification", row.key)
        assertEquals(Screens.Device.route, row.route)
        assertTrue(find("Alert pattern").any { it.key == "testnotif/pattern" && it.route == Screens.TestNotification.route })
    }

    /** The text direction and the pop-up size are on Alerts, once each. */
    @Test fun theNotificationTextSettingsOpenAlerts() {
        for ((q, id) in listOf("Text direction" to "notification_language", "Pop-up size" to "notification_popup_size")) {
            val row = find(q).single { it.key == SearchKeys.catalog(id) }
            assertEquals(Screens.BuzzPatterns.route, row.route)
            assertEquals(listOf("Watch", "Messages to the watch", "Alerts", "Notification text"), row.path)
        }
    }

    @Test fun theCatalogIsFoundWithoutAnyWorkOfItsOwn() {
        // Every catalog setting this watch has is in the index, with its option values.
        val light = find("Light duration").first()
        assertEquals(SearchKeys.catalog("light_duration"), light.key)
        assertEquals(Screens.WatchSettings.route, light.route)
        assertEquals(listOf("Watch", "Watch settings", "Light"), light.path)
        assertTrue(light.words.containsAll(listOf("Short", "Long")))
        // An option value finds its setting.
        assertTrue(find("long").any { it.key == SearchKeys.catalog("light_duration") })
    }

    /** Watch widgets (its page or its row) is found by its name and by the name it had (Watch functions); the heart rate sensor on Watch settings. */
    private fun widgetsBy(vararg words: String) = words.forEach { q ->
        assertTrue("$q: ${find(q, gbx).take(3).map { it.key }}", find(q, gbx).any { it.key == "watchsettings/functions" || it.key == "functions/page" })
    }
    private val gbx = h5600.copy(catalog = TestCaps.GBX_H5600)
    @Test fun theWidgetsAreFoundByTheirOldNameToo() {
        widgetsBy("widgets", "watch widgets", "watch functions", "functions")
        assertEquals(Screens.WatchSettings.route, find("Heart rate sensor", gbx).first { it.key == SearchKeys.catalog("phone_hr_sensor") }.route)
    }
    @Test @Config(qualifiers = "+nl") fun theWidgetsAreFoundInDutch() = widgetsBy("widgets", "horlogewidgets", "horlogefuncties", "functies")
    @Test @Config(qualifiers = "+de") fun theWidgetsAreFoundInGerman() = widgetsBy("widgets", "uhr-widgets", "uhrfunktionen", "funktionen")

    /** The home screen widget is found by where it stands, in App settings; its watch choice only with a choice to make. */
    private fun homeWidgetBy(vararg words: String) = words.forEach { q ->
        assertTrue("$q: ${find(q).take(5).map { it.key }}", find(q).any { it.key == "settings/home_widget" })
    }
    @Test fun theHomeScreenWidgetIsFound() {
        homeWidgetBy("home screen widget", "widget", "home screen")
        assertTrue(find("widget strain").any { it.key == "homewidget/values" })
        assertTrue(find("widget").none { it.key == "homewidget/tap" })
        assertFalse(index().any { it.key == "homewidget/watch" })
        assertTrue(index(h5600.copy(count = 2)).any { it.key == "homewidget/watch" })
    }
    @Test @Config(qualifiers = "+nl") fun theHomeScreenWidgetIsFoundInDutch() = homeWidgetBy("widget", "startscherm")
    @Test @Config(qualifiers = "+de") fun theHomeScreenWidgetIsFoundInGerman() = homeWidgetBy("widget", "startbildschirm")

    /** Where calendar links are added: Calendars in App settings and Manage calendars under Notifications come first. */
    @Test fun addingACalendarIsFound() {
        val homes = setOf("settings/calendars")
        for (q in listOf("ics", "webcal", "agenda toevoegen", "add calendar", "calendar link", "calendars", "kalender"))
            assertTrue("$q: ${find(q).take(3).map { it.key }}", find(q).first().key in homes)
        for (q in listOf("agenda", "calendar")) assertTrue(q, find(q).map { it.key }.containsAll(homes))
    }

    /** 0.1.508 G1: nothing led to the email accounts and ntfy topics. */
    @Test fun emailAccountsAndTopicsAreFound() {
        for ((q, key) in listOf("ntfy" to "messages/ntfy", "add a topic" to "messages/ntfy", "email" to "messages/email", "mail account" to "messages/email"))
            assertTrue("$q: ${find(q).take(5).map { it.key }}", find(q).any { it.key == key && it.route == Screens.Messages.route })
    }

    @Test fun synonymsInEnglishAndDutch() {
        assertTrue("trillen finds vibration", find("trillen").any { it.key == "device/watch_sound" })
        assertTrue("buzz finds vibration", find("buzz").any { it.key == "device/watch_sound" })
        assertTrue("DND finds Do Not Disturb", find("DND").any { it.key == SearchKeys.phone(io.github.excusemi.pulsesquared.phoneevents.PhoneSource.DND) })
        assertTrue("niet storen finds Do Not Disturb", find("niet storen").any { it.title.contains("Do Not Disturb") })
        assertTrue("vrije dag finds the weekend", find("vrije dag").any { it.key == "freedays/weekend" })
        assertTrue("licht finds the light", find("licht").any { it.key == SearchKeys.catalog("auto_light") })
        assertTrue("weekend", find("weekend").any { it.key == "settings/days_off" })
    }

    /** A German word finds its thing, also written without its umlaut's dots. */
    @Test @Config(qualifiers = "+de") fun wordsInGerman() {
        assertTrue("vibrieren", find("vibrieren").any { it.key == "device/watch_sound" })
        assertTrue("nicht stören", find("nicht storen").any { it.key == SearchKeys.phone(io.github.excusemi.pulsesquared.phoneevents.PhoneSource.DND) })
        assertTrue("freier Tag", find("freier Tag").any { it.key == "freedays/weekend" })
        assertTrue("Wecker", find("Wecker").any { it.title.contains("Weckalarm") })
    }

    /** The watch's countdown timer is found by name and by countdown, on its own page from the Watch tab. */
    @Test fun theTimerIsFound() {
        val key = io.github.excusemi.pulsesquared.ui.alarms.TIMER_SEARCH_KEY
        val hit = find("Timer").first()
        assertEquals(key, hit.key)
        assertEquals(Screens.WatchTimer.route, hit.route)
        assertEquals(listOf("Watch"), hit.path)
        assertTrue(find("timer").any { it.key == key })
        assertTrue(find("countdown").any { it.key == key })
        // A watch without the timer setting has no row for it.
        assertFalse(find("Timer", h5600.copy(catalog = setOf(io.github.excusemi.pulsesquared.catalog.Capabilities.CODED_SETTINGS))).any { it.key == key })
    }

    @Test @Config(qualifiers = "+nl") fun theTimerIsFoundInDutch() {
        val key = io.github.excusemi.pulsesquared.ui.alarms.TIMER_SEARCH_KEY
        assertTrue(find("timer").any { it.key == key })
        assertTrue(find("aftellen").any { it.key == key })
    }

    /** Watch temperature is its own page, found only for a watch that gave one. */
    @Test fun theWatchTemperatureIsFound() {
        fun entries(has: Boolean) = SearchRegistry.build(SearchContext(context, h5600, data.copy(temperature = has))).filter { it.key == "device/temperature" }
        val hit = entries(true).single()
        assertEquals(Screens.WatchTemperature.route, hit.route)
        assertEquals("Watch temperature", hit.title)
        assertEquals(emptyList<SearchEntry>(), entries(false))
    }

    /** Edit Today is found by its name and opens the Today tab, where its button is marked. */
    @Test fun editTodayIsFound() {
        val hit = find("Edit Today").first()
        assertEquals(io.github.excusemi.pulsesquared.ui.today.TODAY_EDIT_KEY, hit.key)
        assertEquals(Screens.Today.route, hit.route)
        assertEquals(Screens.Today.route, hit.tab)
        assertTrue(find("add card").any { it.key == io.github.excusemi.pulsesquared.ui.today.TODAY_EDIT_KEY })
        val classic = SearchWatch("GMW-B5000", 1, TabCaps(health = false), TestCaps.of("GMW-B5000"))
        assertFalse(index(classic).any { it.key == io.github.excusemi.pulsesquared.ui.today.TODAY_EDIT_KEY })
    }

    @Test @Config(qualifiers = "+nl") fun editTodayIsFoundInDutch() {
        assertEquals(io.github.excusemi.pulsesquared.ui.today.TODAY_EDIT_KEY, find("Vandaag aanpassen").first().key)
    }

    /** Watch controls (the top bar's sheet) is found by its name on the Watch tab; its result opens the sheet. */
    @Test fun watchControlsIsFound() {
        val key = io.github.excusemi.pulsesquared.ui.device.WATCH_CONTROLS_SEARCH_KEY
        val hit = find("Watch controls").first()
        assertEquals(key, hit.key)
        assertEquals(listOf("Watch"), hit.path)
        assertEquals(Screens.Device.route, hit.tab)
    }

    @Test @Config(qualifiers = "+nl") fun watchControlsIsFoundInDutch() =
        assertEquals(io.github.excusemi.pulsesquared.ui.device.WATCH_CONTROLS_SEARCH_KEY, find("Horlogebediening").first().key)

    @Test fun healthConnectIsFoundInYourData() {
        val hit = find("Health Connect").first { it.key == "settings/health-connect" }
        assertEquals(listOf("App settings", "Your data"), hit.path)
        assertTrue(find("heart rate").any { it.key == "settings/health-connect" })
    }

    @Test @Config(qualifiers = "+nl") fun healthConnectIsFoundInDutch() {
        assertTrue(find("Health Connect").any { it.key == "settings/health-connect" })
        assertTrue(find("hartslag").any { it.key == "settings/health-connect" })
    }

    @Test fun onlyInTheListIsAPatternToFind() {
        assertTrue(find("only in the list").any { it.key == "buzz/list" })
        assertTrue(find("ring like a call").any { it.key == "buzz/ring" })
        // The older names still find the page.
        for (old in listOf("alert patterns", "important", "urgent")) assertTrue(old, find(old).any { it.key == "device/buzz_patterns" })
    }

    @Test fun kindsByNameRoutinesConditionsPluginsPlaces() {
        assertTrue(find("front door").any { it.route == Screens.Plugin.route("home_assistant") && it.icon == SearchIcon.CONDITION })
        assertTrue(find("token").any { it.route == Screens.UserPlugin.route("jsruntime", "gh") })
        assertEquals(SearchKeys.place("a1"), find("gym").first().key)
        assertTrue(find("tide port").any { it.key == SearchKeys.slot("TIDE_PORT:1") })
    }

    /** Activity and Profile and goals left the top bar: search finds both in App settings. */
    @Test fun activityAndProfileAreInAppSettings() {
        val activity = find("Activity").first { it.key == "settings/activity" }
        assertEquals(Screens.Settings.route, activity.route)
        assertEquals(listOf("App settings"), activity.path)
        assertTrue(find("Profile and goals").any { it.key == "settings/profile" && it.route == Screens.Settings.route })
    }

    @Test fun onlyWhatThisWatchHas() {
        val classic = SearchWatch("GMW-B5000", 1, TabCaps(health = false, worldCities = true, alarmCount = 5), TestCaps.of("GMW-B5000"))
        assertFalse("no profile without health data", index(classic).any { it.key == "settings/profile" })
        assertFalse("no step goal on a watch without it", index(classic).any { it.key == SearchKeys.catalog("step_goal") })
        assertTrue(index(h5600).any { it.key == "settings/profile" })
        assertFalse("no button row without the button", index(classic).any { it.key == "watchsettings/button" })
    }

    /** Find my phone by the watch's own word for it and in the three languages: the Watch button row and the idea. */
    @Test fun phoneFinderLeadsToTheWatchButtonAndTheIdea() {
        for (q in listOf("phone finder", "find phone", "find my phone", "telefoon zoeken", "Handy suchen", "Telefon suchen")) {
            val keys = find(q).map { it.key }
            assertTrue("$q: $keys", "device/button" in keys && "routines/find_phone" in keys)
            assertTrue("$q first: $keys", keys.first() in setOf("device/button", "routines/find_phone"))
        }
        assertFalse("no row without the button", index(h5600.copy(button = false)).any { it.key in setOf("device/button", "routines/find_phone") })
    }

    /** App notifications and Phone calls on the Watch tab, by the words people use. */
    @Test fun thePhoneRowsAreFound() {
        for (q in listOf("notification", "app", "WhatsApp", "message", "melding", "bericht", "Benachrichtigung", "Nachricht"))
            assertTrue(q, find(q).any { it.key == "device/app_notifications" })
        for (q in listOf("call", "phone", "bellen", "oproep", "telefoon", "Anruf", "Telefon")) assertTrue(q, find(q).any { it.key == "device/phone_calls" })
    }

    /** Phone calls on the watch, by the words for a call in the three languages. */
    @Test fun aCallLeadsToItsIdea() {
        for (q in listOf("call", "calls", "phone call", "ringing", "oproep", "bellen", "beller", "Anruf", "Anrufe", "Anrufer"))
            assertTrue("$q: ${find(q).map { it.key }}", find(q).any { it.key == "routines/calls" })
    }

    /** Phone Finder by the names it had before, too. */
    @Test fun phoneFinderIsFoundByItsOldNames() {
        for (q in listOf("Phone Finder", "watch button", "button", "horlogeknop", "knop", "Uhrtaste", "Taste"))
            assertTrue("$q: ${find(q).map { it.key }}", find(q).any { it.key == io.github.excusemi.pulsesquared.ui.device.WATCH_BUTTON_KEY })
    }

    /** The sunrise and sunset place is one row for the GBX-H5600 too, not a link to its tide port. */
    @Test fun theSunriseAndSunsetPlaceIsOneRowOnATideWatchToo() {
        val rows = index().filter { it.key == "watchsettings/almanac" }
        assertEquals(listOf("Place for sunrise and sunset"), rows.map { it.title })
        assertTrue(find("sunset").any { it.key == "watchsettings/almanac" })
    }

    @Test fun thePathNamesTheWatchWhenThereAreTwo() {
        val two = h5600.copy(count = 2)
        assertEquals(listOf("Watch (GBX-H5600)", "Watch settings", "Light"), find("Light duration", two).first().path)
        // App settings are the same for every watch.
        assertEquals(listOf("App settings"), find("Units", two).first().path)
    }

    @Test @Config(qualifiers = "+nl") fun dutchTextsAndEnglishWords() {
        // The Dutch page names, and an English word finds a Dutch row.
        assertEquals(listOf("Horloge", "Horloge-instellingen", "Licht"), find("Lichtduur").first().path)
        assertTrue("light finds Automatisch licht", find("light").any { it.key == SearchKeys.catalog("auto_light") })
        assertTrue("vibrate finds the Dutch vibration", find("vibrate").any { it.key == "device/watch_sound" })
        assertTrue("weekend", find("weekend").any { it.key == "settings/days_off" })
    }

    /** #3: Notifications and Alerts on the Watch tab, Places, Connections and Plugins in App settings; the Routines tab has the routines. */
    @Test fun everythingIsFoundInItsNewPlace() {
        fun first(q: String) = find(q).first()
        // Phone notifications are routines: the hit is on the Routines tab, none on the Watch tab without its row.
        assertTrue(find("Notifications").any { it.key == "routines/phone_notifications" })
        assertEquals(listOf("Routines"), find("Notifications").first { it.key == "routines/phone_notifications" }.path)
        assertTrue(find("Notifications").none { it.key == "device/notifications" })
        assertEquals(listOf("Watch", "Messages to the watch"), index().first { it.key == "device/buzz_patterns" }.path)
        assertEquals(listOf("Watch", "Messages to the watch", "Alerts"), first("only in the list").path)
        assertEquals(listOf("App settings", "Places and connections"), index().first { it.key == "settings/places" }.path)
        assertEquals(listOf("App settings", "Places and connections"), index().first { it.key == "settings/connections" }.path)
        assertEquals(listOf("App settings", "Places and connections"), index().first { it.key == "settings/plugins" }.path)
        assertEquals(listOf("App settings", "Places and phone"), first("gym").path.take(2))
        assertNull("App settings is above the tabs", index().first { it.key == "settings/plugins" }.tab)
        assertEquals(Screens.Device.route, index().first { it.key == "device/readiness" }.tab)
        // Nothing points at the Routines tab's old rows.
        assertFalse(index().any { it.key in setOf("routines/notifications", "routines/buzz_patterns", "routines/places", "routines/connections", "routines/plugins", "routines/readiness", "routines/weekly") })
        assertFalse(index().any { it.path.firstOrNull() == "Routines" && it.route != Screens.Routines.route })
    }

    @Test fun scoreIsPure() {
        val e = SearchEntry("k", "Do Not Disturb", path = listOf("Routines"), route = "x")
        assertTrue(SearchIndex.score(e, "dnd") > 0)
        assertTrue(SearchIndex.score(e, "niet storen") > 0)
        assertEquals(0, SearchIndex.score(e, "alarm"))
        assertTrue("the title first", SearchIndex.score(e, "Do Not") > SearchIndex.score(e, "routines"))
    }

    private val wc = io.github.excusemi.pulsesquared.ui.device.WATCH_CONTROLS_SEARCH_KEY

    /** Inside a word: "patroon" finds Meldingspatronen, "bediening" Horlogebediening; Sync now, pause and skip are found. */
    @Test @Config(qualifiers = "+nl") fun dutchInsideWordsPauseSkipAndSync() {
        assertTrue("patroon", find("patroon").any { it.key == "device/buzz_patterns" })
        assertTrue("bediening", find("bediening").any { it.key == wc })
        assertTrue(find("Nu synchroniseren").any { it.key == "$wc/sync" })
        for (q in listOf("pauze", "stil", "vergadering", "niet storen")) assertTrue(q, find(q).any { it.key == "$wc/pause" })
        for (q in listOf("overslaan", "morgen")) assertTrue(q, find(q).any { it.key == "$wc/skip" })
        assertEquals("Eenmalig", find("eenmalig").first { it.key == "alarms/exceptions" }.title)
    }

    @Test fun englishPauseSkipAndSync() {
        assertTrue(find("Sync now").any { it.key == "$wc/sync" })
        for (q in listOf("pause", "quiet", "meeting")) assertTrue(q, find(q).any { it.key == "$wc/pause" })
        for (q in listOf("skip", "tomorrow")) assertTrue(q, find(q).any { it.key == "$wc/skip" })
        assertTrue(find("controls").any { it.key == wc })
    }

    /** One result per setting: never two results with the same name (Watch face, Alarm). */
    @Test @Config(qualifiers = "+nl") fun oneResultPerName() {
        for (q in listOf("wijzerplaat", "wekker", "licht", "meldingen")) {
            val titles = find(q).map { SearchIndex.norm(it.title) }
            assertEquals(q, titles.distinct(), titles)
        }
    }

    // One result per title, except the person's own rows (routines, While routines, places): those named alike are all
    // found; the app's own pages with one name (Waypoints, under the watch and under Places) stay one.
    @Test fun ownRowsWithOneNameAreAllFoundTheAppsPagesOnce() {
        val all = listOf(
            SearchEntry("s1", "Calendar reminder", route = "settings/a"), SearchEntry("s2", "Calendar reminder", route = "settings/b"),
            SearchEntry(SearchKeys.routineRow("r1"), "Calendar reminder", route = "routines", icon = SearchIcon.ROUTINE),
            SearchEntry(SearchKeys.routineRow("r2"), "Calendar reminder", route = "routines", icon = SearchIcon.ROUTINE),
            SearchEntry(SearchKeys.whileRoutine("w1"), "Calendar reminder", route = "routines", icon = SearchIcon.ROUTINE),
            SearchEntry(SearchKeys.place("p1"), "Calendar reminder", route = "places", icon = SearchIcon.PLACE),
        )
        assertEquals(listOf("place:p1", "routine/r1", "routine/r2", "s1", "while:w1"), SearchIndex.search(all, "calendar reminder").map { it.key }.sorted())
        val pages = listOf(SearchEntry("device/waypoints", "Waypoints", route = "device", icon = SearchIcon.PLACE),
            SearchEntry("places/waypoints", "Waypoints", route = "places", icon = SearchIcon.PLACE))
        assertEquals(1, SearchIndex.search(pages, "waypoints").size)
    }
}
