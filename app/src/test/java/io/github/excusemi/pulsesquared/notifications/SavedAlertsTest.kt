package io.github.excusemi.pulsesquared.notifications

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.insights.InsightsSettings
import io.github.excusemi.pulsesquared.messages.MessageStep
import io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider
import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines
import io.github.excusemi.pulsesquared.routine.live.AppRoutineCatalog
import io.github.excusemi.pulsesquared.routine.model.Arg
import io.github.excusemi.pulsesquared.routine.model.ParamType
import io.github.excusemi.pulsesquared.routine.model.Params
import io.github.excusemi.pulsesquared.surf.SurfStore
import io.github.excusemi.pulsesquared.testnotification.TestNotificationForm
import io.github.excusemi.pulsesquared.tide.Place
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Until 0.1.525 there were Normal, Important and Urgent: each place that kept or takes such an id buzzes once now, never nothing and never a ring. */
@RunWith(RobolectricTestRunner::class)
class SavedAlertsTest {
    private class Mem(vararg kept: Pair<String, String>) : KeyValueStore {
        val m = hashMapOf(*kept)
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys(): Set<String> = m.keys.toSet()
    }

    /** Each id of before, and the one it is now. */
    private val old = mapOf("list" to "list", "normal" to "normal", "important" to "normal", "urgent" to "normal")
    private val patterns = BuzzPatterns(Mem())
    private fun plays(id: String?) = patterns.get(id).id

    @Test fun everyOldIdPlaysAsOneOfTheThree() {
        old.forEach { (was, now) -> assertEquals(was, now, plays(was)) }
        for (id in listOf(null, "", "gone", "own:x", "long")) assertEquals("$id", BuzzPattern.NORMAL, plays(id))
        for (id in BuzzPattern.OLD) {
            val p = patterns.get(id)
            assertTrue(p.count == 1 && !p.silent && !p.ring)
            assertEquals("normal", BuzzPattern.logId(id))
        }
    }

    /** The watch step and the app's own steps keep it as text, a sent message's result as one of a list with None. */
    @Test fun aRoutinesStepsStayValidAndBuzz() {
        for ((was, now) in old) assertTrue(Params.valid(ParamType.AlertPattern, Arg.Scalar(was)) && plays(was) == now)
        val app = AutomationsProvider.provider(object : AutomationsProvider.Words { override fun t(key: String) = key })
        val send = app.actions.mapNotNull { AppRoutineCatalog.step(app, it) }.single { it.key == BuiltinRoutines.SEND }
        for (id in AutomationsProvider.NONE_FIELDS) {
            val type = send.params.single { it.id == id }.type as ParamType.Enum
            for ((was, now) in old) {
                assertTrue("$id $was", Params.valid(type, Arg.Ids(listOf(was))))
                assertEquals(listOf(now), type.options.filter { it.means(was) }.map { it.id })
            }
            assertTrue(Params.valid(type, Arg.Ids(listOf(BuzzPattern.NONE))))
            assertFalse(id, Params.valid(type, Arg.Ids(listOf("gone"))))
        }
        for ((was, now) in old) for (ok in listOf(true, false)) {
            val field = if (ok) MessageStep.SENT_PATTERN else MessageStep.FAILED_PATTERN
            assertEquals(now, plays(MessageStep.patternOf(mapOf(field to was), ok)))
            assertTrue(MessageStep.tells(mapOf(field to was), ok))
        }
    }

    @Test fun theSurfAlert() {
        val spot = Place("Example beach", 50.0, 3.0)
        val kv = Mem()
        val s = SurfStore(kv)
        for ((was, now) in old) {
            s.setPrefs(spot, s.prefs(spot).copy(pattern = was))
            assertEquals(was, now, plays(SurfStore(kv).prefs(spot).pattern))
        }
    }

    @Test fun readinessAndTheWeek() {
        val c = ApplicationProvider.getApplicationContext<Context>()
        for ((was, now) in old) {
            c.getSharedPreferences(InsightsSettings.FILE, Context.MODE_PRIVATE).edit().putString(InsightsSettings.KEY_PATTERN, was).putString(InsightsSettings.KEY_WEEKLY_PATTERN, was).commit()
            val s = InsightsSettings(c)
            assertEquals(now, plays(s.pattern))
            assertEquals(now, plays(s.weeklyPattern))
        }
        c.getSharedPreferences(InsightsSettings.FILE, Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test fun theTestNotificationAndAnAppsFilter() {
        for ((was, now) in old) {
            assertEquals(now, plays(TestNotificationForm(pattern = was).pattern))
            val f = AppFilter.decode(AppFilter(style = was, typeStyles = mapOf("calls" to was), personStyles = mapOf(Names.key("Ann") to was)).encode())!!
            for (id in listOf(f.styleFor(null, null), f.styleFor("calls", null), f.styleFor(null, "Ann"))) assertEquals(now, plays(id))
        }
    }

    /** What the app picks by itself is one of the three, and never the ring. */
    @Test fun theAppsOwnChoices() {
        val app = AutomationsProvider.provider(object : AutomationsProvider.Words { override fun t(key: String) = key })
        val defaults = app.actions.flatMap { it.fields }.filter { it.id in AutomationsProvider.PATTERN_FIELDS }.map { it.default }
        assertTrue(defaults.isNotEmpty())
        assertTrue("$defaults", defaults.all { it == "normal" || it == BuzzPattern.NONE })
        val main = java.io.File("src/main/java").walkTopDown().filter { it.extension == "kt" && it.name != "BuzzPatterns.kt" }
        assertEquals("no code uses the older ones", emptyList<String>(), main.filter { f -> Regex("BuzzPattern\\.(IMPORTANT|URGENT)\\b").containsMatchIn(f.readText()) }.map { it.name }.toList())
    }
}
