package io.github.excusemi.pulsesquared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * No file of the repository names the project this app came from (code, texts, docs, scripts, CI). The only exceptions
 * are the licence attribution, the library's branch and the read-only recognisers a one-time migration on the phone
 * needs, each line listed with its reason. The app's own first name (squarewave) is the same: each file that keeps it
 * is listed with its reason. An entry that no longer matches fails too. The gshockapi submodule is another
 * repository and is not scanned.
 */
class OldNamesTest {
    private val pattern = Regex("""smart[\s_-]?sync|gshock_?google_?sync""", RegexOption.IGNORE_CASE)
    private val firstName = Regex("""square[\s_-]?wave""", RegexOption.IGNORE_CASE)

    private val ha = "plugins/homeassistant/src/main/java/io/github/excusemi/pulsesquared/plugin/homeassistant/ExternalIds.kt"
    private val once = "read only: a one-time migration on the phone"

    /** (path, trimmed line) to its reason. */
    private val allowed: Map<Pair<String, String>, String> = mapOf(
        (ha to "val OLD_ID_PREFIXES = listOf(\"smartsync\", \"squarewave\")") to "$once: Home Assistant configs under these ids are emptied before the new ones",
        (ha to "val OLD_CLIENT_ID_PREFIXES = listOf(\"smartsync-\", \"squarewave-\")") to "$once: a client id an older version made is replaced",
        (ha to "val OLD_BASE_TOPICS = listOf(\"smartsync\", \"squarewave\")") to "$once: an older version's default base topic moves",
        ("plugins/homeassistant/src/main/java/io/github/excusemi/pulsesquared/plugin/homeassistant/Adoption.kt" to "val ORIGINS = setOf(Discovery.ORIGIN_NAME, \"Squarewave Home Assistant plugin\", \"Smart Sync Home Assistant plugin\")") to "$once: adoption after a reinstall finds configs an older version published",
        ("plugins/homeassistant/src/test/java/io/github/excusemi/pulsesquared/plugin/homeassistant/AdoptionTest.kt" to "return if (!legacyOrigin) configs else configs.mapValues { it.value.replace(Discovery.ORIGIN_NAME, \"Smart Sync Home Assistant plugin\") }") to "test fixture for the legacy origin above",
        ("plugins/healthconnect/src/main/java/io/github/excusemi/pulsesquared/plugin/healthconnect/HcRecords.kt" to "const val OLD_ID_PREFIX = \"smartsync\"") to "$once: Health Connect records written before keep their clientRecordId, never written twice",
        ("app/src/main/assets/NOTICE" to "This app is based on G-Shock Smart Sync by Ivo Zivkov") to "licence attribution (Apache 2.0), the NOTICE inside the app",
        ("app/src/main/assets/NOTICE" to "(https://github.com/izivkov/CasioGShockSmartSync), licensed under the Apache License 2.0,") to "licence attribution (Apache 2.0), the NOTICE inside the app",
        ("NOTICE" to "This app is based on G-Shock Smart Sync by Ivo Zivkov") to "licence attribution (Apache 2.0)",
        ("NOTICE" to "(https://github.com/izivkov/CasioGShockSmartSync), licensed under the Apache License 2.0,") to "licence attribution (Apache 2.0)",
        ("README.md" to "started from his [G-Shock Smart Sync](https://github.com/izivkov/CasioGShockSmartSync). Full credits: [NOTICE](NOTICE).") to "credit: the app this one grew from",
        ("app/src/main/java/io/github/excusemi/pulsesquared/ui/settings/AboutScreen.kt" to "\"G-Shock Smart Sync by Ivo Zivkov\" to \"Apache License 2.0. The app this one grew from: github.com/izivkov/CasioGShockSmartSync\",") to "credit in About: the app this one grew from",
    )

