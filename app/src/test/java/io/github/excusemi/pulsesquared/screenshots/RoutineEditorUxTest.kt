package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.conditions.Condition
import io.github.excusemi.pulsesquared.conditions.ConditionKind
import io.github.excusemi.pulsesquared.conditions.ConditionPicker
import io.github.excusemi.pulsesquared.conditions.ConditionSheet
import io.github.excusemi.pulsesquared.conditions.DAYS_ONE_TAG
import io.github.excusemi.pulsesquared.conditions.Mode
import io.github.excusemi.pulsesquared.conditions.PICK_TAG
import io.github.excusemi.pulsesquared.conditions.Rule
import io.github.excusemi.pulsesquared.conditions.SEARCH_TAG
import io.github.excusemi.pulsesquared.conditions.ValueRule
import io.github.excusemi.pulsesquared.conditions.ValueRules
import io.github.excusemi.pulsesquared.conditions.WhenChoice
import io.github.excusemi.pulsesquared.conditions.WhenFeature
import io.github.excusemi.pulsesquared.conditions.WhenPicker
import io.github.excusemi.pulsesquared.conditions.WhenUi
import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.Companion as B
import io.github.excusemi.pulsesquared.routine.model.Call
import io.github.excusemi.pulsesquared.routine.model.ConditionCall
import io.github.excusemi.pulsesquared.routine.model.Routine
import io.github.excusemi.pulsesquared.routine.model.RoutineHealth
import io.github.excusemi.pulsesquared.routines.WhileRoutine
import io.github.excusemi.pulsesquared.ui.design.PickItem
import io.github.excusemi.pulsesquared.ui.design.Picker
import io.github.excusemi.pulsesquared.ui.routine.DAY_SUFFIX
import io.github.excusemi.pulsesquared.ui.routine.DayNightWords
import io.github.excusemi.pulsesquared.ui.routine.NOT_SUFFIX
import io.github.excusemi.pulsesquared.ui.routine.ROUTINE_ADD_CONDITION_TAG
import io.github.excusemi.pulsesquared.ui.routine.ROUTINE_CONDITION_REMOVE_TAG
import io.github.excusemi.pulsesquared.ui.routine.ROUTINE_CONDITION_TAG
import io.github.excusemi.pulsesquared.ui.routine.RoutineFixtures
import io.github.excusemi.pulsesquared.ui.routine.RoutinePageContent
import io.github.excusemi.pulsesquared.ui.routine.RoutinePageUi
import io.github.excusemi.pulsesquared.ui.routine.RoutineSay
import io.github.excusemi.pulsesquared.ui.routine.TRIGGER_PICKER_TAGS
import io.github.excusemi.pulsesquared.ui.routine.TriggerPicker
import io.github.excusemi.pulsesquared.ui.routine.conditionItems
import io.github.excusemi.pulsesquared.ui.routine.offeredConditions
import io.github.excusemi.pulsesquared.ui.routine.pickedCondition
import io.github.excusemi.pulsesquared.ui.routine.triggerItems
import io.github.excusemi.pulsesquared.ui.routines.WHILE_ADD_CASE_TAG
import io.github.excusemi.pulsesquared.ui.routines.WHILE_DELETE_TAG
import io.github.excusemi.pulsesquared.ui.routines.WHILE_RULE_REMOVE_TAG
import io.github.excusemi.pulsesquared.ui.routines.WhileRoutineContent
import io.github.excusemi.pulsesquared.ui.routines.WhileRoutineUi
import io.github.excusemi.pulsesquared.ui.routines.whileCaseTag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The routine editors' usability fixes: yes/no conditions as two picks that store the right "not" in both editors (a
 * used one hidden with its other way), search by everyday words, groups open, the empty-search line, a While rule
 * without a condition, deleting a rule or a routine asks first, a condition's cross and its two ways on the row.
 */
