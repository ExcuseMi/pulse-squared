package io.github.excusemi.pulsesquared.autoface

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.catalog.CatalogSetting
import io.github.excusemi.pulsesquared.catalog.CatalogStore
import io.github.excusemi.pulsesquared.catalog.WriteOutcome
import io.github.excusemi.pulsesquared.di.AppEntryPoint
import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.providers.builtin.content.LiveContent
import io.github.excusemi.pulsesquared.providers.core.ContentResult
import io.github.excusemi.pulsesquared.watch.PerWatch
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A Custom face's item whose write failed is tried again on the watch's next link, once, and the face is not written again. */
@RunWith(RobolectricTestRunner::class)
class FaceItemRetryTest {
    private val address = "AA:BB:CC:DD:EE:61"
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val store get() = AutoFaceRunner.store(context, io.github.excusemi.pulsesquared.watch.WatchIds.of(address))

    /** What the made-up watch shows, and every write asked of it. */
    private var face = "time_only"
    private var item = "moon_age"
    private val writes = mutableListOf<String>()
    private var itemOutcome: WriteOutcome = WriteOutcome.Done

    @Before fun setUp() {
        PerWatch.resetForTest()
        val catalog = mockk<CatalogStore>(relaxed = true)
        coEvery { catalog.read(any<List<CatalogSetting>>()) } answers { mapOf("watch_face" to face, "custom_slot" to item) }
        coEvery { catalog.writeForApp(any(), any(), any(), any(), any()) } answers {
            val id = firstArg<CatalogSetting>().id
            val value = secondArg<Any>() as String
            writes += "$id=$value"
            if (id == "watch_face") { face = value; WriteOutcome.Done }
            else itemOutcome.also { if (it == WriteOutcome.Done) item = value }
        }
        val entry = mockk<AppEntryPoint>(relaxed = true)
        every { entry.catalog() } returns catalog
        mockkStatic("io.github.excusemi.pulsesquared.di.AppEntryPointKt")
        every { any<Context>().appEntry() } returns entry
        mockkObject(AutoFaceRunner)
        every { AutoFaceRunner.isOn(any(), any()) } returns true
        every { AutoFaceRunner.routine(any(), any()) } returns null
        PerWatch.linkUp(address)
        store.pending = Face.CUSTOM_STEPS
    }

    @After fun tearDown() {
        store.pending = null
        unmockkAll()
        PerWatch.resetForTest()
    }

    private fun onWatch(block: suspend () -> Unit) = runBlocking { withContext(PerWatch.element(address)) { block() } }
    private fun relink() { PerWatch.linkDown(address); PerWatch.linkUp(address) }

    @Test fun aFailedItemIsPendingAndTriedOnceOnTheNextLink() {
        itemOutcome = WriteOutcome.Failed("no answer")
        onWatch { AutoFaceRunner.connected(context) }
        assertEquals(listOf("watch_face=custom", "custom_slot=steps"), writes)
        assertEquals(Face.CUSTOM_STEPS, store.pending)
        // What the watch really shows: the face written, the item it had.
        assertEquals(WatchFace("custom", "moon_age"), store.watch)

        // No try each minute on the same link, nor when its link-up work runs again.
        onWatch { AutoFaceRunner.clock(context); AutoFaceRunner.clock(context); AutoFaceRunner.connected(context) }
        assertEquals(2, writes.size)
        assertEquals(Face.CUSTOM_STEPS, store.pending)

        itemOutcome = WriteOutcome.Done
        relink()
        onWatch { AutoFaceRunner.connected(context); AutoFaceRunner.clock(context) }
        // The item once, the face not again.
        assertEquals(listOf("watch_face=custom", "custom_slot=steps", "custom_slot=steps"), writes)
        assertNull(store.pending)
        assertEquals(WatchFace("custom", "steps"), store.watch)
    }

    @Test fun itFailsAgainOnTheNextLinkAndWaitsForTheOneAfter() {
        itemOutcome = WriteOutcome.Failed("no answer")
        onWatch { AutoFaceRunner.connected(context) }
        relink()
        onWatch { AutoFaceRunner.clock(context); AutoFaceRunner.connected(context); AutoFaceRunner.clock(context) }
        assertEquals(listOf("watch_face=custom", "custom_slot=steps", "custom_slot=steps"), writes)
        assertEquals(Face.CUSTOM_STEPS, store.pending)
    }

    @Test fun anItemTheWatchTookAfterAllIsNotSentAgain() {
        itemOutcome = WriteOutcome.Failed("no answer")
        onWatch { AutoFaceRunner.connected(context) }
        // The answer was lost, not the write: the read at the next link says so.
        item = "steps"
        relink()
        onWatch { AutoFaceRunner.connected(context) }
        assertEquals(2, writes.size)
        assertNull(store.pending)
        assertEquals(WatchFace("custom", "steps"), store.watch)
    }

    @Test fun aSkippedItemIsNotTriedAgain() {
        face = "custom"
        mockkObject(LiveContent)
        var asked = 0
        coEvery { LiveContent.write(any(), any()) } answers { asked++; ContentResult.Skipped("filled by another") }
        onWatch { AutoFaceRunner.connected(context) }
        assertEquals(1, asked)
        assertNull(store.pending)
        relink()
        onWatch { AutoFaceRunner.connected(context); AutoFaceRunner.clock(context) }
        assertEquals(1, asked)
        assertEquals(WatchFace("custom", "moon_age"), store.watch)
    }

    @Test fun anItemThatWaitsInTheQueueIsNotPendingHere() {
        itemOutcome = WriteOutcome.Waiting
        onWatch { AutoFaceRunner.connected(context) }
        assertNull(store.pending)
        assertEquals(2, writes.size)
    }
}
