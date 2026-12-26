package io.github.excusemi.pulsesquared.plugin.healthconnect

import io.github.excusemi.pulsesquared.plugin.api.DataKind
import io.github.excusemi.pulsesquared.plugin.api.HeartRateSample
import io.github.excusemi.pulsesquared.plugin.api.HistoryRange
import io.github.excusemi.pulsesquared.plugin.api.HistoryRecord
import io.github.excusemi.pulsesquared.plugin.api.HourRecord
import io.github.excusemi.pulsesquared.plugin.api.PairedWatch
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.random.Random

/**
 * Heart rate in records of 10 minutes: each sample is in Health Connect once, whatever happened before: daily records of
 * an older version, a new install, a restored backup, a new watch key, a journey, a stop halfway.
 */
class HeartRatePiecesTest {
    private val home = ZoneId.of("Europe/Brussels")
    private val away = ZoneId.of("America/New_York")
    private val east = ZoneId.of("Asia/Tokyo")
    private val today = LocalDate.parse("2026-11-24")

    /** As JUnit's, with only what differs of two lists. */
    private fun assertEquals(message: String, expected: Any?, actual: Any?) {
        if (expected is List<*> && actual is List<*> && expected != actual) {
            val left = actual.toMutableList(); val missing = expected.filter { !left.remove(it) }
            throw AssertionError("$message: ${missing.size} missing ${missing.take(8)}, ${left.size} more ${left.take(8)}")
        }
        org.junit.Assert.assertEquals(message, expected, actual)
    }
    private fun assertEquals(expected: Any?, actual: Any?) = assertEquals("", expected, actual)

    /** A phone with this app, one watch and a Health Connect that outlives the app. */
    private inner class Phone(var zone: ZoneId = home, val watch: WatchId = H5600) {
        val sink = FakeSink()
        var host = FakeHost()
        var now: Instant = today.atTime(13, 0).atZone(home).toInstant()

        /** What the app has, by local time. */
        val app = sortedMapOf<LocalDateTime, Int>()
        private var steps = 0
        var history: Any = ""

        /** The phone's clock, and one writer for as long as the app lives, as the plugin has. */
        private val clock = object : Clock() {
            override fun getZone() = this@Phone.zone
            override fun withZone(z: ZoneId): Clock = Clock.fixed(now, z)
            override fun instant(): Instant = now
        }
        private var writer = HealthWriter(host, sink, clock) { host.log(it) }
        fun startAgain() { writer = HealthWriter(host, sink, clock) { host.log(it) } }

        fun put(d: LocalDate, from: Int = 0, until: Int = 720, skip: IntRange = IntRange.EMPTY) = (from until until).filter { it !in skip }.forEach { app[d.atStartOfDay().plusMinutes(it * 2L)] = bpm(d, it) }
        fun bpm(d: LocalDate, i: Int) = 55 + (i * 7 + i / 9 + d.dayOfYear) % 90

        /** A read of the watch from [from] on; it always has some steps to write, too. */
        suspend fun sync(from: LocalDate = LocalDate.ofInstant(now, zone).minusDays(1), key: WatchId = watch) {
            val to = LocalDate.ofInstant(now, zone)
            host.records[DataKind.HeartRate] = app.map { HeartRateSample(it.key, it.value) }
            host.records[DataKind.Hours] = listOf(HourRecord(to.atTime(0, 0), steps = 100 + steps++))
            val (sure, blind) = sink.heartRate.values.partition { it.version >= 0 }
            writer.healthRead(key, HistoryRange.days(minOf(from, to), to), setOf<DataKind<out HistoryRecord>>(DataKind.HeartRate, DataKind.Hours))
            // Whatever happens, no moment in Health Connect loses its sample. One written without a look may go when its local time is there, or another is at its moment.
            fun moments(l: Collection<OwnHeartRate>) = l.flatMap { it.samples }.map { it.time.truncatedTo(java.time.temporal.ChronoUnit.MINUTES) to it.bpm }.toSet()
            val after = moments(sink.heartRate.values)
            val locals = sink.heartRate.values.flatMap(::samplesOf).map { it.first }.toSet()
            val instants = sink.heartRate.values.flatMap { it.samples }.map { it.time }.toSet()
            val gone = (moments(sure) - after) + blind.flatMap { r -> samplesOf(r).zip(r.samples) }.filter { (l, s) -> l.first !in locals && s.time !in instants }.map { it.second.time to it.second.bpm }
            if (gone.isNotEmpty()) throw AssertionError("taken out: ${gone.size} ${gone.take(5)} $history")
        }
        private fun samplesOf(r: OwnHeartRate): List<Pair<LocalDateTime, Int>> {
            return r.samples.map { LocalDateTime.ofInstant(it.time, if (it.time < r.samples.last().time) r.startOffset else r.endOffset) to it.bpm.toInt() }
        }

        /** The day as the version before the pieces wrote it, and its ledger entry unless [entry] is false. */
        fun daily(d: LocalDate, zone: ZoneId = this.zone, prefix: String = HcRecords.ID_PREFIX, entry: Boolean = true, key: WatchId = watch) {
            val list = app.filterKeys { it.toLocalDate() == d }.map { BpmSample(it.key.atZone(zone).toInstant(), it.value.toLong()) }.filter { it.time <= now }
            sink.insert(OwnHeartRate("$prefix/${key.key}/hr/$d", 3, zone.rules.getOffset(list.first().time), zone.rules.getOffset(list.last().time), list))
            val form = "PlannedHeartRate(key=hr/$d, samples=$list)"
            if (entry) host.storage(key).put(WriteLedger.storageKey("hr/$d"), "3:${sha1(form)}" + if (prefix == HcRecords.ID_PREFIX) ":$prefix" else "")
        }

        /** Deleted and installed again: the app and its ledger are empty, Health Connect is not. */
        fun reinstall() { host = FakeHost(host.paired); startAgain(); sink.seals.clear(); app.clear() }

        /** Every sample in Health Connect of [key]: its local time where it was written, and its value. */
        fun there(key: WatchId = watch): List<Pair<LocalDateTime, Int>> = sink.heartRate.values.filter { key.key in it.id }.flatMap { r ->
            samplesOf(r)
        }.sortedBy { it.first }
        fun moments(key: WatchId = watch) = sink.heartRate.values.filter { key.key in it.id }.flatMap { it.samples }.map { it.time }.sorted()
        fun dailies() = sink.heartRate.keys.filter { HeartRateMerge.idOf(it)?.day != null }
        fun ledger() = WriteLedger(host.storage(watch), now::toEpochMilli)

        fun assertOnce(message: String, expected: Map<LocalDateTime, Int> = app, key: WatchId = watch) {
            assertEquals("$message: each sample once", expected.map { it.key to it.value }, there(key))
            assertEquals("$message: no moment twice", moments(key).distinct(), moments(key))
            assertEquals("$message: no daily record", emptyList<String>(), dailies())
        }
    }

