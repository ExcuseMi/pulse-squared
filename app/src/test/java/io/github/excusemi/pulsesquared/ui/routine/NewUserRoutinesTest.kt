package io.github.excusemi.pulsesquared.ui.routine

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.conditions.LocalWhenLinks
import io.github.excusemi.pulsesquared.conditions.WhenLinks
import io.github.excusemi.pulsesquared.permissions.AppPermission
import io.github.excusemi.pulsesquared.phoneevents.PhoneSource
import io.github.excusemi.pulsesquared.plugin.api.SourceField
import io.github.excusemi.pulsesquared.plugin.homeassistant.HaActions
import io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider
import io.github.excusemi.pulsesquared.providers.core.Origin
import io.github.excusemi.pulsesquared.providers.core.Provider
import io.github.excusemi.pulsesquared.providers.core.ProviderId
import io.github.excusemi.pulsesquared.providers.core.Role
import io.github.excusemi.pulsesquared.providers.core.TriggerSpec
import io.github.excusemi.pulsesquared.providers.plugin.PluginProviders
import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines
import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.Companion as B
import io.github.excusemi.pulsesquared.routine.live.AppRoutineCatalog
import io.github.excusemi.pulsesquared.routine.model.Arg
import io.github.excusemi.pulsesquared.routine.model.Call
import io.github.excusemi.pulsesquared.routine.model.ConditionCall
import io.github.excusemi.pulsesquared.routine.model.Health
import io.github.excusemi.pulsesquared.routine.model.ParamSpec
import io.github.excusemi.pulsesquared.routine.model.ParamType
import io.github.excusemi.pulsesquared.routine.model.Params
import io.github.excusemi.pulsesquared.routine.model.Part
import io.github.excusemi.pulsesquared.routine.model.ProblemKind
import io.github.excusemi.pulsesquared.routine.model.Ref
import io.github.excusemi.pulsesquared.routine.model.RefKinds
import io.github.excusemi.pulsesquared.routine.model.RefResolver
import io.github.excusemi.pulsesquared.routine.model.Routine
import io.github.excusemi.pulsesquared.routine.model.RoutineHealth
import io.github.excusemi.pulsesquared.routine.model.Shape
import io.github.excusemi.pulsesquared.routine.model.StepCall
import io.github.excusemi.pulsesquared.routine.model.RoutineCatalog
import io.github.excusemi.pulsesquared.routine.model.StepDef
import io.github.excusemi.pulsesquared.routine.engine.Fire
import io.github.excusemi.pulsesquared.routine.engine.MemoryRoutineState
import io.github.excusemi.pulsesquared.routine.engine.RoutineEngine
import io.github.excusemi.pulsesquared.routine.engine.RoutineEnv
import io.github.excusemi.pulsesquared.routine.engine.RunEnd
import io.github.excusemi.pulsesquared.routine.engine.StepContext
import io.github.excusemi.pulsesquared.routine.engine.StepOutcome
import io.github.excusemi.pulsesquared.routine.live.StepFail
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Everything the app offers for a routine, with Home Assistant and Tasker on, by someone who has set up nothing yet
 * (the audit of 0.1.510): what is still to fill in is said, nothing that cannot work is called finished, and filled in it is.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-420dpi")
class NewUserRoutinesTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val app = RuntimeEnvironment.getApplication()

    private fun plugin(id: String, name: String, actions: List<io.github.excusemi.pulsesquared.plugin.api.ActionSpec>, triggers: List<TriggerSpec> = emptyList()): Provider {
        val pid = ProviderId(id)
        return Provider(pid, name, setOf(Role.ACTION, Role.TRIGGER), Origin.KOTLIN_PLUGIN, actions = actions.mapNotNull(PluginProviders::action),
            routines = io.github.excusemi.pulsesquared.routine.model.RoutineDecls(triggers = triggers.map { PluginProviders.routineTrigger(pid, it, name) }))
    }

    private val catalog get() = AppRoutineCatalog(BuiltinRoutines({ app.getString(it) }), listOf(
        AutomationsProvider.provider(AutomationsProvider.ResWords(app.resources), channels = SetupFixtures(app).ways.map { it.id to it.label }),
        plugin(AppRoutineCatalog.HOME_ASSISTANT, "Home Assistant", HaActions.specs { it }, listOf(TriggerSpec("doorbell", "Doorbell"))),
        plugin("plugin:tasker", "Tasker", listOf(io.github.excusemi.pulsesquared.plugin.api.ActionSpec("run_task", "Run a Tasker task", "", listOf(SourceField("task", "Task").needed())))),
    ))

    /** What a person fills in for [p]. */
    private fun filled(p: ParamSpec): Arg = when (val t = p.type) {
        is ParamType.Refs -> Arg.Refs(listOf(Ref(t.kind, "x", "X")))
        is ParamType.Enum -> Arg.Ids(listOf(t.options.first().id))
        ParamType.Time -> Arg.Scalar("08:00")
        ParamType.WatchSettings -> Arg.Scalar("""{"watch_face":"clock"}""")
        else -> Arg.Scalar("5")
    }

    private fun fill(call: Call, params: List<ParamSpec>): Call =
        params.filter { p -> p.required && (call.arg(p.id) ?: p.default)?.texts.orEmpty().all { it.isBlank() } }.fold(call) { c, p -> c.with(p.id, filled(p)) }

    /** One routine per start, condition and step, as the page makes it, with the part that is new in it. */
    private fun each(): List<Triple<Routine, Part, List<ParamSpec>>> {
        val c = catalog
        val button = c.trigger(B.BUTTON)!!
        val note = StepCall("s1", Call(B.MESSAGE, mapOf(B.TITLE to Arg.Scalar("Hello"))))
        return c.triggers().map { t -> Triple(RoutineEdit.new(t, c, "r").let { if (it.steps.isEmpty()) it.copy(steps = listOf(note)) else it }, Part.Trigger as Part, t.params) } +
            c.conditions().map { d -> Triple(Routine("r", trigger = Call(B.BUTTON), conditions = listOf(ConditionCall(Params.defaults(d.key, d.params))), steps = listOf(note)), Part.Condition(0), d.params) } +
            RoutineEdit.steps(c, button).map { d -> Triple(Routine("r", trigger = Call(B.BUTTON), steps = listOf(StepCall("s1", Params.defaults(d.key, d.params)))), Part.Step("s1"), d.params) }
    }

    private fun call(r: Routine, part: Part) = when (part) {
        Part.Trigger -> r.trigger
        is Part.Condition -> r.conditions[part.index].call
        is Part.Step -> r.steps.first { it.id == part.id }.call
    }

    @Test fun nothingUnfinishedIsCalledFinishedAndFilledInItWorks() {
        val c = catalog
        val all = each()
        assertTrue("starts, conditions and steps: ${all.size}", all.size > 50)
        // These do nothing without it, so they may not say they work ("Set watch settings" with none, a scene without its name).
        val needs = mapOf(B.SETTINGS to 1, AppRoutineCatalog.HOME_ASSISTANT + "/" + HaActions.SCENE to 1, AppRoutineCatalog.HOME_ASSISTANT + "/" + HaActions.SCRIPT to 1, "plugin:tasker/run_task" to 1)
        for ((r, part, params) in all) {
            val key = call(r, part).key
            val health = RoutineHealth.of(r, c, RefResolver.ANY)
            val said = health.problems.filter { it.kind == ProblemKind.PARAM_MISSING }.map { it.param }
            val empty = params.filter { p -> p.required && p.default == null && !Params.waits(call(r, part), p, params) }.map { it.id }.filter { id -> call(r, part).arg(id)?.texts.orEmpty().all { it.isBlank() } }
            assertEquals("$key: what is still to fill in is named", empty, said)
            needs[key]?.let { assertEquals("$key asks for what it can't do without", it, said.size) }
            assertTrue("$key: unfinished, not broken: ${health.problems.map { it.code }}", health == Health.Ok || health.unfinished)
            val done = when (part) {
                Part.Trigger -> r.copy(trigger = fill(r.trigger, params))
                is Part.Condition -> r.copy(conditions = listOf(r.conditions[0].copy(call = fill(r.conditions[0].call, params))))
                is Part.Step -> r.copy(steps = listOf(r.steps[0].copy(call = fill(r.steps[0].call, params))))
            }
            assertEquals("$key works once filled in", Health.Ok, RoutineHealth.of(done, c, RefResolver.ANY))
        }
    }

    /**
     * A routine of before with one step never filled in (a scene without its name) went on with its other steps: it still
     * does, that step named and left out. Only with no whole step left, or at app start with a plugin still to come, it does not.
     */
    @Test fun anEmptyStepHoldsBackNoOther() = runBlocking {
        val c = catalog
        val note = StepCall("note", Call(B.MESSAGE, mapOf(B.TITLE to Arg.Scalar("Hello"))))
        val steps = RoutineEdit.steps(c, c.trigger(B.BUTTON)!!).filter { d -> d.params.any { it.required && it.default == null } }
        val keys = listOf(B.SETTINGS, B.SEND, AppRoutineCatalog.HOME_ASSISTANT + "/" + HaActions.SCENE, AppRoutineCatalog.HOME_ASSISTANT + "/" + HaActions.SCRIPT, "plugin:tasker/run_task")
        assertTrue("all of them: ${steps.map { it.key }}", steps.map { it.key }.containsAll(keys))
        val empty = steps.map { Params.defaults(it.key, it.params) } + Call(B.SETTINGS, mapOf(AutomationsProvider.F_SETTINGS to Arg.Scalar("{}")))
        for (call in empty) {
            val bare = StepCall("bare", call)
            for (r in listOf(listOf(bare, note), listOf(note, bare))) {
                val w = World(c, Routine("r", on = true, trigger = Call(B.BUTTON), steps = r))
                w.engine.replan()
                assertEquals("${call.key}: runs, and says what is missing", listOf("step:bare param_missing"), w.health(w.routine).let { h -> assertTrue(h.leavesOut); h.problems.map { it.code }.distinct() })
                w.engine.fire(B.BUTTON, Fire("press", w.now()))
                assertEquals(call.key, listOf("note"), w.ran)
                val run = w.engine.state.runs().single()
                assertEquals(RunEnd.FAILED_STEP, run.end)
                assertEquals(StepFail.NOT_FILLED_IN, StepFail.ofCode(run.steps.single { it.step == "bare" }.code))
            }
            val alone = World(c, Routine("r", on = true, trigger = Call(B.BUTTON), steps = listOf(bare, bare.copy(id = "too"))))
            assertTrue("${call.key}: nothing to run", alone.health(alone.routine).unfinished)
            alone.engine.fire(B.BUTTON, Fire("press", alone.now()))
            assertEquals(listOf(RunEnd.BROKEN), alone.engine.state.runs().map { it.end })
        }
        // App start: the plugin of the whole step registers after the press.
        val scene = StepCall("scene", Call(AppRoutineCatalog.HOME_ASSISTANT + "/" + HaActions.SCENE, mapOf(HaActions.ENTITY to Arg.Scalar("scene.evening"))))
        val w = World(AppRoutineCatalog(BuiltinRoutines({ app.getString(it) }), listOf(AutomationsProvider.provider(AutomationsProvider.ResWords(app.resources)))),
            Routine("r", on = true, trigger = Call(B.BUTTON), steps = listOf(StepCall("bare", Call(B.SETTINGS)), scene)))
        w.ready = false
        w.engine.fire(B.BUTTON, Fire("press", w.now()))
        w.engine.replan()
        assertEquals("kept", emptyList<RunEnd>(), w.engine.state.runs().map { it.end })
        w.catalog = c; w.ready = true
        w.engine.replan()
        assertEquals(listOf("scene"), w.ran)
    }

    private inner class World(override var catalog: RoutineCatalog, val routine: Routine) : RoutineEnv {
        val ran = mutableListOf<String>()
        var ready = true
        val engine = RoutineEngine(this, MemoryRoutineState())
        override fun now() = 1_800_000_000_000L
        override fun routines() = listOf(routine)
        override fun health(r: Routine) = RoutineHealth.of(r, catalog, RefResolver.ANY)
        override fun holds(call: Call, watch: String): Boolean? = null
        override fun providersReady() = ready
        override suspend fun step(step: StepCall, def: StepDef, ctx: StepContext): StepOutcome { ran += step.id; return StepOutcome.done() }
        override fun schedule(at: Long?) {}
        override fun log(line: String) {}
    }

    /** Whatever must be picked has something to pick, or a page that makes one. The apps are always there. */
    @Test fun everyRequiredChoiceHasSomethingToPick() {
        for ((r, part, params) in each()) for (p in params.filter { it.required }) {
            val ok = when (val t = p.type) {
                is ParamType.Enum -> t.options.isNotEmpty()
                is ParamType.Refs -> t.kind == RefKinds.APP || RefAdd.of(t.kind) != null
                else -> true
            }
            assertTrue("${call(r, part).key} ${p.id}", ok)
        }
    }

    /** A new routine's message fits the watch's two lines and says what it is: about 15 characters, then 14. */
    @Test fun aNewRoutinesMessageFitsTheWatch() = messagesFit()
    @Test @Config(qualifiers = "nl-w412dp-h915dp-420dpi") fun aNewRoutinesMessageFitsTheWatchInDutch() = messagesFit()
    @Test @Config(qualifiers = "de-w412dp-h915dp-420dpi") fun aNewRoutinesMessageFitsTheWatchInGerman() = messagesFit()

    private fun messagesFit() {
        val c = catalog
        // Made-up values as they reach the watch; a person's own words (a title, a place) may be longer and are cut.
        val shown = mapOf("time" to "09:30", "end" to "10:00", "from" to "13:00", "to" to "15:00", "bpm" to "61", "usual" to "52", "steps" to "10,000", "goal" to "8,000", "percent" to "10", "sleep_left" to "6 h 30 min")
        for (t in c.triggers().filter { it.shape != Shape.MIRROR }) {
            val step = RoutineEdit.new(t, c).steps.firstOrNull() ?: continue
            fun line(id: String) = shown.entries.fold(Params.text(step.call.arg(id)).orEmpty()) { s, (k, v) -> s.replace("{$k}", v) }.replace(Regex("""\{[a-z_]+\}"""), "Title")
            assertTrue("${t.key}: a first line", line(B.TITLE).isNotBlank())
            assertTrue("${t.key}: ${line(B.TITLE)}", line(B.TITLE).length <= 15)
            assertTrue("${t.key}: ${line(B.TEXT)}", line(B.TEXT).length <= 14)
        }
    }

    /** What each start and condition needs the phone to tell: the start never comes, the condition never holds back without it. */
    private val told = mapOf(B.ARRIVED to PhoneSource.HOME, B.LEFT to PhoneSource.HOME, B.FELL_ASLEEP to PhoneSource.SLEEP, B.WOKE_UP to PhoneSource.SLEEP,
        B.AT to PhoneSource.HOME, B.AWAY to PhoneSource.HOME, B.ASLEEP to PhoneSource.SLEEP, B.DRIVING to PhoneSource.DRIVING, B.DND to PhoneSource.DND)
    /** What Android must allow a step. */
    private val allowed = mapOf(B.PHOTO to AppPermission.CAMERA, B.WAYPOINT to AppPermission.LOCATION, B.PHONE_NOTE to AppPermission.NOTIFICATIONS, "plugin:tasker/run_task" to AppPermission.TASKER)

    /** On a new phone, with everything off and nothing allowed: each part's page says what is off or not allowed and has the tap for it. */
    @Test fun whatIsOffOrNotAllowedIsOnThePageWithItsTap() {
        val c = catalog
        val env = RoutinePageEnv(c, sourcesOff = PhoneSource.entries.toSet(), location = LocationAccess.NONE, accessMissing = StepNeed.entries.map { it.permission }.toSet())
        val all = each()
        var shown by mutableStateOf(all.first().first)
        val on = mutableListOf<PhoneSource>()
        val asked = mutableListOf<AppPermission>()
        rule.setContent { CompositionLocalProvider(LocalWhenLinks provides WhenLinks(turnOn = { on += it })) {
            key(shown) { RoutinePageContent(RoutinePageUi(shown, RoutineHealth.of(shown, c, RefResolver.ANY)), env, RoutinePageLinks(askAccess = { asked += it })) }
        } }
        assertEquals("every one of them is offered", told.keys + allowed.keys, all.map { (r, p, _) -> call(r, p).key }.filter { it in told || it in allowed }.toSet())
        for ((r, part, _) in all) {
            val key = call(r, part).key
            shown = r
            rule.waitForIdle()
            val tag = if (part is Part.Condition) ROUTINE_SOURCE_OFF_TAG + part.index else ROUTINE_START_OFF_TAG
            val source = told[key]
            rule.onAllNodesWithTag(tag).assertCountEquals(if (source == null) 0 else 1)
            if (source != null) {
                on.clear()
                rule.onNodeWithTag(tag).performScrollTo().performClick()
                rule.waitForIdle()
                // Access Android asks for is explained first; nothing is on before that.
                if (source != PhoneSource.DND) {
                    assertEquals("$key: not on before it is explained", emptyList<PhoneSource>(), on)
                    rule.onNodeWithText(app.getString(if (source == PhoneSource.HOME) R.string.perm_background_location_why else R.string.perm_activity_why)).assertExists()
                    rule.onAllNodesWithText(app.getString(R.string.rp_fix_turn_on)).let { n -> n[n.fetchSemanticsNodes().size - 1].performClick() }
                    rule.waitForIdle()
                }
                assertEquals(key, listOf(source), on)
            }
            allowed[key]?.let { p ->
                asked.clear()
                rule.onNodeWithTag(routineAllowTag(p)).performScrollTo().performClick()
                rule.waitForIdle()
                assertEquals(key, listOf(p), asked)
            }
        }
    }

    /** What must be filled in has its place on the page, and its window is the row's: the same name, and no Done with nothing picked. */
    @Test fun theWindowOfWhatIsMissingIsItsRows() {
        val c = catalog
        val env = RoutinePageEnv(c, all = { k -> listOf(Ref(k, "x", "X")) })
        val all = each().flatMap { (r, part, params) -> params.filter { p -> p.required && p.default == null && call(r, part).arg(p.id) == null && !Params.waits(call(r, part), p, params) }.map { Triple(r, part, it) } }
        assertTrue("${all.size}", all.size >= 12)
        var shown by mutableStateOf(all.first().first)
        rule.setContent { key(shown) { RoutinePageContent(RoutinePageUi(shown, RoutineHealth.of(shown, c, RefResolver.ANY)), env) } }
        for ((r, part, p) in all) {
            shown = r
            rule.waitForIdle()
            val row = rule.onNodeWithTag(routineChipTag(ArgPath(part, p.id)), useUnmergedTree = true)
            row.performScrollTo()
            // A text's window blinks for ever: the text windows have their own test.
            if (p.type is ParamType.Text) continue
            row.performClick()
            rule.waitForIdle()
            val title = if (p.type == ParamType.WatchSettings) R.string.wr_pick_title.let(app::getString) else p.label
            assertTrue("${call(r, part).key} ${p.id}: $title", rule.onAllNodesWithText(title, substring = true).fetchSemanticsNodes().isNotEmpty())
            if (p.type is ParamType.Refs) rule.onNodeWithTag(ROUTINE_PICKER_DONE).assertIsNotEnabled()
        }
    }
}
