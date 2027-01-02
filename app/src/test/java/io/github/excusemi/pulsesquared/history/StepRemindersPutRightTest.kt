package io.github.excusemi.pulsesquared.history

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import io.github.excusemi.pulsesquared.backup.AppDataArchive
import io.github.excusemi.pulsesquared.backup.AppDataContent
import io.github.excusemi.pulsesquared.backup.AppDataTransfer
import io.github.excusemi.pulsesquared.backup.ArchiveManifest
import io.github.excusemi.pulsesquared.backup.ArchiveRead
import io.github.excusemi.pulsesquared.backup.FullBackup
import io.github.excusemi.pulsesquared.backup.ImportMode
import io.github.excusemi.pulsesquared.ui.today.DayTimelineModel
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.time.LocalTime
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.avmedia.gshockapi.model.ClosedDay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * The step reminder times stored before version 17 had hour and minute the wrong way round: put right once, at the update
 * and in a backup from before it, and never a second time. 18:03 was kept as "03:18", 15:11 as "11:15". Those stored before
 * version 18 were UTC: moved to the phone's clock once, after that. Where no zone is named the phone is at UTC.
 */
@RunWith(RobolectricTestRunner::class)
class StepRemindersPutRightTest {
    private val app = RuntimeEnvironment.getApplication()
    private val day = "2026-11-20"
    private val wrong = "03:18,11:15"
    private val right = "15:11,18:03"

    private val zoneBefore = java.util.TimeZone.getDefault()

