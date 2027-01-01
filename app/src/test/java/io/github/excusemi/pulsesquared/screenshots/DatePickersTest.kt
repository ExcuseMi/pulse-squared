package io.github.excusemi.pulsesquared.screenshots

import android.app.DatePickerDialog
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.conditions.Condition
import io.github.excusemi.pulsesquared.conditions.ConditionSheet
import io.github.excusemi.pulsesquared.conditions.WhenChoice
import io.github.excusemi.pulsesquared.conditions.WhenFeature
import io.github.excusemi.pulsesquared.conditions.WhenUi
import io.github.excusemi.pulsesquared.i18n.AppLocale
import io.github.excusemi.pulsesquared.notifications.Holiday
import io.github.excusemi.pulsesquared.notifications.WeekendWindow
import io.github.excusemi.pulsesquared.plugin.api.InputType
import io.github.excusemi.pulsesquared.plugin.api.PluginLocale
import io.github.excusemi.pulsesquared.plugin.api.UiBlock
import io.github.excusemi.pulsesquared.theme.AppTheme
import io.github.excusemi.pulsesquared.ui.alarms.AlarmsContent
import io.github.excusemi.pulsesquared.ui.alarms.AlarmsEvents
import io.github.excusemi.pulsesquared.ui.alarms.AlarmsUi
import io.github.excusemi.pulsesquared.ui.design.MondayWeek
import io.github.excusemi.pulsesquared.ui.design.RowText
import io.github.excusemi.pulsesquared.ui.design.SettingDateRow
import io.github.excusemi.pulsesquared.ui.design.SwDateRangeDialog
import io.github.excusemi.pulsesquared.ui.design.dialogContext
import io.github.excusemi.pulsesquared.ui.settings.HolidayCardContent
import io.github.excusemi.pulsesquared.ui.settings.WeekendCard
import io.github.excusemi.pulsesquared.wakeup.WakeAlarm
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.TextStyle
import java.util.Calendar
import java.util.Locale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/** Every calendar and row of days runs Monday to Sunday, also in a region whose week starts on Sunday (the tests' own: the US). */
class DatePickersTest : ScreenshotTest() {
    private val day = LocalDate.of(2026, 12, 9)

    @Before fun aSundayRegion() { AppLocale.current = PluginLocale.DEFAULT.copy(firstDayOfWeek = DayOfWeek.SUNDAY) }
    @After fun reset() { AppLocale.current = PluginLocale.DEFAULT }

    private fun SemanticsNodeInteraction.place() = fetchSemanticsNode().positionInRoot.let { it.y * 10_000 + it.x }

    /** The seven days as shown, sorted by where they are: row by row, left to right. */
    private fun assertMondayFirst(nodes: Map<DayOfWeek, SemanticsNodeInteraction>) =
        assertEquals(DayOfWeek.entries, nodes.mapValues { it.value.place() }.entries.sortedBy { it.value }.map { it.key })

    private fun shortDays(l: Locale = Locale.US) = DayOfWeek.entries.associateWith { composeRule.onNodeWithText(it.getDisplayName(TextStyle.SHORT, l)) }

    private fun shoot(name: String, dialog: Boolean = true) {
        (if (dialog) composeRule.onNode(isDialog()) else composeRule.onRoot()).captureRoboImage("build/outputs/roborazzi/$name.png")
    }

    // ---- The range of a chart ----

    private var picked: Pair<LocalDate, LocalDate>? = null
    private fun range(name: String, dark: Boolean, locale: Locale) {
        composeRule.setContent { ThemedFrame(dark) { SwDateRangeDialog(day, day.plusDays(6), {}, "ok") { a, b -> picked = a to b } } }
        shoot(name + if (dark) "_dark" else "_light")
        assertMondayFirst(DayOfWeek.entries.associateWith { composeRule.onAllNodesWithContentDescription(it.getDisplayName(TextStyle.FULL, locale)).onFirst() })
        composeRule.onNodeWithTag("ok").performClick()
        assertEquals(day to day.plusDays(6), picked)
    }

    @Test @Config(qualifiers = "+en-rUS") fun rangeEnglishLight() = range("week_range_en", false, Locale.US)
    @Test @Config(qualifiers = "+en-rUS") fun rangeEnglishDark() = range("week_range_en", true, Locale.US)
    @Test @Config(qualifiers = "+nl-rNL") fun rangeDutchLight() = range("week_range_nl", false, Locale.forLanguageTag("nl-NL"))
    @Test @Config(qualifiers = "+nl-rNL") fun rangeDutchDark() = range("week_range_nl", true, Locale.forLanguageTag("nl-NL"))
    /** Dutch words, a week that starts on Sunday by the region. */
    @Test @Config(qualifiers = "+nl-rUS") fun rangeDutchInASundayRegion() = range("week_range_nl_us", false, Locale.forLanguageTag("nl-US"))