class RoutineEditorUxTest : ScreenshotTest() {
    private val f = RoutineFixtures
    private val ui = WhenUi(WhenFeature.ROUTINE, WhenChoice(on = true), connected = true)
    private val res get() = RuntimeEnvironment.getApplication().resources

    private fun dn() = DayNightWords(str(R.string.when_s_not_dark), str(R.string.when_s_dark), str(R.string.when_l_day), str(R.string.when_l_night), "")

    /** The event picker's items, as the page builds them. */
    private fun eventItems(r: Routine = f.calendar.copy(conditions = emptyList())): List<PickItem> =
        offeredConditions(f.catalog.conditions(), r).flatMap { conditionItems(it, RoutineSay(res), dn()) }

    private fun eventFinds(q: String, vararg ids: String) {
        val found = Picker.search(eventItems(), q).map { it.id }
        ids.forEach { assertTrue("$q finds $it: $found", it in found) }
    }

    // --- Two picks, both editors

    @Test fun whilePicksMakeBothWays() {
        WhenPicker.TWO_PICKS.forEach { k ->
            listOf(Mode.ONLY_WHEN, Mode.NOT_WHEN).forEach { m ->
                val e = WhenPicker.entries(ui.feature, emptyList(), Rule(emptyList())).first { it.id == WhenPicker.modeId(k, m) }
                assertEquals("$k $m", m, WhenPicker.make(e, emptyList(), WhenFeature.ROUTINE)?.mode)
                // A plain rule too: the pick decides, not the feature's start.
                assertEquals("$k $m plain", m, WhenPicker.make(e, emptyList(), WhenFeature.AUTO_LIGHT)?.mode)
            }
        }
    }

    @Test @Config(qualifiers = "+nl") fun whileAwakePickStoresNotAsleep() {
        var got: Condition? = null
        composeRule.setContent { ConditionPicker(ui, Rule(emptyList())) { got = it } }
        composeRule.onNodeWithText("Je slaapt niet en rust niet").assertExists()
        composeRule.onNodeWithTag(PICK_TAG + WhenPicker.modeId(ConditionKind.ASLEEP, Mode.NOT_WHEN)).performScrollTo().performClick()
        assertEquals(Condition.Asleep(Mode.NOT_WHEN), got)
    }

    @Test fun whileWorkdayPickStoresNotFreeDay() {
        var got: Condition? = null
        composeRule.setContent { ConditionPicker(ui, Rule(emptyList())) { got = it } }
        composeRule.onNodeWithTag(PICK_TAG + WhenPicker.modeId(ConditionKind.FREE_DAY, Mode.NOT_WHEN)).performScrollTo().performClick()
        assertEquals(Condition.FreeDay(Mode.NOT_WHEN), got)
    }

    @Test fun whileDrivingPickStoresDriving() {
        var got: Condition? = null
        composeRule.setContent { ConditionPicker(ui, Rule(emptyList())) { got = it } }
        composeRule.onNodeWithTag(PICK_TAG + WhenPicker.modeId(ConditionKind.DRIVING, Mode.ONLY_WHEN)).performScrollTo().performClick()
        assertEquals(Condition.Driving(Mode.ONLY_WHEN), got)
    }

    @Test fun whileUsedConditionHidesBothWays() {
        composeRule.setContent { ConditionPicker(ui, Rule(listOf(Condition.Dnd(Mode.NOT_WHEN)))) }
        composeRule.onNodeWithTag(PICK_TAG + WhenPicker.modeId(ConditionKind.DND, Mode.ONLY_WHEN)).assertDoesNotExist()
        composeRule.onNodeWithTag(PICK_TAG + WhenPicker.modeId(ConditionKind.DND, Mode.NOT_WHEN)).assertDoesNotExist()
        composeRule.onNodeWithTag(PICK_TAG + WhenPicker.modeId(ConditionKind.ASLEEP, Mode.NOT_WHEN)).assertExists()
    }