    @Test fun onlyThePieceThatGrewAndNewOnesGoOutWithoutReading() = runTest {
        val p = Phone()
        p.put(today, 0, 13)
        p.sync(today)
        val hr = { p.sink.batches.last { it.first().record.type == RecordType.HEART_RATE }.map { it.record.key.takeLast(9) } }
        assertEquals(3, hr().size)
        val reads = p.sink.reads
        p.put(today, 13, 16); p.now = p.now.plusSeconds(600)
        p.sync(today)
        assertEquals("the piece that grew and the new one", 2, hr().size)
        val batches = p.sink.batches.count { it.first().record.type == RecordType.HEART_RATE }
        p.sync(today)
        assertEquals("nothing new", batches, p.sink.batches.count { it.first().record.type == RecordType.HEART_RATE })
        assertEquals("nothing read", reads, p.sink.reads)
        assertEquals("one entry a day", 1, p.host.storage(H5600).keys().count { "hrp" in it })
        p.assertOnce("grown")
    }

    /** The update: known and unknown daily records, both prefixes, days with fewer samples in the app than in the record, and days long ago. */
    @Test fun dailyRecordsBecomePiecesWithAllTheirSamples() = runTest {
        val p = Phone()
        val days = (0L..23L).map { today.minusDays(it) }.filter { it != today.minusDays(9) }
        days.forEach { p.put(it, 0, if (it == today) 380 else 720, skip = 200..230) }
        days.forEachIndexed { i, d -> p.daily(d, prefix = if (i % 3 == 0) HcRecords.OLD_ID_PREFIX else HcRecords.ID_PREFIX, entry = i % 2 == 0) }
        val all = p.app.toSortedMap()
        // The app has only a part of yesterday, and nothing of the days before the last ten.
        p.app.keys.removeAll { it.toLocalDate() < today.minusDays(10) || (it.toLocalDate() == today.minusDays(1) && it.hour in 5..11) }
        val moments = p.moments()
        for (n in 1..7) { p.sync(); p.now = p.now.plusSeconds(60) }
        p.assertOnce("replaced", all)
        assertEquals("every sample at its own moment", moments, p.moments())
        assertEquals(HeartRateSync.DONE, p.host.storage().get(HeartRateSync.WALK))
        assertEquals("no daily entry left", emptyList<String>(), p.host.storage(H5600).keys().filter { "hr_2F" in it })
        val reads = p.sink.reads
        repeat(3) { p.sync() }
        assertEquals("once done nothing is read", reads, p.sink.reads)
        assertTrue(p.host.logs.toString(), p.host.logs.any { "is now in records of 10 minutes, the daily ones removed" in it })
    }

