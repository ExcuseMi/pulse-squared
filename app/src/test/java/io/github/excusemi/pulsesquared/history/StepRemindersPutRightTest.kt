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
 * and in a backup from before it, and never a second time. 18:03 was kept as "03:18", 15:11 as "11:15".
 */
@RunWith(RobolectricTestRunner::class)
class StepRemindersPutRightTest {
    private val app = RuntimeEnvironment.getApplication()
    private val day = "2026-11-20"
    private val wrong = "03:18,11:15"
    private val right = "15:11,18:03"

    private fun <T> withFile(file: String, block: (HistoryDao) -> T): T {
        val db = Room.databaseBuilder(app, HistoryDb::class.java, file).addMigrations(*HistoryDb.MIGRATIONS).allowMainThreadQueries().build()
        return try { block(db.dao()) } finally { db.close() }
    }

    /** A file as version 16 left it: the same tables, [times] as they were written then. */
    private fun versionSixteen(file: String, times: String?) {
        withFile(file) { it.putDay(DayRow(day, steps = 5000, stepReminders = times)); it.putDay(DayRow("2026-11-19", steps = 10)) }
        SQLiteDatabase.openDatabase(app.getDatabasePath(file).path, null, SQLiteDatabase.OPEN_READWRITE).use { it.version = 16 }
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
}