    @Test @Config(qualifiers = "+en-rUS") fun typedDatesKeepTheRegionsOrderAndTheDays() {
        composeRule.setContent { ThemedFrame(false) { SwDateRangeDialog(day, day.plusDays(6), {}, "ok") { a, b -> picked = a to b } } }
        val toTyping = composeRule.onAllNodesWithContentDescription("input", substring = true, ignoreCase = true).onFirst()
        toTyping.performClick()
        composeRule.onNodeWithText("12/09/2026", substring = true).assertExists()
        shoot("week_range_typed_en_light")
        composeRule.onNodeWithTag("ok").performClick()
        assertEquals(day to day.plusDays(6), picked)
    }

    @Test fun theCalendarsLocaleStartsOnMonday() {
        val jdk = MondayWeek.locale(Locale.US)
        assertEquals(DayOfWeek.MONDAY, java.time.temporal.WeekFields.of(jdk).firstDayOfWeek)
        assertEquals("en" to "US", jdk.language to jdk.country)
        assertEquals("as it is", Locale.GERMANY, MondayWeek.locale(Locale.GERMANY))
        // An Android that looks at the region alone: the language stays, the region gives way.
        val byRegion = { l: Locale -> if (l.country in setOf("US", "")) DayOfWeek.SUNDAY else if (l.country == "EG") DayOfWeek.SATURDAY else DayOfWeek.MONDAY }
        for (tag in listOf("en-US", "nl-US", "en", "ar-EG", "ca-ES-valencia-u-fw-sun")) {
            val l = MondayWeek.locale(Locale.forLanguageTag(tag), byRegion)
            assertEquals(tag, DayOfWeek.MONDAY, byRegion(l))
            assertEquals(tag, Locale.forLanguageTag(tag).language, l.language)
        }
    }

    // ---- Android's own calendar ----

    private fun assertDialogStartsOnMonday(name: String? = null) {
        composeRule.waitForIdle()
        val d = ShadowDialog.getLatestDialog() as DatePickerDialog
        assertEquals(Calendar.MONDAY, d.datePicker.firstDayOfWeek)
        // Not on Compose's own window: drawn by hand.
        if (name != null && System.getProperty("roborazzi.test.record") == "true") d.window!!.decorView.let { v ->
            val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
            v.draw(Canvas(b).apply { drawColor(Color.GRAY) })
            File("build/outputs/roborazzi/$name.png").also { it.parentFile?.mkdirs() }.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        d.dismiss()
    }

    private fun holiday(name: String, dark: Boolean) {
        composeRule.setContent {
            // The app's own theme, as on a phone: Android's dialog takes its colours from it.
            val themed = android.view.ContextThemeWrapper(androidx.compose.ui.platform.LocalContext.current, R.style.Theme_NavigationBarMedium)
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalContext provides themed) {
                ThemedFrame(dark) { HolidayCardContent(Holiday(day, day.plusDays(6)), day) {} }
            }
        }
        composeRule.onNodeWithTag("holiday-first").performClick()
        assertDialogStartsOnMonday(name + if (dark) "_dark" else "_light")
    }

    @Test @Config(qualifiers = "+en-rUS") fun holidayEnglishLight() = holiday("week_date_en", false)
    @Test @Config(qualifiers = "+en-rUS-night") fun holidayEnglishDark() = holiday("week_date_en", true)
    @Test @Config(qualifiers = "+nl-rNL") fun holidayDutchLight() = holiday("week_date_nl", false)
    @Test @Config(qualifiers = "+nl-rNL-night") fun holidayDutchDark() = holiday("week_date_nl", true)

    /** The app's theme choice wins from the phone's. */
    @Test fun androidsDialogsFollowTheThemeOfTheApp() {
        val c = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val light = true
        val dark = false
        fun isLight(c: android.content.Context) = dialogContext(c).obtainStyledAttributes(intArrayOf(android.R.attr.isLightTheme)).run { getBoolean(0, false).also { recycle() } }
        fun phone(night: Int) = c.createConfigurationContext(android.content.res.Configuration(c.resources.configuration).apply { uiMode = night })
        val phoneLight = phone(android.content.res.Configuration.UI_MODE_NIGHT_NO)
        val phoneDark = phone(android.content.res.Configuration.UI_MODE_NIGHT_YES)
        try {
            for ((choice, want) in listOf(AppTheme.Choice.AUTO to (light to dark), AppTheme.Choice.LIGHT to (light to light), AppTheme.Choice.DARK to (dark to dark))) {
                AppTheme.set(c, choice)
                assertEquals("$choice", want, isLight(phoneLight) to isLight(phoneDark))
            }
        } finally { AppTheme.set(c, AppTheme.Choice.AUTO) }
    }

    @Test fun theSettingsDate() {
        composeRule.setContent { ThemedFrame(false) { SettingDateRow(RowText("Date"), day) {} } }
        composeRule.onNodeWithText("Date").performClick()
        assertDialogStartsOnMonday()
    }

    @Test fun aPluginsDate() {
        composeRule.setContent { ThemedFrame(false) { io.github.excusemi.pulsesquared.ui.plugins.PluginBlocks(listOf(UiBlock.Input("d", "Date", InputType.DATE, day.toString())), onEvent = {}) } }
        composeRule.onNodeWithTag("plugin-input:d").performClick()
        assertDialogStartsOnMonday()
    }