    private fun phoneAt(zone: String) = java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone(zone))

    @org.junit.Before fun atUtc() = phoneAt("UTC")

    @org.junit.After fun zoneBack() = java.util.TimeZone.setDefault(zoneBefore)

    private fun <T> withFile(file: String, block: (HistoryDao) -> T): T {
        val db = Room.databaseBuilder(app, HistoryDb::class.java, file).addMigrations(*HistoryDb.MIGRATIONS).allowMainThreadQueries().build()
        return try { block(db.dao()) } finally { db.close() }
    }

    /** A file as [version] left it: the same tables since 16, [times] as they were written then. */
    private fun versionSixteen(file: String, times: String?, version: Int = 16) {
        withFile(file) { it.putDay(DayRow(day, steps = 5000, stepReminders = times)); it.putDay(DayRow("2026-11-19", steps = 10)) }
        SQLiteDatabase.openDatabase(app.getDatabasePath(file).path, null, SQLiteDatabase.OPEN_READWRITE).use { it.version = version }
    }

    private fun times(dao: HistoryDao) = dao.day(day)?.stepReminders

    @Test fun eachTimeIsTurnedAndTheyAreInOrderAgain() {
        assertEquals(right, remindersPutRight(wrong))
        // No hour and minute the other way round: it was never written from a read, left as it is.
        assertEquals("09:45", remindersPutRight("09:45"))
        assertEquals("x", remindersPutRight("x"))
        assertNull(remindersPutRight(null))
    }

    @Test fun theUpdatePutsTheStoredTimesOfEveryWatchRightOnce() {
        versionSixteen("reminders-a.db", wrong)
        versionSixteen("reminders-b.db", "07:13")
        assertEquals(right, withFile("reminders-a.db", ::times))
        assertEquals("opened again", right, withFile("reminders-a.db", ::times))
        assertEquals("the other watch's own file", "13:07", withFile("reminders-b.db", ::times))
        withFile("reminders-a.db") { dao ->
            assertEquals(DayRow(day, steps = 5000, stepReminders = right), dao.day(day))
            assertEquals(DayRow("2026-11-19", steps = 10), dao.day("2026-11-19"))
        }
    }

    /** The watch gives the whole day's list again: no wrong time stays beside a right one, and the ones never stored come in. */
    @Test fun aReadAfterTheUpdateAddsOnlyWhatWasMissing() {
        versionSixteen("reminders-read.db", wrong)
        withFile("reminders-read.db") { dao ->
            val data = HistoryTestData.transfer().let { d -> d.copy(h5600 = d.h5600!!.copy(
                stepReminders = listOf(LocalTime.of(15, 11), LocalTime.of(18, 3), LocalTime.of(21, 38)),
                closedDays = listOf(ClosedDay(date = LocalDate.of(2026, 11, 19), zoneQuarterHours = null, energyKcal = null, steps = 20, stepGoal = null,
                    goalPercent = null, activity = null, heartRate = null, stepReminders = listOf(LocalTime.of(10, 52)))),
            )) }
            dao.upsertRead(HistoryMapper.map(data))
            assertEquals("15:11,18:03,21:38", times(dao))
            assertEquals(listOf(LocalTime.of(15, 11), LocalTime.of(18, 3), LocalTime.of(21, 38)), DayTimelineModel.reminders(times(dao)))
            assertEquals("10:52", dao.day("2026-11-19")!!.stepReminders)
        }
    }

    private class Mem : KeyValueStore {
        private val m = LinkedHashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys(): Set<String> = m.keys.toSet()
    }

    private val w1 = "gshock-aabbccddeeff"
    private val w2 = "gshock-112233445566"

    /** A backup of two watches as this version writes it, or ([format] 1) as one from before it. */
    private fun backup(a: String, b: String, format: Int): ByteArray {
        fun rows(times: String) = HistorySnapshot(days = listOf(DayRow(day, steps = 5000, stepReminders = times)))
        val bytes = ByteArrayOutputStream().also {
            AppDataArchive.write(it, AppDataContent(ArchiveManifest(AppDataArchive.FORMAT, "0.1.99", 1L, emptyList(), 0, 0, emptyList()), emptyMap(), mapOf(w1 to rows(a), w2 to rows(b))))
        }.toByteArray()
        return ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { to ->
                ZipInputStream(ByteArrayInputStream(bytes)).use { from ->
                    while (true) {
                        val e = from.nextEntry ?: break
                        val text = from.readBytes().decodeToString()
                        to.putNextEntry(ZipEntry(e.name))
                        to.write((if (e.name == "manifest.json") text.replace("\"format\":${AppDataArchive.FORMAT}", "\"format\":$format") else text).toByteArray())
                        to.closeEntry()
                    }
                }
            }
        }.toByteArray()
    }

    private fun read(bytes: ByteArray) = (AppDataArchive.read(ByteArrayInputStream(bytes)) as ArchiveRead.Ok).content

    /** What is stored of both watches after [content] is imported [times] over a history that has [here]. */
    private fun restored(content: AppDataContent, here: String?, mode: ImportMode = ImportMode.MERGE, times: Int = 1): List<String?> {
        val dbs = listOf(w1, w2).associateWith { Room.inMemoryDatabaseBuilder(app, HistoryDb::class.java).allowMainThreadQueries().build() }
        try {
            if (here != null) dbs.values.forEach { it.dao().putDay(DayRow(day, stepReminders = here)) }
            repeat(times) { AppDataTransfer.apply(content, mapOf(w1 to mode, w2 to mode), Mem()) { dbs.getValue(it).dao() } }
            return dbs.values.map { times(it.dao()) }
        } finally {
            dbs.values.forEach { it.close() }
        }
    }

    @Test fun aBackupFromBeforeIsPutRightWhenItIsRead() {
        val old = read(backup(wrong, "07:13", format = 1))
        assertEquals(listOf(right, "13:07"), restored(old, here = null))
        assertEquals("over the corrected history", listOf(right, "13:07,15:11,18:03"), restored(old, here = right))
        assertEquals("twice", listOf(right, "13:07,15:11,18:03"), restored(old, here = right, times = 2))
        assertEquals("in its place", listOf(right, "13:07"), restored(old, here = "12:01", mode = ImportMode.REPLACE))
    }

    @Test fun aFullBackupFromBeforeIsPutRightToo() {
        val password = "made-up words".toCharArray()
        val sealed = FullBackup.seal(backup(wrong, "07:13", format = 1), password, iterations = 10_000)
        assertEquals(listOf(right, "13:07"), restored((FullBackup.read(sealed, password) as ArchiveRead.Ok).content, here = null))
    }

    @Test fun aBackupOfThisVersionIsTakenAsItIs() {
        val new = read(backup(right, "13:07", format = AppDataArchive.FORMAT))
        assertEquals(listOf(right, "13:07"), restored(new, here = null, times = 2))
        assertEquals(listOf(right, "13:07,15:11,18:03"), restored(new, here = right))
    }

    /** What was read of an old file and is written again is a file of this format: not put right a second time. */
    @Test fun anOldBackupReadAndWrittenAgainStaysRight() {
        val old = read(backup(wrong, "07:13", format = 1))
        assertEquals(AppDataArchive.FORMAT, old.manifest.format)
        val again = read(ByteArrayOutputStream().also { AppDataArchive.write(it, old) }.toByteArray())
        assertEquals(listOf(right, "13:07"), restored(again, here = null))
        // An app from before this version refuses the new file: it would put right times the wrong way round at its update.
        assertTrue(AppDataArchive.FORMAT > 1)
    }

    @Test fun aUtcTimeBecomesTheLocalTimeOfItsDay() {
        fun at(zone: String, times: String?, date: String = day) = remindersToLocal(date, times, java.time.ZoneId.of(zone))
        assertEquals("16:11,19:03", at("Europe/Brussels", right))
        assertEquals("10:11,13:03", at("America/New_York", right))
        assertEquals("20:56,23:48", at("Asia/Kathmandu", right))
        assertEquals("past midnight, in order again", "00:20,10:00", at("Europe/Brussels", "09:00,23:20"))
        assertEquals("summer time of that date", "17:11,20:03", at("Europe/Brussels", right, "2026-07-15"))
        assertEquals("x", at("Europe/Brussels", "x"))
        assertEquals("a date that is none", right, at("Europe/Brussels", right, "someday"))
        assertNull(at("Europe/Brussels", null))
    }

    @Test fun theUpdateFromSeventeenMovesTheTimesOnceAndFromSixteenTurnsThemFirst() {
        for ((zone, local) in listOf("Europe/Brussels" to "16:11,19:03", "America/New_York" to "10:11,13:03", "Asia/Kathmandu" to "20:56,23:48")) {
            phoneAt(zone)
            val name = zone.substringAfter('/')
            versionSixteen("local-17-$name.db", right, version = 17)
            assertEquals(local, withFile("local-17-$name.db", ::times))
            assertEquals("opened again", local, withFile("local-17-$name.db", ::times))
            versionSixteen("local-16-$name.db", wrong)
            assertEquals("from 16", local, withFile("local-16-$name.db", ::times))
        }
    }

    /** What is stored by the update and what the next read of the same day brings are the same times: none stands twice. */
    @Test fun aReadAfterTheUpdateBringsTheSameLocalTimes() {
        for (zone in listOf("Europe/Brussels", "America/New_York", "Asia/Kathmandu")) {
            phoneAt(zone)
            val file = "union-${zone.substringAfter('/')}.db"
            versionSixteen(file, "02:10,15:11,18:03,23:20", version = 17)
            // The watch's group: minute and hour of each time, UTC.
            val raw = byteArrayOf(0x61, 0x10, 0x02, 0x11, 0x15, 0x03, 0x18, 0x20, 0x23) + ByteArray(41) { 0xFE.toByte() }
            val read = org.avmedia.gshockapi.io.H5600CurrentValues.stepReminders(raw, LocalDate.parse(day), java.time.ZoneId.of(zone))
            withFile(file) { dao ->
                val before = times(dao)
                assertEquals(4, read.size)
                dao.upsert(HistoryBatch(listOf(DayRow(day, stepReminders = HistoryMapper.reminders(read))), emptyList(), emptyList()))
                assertEquals(zone, before, times(dao))
                assertEquals(zone, read, DayTimelineModel.reminders(times(dao)))
            }
        }
    }

    @Test fun aBackupOfEachEarlierFormatComesInAsLocalTimes() {
        phoneAt("Europe/Brussels")
        val local = listOf("16:11,19:03", "14:07")
        val one = read(backup(wrong, "07:13", format = 1))
        val two = read(backup(right, "13:07", format = 2))
        assertEquals("format 1: turned, then moved", local, restored(one, here = null))
        assertEquals("format 2: moved", local, restored(two, here = null))
        assertEquals("over the same history", "16:11,19:03", restored(two, here = "16:11,19:03", times = 2).first())
        assertEquals("this format: as it is", listOf(right, "13:07"), restored(read(backup(right, "13:07", format = 3)), here = null))
        // Read and written again it is a file of this format: not moved a second time.
        val again = read(ByteArrayOutputStream().also { AppDataArchive.write(it, two) }.toByteArray())
        assertEquals(local, restored(again, here = null))
        phoneAt("America/New_York")
        assertEquals(listOf("10:11,13:03", "08:07"), restored(read(backup(right, "13:07", format = 2)), here = null))
    }
}
