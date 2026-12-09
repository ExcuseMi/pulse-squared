package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.history.WorkoutRow
import io.github.excusemi.pulsesquared.history.WorkoutTestData
import io.github.excusemi.pulsesquared.ui.activities.ActivitiesContent
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutDetail
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutEvents
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutsPage
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutsUi
import java.time.ZoneOffset
import org.junit.Test
import org.robolectric.annotation.Config

/** Made-up workouts (six walks and a run): the effort bars on the list, the compare block of a walk and the records per sport. 360 dp. */
class WorkoutCompareScreenshotTest : ScreenshotTest() {
    private val day = 86_400_000L
    private fun walk(i: Int, sec: Int, km: Double, hr: Int, load: Int) = WorkoutRow(
        WorkoutTestData.START - i * day, 5, "Walking", totalSec = sec, distance = km, avgPace = (sec / km).toInt(), kcal = sec / 10L, hrAvg = hr, hrMax = hr + 25, cardioLoad = load)
    private val workouts = listOf(
        walk(0, 3300, 5.1, 104, 38), walk(1, 5640, 8.4, 112, 71), walk(3, 2400, 3.6, 98, 22),
        WorkoutRow(WorkoutTestData.START - 4 * day, 1, "Running", totalSec = 1900, distance = 5.3, avgPace = 358, kcal = 420, hrAvg = 152, hrMax = 176, cardioLoad = 64),
        walk(5, 4200, 6.6, 109, 52), walk(7, 3000, 4.4, 101, 30), walk(9, 3600, 5.4, 115, 47),
    )
    private fun ui(page: WorkoutsPage = WorkoutsPage.TAB, open: WorkoutRow? = null) = WorkoutsUi(workouts = workouts, zone = ZoneOffset.UTC,
        nowMs = WorkoutTestData.START + 3_600_000, page = page, selected = open?.let { WorkoutDetail(it, emptyList(), emptyList()) })

    private fun scroll(tag: String) = { runCatching { composeRule.onNodeWithTag(tag).performScrollTo() }; Unit }

    @Test @Config(qualifiers = "w360dp-h740dp-420dpi") fun listEn() = snap("compare_list_360", false) { ActivitiesContent(ui(WorkoutsPage.ALL), WorkoutEvents()) }
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun listNl() = snap("compare_list_nl_360", false) { ActivitiesContent(ui(WorkoutsPage.ALL), WorkoutEvents()) }

    @Test @Config(qualifiers = "w360dp-h740dp-420dpi") fun detailEn() =
        snap("compare_detail_360", false, before = scroll("workout-compare")) { ActivitiesContent(ui(open = workouts[4]), WorkoutEvents()) }
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun detailNl() =
        snap("compare_detail_nl_360", false, before = scroll("workout-compare")) { ActivitiesContent(ui(open = workouts[4]), WorkoutEvents()) }

    @Test @Config(qualifiers = "w360dp-h740dp-420dpi") fun tabEn() =
        snap("compare_tab_360", false, before = scroll("workout-records")) { ActivitiesContent(ui(), WorkoutEvents()) }
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun tabNl() =
        snap("compare_tab_nl_360", false, before = scroll("workout-records")) { ActivitiesContent(ui(), WorkoutEvents()) }

    @Test @Config(qualifiers = "w360dp-h740dp-420dpi") fun tabListEn() =
        snap("compare_tablist_360", false, before = scroll("workouts-all")) { ActivitiesContent(ui(), WorkoutEvents()) }
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun tabListNl() =
        snap("compare_tablist_nl_360", false, before = scroll("workouts-all")) { ActivitiesContent(ui(), WorkoutEvents()) }

    /** The overview: before, the records of all sports mixed; now the totals per sport only (records moved to the tab). */
    @Test @Config(qualifiers = "w360dp-h740dp-420dpi") fun overviewEn() = snap("compare_overview_360", false) { ActivitiesContent(ui(WorkoutsPage.OVERVIEW), WorkoutEvents()) }
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun overviewNl() = snap("compare_overview_nl_360", false) { ActivitiesContent(ui(WorkoutsPage.OVERVIEW), WorkoutEvents()) }
}
