package io.github.excusemi.pulsesquared.ui.sleep

import io.github.excusemi.pulsesquared.history.NightRow
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** The night's recovery detail: the charge cut toward zero, every tip code with a text, nothing without a valid value. */
class RecoveryModelTest {
    @Test fun theChargeIsCutTowardZeroToOneDecimalWithAPlusAboveZero() {
        assertEquals(3.4f, RecoveryModel.cut(3.47f), 1e-6f)
        assertEquals(-3.4f, RecoveryModel.cut(-3.47f), 1e-6f)
        assertEquals(0.1f, RecoveryModel.cut(0.1f), 1e-6f)
        assertEquals("+3.4", RecoveryModel.chargeText(3.4f, Locale.US))
        assertEquals("-3,4", RecoveryModel.chargeText(-3.4f, Locale.forLanguageTag("nl")))
        assertEquals("0.0", RecoveryModel.chargeText(0f, Locale.US))
        // Beyond the scale it stays on its end.
        assertEquals(-10f, RecoveryModel.of(NightRow("d", ansCharge = -14.2f))!!.charge!!, 0f)
    }

    @Test fun everyTipCodeHasAText() {
        (1..30).forEach { assertNotNull("energy $it", RecoveryModel.energyTip(it)) }
        (1..60).forEach { assertNotNull("exercise $it", RecoveryModel.exerciseTip(it)) }
        (1..62).forEach { assertNotNull("sleep $it", RecoveryModel.sleepTip(it)) }
        listOf(0, -2, 31, 126).forEach { assertNull(RecoveryModel.energyTip(it)) }
        listOf(0, 61, 126).forEach { assertNull(RecoveryModel.exerciseTip(it)) }
        listOf(0, 63, 126).forEach { assertNull(RecoveryModel.sleepTip(it)) }
    }

    @Test fun threeExerciseCodesShareAGroup() {
        assertEquals(RecoveryModel.exerciseTip(31), RecoveryModel.exerciseTip(33))
        assertEquals(RecoveryModel.exerciseTip(37), RecoveryModel.exerciseTip(43))
        assertEquals(RecoveryModel.exerciseTip(34), RecoveryModel.exerciseTip(40))
        assert(RecoveryModel.exerciseTip(33) != RecoveryModel.exerciseTip(34))
    }

    @Test fun aNightWithoutRecoveryValuesHasNoSection() {
        assertNull(RecoveryModel.of(NightRow("d")))
        // The heart rate and breathing alone are on the night card.
        assertNull(RecoveryModel.of(NightRow("d", hr = 54, breathing = 14f)))
        // Codes the watch marks "none" or out of range are not shown.
        assertNull(RecoveryModel.of(NightRow("d", rechargeStatus = 7, ansFeedback = 0, sleepFeedback = 6, tipSleep = 63, ansCharge = Float.NaN)))
    }

    @Test fun eachValidPartShows() {
        val r = RecoveryModel.of(NightRow("d", rechargeStatus = 5, hrv = 41, hrvBaseline = 38, tipExercise = 40))!!
        assertEquals(5, r.status)
        assertEquals(41, r.hrv)
        assertEquals(38, r.hrvUsual)
        assertEquals(40, r.tipExercise)
        assertNull(r.tipSleep)
        assertNull(r.charge)
    }

    /** The first nights after a reset were stored with a usual heart rate of 160 and no usual beat interval. */
    @Test fun theLeftoverOf160IsNoUsualHeartRate() {
        assertNull(RecoveryModel.of(NightRow("d", hr = 54, hrBaseline = 160)))
        assertNull(RecoveryModel.of(NightRow("d", hr = 54, hrv = 41, hrBaseline = 160))!!.heartUsual)
        assertEquals(160, RecoveryModel.of(NightRow("d", hr = 158, hrBaseline = 160, beatBaselineMs = 375))!!.heartUsual)
        assertEquals(53, RecoveryModel.of(NightRow("d", hr = 54, hrBaseline = 53))!!.heartUsual)
    }

    /** A breathing baseline of 0 is no baseline yet: not "usual 0.0 /min", and alone it makes no section. */
    @Test fun aBreathingBaselineOf0IsNone() {
        assertNull(RecoveryModel.of(NightRow("d", breathingBaseline = 0f)))
        assertEquals(14.5f, RecoveryModel.of(NightRow("d", breathingBaseline = 14.5f))!!.breathingUsual!!, 0f)
    }
}
