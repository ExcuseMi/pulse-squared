package io.github.excusemi.pulsesquared.watchvalues

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Every failure text that can reach a setting row is a [SettingReasons] entry, so it has a key and a Dutch text
 * (TranslationsTest). The library's write results and the catalog's own failures are sentences built outside the
 * screens, where MessageTextTest does not look; the row used to show them as they were, in English.
 */
class RowReasonsTest {
    private val sources = listOf(
        "../gshockapi/api/src/main/java/org/avmedia/gshockapi/io/SafeSettingWrite.kt",
        "src/main/java/io/github/excusemi/pulsesquared/catalog/CatalogStore.kt",
        "src/main/java/io/github/excusemi/pulsesquared/catalog/AutoSaver.kt",
        "src/main/java/io/github/excusemi/pulsesquared/ui/watchhealth/WatchSettingsAccess.kt",
    )
    private val failed = Regex("""Failed\(\s*"((?:[^"\\]|\\.)*)"""")

    @Test fun everyFailureTextOnTheWayToARowIsAKnownReason() {
        val texts = sources.flatMap { p ->
            val f = File(p)
            assertTrue("source not found: ${f.absolutePath}", f.isFile)
            failed.findAll(f.readText()).map { "$p: ${it.groupValues[1]}" }.toList()
        }
        assertEquals(emptyList<String>(), texts.filter { it.substringAfter(": ") !in SettingReasons.ALL })
    }

    @Test fun findsALiteralFailure() {
        assertEquals("The watch did not keep", failed.find("""return SettingWriteResult.Failed("The watch did not keep")""")?.groupValues?.get(1))
    }

    @Test fun aTextThatIsNoReasonShowsTheGeneralOne() {
        assertEquals(SettingReasons.WRITE_FAILED, SettingReasons.forRow("Something else"))
        assertEquals(SettingReasons.NOT_KEPT, SettingReasons.forRow(SettingReasons.NOT_KEPT))
    }
}
