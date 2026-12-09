package io.github.excusemi.pulsesquared.ui

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Kotlin runs property initializers and init blocks in source order. A coroutine started in init (Dispatchers.IO)
 * that writes a property declared below it hits a null field and kills the app at start (once on
 * the Devices page: _summaries was declared after init). Rule: in every ViewModel the init block comes after all properties.
 */
class ViewModelInitOrderTest {
    private val property = Regex("^    (private |internal |protected )?(val|var|lateinit var) [A-Za-z_]+")

    @Test
    fun initComesAfterEveryProperty() {
        val bad = mutableListOf<String>()
        File("src/main/java").walkTopDown().filter { it.name.endsWith("ViewModel.kt") }.forEach { f ->
            var seenInit = false
            f.readLines().forEachIndexed { i, line ->
                if (line.startsWith("    init {")) seenInit = true
                else if (seenInit && property.containsMatchIn(line)) bad += "${f.name}:${i + 1}: $line"
            }
        }
        assertTrue("properties declared after init (move init to the end of the class):\n" + bad.joinToString("\n"), bad.isEmpty())
    }
}