    /** Files that may name that app, for pointing owners of other models to it (About > Watches), to the reason. */
    private val otherModelsFiles: Map<String, String> = mapOf(
        "app/src/main/res/values/strings_settings2.xml" to "About > Watches: other models are pointed to that app",
        "app/src/main/res/values-nl/strings_settings2.xml" to "About > Watches: other models are pointed to that app",
        "app/src/main/java/io/github/excusemi/pulsesquared/watch/WatchSupport.kt" to "About > Watches: the link to that app",
        "app/src/main/java/io/github/excusemi/pulsesquared/ui/settings/AboutScreen.kt" to "About > Watches: the link to that app",
        "app/src/test/java/io/github/excusemi/pulsesquared/screenshots/AboutSectionScreenshotTest.kt" to "the test of About > Watches",
    )

    private val move = "a history file named under the app's first name"

    /** Files that may name the app's first name, to the reason. */
    private val firstNameFiles: Map<String, String> = mapOf(
        "app/src/test/java/io/github/excusemi/pulsesquared/watch/WatchStoreTest.kt" to move,
        ha to "$once (Home Assistant ids, client ids, base topics, the old dashboard address)",
        "plugins/homeassistant/src/main/java/io/github/excusemi/pulsesquared/plugin/homeassistant/Adoption.kt" to "$once: the origin of older versions",
        "plugins/homeassistant/src/test/java/io/github/excusemi/pulsesquared/plugin/homeassistant/RenameTest.kt" to "the test of the Home Assistant migration",
        "plugins/jsruntime/CHANGELOG.md" to "the old API file's name; the GitHub App's name (renamed on GitHub by its owner, not here)",
    )

    private val skipped = setOf(".git", "build", ".gradle", ".kotlin", ".idea", ".cxx", ".claude")

    @Test fun noFileNamesTheOldProjectOutsideTheListedIds() {
        val repo = File("..").canonicalFile
        val self = File("src/test/java/" + OldNamesTest::class.java.name.replace('.', '/') + ".kt").canonicalFile
        assertTrue("guard file not found: $self", self.isFile)
        val files = repo.walkTopDown()
            .onEnter { it == repo || (it.name !in skipped && it != File(repo, "gshockapi")) }
            .filter { it.isFile && it.name != ".git" && it.canonicalFile != self && it.length() < 4_000_000 }
            .filter { f -> f.readBytes().let { b -> b.none { it == 0.toByte() } } }.toList()
        assertTrue("the scan found too few files, wrong working directory? ${repo.path}", files.size > 400)
        val seen = mutableSetOf<Pair<String, String>>()
        val seenFiles = mutableSetOf<String>()
        val seenOther = mutableSetOf<String>()
        val hits = mutableListOf<String>()
        for (f in files) {
            val rel = f.relativeTo(repo).invariantSeparatorsPath
            if (pattern.containsMatchIn(rel) || firstName.containsMatchIn(rel)) hits += "$rel: the path"
            f.readLines().forEachIndexed { i, line ->
                if (firstName.containsMatchIn(line)) {
                    if (rel in firstNameFiles) seenFiles += rel else hits += "$rel:${i + 1}: ${line.trim()}"
                }
                if (!pattern.containsMatchIn(line)) return@forEachIndexed
                val key = rel to line.trim()
                when {
                    key in allowed -> seen += key
                    rel in otherModelsFiles -> seenOther += rel
                    else -> hits += "$rel:${i + 1}: ${line.trim()}"
                }
            }
        }
        assertTrue("Older names (only the listed lines and files may keep them):\n" + hits.joinToString("\n"), hits.isEmpty())
        assertEquals("listed lines that are no longer there (a recogniser changed?)", emptySet<Pair<String, String>>(), allowed.keys - seen)
        assertEquals("listed files that no longer name squarewave", emptySet<String>(), firstNameFiles.keys - seenFiles)
        assertEquals("listed files that no longer point other models to that app", emptySet<String>(), otherModelsFiles.keys - seenOther)
    }
}