    /** Away right after the update, back later; or away for good. */
    @Test fun aJourneyRightAfterTheUpdateDoublesNothing() = runTest {
        for (there in listOf(away, east)) for (back in listOf(true, false)) {
            val p = Phone()
            val days = (0L..8L).map { today.minusDays(it) }
            days.forEach { p.put(it, 0, if (it == today) 380 else 720); p.daily(it) }
            val moments = p.moments()
            p.zone = there
            p.sync(today.minusDays(2))
            assertEquals("$there: nothing moved", moments, p.moments())
            for (n in 1L..4L) {
                if (n == 3L && back) p.zone = home
                p.now = p.now.plus(Duration.ofDays(1))
                val d = LocalDate.ofInstant(p.now, p.zone)
                val until = LocalDateTime.ofInstant(p.now, p.zone)
                if (d.minusDays(1) > today) p.put(d.minusDays(1), if (n == 4L && back && there == away) 180 else 0, 720)
                // Flying back east the day begins at the landing.
                p.put(d, if (n == 3L && back && there == away) 180 else 0, (until.hour * 60 + until.minute) / 2)
                p.sync(d.minusDays(2))
            }
            p.assertOnce("$there back $back")
            assertTrue("$there: the days before keep their moments", p.moments().containsAll(moments))
        }
    }

    /** On the day of the journey itself: what is taken after the landing gets the new time zone, what was written stays. */
    @Test fun theDayOfTheJourneyKeepsWhatWasWritten() = runTest {
        val p = Phone()
        p.put(today, 0, 380)
        p.sync()
        val before = p.moments()
        // Eastwards: 13:00 in Brussels is 21:00 in Tokyo.
        p.zone = east; p.now = p.now.plusSeconds(3600)
        p.put(today, 660, 660)
        for (i in 645 until 659) p.app[today.atStartOfDay().plusMinutes(i * 2L)] = p.bpm(today, i)
        p.sync()
        p.assertOnce("landed")
        assertTrue(p.moments().containsAll(before))
        assertEquals("the last sample is of the last hour", true, p.moments().last() > p.now.minusSeconds(3600) && p.moments().last() <= p.now)
        val reads = p.sink.reads
        p.sync()
        p.assertOnce("again")
        assertEquals(reads, p.sink.reads)
        p.reinstallKeepingApp()
        p.sync()
        p.assertOnce("installed again")
    }
    private fun Phone.reinstallKeepingApp() { val had = app.toSortedMap(); reinstall(); app.putAll(had) }

    /** Installed again, at home or away: the watch gives a part of what is in Health Connect. */
    @Test fun aNewInstallKeepsWhatIsThere() = runTest {
        for (old in listOf(true, false)) for (zone in listOf(home, away, east)) {
            val p = Phone()
            val days = (0L..3L).map { today.minusDays(it) }
            days.forEach { p.put(it, 0, if (it == today) 380 else 720, skip = 270..299) }
            if (old) days.forEach { p.daily(it) } else p.sync(days.last())
            val all = p.app.toSortedMap(); val moments = p.moments()
            p.reinstall()
            p.zone = zone
            // The watch holds the end of the third day, begun in the middle of a piece, and the days after.
            all.filterKeys { it > today.minusDays(2).atTime(16, 43) }.forEach { (t, b) -> p.app[t] = b }
            repeat(3) { p.sync(today.minusDays(3)) }
            p.assertOnce("old $old $zone", all)
            assertEquals("old $old $zone", moments, p.moments())
        }
    }

