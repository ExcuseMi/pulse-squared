package io.github.excusemi.pulsesquared.update

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.events.HandWriter
import java.io.File
import java.util.concurrent.Executor
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** The app's own update ends the process: the events that waited for their write are written before the installer's turn. */
@RunWith(RobolectricTestRunner::class)
class InstallSavesEventsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val writer = HandWriter()

    @Before fun setUp() {
        InstallGate.release()
        shadowOf(context.packageManager).setCanRequestPackageInstalls(true)
    }

    @After fun tearDown() {
        InstallGate.release()
        io.github.excusemi.pulsesquared.session.LinksBeforeInstall.release()
        Events.install(null, Executor { it.run() })
        writer.shutdownNow()
    }

    @Test fun theEventsThatWaitedAreWrittenBeforeTheInstall() {
        val file = File(tmp.root, "events/events.jsonl")
        Events.install(file, writer)
        val id = Events.emit(EventKind.PLUGIN_ERROR_RECEIVED, Actor.app(), watch = "")!!.id
        fun written() = file.exists() && id in file.readText()
        assertFalse("it waits", written())
        // A build whose file is gone: everything up to the installer runs, the installer finds nothing and the gate opens.
        assertTrue(Updater.installChosen(context, File(tmp.root, "gone.apk"), UpdateInfo(999_999, "9.9.9", "", "", "")))
        val until = System.nanoTime() + 30_000_000_000L
        while (InstallGate.runs() && System.nanoTime() < until) Thread.sleep(20)
        assertFalse("the install step was reached", InstallGate.runs())
        assertTrue(written())
    }
}
