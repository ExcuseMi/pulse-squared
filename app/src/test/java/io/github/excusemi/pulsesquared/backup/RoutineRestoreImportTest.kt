package io.github.excusemi.pulsesquared.backup

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.routine.model.Arg
import io.github.excusemi.pulsesquared.routine.model.Call
import io.github.excusemi.pulsesquared.routine.model.Routine
import io.github.excusemi.pulsesquared.routine.model.RoutineJson
import io.github.excusemi.pulsesquared.routine.model.StepCall
import io.github.excusemi.pulsesquared.routine.store.RoutineStore
import io.github.excusemi.pulsesquared.watch.AppStores
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Review 12-18 05-I1 and M4 follow-up: a restore whose routines do not read saves nothing; the export says recipients are in it. */
@RunWith(RobolectricTestRunner::class)
class RoutineRestoreImportTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val store get() = RoutineStore.of(context)
    private val trigger = Call("app:time/at", mapOf("time" to Arg.Scalar("07:00")))
    private val send = StepCall("s1", Call("app:automations/send_message", mapOf("channel" to Arg.Scalar("sms"), "to" to Arg.Scalar("+32470123456"))))
    private val mine = Routine("rmine", trigger = trigger, steps = listOf(send))

    @Before fun emptyStore() = AppStores.LocalKeyValueStore(context).let { s -> s.putAll(s.keys().associateWith { null }) }

    private fun backup(): AppDataContent {
        val file = File(context.cacheDir, "export.zip")
        AppDataFiles.export(context, Uri.fromFile(file))
        return (AppDataFiles.read(context, Uri.fromFile(file)) as ArchiveRead.Ok).content
    }

    @Test fun routinesThatDoNotReadSaveNothing() {
        store.save(listOf(mine))
        val file = File(context.filesDir, RoutineStore.FILE)
        val content = backup()
        val before = file.readText()
        for (bad in listOf("""{"v":0,"routines":[{"id":"r1"}]}""", """{"v":"x","routines":{}}""", "not json")) {
            AppDataFiles.import(context, content.copy(routines = bad), emptyMap())
            assertEquals(bad, before, file.readText())
            store.reload()
            assertEquals(listOf(mine), store.all.value)
        }
        // A file that reads replaces them.
        val other = Routine("rother", trigger = trigger)
        AppDataFiles.import(context, content.copy(routines = RoutineJson.encode(listOf(other))), emptyMap())
        assertEquals(listOf(other), store.all.value)
    }

    @Test fun theExportSaysRecipientsAreIncludedNotLeftOut() {
        store.save(listOf(mine))
        val m = backup().manifest
        assertTrue(m.leftOut.toString(), RoutineRestore.INCLUDED in m.leftOut)
        assertFalse(RoutineRestore.INCLUDED in RoutineRestore.reenter(m.leftOut))
        store.save(listOf(Routine("rplain", trigger = trigger)))
        assertFalse(RoutineRestore.INCLUDED in backup().manifest.leftOut)
    }
}
