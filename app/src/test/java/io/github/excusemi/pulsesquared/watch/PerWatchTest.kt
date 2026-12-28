package io.github.excusemi.pulsesquared.watch

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/** Each watch's feature store and work; one watch: its work runs once, as its own. */
class PerWatchTest {
    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys(): Set<String> = m.keys.toSet()
    }

    @Test fun aWatchPairedAgainTakesTheFeatureValuesWrittenUnderItsTemporaryId() {
        val global = Mem().apply {
            put("temp/hr_sensor", "always"); put("temp/hr_sensor_night_read", "5"); put("old/hr_sensor", "off")
            put("lastTimeZone_temp", "Europe/Brussels|3600|9"); put("lastTimeZone_old", "Europe/Brussels|3600|1")
            put("lastTimeSync_temp", "rec"); put("other/hr_sensor", "auto")
        }
        assertEquals(3, PerWatch.mergeInto(global, "temp", "old"))
        assertEquals("the watch's own choice stays", "off", global.get("old/hr_sensor"))
        assertEquals("5", global.get("old/hr_sensor_night_read"))
        assertEquals("the newer time sync replaces the old one", "Europe/Brussels|3600|9", global.get("lastTimeZone_old"))
        assertEquals("rec", global.get("lastTimeSync_old"))
        assertEquals(setOf("old/hr_sensor", "old/hr_sensor_night_read", "lastTimeZone_old", "lastTimeSync_old", "other/hr_sensor"), global.keys())
    }

    /** "SyncsToday_<id>" and the like stayed under the new address's own id: a removed watch without data later on. */
    @Test fun aWatchPairedAgainLeavesNoFeatureValueUnderItsNewAddress() {
        val from = WatchKeys.of("CC:00:00:00:00:03"); val to = WatchKeys.of("AA:00:00:00:00:01")
        val m = LinkedHashMap<String, String>()
        val kv = object : KeyValueStore {
            override fun get(key: String) = m[key]
            override fun put(key: String, value: String) { m[key] = value }
            override fun delete(key: String) { m.remove(key) }
            override fun keys(): Set<String> = m.keys.toSet()
        }
        m["SyncsToday_$from"] = "new"; m["SyncsToday_$to"] = "kept"; m["links.$from"] = "[1]"
        m["plugin.x.topics.$from"] = "the plugin's"
        PerWatch.mergeInto(kv, from, to)
        assertEquals(mapOf("SyncsToday_$to" to "kept", "links.$to" to "[1]", "plugin.x.topics.$from" to "the plugin's"), m.toMap())
    }

    @Before fun setUp() {
        PerWatch.resetForTest()
    }

    @After fun tearDown() = setUp()

    // The link-up work of a link that dropped does not run on the next one (a quick drop and return).
    @Test fun theLinkUpWorkBelongsToItsOwnLink() {
        PerWatch.linkUp("aa:bb")
        val first = PerWatch.link("AA:BB")
        org.junit.Assert.assertTrue(PerWatch.sameLink("aa:bb", first))
        PerWatch.linkDown("AA:BB")
        org.junit.Assert.assertFalse("dropped", PerWatch.sameLink("AA:BB", first))
        PerWatch.linkUp("AA:BB")
        org.junit.Assert.assertFalse("a new link since", PerWatch.sameLink("AA:BB", first))
        org.junit.Assert.assertTrue(PerWatch.sameLink("AA:BB", PerWatch.link("AA:BB")))
    }

    @Test fun theFirstWatchKeepsTheStoredValuesOfBeforeAndTheOtherStartsEmpty() {
        val global = Mem().apply { put("autolight.on", "true") }
        val first = PerWatch.Scoped(global, "watch-a", owner = "watch-a")
        val second = PerWatch.Scoped(global, "watch-b", owner = "watch-a")
        assertEquals("true", first.get("autolight.on"))
        assertNull(second.get("autolight.on"))
        second.put("autolight.on", "false")
        first.put("autolight.on", "false")
        assertEquals("false", global.get("watch-b/autolight.on"))
        assertEquals("the value of before stays until the first watch's own replaces it", "false", first.get("autolight.on"))
        first.delete("autolight.on")
        assertNull(first.get("autolight.on"))
        assertEquals("false", second.get("autolight.on"))
    }

    @Test fun oneWatchsWorkRunsOnceAsItsOwn(): Unit = runBlocking {
        PerWatch.linkUp("AA:00:00:00:00:01")
        val runs = mutableListOf<String?>()
        PerWatch.onWatch = { address, block -> runs += "on $address"; block() }
        PerWatch.eachLive { runs += "run $it" }
        assertEquals(listOf<String?>("on AA:00:00:00:00:01", "run AA:00:00:00:00:01"), runs)
    }

    @Test fun withSeveralWatchesTheWorkRunsForEachConnectedAlwaysConnectedWatch(): Unit = runBlocking {
        PerWatch.linkUp("aa:00:00:00:00:01")
        PerWatch.linkUp("BB:00:00:00:00:02")
        PerWatch.linkDown("BB:00:00:00:00:02")
        PerWatch.linkUp("CC:00:00:00:00:03")
        val runs = mutableListOf<String>()
        PerWatch.onWatch = { address, block -> runs += "on $address"; block() }
        PerWatch.eachLive { runs += "run" }
        assertEquals(setOf("on AA:00:00:00:00:01", "on CC:00:00:00:00:03", "run"), runs.toSet())
        assertEquals(4, runs.size)
    }

    // A removed watch's "it was connected": its link up now (always-connected or a visit), never a session kept while it redials.
    @Test fun linkUpNowFollowsTheLinkNotTheSession() {
        val a = "aa:00:00:00:00:01"
        org.junit.Assert.assertFalse(PerWatch.linkUpNow(a))
        PerWatch.linkUp(a)
        org.junit.Assert.assertTrue(PerWatch.linkUpNow(a))
        PerWatch.linkDown(a)
        org.junit.Assert.assertFalse("a dropped link with its session kept is not connected", PerWatch.linkUpNow(a))
        PerWatch.visitStarted("BB:00:00:00:00:02")
        org.junit.Assert.assertTrue(PerWatch.linkUpNow("bb:00:00:00:00:02"))
        PerWatch.visitEnded("BB:00:00:00:00:02")
        org.junit.Assert.assertFalse(PerWatch.linkUpNow("bb:00:00:00:00:02"))
    }
}