    private val alarm = WakeAlarm("wake-1", "Work", time = LocalTime.of(7, 0), days = setOf(DayOfWeek.SUNDAY, DayOfWeek.MONDAY))

    @Test fun aOneOffDay() {
        composeRule.setContent { ThemedFrame(false) { io.github.excusemi.pulsesquared.ui.alarms.OneOffList(AlarmsUi(listOf(alarm), today = day), {}) } }
        composeRule.onNodeWithText(str(R.string.wakeup_once_add)).performClick()
        assertDialogStartsOnMonday()
    }

    // ---- Rows of days ----

    private fun conditionDays(name: String, dark: Boolean, l: Locale) {
        val ui = WhenUi(WhenFeature.ROUTINE, WhenChoice(on = true), connected = true)
        composeRule.setContent { ThemedFrame(dark) { ConditionSheet(ui, Condition.Days(setOf(DayOfWeek.MONDAY))) } }
        assertMondayFirst(shortDays(l))
        shoot(name + if (dark) "_dark" else "_light", dialog = false)
    }

    @Test @Config(qualifiers = "+en-rUS") fun conditionDaysEnglishLight() = conditionDays("week_days_en", false, Locale.US)
    @Test @Config(qualifiers = "+en-rUS") fun conditionDaysEnglishDark() = conditionDays("week_days_en", true, Locale.US)
    @Test @Config(qualifiers = "+nl-rNL") fun conditionDaysDutchLight() = conditionDays("week_days_nl", false, Locale.forLanguageTag("nl"))
    @Test @Config(qualifiers = "+nl-rNL") fun conditionDaysDutchDark() = conditionDays("week_days_nl", true, Locale.forLanguageTag("nl"))

    @Test fun theWakeUpAlarmsDays() {
        composeRule.setContent { ThemedFrame(false) { AlarmsContent(AlarmsUi(listOf(alarm), today = day), AlarmsEvents(), editing = alarm) } }
        assertMondayFirst(shortDays())
        assertTrue("the words too", composeRule.onAllNodesWithText("Mon, Sun", substring = true).fetchSemanticsNodes().isNotEmpty())
    }

    @Test fun theWeekendsDays() {
        composeRule.setContent { ThemedFrame(false) { WeekendCard(WeekendWindow(), true) {} } }
        composeRule.onNodeWithTag("weekend").performClick()
        composeRule.onNodeWithText(str(R.string.settings2_pn_weekend_start_day)).performClick()
        val inDialog = DayOfWeek.entries.associateWith { d ->
            composeRule.onAllNodes(androidx.compose.ui.test.hasText(d.getDisplayName(TextStyle.SHORT, Locale.US)) and androidx.compose.ui.test.hasAnyAncestor(isDialog())).onFirst()
        }
        assertMondayFirst(inDialog)
    }

    @Test fun aRoutinesDays() {
        val f = io.github.excusemi.pulsesquared.ui.routine.RoutineFixtures
        val b = io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines
        val spec = f.catalog.trigger(b.TIME_AT)!!.param(b.DAYS)!!
        composeRule.setContent { io.github.excusemi.pulsesquared.ui.routine.ParamPicker(spec, null, b.TIME_AT, f.env(), emptyList(), {}, {}) }
        val labels = (spec.type as io.github.excusemi.pulsesquared.routine.model.ParamType.Enum).options.map { it.label }
        assertMondayFirst(DayOfWeek.entries.associateWith { composeRule.onNodeWithText(labels[it.ordinal]) })
    }

    // ---- No other way ----

    /** A picker made elsewhere takes the first day of its locale: only ui/design/DatePickers.kt makes one. */
    @Test fun onlyTheSharedPickersMakeACalendar() {
        val raw = Regex("""\b(DatePickerDialog|DateRangePicker|DatePicker|CalendarView|rememberDatePickerState|rememberDateRangePickerState)\s*\(|<(DatePicker|CalendarView)\b|type=["']date["']""")
        val roots = listOf(File("src"), File("../plugins"), File("../plugins-js"))
        val found = roots.flatMap { r ->
            r.walkTopDown().onEnter { it.name !in setOf("build", "test", "node_modules") && !it.name.startsWith("test") }
                .filter { it.isFile && it.extension in setOf("kt", "java", "xml", "js", "html") && it.name != "DatePickers.kt" }
                // The hub's own CalendarView is the plugins' list of calendars, no grid of days.
                .filter { f -> f.readText().replace(Regex("""data class CalendarView|CalendarView\("""), "").let(raw::containsMatchIn) }.toList()
        }
        assertEquals("Use datePickerDialog or SwDateRangeDialog", emptyList<File>(), found)
        assertTrue(File("src/main/java/io/github/excusemi/pulsesquared/ui/design/DatePickers.kt").readText().let(raw::containsMatchIn))
    }
}