    @Test fun eventPicksAreTwoAndTheIdSaysTheNot() {
        val ids = eventItems().map { it.id }
        listOf(B.FREE_DAY, B.ASLEEP, B.DRIVING, B.DND).forEach { k ->
            assertTrue(k, k in ids && k + NOT_SUFFIX in ids)
            assertEquals(k to false, pickedCondition(k))
            assertEquals(k to true, pickedCondition(k + NOT_SUFFIX))
        }
        assertEquals(B.DARK to true, pickedCondition(B.DARK + DAY_SUFFIX))
    }

    @Test fun eventUsedConditionHidesBothWaysButPlacesStay() {
        val r = f.calendar.copy(conditions = listOf(ConditionCall(Call(B.ASLEEP), not = true), ConditionCall(Call(B.DARK)), ConditionCall(Call(B.AT))))
        val ids = eventItems(r).map { it.id }
        assertFalse(B.ASLEEP in ids || B.ASLEEP + NOT_SUFFIX in ids)
        assertFalse("dark used: no by day, no at night", B.DARK in ids || B.DARK + DAY_SUFFIX in ids)
        assertTrue("another place may be added", B.AT in ids)
    }

    private var routine by mutableStateOf(f.calendar)

    private fun page(start: Routine) {
        routine = start
        composeRule.setContent {
            val env = f.env()
            RoutinePageContent(RoutinePageUi(routine, RoutineHealth.of(routine, env.catalog, env.refs)), env, onChange = { routine = it })
        }
    }

    private fun addEventCondition(id: String) {
        composeRule.onNodeWithTag(ROUTINE_ADD_CONDITION_TAG).performScrollTo().performClick()
        // On its name: under it may stand an explanation.
        composeRule.onNodeWithTag("routine-conditions-pick:$id").performScrollTo().performTouchInput { click(androidx.compose.ui.geometry.Offset(centerX, 40f)) }
        composeRule.waitForIdle()
    }

    @Test @Config(qualifiers = "+nl") fun eventAwakePickStoresNotAsleep() {
        page(f.calendar.copy(conditions = emptyList()))
        addEventCondition(B.ASLEEP + NOT_SUFFIX)
        assertEquals(listOf(ConditionCall(Call(B.ASLEEP), not = true)), routine.conditions)
    }

    @Test fun eventAsleepPickStoresAsleep() {
        page(f.calendar.copy(conditions = emptyList()))
        addEventCondition(B.ASLEEP)
        assertEquals(listOf(ConditionCall(Call(B.ASLEEP), not = false)), routine.conditions)
    }

    @Test fun eventWorkdayPickStoresNotFreeDay() {
        page(f.calendar.copy(conditions = emptyList()))
        addEventCondition(B.FREE_DAY + NOT_SUFFIX)
        assertEquals(listOf(ConditionCall(Call(B.FREE_DAY), not = true)), routine.conditions)
    }

    /** The by-day pick of dark: kept as dark with its "not". */
    @Test fun eventByDayPickStoresNotDark() {
        page(f.calendar.copy(conditions = emptyList()))
        addEventCondition(B.DARK + DAY_SUFFIX)
        assertEquals(listOf(ConditionCall(Call(B.DARK), not = true)), routine.conditions)
    }

    /** A condition's cross removes it at once; a tap on its words offers its two ways. */
    @Test @Config(qualifiers = "+nl") fun eventRowTurnsAroundAndRemoves() {
        page(f.calendar.copy(conditions = listOf(ConditionCall(Call(B.DRIVING)), ConditionCall(Call(B.DND)))))
        composeRule.onNodeWithTag(ROUTINE_CONDITION_TAG + "0").performClick()
        composeRule.onNodeWithText("Je rijdt niet").performClick()
        composeRule.waitForIdle()
        assertEquals(true, routine.conditions[0].not)
        composeRule.onNodeWithTag(ROUTINE_CONDITION_REMOVE_TAG + "1").performClick()
        assertEquals(listOf(B.DRIVING), routine.conditions.map { it.call.key })
    }

    // --- Search

