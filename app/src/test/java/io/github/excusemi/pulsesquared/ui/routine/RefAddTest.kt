package io.github.excusemi.pulsesquared.ui.routine

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.MainTabsHost
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.Screens
import io.github.excusemi.pulsesquared.TabCaps
import io.github.excusemi.pulsesquared.TabNav
import io.github.excusemi.pulsesquared.mainTabs
import io.github.excusemi.pulsesquared.messages.ChannelSetup
import io.github.excusemi.pulsesquared.messages.LocalOpenSetup
import io.github.excusemi.pulsesquared.messages.MESSAGES_KEPT_TAG
import io.github.excusemi.pulsesquared.messages.MessageStep
import io.github.excusemi.pulsesquared.messages.MessagesContent
import io.github.excusemi.pulsesquared.messages.MessagesUi
import io.github.excusemi.pulsesquared.providers.builtin.email.EMAIL_ADD_KEY
import io.github.excusemi.pulsesquared.providers.builtin.ntfy.NTFY_ADD_KEY
import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.Companion as B
import io.github.excusemi.pulsesquared.routine.model.Arg
import io.github.excusemi.pulsesquared.routine.model.ConditionCall
import io.github.excusemi.pulsesquared.routine.model.ParamType
import io.github.excusemi.pulsesquared.routine.model.Params
import io.github.excusemi.pulsesquared.routine.model.Part
import io.github.excusemi.pulsesquared.routine.model.Ref
import io.github.excusemi.pulsesquared.routine.model.RefKinds
import io.github.excusemi.pulsesquared.routine.model.Routine
import io.github.excusemi.pulsesquared.setupRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Emulator round of 0.1.508, G1: from 11 December nothing led to the pages that add an ntfy topic or an email account,
 * their pickers stood empty with "Nothing found". Whatever a routine asks for that the person makes first can be made
 * from its picker, and comes back picked.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-420dpi")
class RefAddTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val app = RuntimeEnvironment.getApplication()
    private val topic = Ref(RefKinds.NTFY, "s1", "doorbell")
    private val bare = SetupFixtures(app)

    /** The kinds with no page to make one: the installed apps are always there, and nothing in the app asks for a contact. */
    private val without = setOf(RefKinds.APP, RefKinds.CONTACT)

    /** Every reference kind there is can be made from its picker, or is named in [without]. */
    @Test fun everyKindHasAWayToMakeOne() {
        val kinds = RefKinds::class.java.fields.filter { it.type == String::class.java }.map { it.get(null) as String }
        assertTrue("the kinds are found: $kinds", kinds.containsAll(listOf(RefKinds.NTFY, RefKinds.EMAIL)))
        assertEquals(emptyList<String>(), kinds.filter { it !in without && RefAdd.of(it) == null })
    }

    /** Each start and condition of the app that asks for such a thing: the empty picker says so and its row goes to the right page. */
    @Test fun everyEmptyPickerOffersToMakeOne() {
        val none = bare.catalog.conditions().filter { c -> c.params.any { it.type is ParamType.Refs } }
        val routines = bare.catalog.triggers().filter { t -> t.params.any { it.type is ParamType.Refs } }.map { t ->
            Triple(bare.on(t.key), Part.Trigger as Part, t.params.first { it.type is ParamType.Refs })
        } + none.map { c ->
            Triple(bare.on(B.TIME_AT).copy(conditions = listOf(ConditionCall(Params.defaults(c.key, c.params)))), Part.Condition(0), c.params.first { it.type is ParamType.Refs })
        }
        val asked = routines.filter { (it.third.type as ParamType.Refs).kind !in without }
        assertTrue("${asked.size}", asked.map { (it.third.type as ParamType.Refs).kind }.toSet() == RefAdd.entries.map { it.kind }.toSet())
        var shown by mutableStateOf(asked.first().first)
        val went = mutableListOf<RefAdd>()
        rule.setContent { key(shown) { RoutinePageContent(RoutinePageUi(shown), bare.env, RoutinePageLinks(addNew = { went += it })) } }
        for ((r, part, p) in asked) {
            val add = RefAdd.of((p.type as ParamType.Refs).kind)!!
            shown = r
            rule.waitForIdle()
            rule.onNodeWithTag(routineChipTag(ArgPath(part, p.id)), useUnmergedTree = true).performScrollTo().performClick()
            rule.waitForIdle()
            rule.onNodeWithText(app.getString(add.none), substring = true).assertExists()
            rule.onAllNodesWithText(app.getString(R.string.picker_none)).assertCountEquals(0)
            rule.onNodeWithTag(ROUTINE_PICKER_ADD).performClick()
            rule.waitForIdle()
            assertEquals("${r.trigger.key} ${p.id}", add, went.last())
            rule.onAllNodesWithTag(ROUTINE_PICKER_ADD).assertCountEquals(0)
        }
        assertEquals(asked.size, went.size)
    }

    /** The routes hold the add pages' keys whole ("+add" has a plus, which an address may turn into a space). */
    @Test fun theAddPagesOpenByTheirKey() {
        lateinit var nav: TabNav
        rule.setContent { MainTabsHost(mainTabs(TabCaps())) { p, n -> nav = n; Text("at ${p.screen.route} ${p.entry.arguments?.getString("key")}") } }
        for ((route, key) in listOf(RefAdd.NTFY.route to NTFY_ADD_KEY, RefAdd.EMAIL.route to EMAIL_ADD_KEY, setupRoute(ChannelSetup.Source(EMAIL_ADD_KEY)) to EMAIL_ADD_KEY)) {
            rule.runOnUiThread { nav.open(route) }
            rule.waitForIdle()
            rule.onNodeWithText("at ${Screens.Source.route} $key").assertExists()
            rule.runOnUiThread { nav.back() }
            rule.waitForIdle()
        }
    }

    /** What was ticked before a new topic is made stays, and the new one joins it. */
    @Test fun whatWasTickedStaysAndTheNewOneIsPicked() {
        val had = SetupFixtures(app, listOf(topic))
        var r by mutableStateOf(had.on(B.NTFY))
        rule.setContent { RoutinePageContent(RoutinePageUi(r), had.env, onChange = { r = it }) }
        rule.onNodeWithTag(routineChipTag(ArgPath(Part.Trigger, B.TOPICS)), useUnmergedTree = true).performScrollTo().performClick()
        rule.onNodeWithTag(ROUTINE_PICKER_TAGS.pick + topic.id).performClick()
        rule.onNodeWithTag(ROUTINE_PICKER_ADD).performClick()
        rule.waitForIdle()
        val made = Ref(RefKinds.NTFY, "s2", "garden")
        val back = RefReturn.take(r, { listOf(topic, made) }, had.catalog)!!
        assertEquals(listOf(topic, made), (RoutineEdit.get(back, ArgPath(Part.Trigger, B.TOPICS)) as Arg.Refs).v)
    }

    /** "Send a message": each way not set up has its row, which goes where it is set up; the new email account becomes the way. */
    @Test fun sendAMessageSetsUpTheWayPicked() {
        var r by mutableStateOf(bare.send("email"))
        val went = mutableListOf<ChannelSetup>()
        rule.setContent { CompositionLocalProvider(LocalOpenSetup provides { went += it }) { key(r) { RoutinePageContent(RoutinePageUi(r), bare.env) } } }
        assertEquals("every way of the fixture", bare.ways.map { it.id }.toSet(), bare.env.waysToSetUp.keys)
        for (way in bare.ways) {
            r = bare.send(way.id)
            rule.waitForIdle()
            rule.onNodeWithTag(ROUTINE_WAY_SETUP_TAG).performScrollTo().performClick()
            rule.waitForIdle()
            if (way.id == "sms") {
                rule.onNodeWithText(app.getString(R.string.msg_sms_why_title)).assertExists()
                rule.onNodeWithText(app.getString(R.string.cancel)).performClick()
            } else assertEquals(way.id, way.setup, went.last())
        }
        rule.waitForIdle()
        r = bare.send("email")
        rule.waitForIdle()
        rule.onNodeWithTag(ROUTINE_WAY_SETUP_TAG).performScrollTo().performClick()
        val back: Routine = RefReturn.take(r, { listOf(Ref(RefKinds.EMAIL, "a1", "Work")) }, bare.catalog)!!
        assertEquals(Arg.Ids(listOf("email:a1")), RoutineEdit.get(back, ArgPath(Part.Step("s1"), MessageStep.CHANNEL)))
        // A way that is set up, or needs nothing, has no row.
        r = bare.send("web")
        rule.waitForIdle()
        rule.onAllNodesWithTag(ROUTINE_WAY_SETUP_TAG).assertCountEquals(0)
    }

    /** The accounts and topics there are can be opened again (to change or remove them), and more can be added. */
    @Test fun messagesOpensEachAccountAndTopic() {
        val went = mutableListOf<String>()
        val keys = listOf("app:email/+acct:a1", "app:ntfy/s1")
        rule.setContent { MessagesContent(MessagesUi(email = listOf(keys[0] to "Work"), ntfy = listOf(keys[1] to "doorbell")), onOpen = { went += it }) }
        val all = keys + EMAIL_ADD_KEY + NTFY_ADD_KEY
        all.forEach { rule.onNodeWithTag(MESSAGES_KEPT_TAG + it).performScrollTo().performClick() }
        assertEquals(all, went)
    }

    /** App settings counts Messages among the connections that are on: any way to send set up. */
    @Test fun messagesAreOnWithAnyWayToSend() {
        org.junit.Assert.assertFalse(MessagesUi().any)
        org.junit.Assert.assertTrue(MessagesUi(sms = true).any)
        org.junit.Assert.assertTrue(MessagesUi(ntfy = listOf("k" to "doorbell")).any)
    }
}
