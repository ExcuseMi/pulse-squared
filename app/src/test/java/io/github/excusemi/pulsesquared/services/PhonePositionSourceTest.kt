package io.github.excusemi.pulsesquared.services

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/** One piece of code reads the phone's position ([PhonePosition]); a workout's distance alone streams it. Read from the sources, all builds. */
class PhonePositionSourceTest {
    private val calls = Regex("""\b(getLastKnownLocation|getCurrentLocation|requestSingleUpdate|requestLocationUpdates|getFusedLocationProviderClient)\s*\(""")

    @Test fun onlyPhonePositionReadsThePosition() {
        val repo = File("..").canonicalFile
        // Every build's own folder (testing too: it holds the support tools, not tests), and the plugins.
        val roots = File(repo, "app/src").listFiles().orEmpty().filter { it.isDirectory && it.name !in TESTS } +
            File(repo, "plugins").listFiles().orEmpty().map { File(it, "src/main") } + File(repo, "plugin-api/src/main")
        val readers = roots.filter { it.isDirectory }
            .flatMap { it.walkTopDown().filter { f -> f.extension == "kt" || f.extension == "java" } }
            .filter { calls.containsMatchIn(it.readText()) }.map { it.name }.toSortedSet()
        assertEquals(sortedSetOf("PhoneDistanceService.kt", "PhonePosition.kt"), readers)
    }

    private companion object {
        val TESTS = setOf("test", "testFoss", "testTesting", "androidTest")
    }
}