    @Test @Config(qualifiers = "+nl") fun eventSearchFindsEverydayWordsDutch() {
        eventFinds("weekend", B.DAYS_C)
        eventFinds("werkdag", B.DAYS_C, B.FREE_DAY + NOT_SUFFIX)
        eventFinds("auto", B.DRIVING)
        eventFinds("slapen", B.ASLEEP)
        eventFinds("wakker", B.ASLEEP + NOT_SUFFIX)
        eventFinds("thuis", B.AT)
    }

    @Test fun eventSearchFindsEverydayWordsEnglish() {
        eventFinds("weekend", B.DAYS_C)
        eventFinds("weekday", B.DAYS_C)
        eventFinds("car", B.DRIVING)
        eventFinds("sleeping", B.ASLEEP)
        eventFinds("home", B.AT)
    }

    /** Filler words match only where they are said: "niet" is not every pick. */
    @Test @Config(qualifiers = "+nl") fun fillerWordsDoNotMatchEverything() {
        val all = eventItems()
        assertTrue(Picker.search(all, "niet").size < all.size / 2)
        assertTrue("an apostrophe alone finds nothing", Picker.search(all, "'").isEmpty())
    }

    private fun whileFinds(words: List<Pair<String, String>>) {
        composeRule.setContent { ConditionPicker(ui, Rule(emptyList())) }
        words.forEach { (q, id) ->
            composeRule.onNodeWithTag(SEARCH_TAG).performTextClearance()
            composeRule.onNodeWithTag(SEARCH_TAG).performTextInput(q)
            composeRule.waitForIdle()
            composeRule.onNodeWithTag(PICK_TAG + id).assertExists()
        }
    }

    @Test @Config(qualifiers = "+nl") fun whileSearchFindsEverydayWordsDutch() = whileFinds(listOf(
        "weekend" to WhenPicker.kindId(ConditionKind.DAYS),
        "werkdag" to WhenPicker.modeId(ConditionKind.FREE_DAY, Mode.NOT_WHEN),
        "werkdag" to WhenPicker.kindId(ConditionKind.DAYS),
        "auto" to WhenPicker.modeId(ConditionKind.DRIVING, Mode.ONLY_WHEN),
        "slapen" to WhenPicker.modeId(ConditionKind.ASLEEP, Mode.ONLY_WHEN),
        "wakker" to WhenPicker.modeId(ConditionKind.ASLEEP, Mode.NOT_WHEN),
        "thuis" to "place",
        "werk" to "place",
    ))

    @Test fun whileSearchFindsEverydayWordsEnglish() = whileFinds(listOf(
        "weekend" to WhenPicker.kindId(ConditionKind.DAYS),
        "weekday" to WhenPicker.kindId(ConditionKind.DAYS),
        "car" to WhenPicker.modeId(ConditionKind.DRIVING, Mode.ONLY_WHEN),
        "sleeping" to WhenPicker.modeId(ConditionKind.ASLEEP, Mode.ONLY_WHEN),
        "home" to "place",
    ))

    @Test @Config(qualifiers = "+nl") fun emptySearchSaysWhatToDo() {
        page(f.calendar.copy(conditions = emptyList()))
        composeRule.onNodeWithTag(ROUTINE_ADD_CONDITION_TAG).performScrollTo().performClick()
        composeRule.onNodeWithTag("routine-conditions-search").performTextInput("xyzzy")
        composeRule.onNodeWithText("Niets gevonden. Probeer een ander woord of wis de zoekterm.").assertExists()
    }

    @Test @Config(qualifiers = "+nl") fun whileEmptySearchSaysWhatToDo() {
        composeRule.setContent { ConditionPicker(ui, Rule(emptyList()), initialQuery = "'") }
        composeRule.onNodeWithText("Niets gevonden. Probeer een ander woord of wis de zoekterm.").assertExists()
    }

    // --- Groups start open

