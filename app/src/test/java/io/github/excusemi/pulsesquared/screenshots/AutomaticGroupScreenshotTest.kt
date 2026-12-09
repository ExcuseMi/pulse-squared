package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.autoface.AutoFaceChoice
import io.github.excusemi.pulsesquared.autoface.Face
import io.github.excusemi.pulsesquared.autoface.Reason as FaceReason
import io.github.excusemi.pulsesquared.conditions.Condition
import io.github.excusemi.pulsesquared.conditions.Mode
import io.github.excusemi.pulsesquared.conditions.Reason
import io.github.excusemi.pulsesquared.conditions.ReasonKind
import io.github.excusemi.pulsesquared.hrsensor.HrSensor
import io.github.excusemi.pulsesquared.ui.device.AUTOMATIC_GROUP_TAG
import io.github.excusemi.pulsesquared.ui.device.AutoKind
import io.github.excusemi.pulsesquared.ui.device.AutoRow
import io.github.excusemi.pulsesquared.ui.device.AutoStatus
import io.github.excusemi.pulsesquared.ui.device.DeviceContent
import io.github.excusemi.pulsesquared.ui.device.DeviceLinks
import io.github.excusemi.pulsesquared.ui.device.DeviceUi
import org.junit.Test
import org.robolectric.annotation.Config

/** The Watch tab's Automatic group: the face asleep, heart rate by day, the step reminder off on a free day, the hourly signal on. */
class AutomaticGroupScreenshotTest : ScreenshotTest() {
    private val rows = listOf(
        AutoRow(AutoKind.FACE, AutoStatus.Face(true, AutoFaceChoice(Face(Face.TIME_ONLY), FaceReason.ASLEEP))),
        AutoRow(AutoKind.HEART_RATE, AutoStatus.Heart(HrSensor.Mode.AUTO, "activities", HrSensor.Why.DAY)),
        AutoRow(AutoKind.STEP_REMINDER, AutoStatus.Rule(true, false, false, Reason(ReasonKind.NOT_MET, listOf(Condition.FreeDay(Mode.NOT_WHEN))))),
        AutoRow(AutoKind.HOURLY_SIGNAL, AutoStatus.Rule(true, true, true, Reason(ReasonKind.MET, listOf(Condition.Asleep(Mode.NOT_WHEN))))),
    )
    private val ui = DeviceUi("CASIO GBX-H5600", 83, true, model = "GBX-H5600", automatic = rows)
    private val toGroup = { composeRule.onNodeWithTag("${io.github.excusemi.pulsesquared.ui.device.AUTOMATIC_ROW_TAG}-hourly_signal").performScrollTo(); Unit }

    // The rows are under the routines on the Routines tab now.
    @Test fun light() = snap("device_automatic", false, before = toGroup) { io.github.excusemi.pulsesquared.ui.routines.RoutinesContent(io.github.excusemi.pulsesquared.ui.routines.RoutinesUi(changing = rows)) }
    @Test fun dark() = snap("device_automatic", true, before = toGroup) { io.github.excusemi.pulsesquared.ui.routines.RoutinesContent(io.github.excusemi.pulsesquared.ui.routines.RoutinesUi(changing = rows)) }
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun dutch() = snap("device_automatic_nl", false, before = toGroup) { io.github.excusemi.pulsesquared.ui.routines.RoutinesContent(io.github.excusemi.pulsesquared.ui.routines.RoutinesUi(changing = rows)) }
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun dutchDark() = snap("device_automatic_nl", true, before = toGroup) { io.github.excusemi.pulsesquared.ui.routines.RoutinesContent(io.github.excusemi.pulsesquared.ui.routines.RoutinesUi(changing = rows)) }
}
