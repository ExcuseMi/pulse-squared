package io.github.excusemi.pulsesquared.plugin.jsruntime

import io.github.excusemi.pulsesquared.plugin.api.ActorType
import io.github.excusemi.pulsesquared.plugin.api.EventActor
import io.github.excusemi.pulsesquared.plugin.api.EventKind
import io.github.excusemi.pulsesquared.plugin.api.EventContext
import io.github.excusemi.pulsesquared.plugin.api.EventRecord
import io.github.excusemi.pulsesquared.plugin.api.PairedWatch
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import io.github.excusemi.pulsesquared.plugin.api.WatchNotification
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** manifest.yaml settings / uses and pack.yaml variables: typed, checked with file, line and field, read by the code. */
class SettingFieldsTest {
    private val settings = """
        settings:
          - key: greeting
            type: text
            label: greeting_label
            default: Hello
          - key: goal
            type: number
            min: 1000
            max: 20000
            default: 8000
          - key: loud
            type: boolean
          - key: mode
            type: choice
            options: [short, long]
            default: long
        uses: [city]
    """.trimIndent()

    private val pack = "id: mine\nname: Mine\nversion: 1.0.0\nvariables:\n  - key: city\n    type: text\n    default: Oakvale\n  - key: unused\n    type: boolean\n"
    private val code = "on('WATCH_BUTTON_PRESSED', () => { const s = settings; watch.notify('T', [s.greeting, s.goal, s.loud, s.mode, s.city, s.unused].join(' '), { reason: 'test' }); });\n"

    @Test fun theFieldsParseTyped() {
        val m = (ManifestParser.parse(PluginLibraryTest.manifest("note", extra = "\n" + settings)) as ManifestResult.Ok).manifest
        assertEquals(listOf("greeting", "goal", "loud", "mode"), m.settings.map { it.key })
        assertEquals(listOf("Hello", 8000, false, "long"), m.settings.map { it.default })
        assertEquals(listOf("city"), m.uses)
        val goal = m.settings[1]
        assertEquals(12000, goal.accept("12000"))
        assertEquals(null, goal.accept(50))
        assertEquals(null, m.settings[3].accept("medium"))
        assertEquals(true, m.settings[2].accept(true))
    }

    @Test fun aCalendarSettingTakesOnlyCalendarIdsAndHasNoDefault() {
        val m = (ManifestParser.parse(PluginLibraryTest.manifest("note", extra = "\nsettings:\n  - key: only\n    type: calendars\n  - key: main\n    type: calendar\n")) as ManifestResult.Ok).manifest
        assertEquals(listOf(SettingField.Type.CALENDARS, SettingField.Type.CALENDAR), m.settings.map { it.type })
        assertEquals(listOf<Any?>(emptyList<String>(), ""), m.settings.map { it.default })
        val (only, main) = m.settings
        // Each id once, in the order picked; a name is not an id.
        assertEquals(listOf("phone:1", "link:lab3"), only.accept(listOf("phone:1", "link:lab3", "phone:1")))
        assertEquals(emptyList<String>(), only.accept(emptyList<String>()))
        assertEquals(null, only.accept(listOf("Family")))
        assertEquals(null, only.accept("phone:1"))
        assertEquals("link:lab3", main.accept("link:lab3"))
        assertEquals("", main.accept(""))
        assertEquals(null, main.accept("Family"))
        val bad = ManifestParser.parse(PluginLibraryTest.manifest("note", extra = "\nsettings:\n  - key: only\n    type: calendars\n    default: Family\n")) as ManifestResult.Invalid
        assertTrue(bad.errors.toString(), bad.errors.any { it.toString().contains("settings[0].default: a calendar setting has no default") })
    }

    @Test fun theValuesOfACalendarSettingAreKeptAsIdsAndGivenToTheCodeWithTheirNames() {
        val host = FakeHost()
        val store = SettingValues(host.storage())
        val only = SettingField("only", SettingField.Type.CALENDARS, "Only", emptyList<String>())
        val main = SettingField("main", SettingField.Type.CALENDAR, "Main", "")
        val ps = PluginSettings(listOf(only, main), null, null, emptyList())
        assertTrue(store.set("note", null, only, listOf("phone:1", "link:a")))
        assertTrue(store.set("note", null, main, "link:a"))
        assertTrue(!store.set("note", null, main, "Bins"))
        assertEquals(mapOf("only" to listOf("phone:1", "link:a"), "main" to "link:a"), ps.values(store, "note"))
        val names = mapOf("phone:1" to "Family", "link:a" to "Bins")
        assertEquals(
            mapOf("only" to listOf(mapOf("id" to "phone:1", "name" to "Family"), mapOf("id" to "link:a", "name" to "Bins")), "main" to mapOf("id" to "link:a", "name" to "Bins")),
            ps.forCode(store, "note", names),
        )
        // None picked: no calendar, an empty list.
        assertTrue(store.set("note", null, main, ""))
        assertTrue(store.set("note", null, only, emptyList<String>()))
        assertEquals(mapOf("only" to emptyList<Any>(), "main" to null), ps.forCode(store, "note", names))
    }