    @Test fun eventPickerGroupsStartOpen() {
        page(f.calendar.copy(conditions = emptyList()))
        composeRule.onNodeWithTag(ROUTINE_ADD_CONDITION_TAG).performScrollTo().performClick()
        f.catalog.conditions().forEach { c -> composeRule.onNodeWithTag("routine-conditions-pick:" + c.key).assertExists() }
    }

    @Test fun whilePickerGroupsStartOpen() {
        composeRule.setContent { ConditionPicker(ui, Rule(emptyList())) }
        WhenPicker.entries(ui.feature, emptyList(), Rule(emptyList())).forEach { e -> composeRule.onNodeWithTag(PICK_TAG + e.id).assertExists() }
    }

    @Test fun triggerPickerGroupsStartOpenWatchButtonFirst() {
        val say = RoutineSay(res)
        val items = triggerItems(f.env, say)
        assertEquals("the watch button first", B.BUTTON, items.first().id)
        assertTrue(items.first().subtitle.orEmpty(), "PHONE FINDER" in items.first().subtitle.orEmpty())
        val groups = items.map { it.group }.distinct()
        assertEquals("then notifications and calls", listOf(B.BUTTON, B.NOTIFICATION, B.CALL), items.take(3).map { it.id })
        assertEquals("the first ones, the watch, then a time of day", listOf(io.github.excusemi.pulsesquared.ui.routine.FIRST_GROUP, "watch",
            io.github.excusemi.pulsesquared.ui.routine.TIME_GROUP), groups.take(3))
        for (q in listOf("call", "phone", "ring", "bellen", "oproep", "Anruf"))
            assertTrue(q, io.github.excusemi.pulsesquared.ui.design.Picker.search(items, q).any { it.id == B.CALL })
        // The other groups keep the order of the Routines page.
        val rest = groups.drop(3)
        assertEquals(rest.sortedBy { io.github.excusemi.pulsesquared.routine.model.Group.of(it).ordinal }, rest)
        composeRule.setContent { TriggerPicker(items, {}) }
        items.forEach { composeRule.onNodeWithTag(TRIGGER_PICKER_TAGS.pick + it.id).assertExists() }
    }

    @Test @Config(qualifiers = "+nl") fun triggerLinesStartWithAls() {
        assertTrue(triggerItems(f.env, RoutineSay(res)).all { it.subtitle.orEmpty().startsWith("Als ") })
    }

    // --- While: a rule without a condition, deleting asks first

    private val two = WhileRoutine("w1", "Licht", listOf("auto_light"), ValueRules(listOf(
        ValueRule(mapOf("auto_light" to "off"), Rule(listOf(Condition.Asleep()))),
    ), mapOf("auto_light" to "on")), on = true)
    private var whileR by mutableStateOf(two)

    @Test @Config(qualifiers = "+nl") fun newWhileRuleSaysItDoesNothingYet() {
        composeRule.setContent { WhileRoutineContent(WhileRoutineUi(whileR), onChange = { whileR = it }) }
        composeRule.onNodeWithTag(WHILE_ADD_CASE_TAG).performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Nog geen voorwaarde: deze regel doet nog niets").assertExists()
        composeRule.onNodeWithText(str(R.string.when_none)).assertDoesNotExist()
    }

    @Test @Config(qualifiers = "+nl") fun removingARuleAsksFirst() {
        composeRule.setContent { WhileRoutineContent(WhileRoutineUi(whileR), onChange = { whileR = it }) }
        composeRule.onNodeWithTag(whileCaseTag(0)).performClick()
        composeRule.onNodeWithTag(WHILE_RULE_REMOVE_TAG).performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals("not yet", 1, whileR.cases.rules.size)
        composeRule.onNodeWithText("Deze regel verwijderen?").assertExists()
        composeRule.onNodeWithText(str(R.string.rp_remove)).performClick()
        composeRule.waitForIdle()
        assertEquals(0, whileR.cases.rules.size)
    }