    /** An older backup put back, over the same install or a new one: its ledger does not know what was written since. */
    @Test fun aRestoredBackupReplacesNothingWithLess() = runTest {
        for (newInstall in listOf(false, true)) {
            val p = Phone()
            p.put(today, 0, 100)
            p.sync()
            val backup = p.host.storage(H5600).run { keys().associateWith { get(it) } }
            val shared = p.host.storage().run { keys().associateWith { get(it) } }
            p.put(today, 100, 383); p.now = p.now.plusSeconds(60)
            p.sync()
            val all = p.app.toSortedMap()
            p.reinstallAs(newInstall)
            p.host.storage(H5600).putAll(backup); p.host.storage().putAll(shared)
            // Only a part of a piece that is fuller in Health Connect.
            all.filterKeys { it.hour < 3 || it >= today.atTime(12, 44) }.forEach { (t, b) -> p.app[t] = b }
            p.zone = away
            repeat(2) { p.sync(today) }
            p.assertOnce("new install $newInstall", all)
        }
    }
    private fun Phone.reinstallAs(new: Boolean) { val s = sink.seals.toMap(); reinstall(); if (!new) sink.seals.putAll(s) }

    /** The same watch under a new key takes its records over; those of another watch that is gone, and of a second paired one, stay as they are. */
    @Test fun aWatchPairedAnewTakesItsRecordsOver() = runTest {
        val new = WatchId("gshock-ffeeddccbbaa"); val sold = WatchId("gshock-000000000001"); val second = WatchId("gshock-000000000002")
        for (old in listOf(true, false)) {
            val p = Phone()
            val days = (0L..7L).map { today.minusDays(it) }
            days.forEach { p.put(it, 0, if (it == today) 380 else 720) }
            if (old) days.forEach { p.daily(it) } else p.sync(days.last())
            val all = p.app.toSortedMap()
            // The other two were worn at the same time, with values of their own.
            for (k in listOf(sold, second)) days.take(2).forEach { d ->
                val list = (0 until 30).map { BpmSample(d.atStartOfDay(home).toInstant().plusSeconds(it * 120L), (if (k == sold) 150L else 190L) + it) }
                p.sink.insert(OwnHeartRate("pulsesquared/${k.key}/hr/$d", 3, ZoneOffset.ofHours(1), ZoneOffset.ofHours(1), list))
            }
            val others = listOf(sold, second).map { p.there(it) }
            // The host moves the watch's store to its new key.
            val store = p.host.storage(H5600).run { keys().associateWith { get(it) } }
            p.host = FakeHost(listOf(PairedWatch(new, "CASIO GBX-H5600", HEALTH_CAPS, true), PairedWatch(second, "CASIO GBX-H5600", HEALTH_CAPS, false)))
            p.startAgain()
            p.host.storage(new).putAll(store)
            p.app.keys.removeAll { it.toLocalDate() < today.minusDays(5) }
            repeat(4) { p.sync(today.minusDays(4), key = new) }
            assertEquals("old $old: together once", all.map { it.key to it.value }, (p.there(new) + p.there(H5600)).sortedBy { it.first })
            assertTrue(p.there(new).size >= 4 * 720)
            listOf(sold, second).forEachIndexed { i, k -> assertEquals("old $old: the others unchanged", others[i], p.there(k)) }
            assertEquals(emptyList<String>(), p.dailies())
        }
    }

    /** Stopped after each step in turn: never a sample less, and once after the next reads. */
    @Test fun aStopAnywhereLosesNothing() = runTest {
        for (stop in 0..14) {
            val p = Phone()
            (0L..7L).map { today.minusDays(it) }.forEach { p.put(it, 0, if (it == today) 380 else 720); p.daily(it) }
            val all = p.app.map { it.key to it.value }
            p.sink.stopAfter = stop
            p.sync()
            assertEquals("stopped after $stop", all, p.there().distinct())
            p.sink.stopAfter = null
            repeat(3) { p.sync() }
            p.assertOnce("after a stop at $stop")
        }
    }

    /** Health Connect does not give the records back: as careful as can be, and right as soon as it does. */
    @Test fun whenReadingIsRefusedNothingIsLost() = runTest {
        val e = SecurityException("no")
        for (zone in listOf(home, away)) {
            val p = Phone()
            val days = (0L..7L).map { today.minusDays(it) }
            days.forEach { p.put(it, 0, if (it == today) 380 else 720) }
            days.forEach { p.daily(it) }
            val all = p.app.map { it.key to it.value }
            p.app.keys.removeAll { it.toLocalDate() == today.minusDays(1) && it.hour < 6 }
            p.zone = zone
            p.sink.refuseRead = e
            p.sync(today.minusDays(2))
            p.now = p.now.plusSeconds(60)
            p.sync(today.minusDays(2))
            assertEquals("nothing lost", all, p.there().distinct())
            assertEquals("the days not read stay as they were", 5, p.dailies().count { d -> days.drop(3).any { d.endsWith("$it") } })
            assertTrue("a day the app has a part of keeps its record", p.dailies().any { it.endsWith("${today.minusDays(1)}") })
            assertTrue("no daily record goes without a look", p.dailies().size == days.size)
            assertEquals("said once per start", 1, p.host.logs.count { "not read back" in it })
            p.sink.refuseRead = null
            repeat(3) { p.sync(today.minusDays(2)) }
            p.assertOnce("read again, $zone", all.toMap())
        }
    }

