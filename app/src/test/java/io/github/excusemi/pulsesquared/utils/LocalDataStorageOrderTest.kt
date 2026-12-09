package io.github.excusemi.pulsesquared.utils

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A write is seen by the next read at once, and quick writes reach the disk in the order they were made. */
@RunWith(RobolectricTestRunner::class)
class LocalDataStorageOrderTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test fun aReadRightAfterAFireAndForgetWriteSeesIt() {
        for (i in 1..200) {
            LocalDataStorage.put(context, "order.k", "v$i")
            assertEquals("v$i", LocalDataStorage.get(context, "order.k"))
        }
        LocalDataStorage.delete(context, "order.gone")
        LocalDataStorage.put(context, "order.gone", "x")
        LocalDataStorage.delete(context, "order.gone")
        assertEquals(null, LocalDataStorage.get(context, "order.gone"))
        // Waiting for one later write waits for all before it: the disk holds the last of each.
        runBlocking { LocalDataStorage.putAndWait(context, "order.end", "1") }
        LocalDataStorage.forgetCopy()
        assertEquals("v200", LocalDataStorage.get(context, "order.k"))
        assertEquals(null, LocalDataStorage.get(context, "order.gone"))
    }

    @Test fun concurrentWritersLoseNothing() = runBlocking {
        (1..64).map { i -> async(Dispatchers.Default) { if (i % 2 == 0) LocalDataStorage.put(context, "par.$i", "$i") else LocalDataStorage.putAndWait(context, "par.$i", "$i") } }
            .awaitAll()
        for (i in 1..64) assertEquals("$i", LocalDataStorage.get(context, "par.$i"))
        LocalDataStorage.putAndWait(context, "par.end", "1")
        LocalDataStorage.forgetCopy()
        for (i in 1..64) assertEquals("$i", LocalDataStorage.get(context, "par.$i"))
    }
}