    @Test @Config(qualifiers = "+nl") fun deletingAWhileRoutineAsksFirst() {
        var deleted = false
        composeRule.setContent { WhileRoutineContent(WhileRoutineUi(whileR), onDelete = { deleted = true }) }
        composeRule.onNodeWithTag(WHILE_DELETE_TAG).performScrollTo().performClick()
        composeRule.waitForIdle()
        assertFalse(deleted)
        composeRule.onNodeWithText(str(R.string.rp_delete_ask)).assertExists()
        composeRule.onNodeWithText(str(R.string.rp_remove)).performClick()
        assertTrue(deleted)
    }

    @Test @Config(qualifiers = "+nl") fun theLastDayIsKeptAndSaidSo() {
        var set: Condition? = null
        composeRule.setContent { ConditionSheet(ui, Condition.Days(setOf(java.time.DayOfWeek.MONDAY)), onSet = { set = it }) }
        composeRule.onNodeWithTag(DAYS_ONE_TAG).assertDoesNotExist()
        composeRule.onNodeWithText("ma").performClick()
        composeRule.onNodeWithTag(DAYS_ONE_TAG).assertExists()
        composeRule.onNodeWithText("Kies minstens één dag").assertExists()
        assertEquals(null, set)
    }

    // --- Review round

    /** The two-way picks read as their rows do, in the one voice of both editors (je). */
    @Test @Config(qualifiers = "+nl") fun eventTwoWayPicksReadAsTheirRows() {
        val items = eventItems().associateBy { it.id }
        assertEquals("Je slaapt of rust", items.getValue(B.ASLEEP).title)
        assertEquals("Je slaapt niet en rust niet", items.getValue(B.ASLEEP + NOT_SUFFIX).title)
        assertEquals("Je rijdt niet", items.getValue(B.DRIVING + NOT_SUFFIX).title)
        assertEquals("De uren van de slaapmeting (pagina Slaap)", items.getValue(B.NIGHT).subtitle)
        assertTrue("the While name finds it too", Picker.search(eventItems(), "wakker").any { it.id == B.ASLEEP + NOT_SUFFIX })
    }

    /** A condition with a value may come again ("between 9 and 17", "not between 12 and 13"); a yes/no one not. */
    @Test fun aConditionWithAValueIsOfferedAgain() {
        val r = f.calendar.copy(conditions = listOf(ConditionCall(Call(B.WINDOW)), ConditionCall(Call(B.DAYS_C)), ConditionCall(Call(B.AFTER_WAKING)), ConditionCall(Call(B.HOLIDAY))))
        val ids = eventItems(r).map { it.id }
        assertTrue(B.WINDOW in ids && B.DAYS_C in ids && B.AFTER_WAKING in ids)
        assertFalse(B.HOLIDAY in ids)
    }

    /** The App log keeps the conditions' English names as they were, whatever the editor calls them. */
    @Test fun logNamesStayAsTheyWere() {
        assertEquals("Dark", B.LOG_NAMES[B.DARK])
        assertEquals("Between times", B.LOG_NAMES[B.WINDOW])
        assertEquals("Away", B.LOG_NAMES[B.AWAY])
        assertEquals("At a place", B.LOG_NAMES[B.AT])
        assertEquals("Day off", B.LOG_NAMES[B.FREE_DAY])
        assertEquals("Asleep", B.LOG_NAMES[B.ASLEEP])
        assertEquals("every app condition has one", f.builtin.conditions().map { it.key }.toSet(), B.LOG_NAMES.keys)
    }

