package io.github.excusemi.pulsesquared.conditions

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.autoface.AutoFaceInput
import io.github.excusemi.pulsesquared.autoface.AutoFaceState
import io.github.excusemi.pulsesquared.autoface.Face
import io.github.excusemi.pulsesquared.autoface.FaceFacts
import io.github.excusemi.pulsesquared.autoface.FaceRules
import io.github.excusemi.pulsesquared.autoface.FaceRulesPlan
import io.github.excusemi.pulsesquared.autoface.Reason as FaceReason
import io.github.excusemi.pulsesquared.setupimport.SetupChange
import io.github.excusemi.pulsesquared.setupimport.SetupFormat
import io.github.excusemi.pulsesquared.setupimport.SetupRead
import io.github.excusemi.pulsesquared.setupimport.SetupState
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The heart rate condition's "Recent reading": Off as before, a lapse without readings, a fresh reading, the words. */
@RunWith(RobolectricTestRunner::class)
class HeartRateRecentTest {
    private val zone = ZoneId.of("Europe/Brussels")
    private fun at(h: Int, m: Int = 0) = ZonedDateTime.of(2026, 12, 7, h, m, 0, 0, zone).toInstant().toEpochMilli()
    private val marks = 120 to 105
    private fun snap(high: Boolean?, highAt: Long?, now: Long) =
        ConditionsSnapshot(LocalDateTime.now(), hrHigh = high, hrHighAt = highAt, nowMs = now)

    private var st = AutoFaceState(tick = at(12), hrMode = "always", wornAt = at(12), steps = 3000, hr = 80)
    private fun go(input: AutoFaceInput, recent: Int) = FaceFacts.step(st, input, zone, marks, recent).also { st = it }
    private fun hr(h: Int, m: Int, bpm: Long) = AutoFaceInput.Values(at(h, m), 3000, bpm)

    @Test fun offHoldsAsBefore() {
        val c = Condition.HeartRateHigh(120, 105)
        assertEquals(true, c.holds(snap(true, at(10), at(14))))
        assertEquals(true, c.holds(snap(true, null, at(14))))
        assertEquals(false, c.holds(snap(false, at(14), at(14))))
        assertNull(c.holds(snap(null, null, at(14))))
        // The kept state never lapses with Off: high an hour after the last reading.
        go(hr(12, 1, 130), 0)
        assertTrue(go(AutoFaceInput.Tick(at(13, 1)), 0).hrHighNow)
        assertFalse(go(hr(13, 2, 100), 0).hrHighNow)
        // Off still needs a crossing: a steady high after sleep does not start it.
        st = st.copy(asleep = true)
        go(hr(13, 3, 130), 0)
        st = st.copy(asleep = false)
        assertFalse(go(hr(13, 4, 131), 0).hrHighNow)
    }

    @Test fun theConditionLapsesOnItsOwnWindow() {
        val c = Condition.HeartRateHigh(120, 105, recentMin = 10)
        assertEquals(true, c.holds(snap(true, at(12), at(12, 9))))
        assertEquals(false, c.holds(snap(true, at(12), at(12, 10))))
        assertEquals(false, c.holds(snap(true, null, at(12, 10))))
        assertEquals(false, c.holds(snap(false, at(12), at(12, 1))))
        assertNull(c.holds(snap(null, null, at(12))))
        // "Not when" turns it round as any condition.
        assertEquals(true, c.copy(mode = Mode.NOT_WHEN).met(snap(true, at(12), at(12, 30))))
    }

    @Test fun lapsesAfterTheWindowWithoutAReading() {
        go(hr(12, 1, 130), 10)
        assertTrue(st.hrHighNow)
        assertEquals(at(12, 1), st.hrHighAt)
        val before = st
        assertTrue(go(AutoFaceInput.Tick(at(12, 10)), 10).hrHighNow)
        go(AutoFaceInput.Tick(at(12, 11)), 10)
        assertFalse(st.hrHighNow)
        assertEquals("heart rate high true to false (reading 10 min old)", FaceFacts.changes(before, st))
        // A reading in between that is not over the mark does not start it again.
        assertFalse(go(hr(12, 12, 115), 10).hrHighNow)
    }

    @Test fun aFreshHighReadingStartsTheWindowAgain() {
        go(hr(12, 1, 130), 10)
        go(AutoFaceInput.Tick(at(12, 15)), 10)
        assertFalse(st.hrHighNow)
        // The same value again, but a new reading: high again, from it.
        go(hr(12, 16, 130), 10)
        assertTrue(st.hrHighNow)
        assertEquals(at(12, 16), st.hrHighAt)
        assertTrue(go(AutoFaceInput.Tick(at(12, 25)), 10).hrHighNow)
        // Still high: each reading over the mark moves the window on.
        go(hr(12, 24, 135), 10)
        assertTrue(go(AutoFaceInput.Tick(at(12, 33)), 10).hrHighNow)
    }

    @Test fun hysteresisInsideTheWindow() {
        go(hr(12, 1, 130), 10)
        // Under the high mark, over the low one: it holds, and the reading keeps it.
        go(hr(12, 8, 110), 10)
        assertTrue(st.hrHighNow)
        assertEquals(at(12, 8), st.hrHighAt)
        assertTrue(go(AutoFaceInput.Tick(at(12, 17)), 10).hrHighNow)
        // Under the low mark: over, as before.
        assertFalse(go(hr(12, 18, 100), 10).hrHighNow)
        // Back to 110 is not over 120: stays off.
        assertFalse(go(hr(12, 19, 110), 10).hrHighNow)
    }

