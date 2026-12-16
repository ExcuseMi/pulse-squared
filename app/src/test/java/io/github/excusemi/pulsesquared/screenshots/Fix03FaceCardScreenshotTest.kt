package io.github.excusemi.pulsesquared.screenshots

import io.github.excusemi.pulsesquared.autoface.AutoFaceChoice
import io.github.excusemi.pulsesquared.autoface.Face
import io.github.excusemi.pulsesquared.conditions.Pick
import io.github.excusemi.pulsesquared.providers.ui.WhileListUi
import io.github.excusemi.pulsesquared.providers.ui.WhileRow
import io.github.excusemi.pulsesquared.routines.RoutineFixtures
import io.github.excusemi.pulsesquared.ui.device.AutoKind
import io.github.excusemi.pulsesquared.ui.device.AutoRow
import io.github.excusemi.pulsesquared.ui.device.AutoStatus
import io.github.excusemi.pulsesquared.ui.routines.RoutinesContent
import io.github.excusemi.pulsesquared.ui.routines.RoutinesUi
import androidx.compose.ui.test.onNodeWithTag
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * #3 (owner): under the routines a card said the face again ("Face: Steps, as nothing else applies") and opened Watch
 * settings. With the Watch face routine on the list the card is gone; a card that stays reads "Face now: Steps (no
 * other rule applies)". 360 dp, made-up data.
 */
@Config(qualifiers = "w360dp-h740dp-420dpi")
class Fix03FaceCardScreenshotTest : ScreenshotTest() {
    private val prefix = "after"
    private val face = RoutineFixtures.faceRoutine()
    private val steps = AutoRow(AutoKind.FACE, AutoStatus.Face(on = true, choice = AutoFaceChoice(Face("steps"), null, rule = -1)))

    private fun tab(name: String, withRoutine: Boolean) = snap(name, false) {
        RoutinesContent(RoutinesUi(model = "GBX-H5600", watchName = "CASIO GBX-H5600", changing = listOf(steps)),
            list = WhileListUi(whiles = if (withRoutine) listOf(WhileRow(face, met = false, now = Pick(face.cases.otherwise, -1, emptyList()))) else emptyList()))
    }

    @Test fun theRoutineRowIsTheOnlyLine() {
        tab("${prefix}_face_card_en_360", true)
        composeRule.onNodeWithTag("${io.github.excusemi.pulsesquared.ui.device.AUTOMATIC_ROW_TAG}-face").assertDoesNotExist()
    }
    @Test fun withoutTheRoutineTheCardStays() {
        tab("${prefix}_face_card_alone_en_360", false)
        composeRule.onNodeWithTag("${io.github.excusemi.pulsesquared.ui.device.AUTOMATIC_ROW_TAG}-face").assertExists()
    }
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun routineDutch() = tab("${prefix}_face_card_nl_360", true)
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun noRoutineDutch() = tab("${prefix}_face_card_alone_nl_360", false)
}