    /** A row that is not dark has a quiet button to its other way: the same two ways as its words. */
    @Test @Config(qualifiers = "+nl") fun theTurnButtonOffersTheOtherWay() {
        page(f.calendar.copy(conditions = listOf(ConditionCall(Call(B.HOLIDAY)), ConditionCall(Call(B.DARK)))))
        composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.routine.ROUTINE_CONDITION_TURN_TAG + "1").assertDoesNotExist()
        composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.routine.ROUTINE_CONDITION_TURN_TAG + "0").performClick()
        composeRule.onNodeWithText("Je bent niet op vakantie").performClick()
        composeRule.waitForIdle()
        assertEquals(true, routine.conditions[0].not)
    }

    /** Another start says what it would drop: the forward step does not fit a calendar start. */
    @Test @Config(qualifiers = "+nl") fun anotherStartSaysWhatItDrops() {
        page(f.phone.copy(otherwise = io.github.excusemi.pulsesquared.routine.model.Otherwise.Skip))
        composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.routine.ROUTINE_WHEN_MORE_TAG).performClick()
        composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.routine.ROUTINE_CHANGE_LINE_TAG).assertExists()
        composeRule.onNodeWithText(str(R.string.rp_change_otherwise), substring = true).assertExists()
        composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.routine.ROUTINE_CHANGE_DROPS_TAG + B.CAL_EVENT, useUnmergedTree = true).assertExists()
    }

    /** Keeping settings a certain way comes after the starts, and while searching only when it matches. */
    @Test @Config(qualifiers = "+nl") fun theOtherKindComesAfterTheStarts() {
        composeRule.setContent {
            io.github.excusemi.pulsesquared.ui.routine.NewRoutineSheet(f.env, RoutineSay(res), {}, {}, {}, {})
        }
        val tags = io.github.excusemi.pulsesquared.ui.routine.TRIGGER_PICKER_TAGS
        val last = composeRule.onNodeWithTag(tags.pick + B.TIME_AT).fetchSemanticsNode().positionInRoot.y
        val kind = composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.routine.NEW_WHILE_TAG).fetchSemanticsNode().positionInRoot.y
        assertTrue("after the first start", kind > last)
        composeRule.onNodeWithTag(tags.search).performTextInput("regen")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.routine.NEW_WHILE_TAG).assertDoesNotExist()
        composeRule.onNodeWithTag(tags.search).performTextClearance()
        composeRule.onNodeWithTag(tags.search).performTextInput("instellingen")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.routine.NEW_WHILE_TAG).assertExists()
    }

    private fun between(from: String, to: String) = f.calendar.copy(conditions = listOf(ConditionCall(Call(B.WINDOW,
        mapOf(B.FROM to io.github.excusemi.pulsesquared.routine.model.Arg.Scalar(from), B.TO to io.github.excusemi.pulsesquared.routine.model.Arg.Scalar(to))))))

    /** Between times with the same start and end: refused with the While editor's words, the old time stays. */
    @Test fun theSameStartAndEndIsRefusedAndSaid() {
        page(between("08:00", "09:00"))
        val same = str(R.string.when_t_same)
        composeRule.onNodeWithText(same).assertDoesNotExist()
        val to = io.github.excusemi.pulsesquared.ui.routine.ArgPath(io.github.excusemi.pulsesquared.routine.model.Part.Condition(0), B.TO)
        composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.routine.routineChipTag(to)).performScrollTo().performClick()
        pickHour("8")
        assertEquals(between("08:00", "09:00").conditions, routine.conditions)
        composeRule.onNodeWithText(same).assertExists()
        com.github.takahirom.roborazzi.captureScreenRoboImage("build/outputs/roborazzi/say_routine_same_times_light.png")
        composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.routine.routineChipTag(to)).performScrollTo().performClick()
        pickHour("10")
        assertEquals(between("08:00", "10:00").conditions, routine.conditions)
        composeRule.onNodeWithText(same).assertDoesNotExist()
    }

    /** One kept with the same times already says it too. */
    @Test fun aKeptOneWithTheSameTimesSaysIt() {
        page(between("08:00", "08:00"))
        composeRule.onNodeWithText(str(R.string.when_t_same)).assertExists()
    }

    private fun pickHour(h: String) {
        composeRule.onNode(androidx.compose.ui.test.hasContentDescription("$h o'clock") or androidx.compose.ui.test.hasContentDescription("$h hours"))
            .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        composeRule.onNodeWithText(str(R.string.ok)).performClick()
        composeRule.waitForIdle()
    }
}