    /** Health Connect is only busy: heart rate waits, and goes with the next read, also when that is of later days. After three days it no longer waits. */
    @Test fun whenReadingFailsForAMomentHeartRateWaits() = runTest {
        val p = Phone()
        val days = (0L..3L).map { today.minusDays(it) }
        days.forEach { p.put(it, 0, if (it == today) 380 else 720) }
        p.daily(days[1])
        val had = p.sink.heartRate.toMap()
        p.sink.refuseRead = IllegalStateException("busy")
        p.sync(days.last())
        assertEquals("unchanged", had, p.sink.heartRate.toMap())
        p.now = p.now.plus(Duration.ofDays(2))
        p.sync(today.plusDays(2))
        assertEquals("unchanged", had, p.sink.heartRate.toMap())
        p.sink.refuseRead = null
        p.sync(today.plusDays(2))
        p.assertOnce("read again")
        val q = Phone()
        q.put(today, 0, 380)
        q.sink.refuseRead = IllegalStateException("busy")
        q.sync(); q.now = q.now.plus(Duration.ofDays(3)); q.sync()
        q.assertOnce("not for ever")
    }

    /** Reading refused or busy for days, and a ledger that does not know what is there: nothing, or an older one. */
    @Test fun withoutALookNothingFullerIsReplaced() = runTest {
        for (e in listOf(SecurityException("no"), IllegalStateException("busy"))) for (backup in listOf(false, true)) {
            val message = "$e, backup $backup"
            val p = Phone()
            p.put(today, 0, 2)
            p.sync(today)
            val old = p.host.storage(H5600).run { keys().associateWith { get(it) } }
            p.put(today, 0, 380)
            p.sync(today)
            val all = p.app.toSortedMap(); val moments = p.moments()
            p.reinstall()
            if (backup) p.host.storage(H5600).putAll(old)
            // The watch still holds the last piece in part, and the app has the first samples and some between.
            all.filterKeys { it >= today.atTime(12, 36) || it < today.atTime(0, 6) || it.minute % 10 == 4 }.forEach { (t, b) -> p.app[t] = b }
            p.sink.refuseRead = e
            repeat(5) { p.sync(today); p.now = p.now.plus(Duration.ofDays(1)) }
            assertEquals("$message: nothing less", moments, p.moments())
            // A day that is new meanwhile is written all the same, and grows.
            val new = LocalDate.ofInstant(p.now, home)
            p.put(new, 0, 13); p.sync(new); p.put(new, 13, 24); p.sync(new)
            assertEquals("$message: a new day", moments.size + 24, p.moments().size)
            p.sink.refuseRead = null
            repeat(2) { p.sync(today) }
            p.assertOnce(message, all + p.app)
        }
    }

    /** A day the ledger forgot (it is of weeks ago), read again while Health Connect gives nothing back. */
    @Test fun aForgottenDayWithoutALookStays() = runTest {
        val p = Phone()
        val old = today.minusDays(20)
        p.put(old); p.put(today, 0, 380)
        p.sync(old)
        p.host.storage(H5600).delete(HealthWriter.PRUNED); p.sync()
        val moments = p.moments()
        p.app.keys.removeAll { it.toLocalDate() == old && it.minute % 10 != 0 }
        p.sink.refuseRead = SecurityException("no")
        p.sync(old)
        assertEquals("nothing less", moments, p.moments())
    }

    /** The daily record grew after the backup: its older entry does not say what is in it. */
    @Test fun anOlderEntryDeletesNoDailyRecord() = runTest {
        val p = Phone()
        p.put(today, 0, 100); p.daily(today)
        val old = p.host.storage(H5600).run { keys().associateWith { get(it) } }
        p.put(today, 100, 380); p.daily(today)
        val moments = p.moments()
        p.host.storage(H5600).putAll(old)
        p.app.keys.removeAll { it >= today.atTime(5, 0) }
        p.sink.refuseRead = SecurityException("no")
        p.sync(today)
        assertEquals("nothing less", emptyList<Instant>(), moments - p.moments().toSet())
    }

