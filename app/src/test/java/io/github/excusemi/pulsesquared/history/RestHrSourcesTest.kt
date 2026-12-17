package io.github.excusemi.pulsesquared.history

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.zones.LiveZones
import io.github.excusemi.pulsesquared.zones.ZoneFacts
import io.github.excusemi.pulsesquared.zones.ZoneStore
import org.avmedia.gshockapi.driver.Keys
import org.avmedia.gshockapi.driver.WatchEvent
import org.avmedia.gshockapi.io.WatchDataTap
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Each watch's profile resting heart rate (by hand or measured) decides whether its own day values are stored. */
@RunWith(RobolectricTestRunner::class)
class RestHrSourcesTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val a = "AA:BB:CC:00:00:01"
    private val b = "AA:BB:CC:00:00:02"
    private val keyA = io.github.excusemi.pulsesquared.watch.WatchKeys.of(a)
    private val keyB = io.github.excusemi.pulsesquared.watch.WatchKeys.of(b)

    @Before fun clear() {
        context.getSharedPreferences("heart_zones", Context.MODE_PRIVATE).edit().clear().commit()
        RestHrSources.clearHeld()
        io.github.excusemi.pulsesquared.watch.WatchIds.identity = null
    }

    private val seams = listOf(RestHrSources.Link.busy, RestHrSources.Link.night, RestHrSources.Link.connected, RestHrSources.Link.read)

    @After fun forget() {
        RestHrSources.clearHeld()
        @Suppress("UNCHECKED_CAST")
        RestHrSources.Link.apply {
            busy = seams[0] as (String) -> Boolean
            night = seams[1] as (String) -> Boolean
            connected = seams[2] as (String) -> Boolean
            read = seams[3] as (String) -> (suspend () -> org.avmedia.gshockapi.io.LinkRawSettings.Reply)?
        }
    }

    private fun reply(frame: ByteArray?, failure: String? = null) = org.avmedia.gshockapi.io.LinkRawSettings.Reply(frame, failure)

    /** A 0x4F setting read of the watch at [address]: flags 2 is the resting heart rate set by hand. */
    private fun profileRead(address: String, byHand: Boolean, rest: Int): WatchEvent {
        val frame = byteArrayOf(0x4F, 3, 23, 15, 6, 45, (if (byHand) 2 else 0).toByte(), 190.toByte(), rest.toByte(), 45)
        return WatchEvent.Data(Keys.WATCH_DATA, WatchDataTap.Read("setting", frame, null, watch = address))
    }

    /** What the app does with a driver event ([LiveZones.install]), then a read stored as [HistoryStore.record] maps it. */
    private fun event(link: String, e: WatchEvent) {
        LiveZones.restProfileOf(link, e)?.let { (w, byHand, rest) -> RestHrSources.profileRead(context, w, byHand, rest) }
    }

    private fun stored(watch: String, rest: Int?): Int? {
        val t = HistoryTestData.transfer()
        val data = t.copy(h5600 = t.h5600!!.copy(heartRate = t.h5600!!.heartRate!!.copy(restingBpm = rest)))
        val batch = HistoryMapper.map(data, RestHrSources.of(context, watch))
        RestHrSources.afterRead(context, watch, HistoryMapper.rests(data))
        return batch.days.single { it.date == "2026-11-20" }.hrRest
    }

    @Test fun beforeTheFirstProfileReadNoRestIsStored() {
        assertEquals(RestHr.Source.UNKNOWN, RestHrSources.of(context, keyA))
        assertNull(stored(keyA, 58))
        event(a, profileRead(a, byHand = false, rest = 58))
        assertEquals(58, stored(keyA, 58))
    }

    @Test fun eachWatchHasItsOwnFlag() {
        event(a, profileRead(a, byHand = true, rest = 40))
        event(b, profileRead(b, byHand = false, rest = 60))
        assertEquals(RestHr.Source(true, 40), RestHrSources.of(context, keyA))
        assertEquals(RestHr.Source.MEASURED, RestHrSources.of(context, keyB))
        assertNull(stored(keyA, 40))
        assertEquals(61, stored(keyB, 61))
        // Kept over a restart of the app.
        RestHrSources.clearHeld()
        RestHrSources.install(context)
        assertEquals(RestHr.Source(true, 40), RestHrSources.of(keyA))
        assertEquals(RestHr.Source.MEASURED, RestHrSources.of(keyB))
    }

    @Test fun theReadNamesItsWatchElseTheLinkDoes() {
        val noAddress = WatchEvent.Data(Keys.WATCH_DATA, WatchDataTap.Read("setting", byteArrayOf(0x4F, 3, 23, 15, 6, 45, 2, 190.toByte(), 44, 45), null))
        assertEquals(Triple(keyB, true, 44), LiveZones.restProfileOf(b, noAddress))
        assertEquals(Triple(keyA, false, 52), LiveZones.restProfileOf(b, profileRead(a, byHand = false, rest = 52)))
        assertNull(LiveZones.restProfileOf(a, WatchEvent.Data(Keys.WATCH_DATA, WatchDataTap.Read("setting", byteArrayOf(0x41, 0, 0), null, watch = a))))
    }

    @Test fun backToMeasuredTheTypedNumberIsDroppedUntilAnotherComes() {
        event(a, profileRead(a, byHand = true, rest = 40))
        assertNull(stored(keyA, 40))
        event(a, profileRead(a, byHand = false, rest = 40))
        // The watch still sends the typed 40 until it measured again.
        assertNull(stored(keyA, 40))
        assertEquals(40, RestHrSources.of(context, keyA).typed)
        assertEquals(63, stored(keyA, 63))
        assertEquals(RestHr.Source.MEASURED, RestHrSources.of(context, keyA))
        // Forgotten: a measured 40 is a value again.
        assertEquals(40, stored(keyA, 40))
    }

    private fun frame(byHand: Boolean, rest: Int) = byteArrayOf(0x4F, 3, 23, 15, 6, 45, (if (byHand) 2 else 0).toByte(), 190.toByte(), rest.toByte(), 45)

    @Test fun theProfileIsReadWithAHealthReadWhenUnknownOrSixHoursOld() = kotlinx.coroutines.runBlocking {
        val t0 = 1_800_000_000_000L
        var reads = 0
        suspend fun health(at: Long, holds: Boolean = false, answer: ByteArray? = frame(false, 58)) =
            RestHrSources.readIfDue(context, keyA, holds = { holds }, read = { reads++; reply(answer, "refused (FF)".takeIf { answer == null }) }, now = at)
        // Held (busy watch, quiet night): nothing asked, still unknown.
        health(t0, holds = true)
        assertEquals(0, reads)
        assertEquals(RestHr.Source.UNKNOWN, RestHrSources.of(context, keyA))
        // A failed read keeps it unknown; the watch is asked again an hour later.
        health(t0, answer = null)
        assertEquals(1, reads)
        assertEquals(RestHr.Source.UNKNOWN, RestHrSources.of(context, keyA))
        health(t0 + RestHrSources.PROFILE_RETRY_MS - 1)
        assertEquals(1, reads)
        health(t0 + RestHrSources.PROFILE_RETRY_MS)
        assertEquals(2, reads)
        assertEquals(RestHr.Source.MEASURED, RestHrSources.of(context, keyA))
        assertEquals(58, stored(keyA, 58))
        // Known: not read again within 6 hours, then read again.
        val t1 = t0 + RestHrSources.PROFILE_RETRY_MS
        health(t1 + RestHrSources.PROFILE_MAX_AGE_MS - 1)
        assertEquals(2, reads)
        health(t1 + RestHrSources.PROFILE_MAX_AGE_MS, answer = frame(true, 44))
        assertEquals(3, reads)
        assertEquals(RestHr.Source(true, 44), RestHrSources.of(context, keyA))
        // Another watch has its own state.
        assertEquals(RestHr.Source.UNKNOWN, RestHrSources.of(context, keyB))
    }

    /** The app's [RestHrSources.readOnLinkIfDue] with its seams: [answer] is what the link's read gives (counted in [reads]). */
    private class LinkFake(var busy: Boolean = false, var night: Boolean = false, var connected: Boolean = true, var answer: suspend () -> org.avmedia.gshockapi.io.LinkRawSettings.Reply) {
        var reads = 0
        val asked = ArrayList<String>()
        fun install() = RestHrSources.Link.apply {
            busy = { this@LinkFake.busy }
            night = { this@LinkFake.night }
            connected = { this@LinkFake.connected }
            read = { a -> { asked += a; reads++; answer() } }
        }
    }

    private suspend fun onLink(acting: String?, watch: String, at: Long, after: Boolean = false) {
        val block: suspend () -> Unit = { if (after) RestHrSources.readAfterStore(context, watch, at) else RestHrSources.readOnLinkIfDue(context, watch, at) }
        if (acting == null) block() else kotlinx.coroutines.withContext(io.github.excusemi.pulsesquared.watch.PerWatch.element(acting)) { block() }
    }

    @Test fun theLinkReadAsksOnlyTheActingConnectedFreeWatch() = kotlinx.coroutines.runBlocking {
        val t0 = 1_800_000_000_000L
        val fake = LinkFake(answer = { reply(frame(false, 58)) }).also { it.install() }
        // No watch's work runs, or another watch's: nothing is asked.
        onLink(null, keyA, t0)
        onLink(b, keyA, t0)
        // Not connected, busy, or in its quiet night: nothing is asked either.
        fake.connected = false; onLink(a, keyA, t0); fake.connected = true
        fake.busy = true; onLink(a, keyA, t0); fake.busy = false
        assertEquals(0, fake.reads)
        assertEquals(RestHr.Source.UNKNOWN, RestHrSources.of(context, keyA))
        // Its own link, read.
        onLink(a, keyA, t0)
        assertEquals(1, fake.reads)
        assertEquals(listOf(a.uppercase()), fake.asked)
        assertEquals(RestHr.Source.MEASURED, RestHrSources.of(context, keyA))
    }

    @Test fun theQuietNightsSkippedReadComesAfterTheStore() = kotlinx.coroutines.runBlocking {
        val t0 = 1_800_000_000_000L
        val fake = LinkFake(night = true, answer = { reply(frame(true, 47)) }).also { it.install() }
        // Not skipped by the night: nothing after the store.
        onLink(a, keyA, t0, after = true)
        assertEquals(0, fake.reads)
        onLink(a, keyA, t0)
        assertEquals(0, fake.reads)
        // The stored read ended the night: asked right after it, once.
        fake.night = false
        onLink(a, keyA, t0, after = true)
        assertEquals(1, fake.reads)
        assertEquals(RestHr.Source(true, 47), RestHrSources.of(context, keyA))
        onLink(a, keyA, t0, after = true)
        assertEquals(1, fake.reads)
    }

    @Test fun aSlowLinkEndsTheReadAndBacksOff() = kotlinx.coroutines.test.runTest {
        val t0 = 1_800_000_000_000L
        // The read's wait for the setup and the queue too: the whole read ends after the limit.
        val fake = LinkFake(answer = { kotlinx.coroutines.delay(50_000L); reply(frame(false, 58)) }).also { it.install() }
        val started = testScheduler.currentTime
        onLink(a, keyA, t0)
        assertEquals(RestHrSources.PROFILE_READ_LIMIT_MS, testScheduler.currentTime - started)
        assertEquals(1, fake.reads)
        assertEquals(RestHr.Source.UNKNOWN, RestHrSources.of(context, keyA))
        // Not asked again within the back-off, then asked and known; a later failure is backed off again.
        fake.answer = { reply(frame(false, 58)) }
        onLink(a, keyA, t0 + 30 * 60_000L)
        assertEquals(1, fake.reads)
        onLink(a, keyA, t0 + RestHrSources.PROFILE_RETRY_MS)
        assertEquals(2, fake.reads)
        assertEquals(RestHr.Source.MEASURED, RestHrSources.of(context, keyA))
    }

    @Test fun aThrownReadKeepsWhatWasKnown() = kotlinx.coroutines.runBlocking {
        val t0 = 1_800_000_000_000L
        val fake = LinkFake(answer = { reply(frame(true, 42)) }).also { it.install() }
        onLink(a, keyA, t0)
        assertEquals(RestHr.Source(true, 42), RestHrSources.of(context, keyA))
        fake.answer = { throw IllegalStateException("link ended") }
        onLink(a, keyA, t0 + RestHrSources.PROFILE_MAX_AGE_MS)
        assertEquals(2, fake.reads)
        assertEquals(RestHr.Source(true, 42), RestHrSources.of(context, keyA))
        // Backed off, then asked again.
        onLink(a, keyA, t0 + RestHrSources.PROFILE_MAX_AGE_MS + 1)
        assertEquals(2, fake.reads)
        fake.answer = { reply(null, "refused (FF)") }
        onLink(a, keyA, t0 + RestHrSources.PROFILE_MAX_AGE_MS + RestHrSources.PROFILE_RETRY_MS)
        assertEquals(3, fake.reads)
        assertEquals(RestHr.Source(true, 42), RestHrSources.of(context, keyA))
    }

    @Test fun aBackupBringsTheSourceButNotTheReadTime() {
        val zones = context.getSharedPreferences("heart_zones", Context.MODE_PRIVATE)
        val file = mapOf("heart_zones" to mapOf(
            "rest_by_hand@$keyA" to io.github.excusemi.pulsesquared.backup.PrefValue("b", "false"),
            "rest_typed@$keyA" to io.github.excusemi.pulsesquared.backup.PrefValue("i", "44"),
            "rest_back_on@$keyA" to io.github.excusemi.pulsesquared.backup.PrefValue("s", "2026-11-20"),
            "rest_read_at@$keyA" to io.github.excusemi.pulsesquared.backup.PrefValue("l", "1800000000000"),
        ))
        // This phone's own read time is dropped too: the next LifeLog read asks the watch.
        zones.edit().putLong("rest_read_at@$keyB", 1_700_000_000_000L).commit()
        val content = io.github.excusemi.pulsesquared.backup.AppDataContent(
            io.github.excusemi.pulsesquared.backup.ArchiveManifest(io.github.excusemi.pulsesquared.backup.AppDataArchive.FORMAT, "0.1.99", 1L, emptyList(), 0, 0, emptyList()),
            emptyMap(), emptyMap(), prefs = file)
        io.github.excusemi.pulsesquared.backup.AppDataFiles.import(context, content, emptyMap())
        assertEquals("2026-11-20", zones.getString("rest_back_on@$keyA", null))
        assertEquals(false, zones.contains("rest_read_at@$keyA"))
        assertEquals(false, zones.contains("rest_read_at@$keyB"))
        assertEquals(RestHr.Source(false, 44, "2026-11-20"), RestHrSources.of(keyA))
    }

    @Test fun anImportPutsTheSourceOnTheLinkedWatch() {
        val file = mapOf("heart_zones" to mapOf(
            "rest_by_hand@old1" to io.github.excusemi.pulsesquared.backup.PrefValue("b", "true"),
            "rest_typed@old1" to io.github.excusemi.pulsesquared.backup.PrefValue("i", "44"),
            "rest_by_hand@other" to io.github.excusemi.pulsesquared.backup.PrefValue("b", "false"),
            "max_heart_rate" to io.github.excusemi.pulsesquared.backup.PrefValue("i", "190"),
        ))
        val out = io.github.excusemi.pulsesquared.backup.AppDataTransfer.importPrefs(file, mapOf("old1" to keyA)).getValue("heart_zones")
        assertEquals(setOf("rest_by_hand@$keyA", "rest_typed@$keyA", "rest_by_hand@other", "max_heart_rate"), out.keys)
        // Held values are read again after the write.
        assertEquals(RestHr.Source.UNKNOWN, RestHrSources.of(context, keyA))
        context.getSharedPreferences("heart_zones", Context.MODE_PRIVATE).edit().putBoolean("rest_by_hand@$keyA", true).putInt("rest_typed@$keyA", 44).commit()
        assertEquals(RestHr.Source.UNKNOWN, RestHrSources.of(keyA))
        RestHrSources.reload(context)
        assertEquals(RestHr.Source(true, 44), RestHrSources.of(keyA))
    }

    @Test fun zonesUseTheProfileNumberWhileSetByHand() {
        val p = ZoneFacts(watchMax = 190, rest = 48)
        val days = (1..10).map { DayRow("2026-11-%02d".format(it), hrRest = 60) }
        assertEquals(48, ZoneStore.factsOf(p, RestHr.Source(true, 48), days).rest)
        assertEquals(60, ZoneStore.factsOf(p, RestHr.Source.MEASURED, days).rest)
        assertEquals(48, ZoneStore.factsOf(p, RestHr.Source.MEASURED, emptyList()).rest)
    }
}
