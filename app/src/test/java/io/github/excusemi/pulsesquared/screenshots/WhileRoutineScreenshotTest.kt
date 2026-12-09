package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.autolight.AutoLightControls
import io.github.excusemi.pulsesquared.catalog.Capabilities
import io.github.excusemi.pulsesquared.catalog.TestCaps
import io.github.excusemi.pulsesquared.catalog.SaverState
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsPluginPreview
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsPluginView
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsRuntimePlugin
import io.github.excusemi.pulsesquared.plugin.jsruntime.ManifestParser
import io.github.excusemi.pulsesquared.plugin.jsruntime.ManifestResult
import io.github.excusemi.pulsesquared.plugin.jsruntime.PluginFiles
import io.github.excusemi.pulsesquared.plugin.jsruntime.SettingOwner
import io.github.excusemi.pulsesquared.plugin.jsruntime.StoredPlugin
import io.github.excusemi.pulsesquared.ui.catalog.CategoryContent
import io.github.excusemi.pulsesquared.ui.catalog.CategoryUi
import io.github.excusemi.pulsesquared.conditions.Condition
import io.github.excusemi.pulsesquared.conditions.Pick
import io.github.excusemi.pulsesquared.conditions.Rule
import io.github.excusemi.pulsesquared.conditions.ValueRule
import io.github.excusemi.pulsesquared.conditions.ValueRules
import io.github.excusemi.pulsesquared.providers.ui.BindingRow
import io.github.excusemi.pulsesquared.providers.ui.RoutineListHost
import io.github.excusemi.pulsesquared.providers.ui.BindingsUi
import io.github.excusemi.pulsesquared.providers.ui.WhileRow
import io.github.excusemi.pulsesquared.routines.LightRoutine
import io.github.excusemi.pulsesquared.routines.SettingChoices
import io.github.excusemi.pulsesquared.routines.SettingValue
import io.github.excusemi.pulsesquared.routines.WhileRoutine
import io.github.excusemi.pulsesquared.routines.WhileState
import io.github.excusemi.pulsesquared.ui.catalog.LocalSetBy
import io.github.excusemi.pulsesquared.ui.routines.RoutineSectionUi
import io.github.excusemi.pulsesquared.ui.routines.RoutineSubject
import io.github.excusemi.pulsesquared.routines.FaceRoutine
import io.github.excusemi.pulsesquared.autoface.AutoFaceSettings
import io.github.excusemi.pulsesquared.autoface.FaceRules
import io.github.excusemi.pulsesquared.ui.routines.SettingsPickerContent
import io.github.excusemi.pulsesquared.ui.routines.WhileRoutineContent
import io.github.excusemi.pulsesquared.ui.routines.WhileRoutineUi
import io.github.excusemi.pulsesquared.ui.routines.whileCaseTag
import androidx.compose.runtime.CompositionLocalProvider
import org.junit.After
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * While routines: the routine "Watch light" (made from auto light), the settings picker, the list of routines with
 * its line, and Watch settings > Light with "By routine Watch light" (or the light's New routine page).
 */
class WhileRoutineScreenshotTest : ScreenshotTest() {
    private val caps = TestCaps.H5600_PLAIN
    private val values = mapOf("auto_light" to true, "light_duration" to "long", "length_unit" to "km")
    private val watch = CategoryUi(SettingsCatalog.WATCH, SaverState(shown = values, confirmed = values), caps, connected = true, read = true)
    private val controls = AutoLightControls.of(caps)!!
    private val asleep = Rule(listOf(Condition.Asleep()))
    private val dark = Rule(listOf(Condition.Dark(offsetMin = 15)))
    private val light = WhileRoutine(WhileRoutine.LIGHT, "Watch light", LightRoutine.sets(controls), ValueRules(listOf(
        ValueRule(mapOf("auto_light" to "off", "light_duration" to "short"), asleep),
        ValueRule(mapOf("auto_light" to "on", "light_duration" to "long"), dark),
    ), mapOf("auto_light" to "off", "light_duration" to SettingValue.LEAVE)), on = true)
    private val choices = SettingChoices.of(caps)
    private val page = WhileRoutineUi(light, "w1", now = Pick(light.cases.rules[1].value, 1, listOf(Condition.Dark(offsetMin = 15))),
        last = WhileState(1, light.cases.rules[1].value, System.currentTimeMillis() - 3_600_000, "Light on, long (dark)",
            said = io.github.excusemi.pulsesquared.routines.WhileSaid(light.cases.rules[1].value, light.cases.rules[1].rule.conditions)), choices = choices)
    private val button = WhileRoutine("w2", "Hourly signal", listOf("hourly_signal"), ValueRules(listOf(ValueRule(mapOf("hourly_signal" to "off"), asleep)), mapOf("hourly_signal" to "on")))

    private val routinePage = @androidx.compose.runtime.Composable { WhileRoutineContent(page) }
    /** Cases named by their conditions (a long one shortened, one that never wins, one without a condition yet) or by the person. */
    private val more = light.copy(cases = light.cases.copy(rules = listOf(light.cases.rules[0], light.cases.rules[1].copy(name = "Evening walk")) + listOf(
        ValueRule(mapOf("auto_light" to "on", "light_duration" to "short"), Rule(listOf(Condition.Driving(), Condition.TimeWindow(22 * 60, 6 * 60), Condition.FreeDay()))),
        ValueRule(mapOf("auto_light" to "off", "light_duration" to "long"), asleep),
        ValueRule(mapOf("auto_light" to "on", "light_duration" to "long"), Rule(emptyList())),
    )))
    private val morePage = @androidx.compose.runtime.Composable { WhileRoutineContent(page.copy(routine = more)) }
    private val picker = @androidx.compose.runtime.Composable {
        SettingsPickerContent(choices, listOf("auto_light", "light_duration"), mapOf("length_unit" to "Units"), {}, {})
    }
    private val list = @androidx.compose.runtime.Composable {
        RoutineListHost(BindingsUi(null, listOf(BindingRow("b1", "Arrived home", listOf("Set watch settings"))),
            whiles = listOf(WhileRow(light, met = true), WhileRow(button))))
    }
    private val settings = @androidx.compose.runtime.Composable {
        CompositionLocalProvider(LocalSetBy provides light.sets.associateWith { io.github.excusemi.pulsesquared.ui.catalog.SetBy(light.name, light.id) }) {
            WithRoutineButtons(mapOf(RoutineSubject.LIGHT to light)) { CategoryContent(watch) }
        }
    }
    private val noRoutine = @androidx.compose.runtime.Composable {
        WithRoutineButtons { CategoryContent(watch) }
    }
    private val templates = @androidx.compose.runtime.Composable { io.github.excusemi.pulsesquared.ui.routines.NewRoutineContent(io.github.excusemi.pulsesquared.ui.routines.SuggestionsUi(
        RoutineSubject.LIGHT.suggestions.map { io.github.excusemi.pulsesquared.suggestions.SuggestionRow(it, emptyList()) }), only = LightRoutine.sets(controls)) }

    private val faceRoutine = io.github.excusemi.pulsesquared.routines.RoutineFixtures.faceRoutine()
    private val facePage = @androidx.compose.runtime.Composable {
        WhileRoutineContent(WhileRoutineUi(faceRoutine, "w1", now = Pick(faceRoutine.cases.rules[3].value, 3, listOf(Condition.Asleep())), choices = choices, tellsWorn = false))
    }
    private val faceTemplates = @androidx.compose.runtime.Composable { io.github.excusemi.pulsesquared.ui.routines.NewRoutineContent(io.github.excusemi.pulsesquared.ui.routines.SuggestionsUi(
        RoutineSubject.FACE.suggestions.map { io.github.excusemi.pulsesquared.suggestions.SuggestionRow(it, emptyList()) }), only = FaceRoutine.SETS) }
    private val faceRow = @androidx.compose.runtime.Composable {
        androidx.compose.foundation.layout.Column {
            io.github.excusemi.pulsesquared.autoface.FaceRoutineExtras(emptyList())
        }
    }
    private val changing = @androidx.compose.runtime.Composable {
        RoutineListHost(BindingsUi(whiles = listOf(WhileRow(light, met = true, now = Pick(light.cases.rules[0].value, 0, listOf(Condition.Dark()))))))
    }

    @Test fun faceLight() = snap("while_face", false, content = facePage)
    @Test fun faceDark() = snap("while_face", true, content = facePage)
    @Test @Config(qualifiers = "+nl") fun faceDutch() = snap("while_face_nl", false, content = facePage)
    @Test fun faceTemplatesLight() = snap("while_face_templates", false, content = faceTemplates)
    @Test fun faceTemplatesDark() = snap("while_face_templates", true, content = faceTemplates)
    @Test @Config(qualifiers = "+nl") fun faceTemplatesDutch() = snap("while_face_templates_nl", false, content = faceTemplates)
    @Test fun faceRowLight() = snap("while_face_row", false, content = faceRow)
    @Test fun faceRowDark() = snap("while_face_row", true, content = faceRow)
    @Test fun changingLight() = snap("while_changing", false, content = changing)
    @Test fun changingDark() = snap("while_changing", true, content = changing)
    // Routines the app named in English show in Dutch: Horlogelicht, Uursignaal, Horlogegeluid.
    private val changingStored = @androidx.compose.runtime.Composable {
        val sound = WhileRoutine("sound", "Watch sound", listOf("hourly_signal"), ValueRules(emptyList(), mapOf("hourly_signal" to "on")), on = true)
        RoutineListHost(BindingsUi(whiles = listOf(WhileRow(light, met = true), WhileRow(button), WhileRow(sound))))
    }
    @Test @org.robolectric.annotation.Config(qualifiers = "+nl") fun changingDutch() = snap("while_changing_nl", false, before = {
        composeRule.onNodeWithText("Horlogelicht").assertExists(); composeRule.onNodeWithText("Horlogegeluid").assertExists(); composeRule.onNodeWithText("Watch light").assertDoesNotExist(); Unit
    }, content = changingStored)
    @Test fun routineLight() = snap("while_routine", false, content = routinePage)
    @Test fun routineDark() = snap("while_routine", true, content = routinePage)
    @Test @Config(qualifiers = "+nl") fun routineDutch() = snap("while_routine_nl", false, content = routinePage)
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun routineDutchNarrow() = snap("while_routine_nl_360", false, content = routinePage)
    @Test fun routineMoreLight() = snap("while_routine_more", false, content = morePage)
    /** Case titles that fit on two lines name each condition ("Binnen 1 u na het wakker worden, je slaapt", "Je slaapt, nacht"). */
    private val titles = light.copy(cases = light.cases.copy(rules = listOf(
        ValueRule(mapOf("auto_light" to "off", "light_duration" to "short"), Rule(listOf(Condition.AfterWaking(60), Condition.Asleep()))),
        ValueRule(mapOf("auto_light" to "off", "light_duration" to "short"), Rule(listOf(Condition.Asleep(), Condition.Dark()))),
        ValueRule(mapOf("auto_light" to "on", "light_duration" to "long"), Rule(listOf(Condition.Dark(io.github.excusemi.pulsesquared.conditions.Mode.NOT_WHEN), Condition.Driving()))),
        ValueRule(mapOf("auto_light" to "on", "light_duration" to "short"), Rule(listOf(Condition.Driving(), Condition.TimeWindow(22 * 60, 6 * 60), Condition.FreeDay()))),
        ValueRule(mapOf("auto_light" to "on", "light_duration" to "long"), Rule(listOf(Condition.AfterWaking(60), Condition.NightRead()))),
    )))
    /** Landscape on a phone (about 2250 px wide): every title names all its conditions. */
    @Test @Config(qualifiers = "nl-w800dp-h360dp-450dpi") fun caseTitlesDutchLandscape() = snap("while_case_titles_nl_land", false, before = {
        composeRule.onNodeWithTag(whileCaseTag(4)).performScrollTo()
        composeRule.onNodeWithText("Binnen 1 u na het wakker worden, nacht gelezen").assertExists(); Unit
    }, content = titlesPage)
    private val titlesPage = @androidx.compose.runtime.Composable { WhileRoutineContent(page.copy(routine = titles, now = null, last = null)) }
    @Test @Config(qualifiers = "+nl") fun caseTitlesDutch() = snap("while_case_titles_nl", false, content = titlesPage)
    /** On a 360 dp phone the first no longer fits on two lines: "en nog 1". */
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun caseTitlesDutchNarrow() = snap("while_case_titles_nl_360", false, content = titlesPage)
    @Test fun caseTitlesLight() = snap("while_case_titles", false, content = titlesPage)
    @Test @Config(qualifiers = "+nl") fun pickerDutch() = snap("while_picker_nl", false, content = picker)
    @Test fun pickerLight() = snap("while_picker", false, content = picker)
    @Test fun pickerDark() = snap("while_picker", true, content = picker)
    /** A routine that exists: each tick is kept at once, no button. */
    @Test fun pickerLiveLight() = snap("while_picker_live", false) {
        SettingsPickerContent(choices, listOf("auto_light", "light_duration"), mapOf("length_unit" to "Units"), {}, null)
    }
    @Test fun listLight() = snap("while_list", false, content = list)
    @Test fun listDark() = snap("while_list", true, content = list)
    @Test @Config(qualifiers = "+nl") fun listDutch() = snap("while_list_nl", false, content = list)
    @Test fun settingsLight() = snap("while_light_settings", false, content = settings)
    @Test fun settingsDark() = snap("while_light_settings", true, content = settings)
    @Test fun noRoutineLight() = snap("while_light_none", false, content = noRoutine)
    @Test fun noRoutineDark() = snap("while_light_none", true, content = noRoutine)
    @Test @Config(qualifiers = "+nl") fun settingsDutch() = snap("while_light_settings_nl", false, content = settings)
    @Test fun templatesLight() = snap("while_light_templates", false, content = templates)
    @Test fun templatesDark() = snap("while_light_templates", true, content = templates)

    @Test fun thePageSaysTheCasesAndOtherwise() {
        composeRule.setContent { routinePage() }
        composeRule.onNodeWithTag(whileCaseTag(0)).assertExists()
        composeRule.onNodeWithTag(whileCaseTag(1)).assertExists()
        composeRule.onNodeWithText(str(R.string.wr_rule_add)).assertExists()
        composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.routines.WHILE_OTHERWISE_TAG).assertExists()
    }

    @Test fun casesAreNamedByTheirConditions() {
        composeRule.setContent { morePage() }
        composeRule.onAllNodesWithText("Asleep").assertCountEquals(2)
        composeRule.onNodeWithText("Evening walk").assertExists()
        // Fits on two lines of the title: each condition is named.
        composeRule.onNodeWithText("Driving, ", substring = true).assertExists()
        composeRule.onNodeWithText(str(R.string.wr_no_condition)).assertExists()
        composeRule.onNodeWithText(str(R.string.wr_hint_never, "Asleep", "Asleep")).assertExists()
    }

    /** A rule opens with its conditions and its values together, Another setting and Remove this rule. */
    @Test fun aRuleOpensWithItsConditionsAndValues() {
        composeRule.setContent { morePage() }
        composeRule.onNodeWithText("Evening walk").performClick()
        composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.routines.WHILE_RULE_PAGE_TAG).assertExists()
        composeRule.onNodeWithText(str(R.string.wr_rule_when).uppercase()).assertExists()
        composeRule.onNodeWithText(str(R.string.wr_rule_then).uppercase()).assertExists()
        composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.routines.WHILE_RULE_MORE_TAG).assertExists()
        composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.routines.WHILE_RULE_REMOVE_TAG).assertExists()
    }

    /** The rule page over the routine: when and then together. */
    @Test fun rulePageLight() {
        composeRule.setContent { io.github.excusemi.pulsesquared.theme.PulseSquaredTheme { androidx.compose.material3.Surface { routinePage() } } }
        composeRule.onNodeWithTag(whileCaseTag(1)).performClick()
        composeRule.waitForIdle()
        val locale = System.getProperty("shots.locale").orEmpty()
        com.github.takahirom.roborazzi.captureScreenRoboImage("build/outputs/roborazzi/while_rule_page_light${if (locale.isEmpty()) "" else "_$locale"}.png")
    }

    /** Otherwise opens with its values only: no conditions, nothing to remove. */
    @Test fun otherwiseOpensWithItsValuesOnly() {
        composeRule.setContent { routinePage() }
        composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.routines.WHILE_OTHERWISE_TAG).performScrollTo().performClick()
        composeRule.onNodeWithText(str(R.string.wr_rule_when).uppercase()).assertDoesNotExist()
        composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.routines.WHILE_RULE_REMOVE_TAG).assertDoesNotExist()
    }

    /** A drop moves a rule to its new place; the rest keep their order. */
    @Test fun aDropMovesTheRule() {
        org.junit.Assert.assertEquals(listOf("b", "c", "a"), io.github.excusemi.pulsesquared.ui.routines.Reorder.moved(listOf("a", "b", "c"), 0, 2))
        org.junit.Assert.assertEquals(listOf("c", "a", "b"), io.github.excusemi.pulsesquared.ui.routines.Reorder.moved(listOf("a", "b", "c"), 2, 0))
        org.junit.Assert.assertEquals(listOf("a", "b"), io.github.excusemi.pulsesquared.ui.routines.Reorder.moved(listOf("a", "b"), 0, 5))
    }

    @Test fun theSettingsPageSaysWhoSetsTheLight() {
        composeRule.setContent { settings() }
        // The two settings it keeps say who sets them, show their value and do not fight it; no separate routine card.
        composeRule.onAllNodesWithText(str(R.string.wr_set_by, "Watch light"), substring = true).assertCountEquals(2)
        composeRule.onAllNodesWithText("Watch light").assertCountEquals(0)
        composeRule.onAllNodesWithText(str(R.string.wr_let_routine)).assertCountEquals(0)
    }

    /** A JS plugin that may set the light shows the same warning on its page while the feature owns the light. */
    @Test fun aPluginThatSetsTheLightSaysTheClashOnItsPage() {
        val manifest = """
            id: night_light
            name: Night light
            version: 0.1.0
            spi: ${io.github.excusemi.pulsesquared.plugin.api.PluginApi.VERSION}
            permissions:
              actions: [watch.setSetting:auto_light]
        """.trimIndent()
        val m = (ManifestParser.parse(manifest) as ManifestResult.Ok).manifest
        val view = JsPluginView(StoredPlugin("night_light", PluginFiles(mapOf("manifest.yaml" to manifest, "index.js" to "")), on = true, approved = m.permissions.toSet()), m, "On", "")
        JsRuntimePlugin.settingOwner = SettingOwner { keys -> if ("auto_light" in keys) "Two things set the light: turn one off" else null }
        composeRule.setContent { JsPluginPreview(view) }
        composeRule.onNodeWithTag("js-setting-clash").assertExists()
        composeRule.onNodeWithText("Two things set the light: turn one off").assertExists()
    }

    @After fun noOwner() { JsRuntimePlugin.settingOwner = null }
}