    @Test fun theSharedWindowIsOffWhenOneConditionHasItOff() {
        fun rules(vararg c: Condition.HeartRateHigh) = ValueRules(c.map { ValueRule(Face.CUSTOM_STEPS, Rule(listOf(it))) }, Face.CUSTOM_STEPS)
        assertEquals(0, FaceRules.hrRecentMin(rules()))
        assertEquals(15, FaceRules.hrRecentMin(rules(Condition.HeartRateHigh(recentMin = 10), Condition.HeartRateHigh(recentMin = 15))))
        assertEquals(0, FaceRules.hrRecentMin(rules(Condition.HeartRateHigh(recentMin = 10), Condition.HeartRateHigh())))
    }

    @Test fun theFaceSwitchesBackAtTheLapse() {
        val hrFace = Face(Face.TIME_ONLY)
        val rules = ValueRules(listOf(ValueRule(hrFace, Rule(listOf(Condition.HeartRateHigh(120, 105, recentMin = 10), Condition.Asleep(Mode.NOT_WHEN))))), Face.CUSTOM_STEPS)
        val base = ConditionsSnapshot(LocalDateTime.now())
        fun step(input: AutoFaceInput) = FaceRulesPlan.step(rules, st, input, zone, base, false).also { st = it.state }
        step(AutoFaceInput.Tick(at(12)))
        assertEquals(hrFace, step(hr(12, 1, 130)).show)
        assertNull(step(AutoFaceInput.Tick(at(12, 10))).show)
        val back = step(AutoFaceInput.Tick(at(12, 11)))
        assertEquals(Face.CUSTOM_STEPS, back.show)
        assertEquals(FaceReason.HR_OLD, back.reason)
        // Off: the same minutes change nothing.
        st = AutoFaceState(tick = at(12), hrMode = "always", wornAt = at(12), steps = 3000, hr = 80)
        val off = ValueRules(listOf(ValueRule(hrFace, Rule(listOf(Condition.HeartRateHigh(120, 105))))), Face.CUSTOM_STEPS)
        fun stepOff(input: AutoFaceInput) = FaceRulesPlan.step(off, st, input, zone, base, false).also { st = it.state }
        stepOff(AutoFaceInput.Tick(at(12)))
        assertEquals(hrFace, stepOff(hr(12, 1, 130)).show)
        assertNull(stepOff(AutoFaceInput.Tick(at(13, 11))).show)
        assertEquals(FaceReason.HR_BACK, stepOff(hr(13, 12, 100)).reason)
    }

    @Test fun theLogNamesIt() {
        assertEquals("on: heart rate over 120 (until under 105, within 10 min)",
            Reason(ReasonKind.MET, listOf(Condition.HeartRateHigh(120, 105, recentMin = 10))).logText(true))
        assertEquals("on: heart rate over 120 (until under 105)", Reason(ReasonKind.MET, listOf(Condition.HeartRateHigh(120, 105))).logText(true))
    }

    @Test fun keptAndOldData() {
        val r = Rule(listOf(Condition.HeartRateHigh(130, 110, recentMin = 15), Condition.Asleep(Mode.NOT_WHEN)))
        assertEquals(r, RuleCodec.decode(RuleCodec.encode(r)))
        // Off is kept as before: no field, the same text as a rule of before.
        val off = Rule(listOf(Condition.HeartRateHigh(130, 110)))
        assertFalse("recent" in RuleCodec.encode(off))
        assertEquals(off, RuleCodec.decode("""{"base":true,"conditions":[{"kind":"HEART_RATE_HIGH","mode":"ONLY_WHEN","high":130,"back":110}]}"""))
        // A kept face state of before reads with no reading time.
        val gson = com.google.gson.Gson()
        assertEquals(0L, gson.fromJson("""{"hrHighNow":true}""", AutoFaceState::class.java).hrHighAt)
    }

    @Test fun importReadsTheWindow() {
        fun cond(extra: String): Condition {
            val body = """"watch_settings":[{"name":"Face","settings":["watch_face"],"cases":[{"only_when":[{"type":"heart_rate_high","high":130$extra}],"values":{"watch_face":"custom"}}]}]"""
            val plan = (SetupFormat.read("""{"pulse_squared_import":2,$body}""", SetupState(watch = "w1")) as SetupRead.Ok).plan
            return (plan.changes.single() as SetupChange.WatchSettings).routine.cases.rules.single().rule.conditions.single()
        }
        assertEquals(Condition.HeartRateHigh(130, 115, recentMin = 10), cond(""","recent_min":10"""))
        assertEquals(Condition.HeartRateHigh(130, 115), cond(""))
    }

    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Test fun englishWords() {
        assertEquals("Heart rate over 120 until back under 105 bpm, reading max. 10 min old", context.getString(R.string.rules_s_hr_high_recent, 120, 105, "10 min"))
        assertEquals(listOf("Reading at most this old", "Stops holding when the last reading is older than this", "no recent heart rate reading"),
            listOf(R.string.rules_t_hr_recent, R.string.rules_t_hr_recent_sub, R.string.autoface_reason_hr_old).map(context::getString))
    }

    @Test @Config(qualifiers = "nl") fun dutchWords() {
        assertEquals("Hartslag boven 120 tot weer onder 105 bpm, meting max. 10 min oud", context.getString(R.string.rules_s_hr_high_recent, 120, 105, context.getString(R.string.when_v_minutes, 10)))
        assertEquals(listOf("Meting hooguit zo oud", "Houdt op als de laatste meting ouder is dan dit", "geen recente hartslagmeting"),
            listOf(R.string.rules_t_hr_recent, R.string.rules_t_hr_recent_sub, R.string.autoface_reason_hr_old).map(context::getString))
    }
}
