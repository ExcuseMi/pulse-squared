package io.github.excusemi.pulsesquared.log

import io.github.excusemi.pulsesquared.catalog.CatalogText
import io.github.excusemi.pulsesquared.events.Outcome
import io.github.excusemi.pulsesquared.events.OutcomeStatus
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A failed step, setting write or setting check reads in the app's language in Recent: every reason text the code
 * gives one of them is a [StepReasons] text or a catalog reason (which have Dutch), never English in a Dutch row.
 */
class StepReasonsTest {
    private val roots = listOf(File("src/main/java"), File("../plugins"))
    private val call = Regex("""\b(StepResult\.failed|WriteOutcome\.Failed|SettingWriteResult\.Failed|SettingCheck\.Refused|SettingsCheck\.Refused)\(\s*(?:[\w.]*FailReason\.\w+,\s*)?"((?:[^"\\]|\\.)*)"""")

    /** A literal with its `$x` / `${...}` parts as a sample value, as the code would make it. */
    private fun sample(literal: String): String = literal.replace("\\\"", "\"")
        .replace(Regex("""\$\{[^}]*}"""), "7").replace(Regex("""\$\w+"""), "7")

    private val catalog by lazy { CatalogText.entries().keys }

    /** A message without an answer is in Recent neither done nor failed. */
    @Test fun aMessageNotKnownToBeSentSaysSo() {
        assertEquals("Routine r1: Send a message: not known whether it was sent",
            RecentWords.jobLine("routine r1: Send a message", Outcome(OutcomeStatus.OK, why = StepReasons.SENT_UNKNOWN), null))
    }

    @Test fun everyReasonInTheCodeHasItsWords() {
        val files = roots.flatMap { r -> r.walkTopDown().filter { it.extension == "kt" && "/build/" !in it.invariantSeparatorsPath && "/test/" !in it.invariantSeparatorsPath }.toList() }
        val found = files.flatMap { f -> call.findAll(f.readText()).map { f.name to it.groupValues[2] }.toList() }
        assertTrue("the pattern finds no reasons: out of date", files.isNotEmpty())
        val missing = found.filter { (_, lit) ->
            // "$key: reason": the setting stays in front, the reason after it is worded.
            val text = sample(lit).let { s -> Regex("""^7: (.+)$""").matchEntire(s)?.groupValues?.get(1) ?: s }
            text != "7" && StepReasons.words(text, Words.English) == null && CatalogText.reason(text) !in catalog
        }
        assertEquals("reasons without words in StepReasons (or a catalog reason)", emptyList<Pair<String, String>>(), missing)
    }

    @Test fun theEnglishWordsAreTheCodesText() {
        val samples = StepReasons.FIXED_TEXTS + listOf(
            StepReasons.off("Home Assistant"), StepReasons.noResult(30), StepReasons.chain(8), StepReasons.notOnWatch("Step goal"),
            StepReasons.noValue("Step goal"), StepReasons.keptBy("Step goal", "Evening"), StepReasons.notAValue("Step goal"),
            StepReasons.allowedValues("short, long"), StepReasons.allowedRange(1, 5), StepReasons.notATimeZone("Mars/Base"),
            StepReasons.unknownSetting("x"), StepReasons.oneOf("a, b"), StepReasons.range(1, 5),
        )
        samples.forEach { assertEquals(it, StepReasons.words(it, Words.English)) }
    }

    private fun why(text: String) = RecentWords.why(Outcome(OutcomeStatus.FAILED, why = text))

    @Test fun anIdInAPluginsTextStaysAsItIs() {
        val ha = "Home Assistant: Referenced entities scene.movie_night are missing or not currently available"
        assertEquals(ha, why(ha))
        assertEquals("Light duration: the write failed", why("light_duration: the write failed"))
    }

    @Test fun anExceptionNameIsNoReason() {
        assertEquals("an error in the app", why("IllegalStateException"))
    }
}
