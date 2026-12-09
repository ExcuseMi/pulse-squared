package io.github.excusemi.pulsesquared.ui.device

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test

/**
 * The sheet's view models (category, watch sound, watch alarms) asked for in one store, as its composition does on
 * every recomposition. A shared key replaced and cleared each one on every pass: the sound view model was new each
 * time, read the watch again and flipped the switch, and a tap's write died with the cleared one.
 */
class WatchControlsKeysTest {
    open class Counted : ViewModel() {
        var cleared = false
        override fun onCleared() { cleared = true }
    }
    class Category : Counted()
    class Sound : Counted()
    class Alarms : Counted()

    private val classes = listOf(Category::class.java, Sound::class.java, Alarms::class.java)

    private fun pass(provider: ViewModelProvider, keys: List<String>): List<Counted> =
        keys.zip(classes).map { (key, cls) -> provider[key, cls] }

    /** Counts the view models made: each one reads its watch values once when made (the sound view model 0x42). */
    private class Reads : ViewModelProvider.Factory {
        val made = mutableMapOf<Class<*>, Int>()
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            made.merge(modelClass, 1, Int::plus)
            return modelClass.getDeclaredConstructor().newInstance()
        }
    }

    @Test
    fun oneOpenReadsEachValueOnce() {
        val reads = Reads()
        val provider = ViewModelProvider(ViewModelStore(), reads)
        // The sheet recomposes many times while open (each read result, each switch state).
        repeat(50) { pass(provider, WatchControlsKeys.ALL) }
        assertEquals(mapOf(Category::class.java to 1, Sound::class.java to 1, Alarms::class.java to 1), reads.made)
    }

    @Test
    fun eachViewModelSurvivesRecomposition() {
        val provider = ViewModelProvider(ViewModelStore(), ViewModelProvider.NewInstanceFactory())
        val first = pass(provider, WatchControlsKeys.ALL)
        val second = pass(provider, WatchControlsKeys.ALL)
        first.zip(second).forEach { (a, b) -> assertSame(a, b) }
        assertEquals(listOf(false, false, false), first.map { it.cleared })
    }

    @Test
    fun keysAreDistinct() = assertEquals(WatchControlsKeys.ALL.size, WatchControlsKeys.ALL.toSet().size)

    @Test
    fun sharedKeyRecreatesTheSoundViewModel() {
        val provider = ViewModelProvider(ViewModelStore(), ViewModelProvider.NewInstanceFactory())
        val shared = List(3) { "watch-controls" }
        val first = pass(provider, shared)
        val second = pass(provider, shared)
        assertNotSame(first[1], second[1])
        assertEquals(true, first[1].cleared)
        val reads = Reads()
        val again = ViewModelProvider(ViewModelStore(), reads)
        repeat(50) { pass(again, shared) }
        assertEquals(50, reads.made[Sound::class.java])
    }
}