    @Test fun badFieldsNameFileLineAndField() {
        val bad = "\nsettings:\n  - key: a\n    type: colour\n  - key: b\n    type: choice\n  - key: c\n    type: number\n    max: 5\n    default: 9\n  - key: d\n    type: text\n    size: 3\n"
        val r = ManifestParser.parse(PluginLibraryTest.manifest("note", extra = bad)) as ManifestResult.Invalid
        val shown = r.errors.map { it.toString() }
        assertTrue(shown.toString(), shown.any { it.startsWith("manifest.yaml:11 settings[0].type") })
        assertTrue(shown.toString(), shown.any { it.contains("settings[1].options: a choice needs its options") })
        assertTrue(shown.toString(), shown.any { it.startsWith("manifest.yaml:17 settings[2].default") })
        assertTrue(shown.toString(), shown.any { it.contains("settings[3].size: unknown field") })
    }

    @Test fun usesNeedsTheVariableInThePack() = runBlocking {
        val tree = mapOf(
            "p/pack.yaml" to pack,
            "p/note/manifest.yaml" to PluginLibraryTest.manifest("note", extra = "\nuses: [town]\n"),
            "p/note/index.js" to code,
        ).mapValues { it.value.toByteArray() }
        val p = PluginTree.scan(tree).plugins.single()
        val errors = PluginCheck.check(p.files, QuickJsEngine()).errors.map { it.toString() }
        assertTrue(errors.toString(), errors.any { it.contains("uses: town: not a variable of the pack's pack.yaml") })
        val loose = PluginFiles(mapOf(Manifest.FILE to PluginLibraryTest.manifest("note", extra = "\nuses: [city]\n"), "index.js" to code))
        assertTrue(PluginCheck.check(loose, QuickJsEngine()).errors.any { it.field == "uses" })
    }

    @Test fun theCodeReadsItsSettingsAndThePacksVariablesAsTheyAreSet() = runBlocking {
        val host = FakeHost()
        val w = WatchId("gshock-aabbccddeeff")
        var n = 0
        fun press() = WatchEvent.Logged(EventRecord("e${++n}", EventKind.WATCH_BUTTON_PRESSED, EventActor(ActorType.WATCH, w.key, "Watch"), 1_000L, "UTC", w, null, null, 0, null, null, emptyMap(), null, null, null, null, null, null))
        val tree = mapOf(
            "p/pack.yaml" to pack,
            "p/note/manifest.yaml" to PluginLibraryTest.manifest("note", extra = "\n" + settings),
            "p/note/index.js" to code,
            "p/other/manifest.yaml" to PluginLibraryTest.manifest("other", extra = "\nuses: [city]\n"),
            "p/other/index.js" to "on('WATCH_BUTTON_PRESSED', () => { watch.notify('T', 'other ' + settings.city, { reason: 'test' }); });\n",
        ).mapValues { it.value.toByteArray() }
        val store = UserPluginStore(host.storage())
        PluginTree.scan(tree).plugins.forEach { store.save(StoredPlugin(it.id, it.files, on = true, approved = setOf("event:WATCH_BUTTON_PRESSED", "watch.notify"))) }
        val rt = JsRuntimePlugin(QuickJsEngine()) { 1L }
        rt.activate(host)
        fun texts() = host.writes.map { (it.what as WatchNotification).text }.sorted().also { host.writes.clear() }

        rt.onEvent(press())
        // Defaults; a pack variable it does not list under uses stays out of reach (the empty last word).
        assertEquals(listOf("Hello 8000 false long Oakvale ", "other Oakvale"), texts())
        assertEquals(listOf("greeting", "goal", "loud", "mode"), rt.views["mine__note"]!!.settings.own.map { it.key })
        assertEquals(listOf("city"), rt.views["mine__note"]!!.settings.variables.map { it.key })

        rt.setSetting("mine__note", "greeting", "Hi", pack = false)
        rt.setSetting("mine__note", "goal", "12000", pack = false)
        rt.setSetting("mine__note", "loud", true, pack = false)
        rt.setSetting("mine__note", "mode", "short", pack = false)
        rt.setSetting("mine__note", "city", "Bruges", pack = true)
        // Refused: out of range, not an option, a variable it does not use.
        rt.setSetting("mine__note", "goal", "50", pack = false)
        rt.setSetting("mine__note", "mode", "medium", pack = false)
        rt.setSetting("mine__note", "unused", true, pack = true)
        rt.onEvent(press())
        // Read at each event, no restart; the pack's variable is the other plugin's too.
        assertEquals(listOf("Hi 12000 true short Bruges ", "other Bruges"), texts())
        assertEquals("Bruges", rt.views["mine__other"]!!.values["city"])
        rt.deactivate()
    }