    /** One writer lives through the flight: what comes after the landing has the new time zone, of every kind. */
    @Test fun aWriterThatLivesThroughAFlightFollowsThePhone() = runTest {
        val p = Phone()
        p.put(today, 0, 380); p.sync()
        p.zone = east; p.now = p.now.plus(Duration.ofDays(1))
        val d = LocalDate.ofInstant(p.now, east)
        p.put(d, 540, 600); p.sync(d)
        assertEquals("heart rate", d.atTime(19, 58).atZone(east).toInstant(), p.moments().last())
        assertEquals("steps", d.atStartOfDay(east).toInstant(), (p.sink.written.last { it.record is PlannedSteps }.record as PlannedSteps).start)
        assertEquals("the ledger", DayZone(east), p.ledger().zone(d))
    }

    /** Flying west the same local time comes again, with another value: the app has only the last, Health Connect keeps the first, until the clock is past the last. */
    @Test fun aLocalTimeThatComesAgainKeepsTheFirst() = runTest {
        val p = Phone()
        p.put(today, 0, 390); p.now = today.atTime(13, 0).atZone(home).toInstant()
        p.sync()
        val first = p.sink.heartRate.values.flatMap { it.samples }
        p.zone = away; p.now = today.atTime(12, 59).atZone(away).toInstant()
        // Noon to 13:00 once more, six hours later.
        for (i in 360 until 389) p.app[today.atStartOfDay().plusMinutes(i * 2L)] = 200 + i % 50
        repeat(2) { p.sync() }
        val there = p.sink.heartRate.values.flatMap { it.samples }
        assertEquals("the first stay", first, there)
        p.now = today.atTime(13, 10).atZone(away).toInstant()
        for (i in 389 until 395) p.app[today.atStartOfDay().plusMinutes(i * 2L)] = 200 + i % 50
        repeat(2) { p.sync() }
        val later = (390 until 395).map { BpmSample(today.atStartOfDay().plusMinutes(it * 2L).atZone(away).toInstant(), 200L + it % 50) }
        assertEquals("after the last of before", first + later, p.sink.heartRate.values.flatMap { it.samples }.sortedBy { it.time })
    }

    /** Nothing says there was a journey: a value that differs is not known to be better. */
    @Test fun anotherValueAtTheSameMomentReplacesNothing() = runTest {
        val p = Phone()
        p.put(today, 0, 380); p.sync()
        val had = p.sink.heartRate.toMap()
        p.app[today.atTime(9, 0)] = 222
        repeat(2) { p.sync() }
        assertEquals(had, p.sink.heartRate.toMap())
    }

    /** A write that failed: its day goes with the next read, also when that is of other days. */
    @Test fun aDayWhoseWriteFailedIsWrittenLater() = runTest {
        for (later in listOf(1L, 3L)) {
            val p = Phone()
            p.put(today.minusDays(5)); p.sync(today.minusDays(5))
            p.put(today.minusDays(2)); p.put(today, 0, 380)
            p.sink.failType[RecordType.HEART_RATE] = IllegalStateException("full")
            p.sync(today.minusDays(2))
            p.sink.failType.clear()
            p.now = p.now.plus(Duration.ofDays(later)); val d = LocalDate.ofInstant(p.now, home)
            p.put(d, 0, 100)
            p.sync(d)
            p.assertOnce("$later days later")
        }
    }

    /** Health Connect that is updated or does not answer, or a history the app cannot give: the day goes with the next read. */
    @Test fun aReadThatStopsEarlyKeepsItsDays() = runTest {
        for (stop in 0..2) {
            val p = Phone()
            p.put(today.minusDays(5)); p.sync(today.minusDays(5))
            p.put(today.minusDays(2)); p.put(today, 0, 380)
            when (stop) {
                0 -> p.sink.grantedFails = IllegalStateException("no answer")
                1 -> p.sink.status = SinkStatus.UPDATE_REQUIRED
                else -> p.host.failing += DataKind.HeartRate
            }
            p.sync(today.minusDays(2))
            p.sink.grantedFails = null; p.sink.status = SinkStatus.AVAILABLE; p.host.failing.clear()
            p.now = p.now.plus(Duration.ofDays(1)); val d = LocalDate.ofInstant(p.now, home)
            p.put(d, 0, 100)
            p.sync(d)
            p.assertOnce("stop $stop")
        }
    }

