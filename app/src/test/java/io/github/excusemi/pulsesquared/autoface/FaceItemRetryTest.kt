package io.github.excusemi.pulsesquared.autoface

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.catalog.CatalogSetting
import io.github.excusemi.pulsesquared.catalog.CatalogStore
import io.github.excusemi.pulsesquared.catalog.WriteOutcome
import io.github.excusemi.pulsesquared.di.AppEntryPoint
import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.log.EventText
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

/** A Custom face's item whose write failed is tried again on its link a few times, when the watch is free again and on the next link; the face is not written again. */
@RunWith(RobolectricTestRunner::class)
class FaceItemRetryTest {
    private val address = "AA:BB:CC:DD:EE:61"
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val watchKey = io.github.excusemi.pulsesquared.watch.WatchIds.of(address)
    private val store get() = AutoFaceRunner.store(context, watchKey)

    /** What the made-up watch shows, and every write asked of it. */
    private var face = "time_only"
    private var item = "moon_age"
    private val writes = mutableListOf<String>()
    private var itemOutcome: WriteOutcome = WriteOutcome.Done
    private var faceOutcome: WriteOutcome = WriteOutcome.Done
    private var now = 1_000_000L
    private val lines = java.util.concurrent.CopyOnWriteArrayList<String>()
    private val tree = object : timber.log.Timber.Tree() {
        override fun log(priority: Int, tag: String?, message: String, t: Throwable?) { lines += message }
    }

    @Before fun setUp() {
        PerWatch.resetForTest()
        val catalog = mockk<CatalogStore>(relaxed = true)
        coEvery { catalog.read(any<List<CatalogSetting>>()) } answers { mapOf("watch_face" to face, "custom_slot" to item) }
        coEvery { catalog.writeForApp(any(), any(), any(), any(), any()) } answers {
            val id = firstArg<CatalogSetting>().id
            val value = secondArg<Any>() as String
            writes += "$id=$value"
            if (id == "watch_face") faceOutcome.also { if (it == WriteOutcome.Done) face = value }
            else itemOutcome.also { if (it == WriteOutcome.Done) item = value }
        }
        val entry = mockk<AppEntryPoint>(relaxed = true)
        every { entry.catalog() } returns catalog
        mockkStatic("io.github.excusemi.pulsesquared.di.AppEntryPointKt")
        every { any<Context>().appEntry() } returns entry
        mockkObject(AutoFaceRunner)
        every { AutoFaceRunner.isOn(any(), any()) } returns true
        every { AutoFaceRunner.routine(any(), any()) } returns null
        AutoFaceRunner.elapsed = { now }
        timber.log.Timber.plant(tree)
        PerWatch.linkUp(address)
        store.pending = Face.CUSTOM_STEPS
    }

    @After fun tearDown() {
        store.pending = null
        timber.log.Timber.uproot(tree)
        AutoFaceRunner.resetForTest()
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

    private fun clock(afterMs: Long) { now += afterMs; onWatch { AutoFaceRunner.clock(context) } }

    @Test fun aFailedItemIsTriedAgainOnTheSameLinkWithALimitThenWhenTheWatchIsFree() {
        itemOutcome = WriteOutcome.Failed("no answer")
        onWatch { AutoFaceRunner.connected(context) }
        assertEquals(2, writes.size)
        for ((i, wait) in AutoFaceRunner.AGAIN_MS.withIndex()) {
            clock(wait - 1)
            assertEquals("not before its time", 2 + i, writes.size)
            clock(1)
            assertEquals(3 + i, writes.size)
        }
        repeat(100) { clock(3_600_000L) }
        val all = 2 + AutoFaceRunner.AGAIN_MS.size
        assertEquals("then no more by itself", all, writes.size)
        assertEquals(Face.CUSTOM_STEPS, store.pending)
        // Free again: once each time.
        onWatch { AutoFaceRunner.freed(context) }
        clock(3_600_000L)
        assertEquals(all + 1, writes.size)
        itemOutcome = WriteOutcome.Done
        onWatch { AutoFaceRunner.freed(context); AutoFaceRunner.freed(context) }
        assertEquals(all + 2, writes.size)
        assertEquals("the face once", 1, writes.count { it == "watch_face=custom" })
        assertNull(store.pending)
        assertEquals(WatchFace("custom", "steps"), store.watch)
    }

    @Test fun aFailedFaceHasTheSameLimit() {
        faceOutcome = WriteOutcome.Failed("no answer")
        onWatch { AutoFaceRunner.connected(context) }
        repeat(600) { clock(60_000L) }
        assertEquals(1 + AutoFaceRunner.AGAIN_MS.size, writes.size)
        faceOutcome = WriteOutcome.Done
        relink()
        onWatch { AutoFaceRunner.connected(context) }
        assertNull(store.pending)
        assertEquals(WatchFace("custom", "steps"), store.watch)
    }

    @Test fun theHealthReadsLineDoesNotSayNoChangeWhileTheItemWaits() {
        mockkStatic("io.github.excusemi.pulsesquared.ui.catalog.CategoryViewModelKt")
        every { io.github.excusemi.pulsesquared.ui.catalog.watchCapabilities(any()) } returns io.github.excusemi.pulsesquared.catalog.TestCaps.GBX_H5600
        itemOutcome = WriteOutcome.Failed("no answer")
        onWatch { AutoFaceRunner.connected(context) }
        fun read(steps: Long): String {
            val at = System.currentTimeMillis()
            lines.clear()
            onWatch { AutoFaceRunner.step(context, AutoFaceInput.Values(at, steps, 70, 6500, null, null, null, hrAt = at, stepsAt = at)) }
            return lines.single { "steps " in it && "->" in it }
        }
        read(900).let { l -> assertEquals(l, true, l.endsWith("no change in the rules, custom steps not on the watch yet: tried again in 1 min, or when the watch is free again or connects again")) }
        itemOutcome = WriteOutcome.Done
        clock(60_000L)
        assertNull(store.pending)
        read(1_000).let { l -> assertEquals(l, false, "not on the watch yet" in l) }
    }

    /** The failed face goes again within minutes on the same link: not over one picked on the watch since. */
    @Test fun aFacePickedOnTheWatchEndsTheTries() {
        faceOutcome = WriteOutcome.Failed("no answer")
        onWatch { AutoFaceRunner.connected(context) }
        fun face(value: String, how: EventText.Change) = onWatch {
            AutoFaceRunner.seen(context, Event(id = "e-$value-$how", createdAt = 1L, zone = "UTC", kind = EventKind.WATCH_SETTING_CHANGED, actor = Actor.watch(watchKey),
                fields = mapOf("watch_face" to EventField(value), EventText.CHANGE to EventField(how.name)), watch = watchKey))
        }
        face("moon", EventText.Change.WRITE)
        face("custom", EventText.Change.WATCH)
        assertEquals("not a pick of another face on the watch", Face.CUSTOM_STEPS, store.pending)
        face("moon", EventText.Change.WATCH)
        assertNull(store.pending)
        faceOutcome = WriteOutcome.Done
        repeat(30) { clock(60_000L) }
        assertEquals("the pick stays", listOf("watch_face=custom"), writes)
    }
}