    @Test fun aPerWatchSettingHasAValuePerPairedWatchReadAsAnObjectAndASecretOneStaysMaskedAndApart() = runBlocking {
        val a = WatchId("gshock-aaaaaaaaaaaa")
        val b = WatchId("gshock-bbbbbbbbbbbb")
        val host = FakeHost()
        host.contextNow = EventContext.of(listOf(PairedWatch(a, "Watch A", emptySet(), connected = true), PairedWatch(b, "Watch B", emptySet(), connected = false)))
        val extra = "\nsettings:\n  - key: goal\n    type: number\n    per_watch: true\n    default: 8000\n  - key: token\n    type: secret\n    per_watch: true\n  - key: name\n    type: text\n    default: me\n"
        val code = "on('WATCH_BUTTON_PRESSED', (e) => { const s = settings; log(JSON.stringify(s.goal) + ' ' + s.token[e.watch] + ' ' + s.name); watch.notify('T', String(s.goal[e.watch] ?? 'none'), { reason: 'test' }); });\n"
        val files = PluginFiles(mapOf(Manifest.FILE to PluginLibraryTest.manifest("note", extra = extra), "index.js" to code))
        UserPluginStore(host.storage()).save(StoredPlugin("note", files, on = true, approved = setOf("event:WATCH_BUTTON_PRESSED", "watch.notify")))
        val rt = JsRuntimePlugin(QuickJsEngine()) { 1L }
        rt.activate(host)
        // The page has a field per paired watch, named after it.
        assertEquals(listOf(a.key to "Watch A", b.key to "Watch B"), rt.views["note"]!!.watches)
        var n = 0
        fun press(w: WatchId) = WatchEvent.Logged(EventRecord("e${++n}", EventKind.WATCH_BUTTON_PRESSED, EventActor(ActorType.WATCH, w.key, "Watch"), 1_000L, "UTC", w, null, null, 0, null, null, emptyMap(), null, null, null, null, null, null))
        rt.onEvent(press(a))
        assertEquals("none", (host.writes.single().what as WatchNotification).text)
        assertEquals(listOf("log: {} undefined me"), rt.views["note"]!!.runs.first().lines.filter { it.startsWith("log: ") })
        host.writes.clear()

        rt.setSetting("note", "goal", "12000", pack = false, watch = a.key)
        rt.setSetting("note", "goal", "6000", pack = false, watch = b.key)
        rt.setSetting("note", "token", "hunter2-token", pack = false, watch = a.key)
        // Refused: no watch for a per-watch one, a watch for a plain one, a watch not paired.
        rt.setSetting("note", "goal", "7000", pack = false)
        rt.setSetting("note", "name", "you", pack = false, watch = a.key)
        rt.setSetting("note", "goal", "7000", pack = false, watch = "gshock-cccccccccccc")
        rt.onEvent(press(a))
        rt.onEvent(press(b))
        assertEquals(listOf("12000", "6000"), host.writes.map { (it.what as WatchNotification).text })
        // The secret is masked in the run's log line.
        assertEquals(listOf("log: {\"${a.key}\":12000,\"${b.key}\":6000} ${Secrets.MARK} me"), rt.views["note"]!!.runs[1].lines.filter { it.startsWith("log: ") })
        assertEquals(mapOf(a.key to 12000, b.key to 6000), rt.views["note"]!!.values["goal"])
        // Kept per plugin and watch; the secret under a key that says secret (Export data leaves it out).
        val st = host.storage()
        assertTrue(st.get("note.watch_settings")!!.contains("12000"))
        assertTrue(st.get("note.watch_secret")!!.contains("hunter2-token"))
        assertTrue(st.keys().filter { "secret" !in it }.none { st.get(it)!!.contains("hunter2-token") })
        rt.deactivate()
    }

    @Test fun perWatchIsForAPluginsOwnSettingsOnly() {
        val ok = (ManifestParser.parse(PluginLibraryTest.manifest("note", extra = "\nsettings:\n  - key: goal\n    type: number\n    per_watch: true\n")) as ManifestResult.Ok).manifest
        assertTrue(ok.settings.single().perWatch)
        val bad = ManifestParser.parse(PluginLibraryTest.manifest("note", extra = "\nsettings:\n  - key: goal\n    type: number\n    per_watch: often\n")) as ManifestResult.Invalid
        assertTrue(bad.errors.toString(), bad.errors.any { it.field == "settings[0].per_watch" })
        val packErrors = mutableListOf<ManifestError>()
        PackParser.parse("id: mine\nname: Mine\nversion: 1.0.0\nvariables:\n  - key: city\n    type: text\n    per_watch: true\n").let { packErrors += it.second }
        assertTrue(packErrors.toString(), packErrors.any { it.field == "variables[0].per_watch" && it.message.contains("only in manifest.yaml settings") })
    }
}