    /** What was left out while Health Connect gave nothing back is not forgotten. */
    @Test fun whatWasLeftOutStaysPending() = runTest {
        val p = Phone()
        p.put(today, 0, 380); p.sync()
        p.app.remove(today.atTime(9, 2)); p.app[today.atTime(9, 3)] = 99
        p.sink.refuseRead = IllegalStateException("busy")
        repeat(5) { p.sync(LocalDate.ofInstant(p.now, home)); p.now = p.now.plus(Duration.ofDays(1)); p.put(LocalDate.ofInstant(p.now, home), 0, 5) }
        p.sink.refuseRead = null
        p.sync(LocalDate.ofInstant(p.now, home))
        assertTrue("the sample between", p.there().any { it.first == today.atTime(9, 3) && it.second == 99 })
    }

    /** Health Connect gives its records in pages; a page can be empty, and one that fails fails the whole look. */
    @Test fun allPagesOrNone() = runTest {
        val pages = mapOf(null to (listOf(1, 2) to "a"), "a" to (emptyList<Int>() to "b"), "b" to (listOf(3) to ""))
        assertEquals(listOf(1, 2, 3), allPages { pages[it] })
        assertTrue(runCatching { allPages { if (it == "b") throw IllegalStateException("busy") else pages[it] } }.isFailure)
    }

    @Test fun withoutPermissionNothingIsReadWrittenOrMarked() = runTest {
        for (allowed in listOf(emptySet(), setOf(RecordType.STEPS))) {
            val p = Phone()
            p.put(today, 0, 380); p.daily(today)
            val had = p.sink.heartRate.toMap()
            p.sink.allowed = allowed
            p.sync()
            assertEquals(had, p.sink.heartRate.toMap())
            assertEquals(0, p.sink.reads)
            assertTrue(p.host.storage(H5600).keys().none { it.startsWith("hr.") || "hrp" in it })
        }
    }

    /** The daily records and pieces of days on which the clock changes. */
    @Test fun daysOnWhichTheClockChanges() = runTest {
        for (day in listOf("2026-10-25", "2026-03-29").map(LocalDate::parse)) {
            val p = Phone()
            p.now = day.plusDays(1).atTime(12, 0).atZone(home).toInstant()
            // No sample in the hour that is not there in spring.
            for (d in listOf(day.minusDays(1), day)) p.put(d, 0, 720, skip = if (d == day && d.monthValue == 3) 60..89 else IntRange.EMPTY)
            p.daily(day); p.daily(day.minusDays(1))
            val moments = p.moments()
            repeat(2) { p.sync(day.minusDays(1)) }
            assertEquals("$day", moments, p.moments())
            assertEquals(emptyList<String>(), p.dailies())
            val had = p.app.toSortedMap()
            p.reinstall(); p.app.putAll(had)
            repeat(2) { p.sync(day.minusDays(1)) }
            assertEquals("$day installed again", moments, p.moments())
        }
    }

    /** Old days leave the ledger; read again they are looked up first and nothing is written. */
    @Test fun aDayTheLedgerForgotIsLookedUp() = runTest {
        val p = Phone()
        val old = today.minusDays(40)
        p.put(old); p.put(today, 0, 380)
        p.sync(old)
        assertTrue(p.ledger().zone(old) != null)
        p.host.storage(H5600).delete(HealthWriter.PRUNED)
        p.sync()
        assertEquals("forgotten", null, p.ledger().zone(old))
        p.app.keys.removeAll { it.toLocalDate() == old && it.hour == 9 && it.minute % 4 == 0 }
        val had = p.sink.heartRate.toMap()
        p.zone = away
        p.sync(old)
        assertEquals("nothing with less, nothing twice", had, p.sink.heartRate.toMap())
    }

