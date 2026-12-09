package io.github.excusemi.pulsesquared.utils

import android.os.Looper
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A damaged settings file starts empty instead of failing every read; a screen's writes run off the main thread, in order. */
@RunWith(RobolectricTestRunner::class)
class StoreCorruptionTest {
    @Test fun aDamagedFileStartsEmptyAndTakesWritesAgain() = runBlocking {
        val file = File.createTempFile("settings", ".preferences_pb").apply { writeBytes(byteArrayOf(0x7f, 0x01, 0x02, 0x03, 0x04)) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val store = PreferenceDataStoreFactory.create(corruptionHandler = ReplaceFileCorruptionHandler(LocalDataStorage::corrupted), scope = scope) { file }
            assertTrue(store.data.first().asMap().isEmpty())
            store.edit { it[stringPreferencesKey("k")] = "v" }
            assertEquals("v", store.data.first()[stringPreferencesKey("k")])
        } finally {
            scope.cancel()
            file.delete()
        }
        val src = File("src/main/java/io/github/excusemi/pulsesquared/utils/LocalDataStorage.kt").readText()
        assertTrue("the settings store has a corruption handler", "corruptionHandler = ReplaceFileCorruptionHandler" in src)
    }

    @Test fun screenWritesRunOffTheMainThreadInOrder() {
        val seen = CopyOnWriteArrayList<Int>()
        val done = CountDownLatch(20)
        var onMain = false
        for (i in 1..20) StoreWrites.launch("test") {
            if (Looper.myLooper() == Looper.getMainLooper()) onMain = true
            seen += i
            done.countDown()
        }
        assertTrue(done.await(10, TimeUnit.SECONDS))
        assertFalse(onMain)
        assertEquals((1..20).toList(), seen.toList())
    }
}
