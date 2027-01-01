package io.github.excusemi.pulsesquared.notifications

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.backup.AppDataFiles
import io.github.excusemi.pulsesquared.backup.ArchiveRead
import io.github.excusemi.pulsesquared.insights.InsightsSettings
import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines
import io.github.excusemi.pulsesquared.routine.store.RoutineStore
import io.github.excusemi.pulsesquared.surf.SurfStore
import io.github.excusemi.pulsesquared.ui.routine.RoutineData
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Important and Urgent of before 0.1.525 are rewritten where they are kept, once, and nothing else with them. */
@RunWith(RobolectricTestRunner::class)
class SavedAlertsUpgradeTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val kv get() = AppStores.LocalKeyValueStore(context)
    private val prefs get() = context.getSharedPreferences(InsightsSettings.FILE, Context.MODE_PRIVATE)
    private val dir = kotlin.io.path.createTempDirectory("alerts").toFile()

    private fun clear() {
        kv.let { s -> s.putAll(s.keys().associateWith { null }) }
        prefs.edit().clear().commit()
        RoutineStore.of(context).run { save(emptyList()); takeUpgraded() }
    }

    @Before fun before() = clear()
    @After fun after() { clear(); dir.deleteRecursively() }

    /** Every place in a routine that holds one, with all else a routine can have: its texts say the old words too. */
    private fun routines(list: String, normal: String, important: String, urgent: String) = """{"v":1,"routines":[""" +
        """{"id":"r1","name":"urgent","on":true,"watch":"w1","trigger":{"key":"app:ntfy/message","args":{"priority":["urgent"]}},""" +
        """"conditions":[{"key":"app:phone/dnd","not":true}],"otherwise":{"wait":30},"steps":[""" +
        """{"key":"app:watch/message","args":{"pattern":"$urgent","text":"urgent","title":"important"},"id":"s1","stopOnFail":true},""" +
        """{"key":"app:watch/buzz","args":{"pattern":"$important"},"id":"s2"},""" +
        """{"key":"app:messages/send","args":{"body":"important","channel":"sms","pattern_failed":["$urgent"],"pattern_sent":["$important"]},"id":"s3"}],""" +
        """"origin":"app:suggest/ntfy_urgent","summary":"When urgent"},""" +
        """{"id":"r2","on":false,"watch":"*","trigger":{"key":"app:phone/notification"},"steps":[{"key":"app:phone/forward","args":{"app_name":"true","pattern":"$list"},"id":"s1"},""" +
        """{"key":"app:phone/forward","args":{"pattern":"$normal"},"id":"s2"},{"key":"js:lamp/blink","args":{"pattern":"$urgent"},"id":"s3"}]}]}"""

    private val old = routines("list", "normal", "important", "urgent")
    /** The step of a plugin waits until its params are known. */
    private val now = routines("list", "normal", "normal", "normal").replace("js:lamp/blink\",\"args\":{\"pattern\":\"normal\"", "js:lamp/blink\",\"args\":{\"pattern\":\"urgent\"").withCalls()

    /** The forward steps with their choice for calls: as the calls were. */
    private fun String.withCalls() = replace("\"app_name\":\"true\",\"pattern\":\"list\"", "\"app_name\":\"true\",\"pattern\":\"list\",\"calls\":\"list\"")
        .replace("\"pattern\":\"normal\"},\"id\":\"s2\"},{\"key\":\"js", "\"pattern\":\"normal\",\"calls\":\"ring\"},\"id\":\"s2\"},{\"key\":\"js")

    private fun callRoutine(args: String) = """{"v":1,"routines":[{"id":"c1","on":true,"watch":"*","trigger":{"key":"app:phone/call"},"steps":[{"key":"app:phone/forward"$args,"id":"s1"}]}]}"""

    /** A call rang whatever its routine said, and only Only in the list kept it silent: so it stays, once. */
    @Test fun aCallRoutineGoesOnAsItWasOnce() {
        for ((before, after) in listOf(""","args":{"pattern":"normal"}""" to "ring", ""","args":{"pattern":"urgent"}""" to "ring", ""","args":{"pattern":"ring"}""" to "ring", "" to "ring",
            ""","args":{"pattern":"list"}""" to "list")) {
            val file = File(dir, "calls.json").apply { writeText(callRoutine(before)) }
            val store = RoutineStore(file)
            fun args() = com.google.gson.JsonParser.parseString(file.readText()).asJsonObject.getAsJsonArray("routines")[0].asJsonObject.getAsJsonArray("steps")[0].asJsonObject.get("args").toString()
            assertEquals(before, """{"calls":"$after"}""", args())
            val count = store.takeUpgraded()
            assertEquals(mapOf(after to 1), count.calls)
            assertTrue(count.line(), count.line().startsWith("Alerts saved by an older version: ") && count.line().endsWith("the calls of routines as they were: 1 $after"))
            assertFalse("a second start", RoutineStore(file).takeUpgraded().any)
            // The person picks another: kept over a save and every later start.
            for (pick in listOf("normal", "list", "ring")) {
                store.update("c1") { r -> r.copy(steps = r.steps.map { it.copy(call = it.call.with("calls", io.github.excusemi.pulsesquared.routine.model.Arg.Scalar(pick))) }) }
                assertEquals("""{"calls":"$pick"}""", args())
                assertFalse(RoutineStore(file).takeUpgraded().any)
                assertEquals("""{"calls":"$pick"}""", args())
            }
        }
    }

    /** A routine on apps: its messages keep their choice, its calls get theirs; changing one later leaves the other. */
    @Test fun aRoutineOfMessagesAndCallsKeepsBoth() {
        val file = File(dir, "mixed.json").apply { writeText(callRoutine(""","args":{"pattern":"normal"}""").replace("app:phone/call", "app:phone/notification")) }
        val store = RoutineStore(file)
        fun both() = RoutineStore(file).all.value.single().steps.single().call.let { c ->
            io.github.excusemi.pulsesquared.routine.live.PhoneRoutines.run { alertOf(c, ringing = false) to alertOf(c, ringing = true) } }
        fun pick(param: String, to: String) = store.update("c1") { r -> r.copy(steps = r.steps.map { it.copy(call = it.call.with(param, io.github.excusemi.pulsesquared.routine.model.Arg.Scalar(to))) }) }
        assertEquals("normal" to "ring", both())
        pick("pattern", "list")
        assertEquals("list" to "ring", both())
        pick("calls", "normal")
        assertEquals("list" to "normal", both())
    }

    /** A backup from before: its call routine rings on, one restored later with the person's choice keeps that. */
    @Test fun anOldBackupKeepsItsCallsRinging() {
        val zip = File(context.cacheDir, "calls.zip")
        AppDataFiles.export(context, Uri.fromFile(zip))
        val c = (AppDataFiles.read(context, Uri.fromFile(zip)) as ArchiveRead.Ok).content
        for ((file, calls) in listOf(callRoutine(""","args":{"pattern":"normal"}""") to "ring", callRoutine(""","args":{"pattern":"list"}""") to "list", callRoutine(""","args":{"calls":"normal"}""") to "normal")) {
            AppDataFiles.import(context, c.copy(routines = file), emptyMap())
            assertEquals(calls, io.github.excusemi.pulsesquared.routine.live.PhoneRoutines.alertOf(RoutineStore.of(context).all.value.single().steps.single().call, ringing = true))
            assertTrue(File(context.filesDir, RoutineStore.FILE).readText().contains("\"calls\":\"$calls\""))
        }
    }

    @Test fun aRoutinesFileIsRewrittenBeforeItIsReadAndOnlyOnce() {
        val file = File(dir, "routines.json").apply { writeText(old) }
        val store = RoutineStore(file)
        assertEquals(now, file.readText())
        assertEquals(mapOf("important" to 2, "urgent" to 2), store.takeUpgraded().ids)
        assertEquals("r1 has its idea still, so it is not offered again", "r1", RoutineData.made(store.all.value, BuiltinRoutines.SUGGEST + "/ntfy_urgent"))
        assertEquals(listOf(true, false), store.all.value.map { it.on })
        // A second start: nothing to do, nothing written.
        file.setLastModified(1_000_000)
        assertFalse(RoutineStore(file).takeUpgraded().any)
        assertEquals(1_000_000, file.lastModified())
        // The plugin runs: its step too, then nothing more.
        fun plugins() = store.upgradePlugins { key, param -> key == "js:lamp/blink" && param == "pattern" }
        assertEquals(mapOf("urgent" to 1), plugins().ids)
        assertEquals(routines("list", "normal", "normal", "normal").withCalls(), file.readText())
        assertFalse(plugins().any)
    }

    @Test fun aFileThatDoesNotReadOrCannotBeWrittenStaysAsItWas() {
        val broken = File(dir, "routines.json").apply { writeText(old.dropLast(5)) }
        assertFalse(RoutineStore(broken).takeUpgraded().any)
        assertEquals(old.dropLast(5), broken.readText())
        // Nothing can take the place of the new file's name: the old one stays, and it still plays as Buzz.
        val file = File(dir, "kept.json").apply { writeText(old) }
        File(dir, "kept.json.tmp").mkdirs()
        val store = RoutineStore(file)
        assertEquals(old, file.readText())
        val c = store.takeUpgraded()
        assertTrue(c.ids.isEmpty() && c.failed.size == 1)
        assertEquals(2, store.all.value.size)
        assertEquals("normal", BuzzPatterns(kv).get((store.all.value[0].steps[0].call.arg("pattern") as io.github.excusemi.pulsesquared.routine.model.Arg.Scalar).v).id)
    }

    private val surf = """{"50.00,3.00":{"phases":"HIGH","from":480,"pattern":"%s"},"51.00,3.00":{"from":600}}"""

    @Test fun theSettingsAreRewrittenOnceWithOneLineOfCounts() {
        kv.put(SurfStore.PREFS, surf.format("important"))
        kv.put(BuzzPatterns.DND_KEY, """{"important":"normal"}""")
        kv.put("units_miles", "false")
        prefs.edit().putString(InsightsSettings.KEY_PATTERN, "urgent").putString(InsightsSettings.KEY_WEEKLY_PATTERN, "list").putBoolean("weekly", true).commit()
        assertEquals("Alerts saved by an older version: 1 important, 1 urgent now buzz; during Do Not Disturb now buzz", SavedAlerts.run(context))
        assertEquals(surf.format("normal"), kv.get(SurfStore.PREFS))
        assertEquals("buzz", kv.get(BuzzPatterns.DND_KEY))
        assertEquals("false", kv.get("units_miles"))
        assertEquals(mapOf("pattern" to "normal", "weekly_pattern" to "list", "weekly" to true), prefs.all)
        assertNull("a second start", SavedAlerts.run(context))
    }

    @Test fun eachOldChoiceForDoNotDisturb() {
        for ((json, to) in listOf("""{"normal":"list"}""" to "list", """{"urgent":"important"}""" to "buzz", """{"normal":"urgent"}""" to null)) {
            kv.put(BuzzPatterns.DND_KEY, json)
            SavedAlerts.run(context)
            assertEquals(json, to, kv.get(BuzzPatterns.DND_KEY))
            assertNull(SavedAlerts.run(context))
        }
    }

    /** The quieter choice wins; where something still buzzed before, the Alerts page says so until the person picks. */
    @Test fun aQuieterChoiceIsSaidUntilThePersonPicks() {
        val st = BuzzPatterns(kv)
        for ((json, said) in listOf("""{"normal":"list"}""" to true, """{"urgent":"list"}""" to true, """{"normal":"list","important":"list","urgent":"normal"}""" to true,
            """{"normal":"list","important":"list","urgent":"list"}""" to false, """{"urgent":"normal"}""" to false, """{"normal":"urgent"}""" to false)) {
            kv.put(BuzzPatterns.DND_KEY, json)
            assertEquals("$json, not rewritten yet", said, st.dndQuieter())
            SavedAlerts.run(context)
            assertEquals(json, said, st.dndQuieter())
            SavedAlerts.run(context)
            assertEquals("$json, a later start", said, st.dndQuieter())
            st.setDnd(if (said) st.dnd() else DndChoice.ALWAYS)
            assertEquals("picked, the same one too", false, st.dndQuieter())
        }
    }

    @Test fun settingsThatCannotBeWrittenStayAndAreSaid() {
        val m = mapOf(SurfStore.PREFS to surf.format("urgent"), BuzzPatterns.DND_KEY to """{"normal":"list"}""")
        val full = object : KeyValueStore {
            override fun get(key: String) = m[key]
            override fun put(key: String, value: String) = error("full")
            override fun delete(key: String) = error("full")
        }
        assertEquals("Alerts saved by an older version: the settings (IllegalStateException) not rewritten, read as buzz", SavedAlerts.run(context, full))
    }

    /** A backup made by an older version: rewritten as it comes in, the routines too. */
    @Test fun anOldBackupComesInAsItIsNow() {
        val zip = File(context.cacheDir, "old.zip")
        AppDataFiles.export(context, Uri.fromFile(zip))
        val c = (AppDataFiles.read(context, Uri.fromFile(zip)) as ArchiveRead.Ok).content
        AppDataFiles.import(context, c.copy(settings = c.settings + mapOf(SurfStore.PREFS to surf.format("urgent"), BuzzPatterns.DND_KEY to """{"urgent":"list"}"""), routines = old), emptyMap())
        assertEquals(now, File(context.filesDir, RoutineStore.FILE).readText())
        assertEquals("list", kv.get(BuzzPatterns.DND_KEY))
        assertEquals(surf.format("normal"), kv.get(SurfStore.PREFS))
        assertNull("nothing left for the next start", SavedAlerts.run(context))
    }

    /** The app's start does it before a routine is read. */
    @Test fun theAppsStartDoesIt() {
        val t = File("src/main/java/io/github/excusemi/pulsesquared/GShockApplication.kt").readText()
        val at = t.indexOf("SavedAlerts.run(")
        assertTrue(at > 0 && at < t.indexOf("LiveRoutines.").let { if (it < 0) Int.MAX_VALUE else it })
    }
}