    /**
     * Anything in any order: reads, days going by, journeys, new installs, backups, stops, refused and failed calls. No read
     * takes out a moment that was written after a look ([Phone.sync]); and after quiet reads each sample is there once, at
     * its real moment, but for the times the clock showed again after a flight west.
     */
    @Test fun whateverHappensEachSampleIsThereOnce() = runTest(timeout = kotlin.time.Duration.parse("3m")) {
        val wrong = ArrayList<String>()
        var skipped = 0; var differ = 0; var samples = 0
        for (seed in 1..400) try {
            val r = Random(seed)
            val p = Phone()
            // When each was taken, the first time the clock showed its local time.
            val truth = sortedMapOf<Instant, Int>(); val locals = HashMap<Instant, LocalDateTime>()
            var latest = LocalDateTime.MIN
            val log = ArrayList<String>(); p.history = log
            fun live(minutes: Int) {
                repeat(minutes / 10) {
                    p.now = p.now.plusSeconds(600)
                    if (r.nextInt(10) == 0) return@repeat
                    val t = LocalDateTime.ofInstant(p.now, p.zone).minusMinutes(2); val b = 1 + r.nextInt(300)
                    p.app[t] = b
                    if (t > latest) { truth[p.now.minusSeconds(120)] = b; locals[p.now.minusSeconds(120)] = t; latest = t }
                }
            }
            repeat(2) { live(1440) }
            if (r.nextBoolean()) p.app.keys.map { it.toLocalDate() }.distinct().forEach { p.daily(it, entry = r.nextBoolean()) }
            var backup: List<Map<String, String?>>? = null
            repeat(14) {
                val back = LocalDate.ofInstant(p.now, p.zone).minusDays(r.nextLong(1, 4))
                when (r.nextInt(12)) {
                    0 -> { p.sync(back); val had = p.zone; p.zone = listOf(home, away, east).random(r); log += if (p.zone == had) "still ${p.zone}" else "to ${p.zone}" }
                    1 -> {
                        p.sync(back.minusDays(20)); val had = p.app.toMap(); p.reinstall(); had.filterKeys { it.toLocalDate() >= back }.forEach { (t, b) -> p.app[t] = b }; log += "install"
                        // Never written and deleted with the app: nobody has it any more.
                        val has = p.moments().toSet()
                        truth.entries.removeAll { (t, b) -> t !in has && p.app[locals[t]] != b }
                    }
                    2 -> { backup = listOf(p.host.storage(H5600), p.host.storage()).map { s -> s.keys().associateWith { s.get(it) } }; log += "backup" }
                    3 -> backup?.let { b -> listOf(p.host.storage(H5600), p.host.storage()).forEachIndexed { i, s -> s.putAll(s.keys().associateWith { null }); s.putAll(b[i]) }; log += "restore" }
                    4 -> { p.sink.stopAfter = r.nextInt(5); p.sync(back); p.sink.stopAfter = null; log += "stop" }
                    5 -> {
                        // For this read, or until the next time this comes up.
                        val e = if (r.nextBoolean()) SecurityException("no") else IllegalStateException("busy")
                        p.sink.refuseRead = e; p.sync(back)
                        if (r.nextBoolean()) p.sink.refuseRead = null
                        log += "refused ${e.message}${if (p.sink.refuseRead != null) " from now on" else ""}"
                    }
                    6 -> { p.sink.failType[RecordType.HEART_RATE] = IllegalStateException("full"); live(100); p.sync(back); p.sink.failType.clear(); log += "write failed" }
                    7 -> { live(1440); log += "day" }
                    else -> { live(r.nextInt(30, 400)); p.sync(back); log += "sync" }
                }
            }
            p.sink.refuseRead = null
            live(60)
            // A sample whose moment is still to come in its day's time zone waits for it.
            p.sync(LocalDate.ofInstant(p.now, p.zone).minusDays(20)); p.now = p.now.plusSeconds(86_400)
            repeat(4) { p.sync(LocalDate.ofInstant(p.now, p.zone).minusDays(20)) }
            val message = "seed $seed: $log"
            val there = p.sink.heartRate.values.flatMap { it.samples }.sortedBy { it.time }.map { it.time to it.bpm.toInt() }
            assertEquals("$message: no moment twice", there.map { it.first }.distinct(), there.map { it.first })
            assertEquals("$message: no local time twice", p.there().map { it.first }.distinct(), p.there().map { it.first })
            assertEquals("$message: no daily record", emptyList<String>(), p.dailies())
            p.sync(LocalDate.ofInstant(p.now, p.zone).minusDays(20))
            assertEquals("$message: never more", there.size, p.moments().size)
            // Without the ledger, or with nothing given back, where the phone was between two reads is a guess.
            val guessed = log.any { it.startsWith("to ") } && log.any { it == "install" || it == "restore" || it.startsWith("refused") }
            if (!guessed) assertEquals(message, truth.toList(), there)
            else skipped++
            if (guessed && there != truth.toList()) { differ++; samples += (there - truth.toList().toSet()).size + (truth.toList() - there.toSet()).size }
        } catch (e: AssertionError) { wrong += e.message.orEmpty() }
        assertTrue("${wrong.size} of 400:\n" + wrong.joinToString("\n"), wrong.isEmpty())
        println("guessed: $skipped of 400, $differ differ, by $samples samples")
        // Measured with these seeds: 25 and 1060.
        assertTrue("guessed: $differ histories differ, $samples samples missing or at a wrong moment", differ <= 26 && samples <= 1100)
    }
}
