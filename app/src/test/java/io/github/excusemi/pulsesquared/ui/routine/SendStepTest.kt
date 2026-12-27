package io.github.excusemi.pulsesquared.ui.routine

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.messages.MessageStep
import io.github.excusemi.pulsesquared.messages.SendOutcome
import io.github.excusemi.pulsesquared.messages.SendResult
import io.github.excusemi.pulsesquared.messages.TalkSend
import io.github.excusemi.pulsesquared.messages.TelegramSend
import io.github.excusemi.pulsesquared.permissions.AppPermission
import io.github.excusemi.pulsesquared.phoneevents.PhonePlaces
import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.Companion as B
import io.github.excusemi.pulsesquared.routine.model.Params
import io.github.excusemi.pulsesquared.routine.model.Part
import io.github.excusemi.pulsesquared.routine.model.ProblemKind
import io.github.excusemi.pulsesquared.routine.model.Ref
import io.github.excusemi.pulsesquared.routine.model.RefKinds
import io.github.excusemi.pulsesquared.routine.model.Routine
import io.github.excusemi.pulsesquared.routine.model.RoutineHealth
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.fakes.RoboCursor

/** The rows of "Send a message" that do something: the page of 0.1.507 had lost them with the old editor. All names and numbers are made up. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-420dpi")
class SendStepTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val app = RuntimeEnvironment.getApplication()
    private val f = SetupFixtures(app, listOf(Ref(RefKinds.PLACE, PhonePlaces.HOME_ID, "Home"), Ref(RefKinds.PLACE, "p2", "Allotment")))
    private var r by mutableStateOf(f.send("sms"))
    private var env by mutableStateOf(f.ready)
    private val tested = mutableListOf<Map<String, String>>()
    private val asked = mutableListOf<AppPermission>()
    private var searches = 0
    private val added = mutableListOf<RefAdd>()
    private var open by mutableStateOf(true)

    @org.junit.Before fun noTestsYet() = TestSends.clear()

    private val gate = CompletableDeferred<Unit>()

    private fun str(id: Int, vararg a: Any) = app.getString(id, *a)
    private fun path(p: String) = ArgPath(Part.Step("s1"), p)
    private fun field(p: String) = Params.text(r.steps.single().call.arg(p))
    private fun tap(tag: String) { rule.onNodeWithTag(tag, useUnmergedTree = true).performScrollTo().performClick(); rule.waitForIdle() }
    private fun count(tag: String, n: Int) { rule.waitForIdle(); rule.onAllNodesWithTag(tag, useUnmergedTree = true).assertCountEquals(n) }

    private fun show(start: Routine, e: RoutinePageEnv = f.ready) {
        r = start; env = e
        val tools = SendTools({ tested += it; gate.await(); SendOutcome(SendResult.Sent, 1) },
            { searches++; Result.success(listOf(TelegramSend.Chat("-100200", "Garden club"))) },
            { searches++; TalkSend.Rooms(listOf(TalkSend.Room("ab12cd", "Bin night"))) })
        rule.setContent { CompositionLocalProvider(LocalSendTools provides tools) { if (open) RoutinePageContent(RoutinePageUi(r), env, RoutinePageLinks(askAccess = { asked += it }, addNew = { added += it }), onChange = { r = it }) } }
        rule.waitForIdle()
    }

    /** The owner's screenshot: the row said "Phone number", its window "To" with the email help. */
    @Test fun theWindowSaysWhatItsRowSays() {
        show(f.send("sms"))
        // A focused text field blinks for ever, never idle: the clock moves by hand and the window is read directly.
        rule.mainClock.autoAdvance = false
        rule.onNodeWithTag(routineChipTag(path(MessageStep.TO)), useUnmergedTree = true).performScrollTo().performClick()
        repeat(10) { rule.mainClock.advanceTimeBy(100); shadowOf(android.os.Looper.getMainLooper()).idle() }
        val said = texts(org.robolectric.shadows.ShadowDialog.getLatestDialog().window!!.decorView)
        assertTrue("$said", said.containsAll(listOf(str(R.string.msg_to_sms), str(R.string.msg_to_sms_about))))
    }

    private fun texts(v: android.view.View): List<String> = when (v) {
        is androidx.compose.ui.node.RootForTest -> v.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false)
            .flatMap { n -> n.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text).orEmpty().map { it.text } }
        is android.view.ViewGroup -> (0 until v.childCount).flatMap { texts(v.getChildAt(it)) }
        else -> emptyList()
    }

    /** Back from the contacts app: the number joins what was typed. */
    @Test fun aPickedContactIsAdded() {
        show(f.send("sms", MessageStep.TO to "+32470000001"))
        val uri = Uri.parse("content://com.android.contacts/data/7")
        shadowOf(app.contentResolver).setCursor(uri, RoboCursor().apply { setColumnNames(listOf("data1")); setResults(arrayOf(arrayOf<Any>("+32 470 00 00 02"))) })
        tap(SEND_CONTACT_TAG)
        val out = shadowOf(rule.activity).nextStartedActivityForResult
        assertEquals(Intent.ACTION_PICK, out.intent.action)
        rule.runOnUiThread { shadowOf(rule.activity).receiveResult(out.intent, Activity.RESULT_OK, Intent().setData(uri)) }
        rule.waitForIdle()
        assertEquals("+32470000001, +32 470 00 00 02", field(MessageStep.TO))
    }

    /** Android's three answers for the location, each with what the message does then; nothing is asked without a tap. */
    @Test fun theLocationRowSaysWhatAndroidAllows() {
        val on = f.send("sms", MessageStep.LOCATION to "true")
        show(f.send("sms"), f.ready(LocationAccess.NONE))
        count(SEND_ALLOW_TAG, 0)
        r = on
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.msg_loc_none)).assertExists()
        assertEquals(emptyList<AppPermission>(), asked)
        tap(SEND_ALLOW_TAG)
        env = f.ready(LocationAccess.WHILE_OPEN)
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.msg_loc_open)).assertExists()
        tap(SEND_ALLOW_TAG)
        assertEquals(listOf(AppPermission.LOCATION, AppPermission.BACKGROUND_LOCATION), asked)
        env = f.ready
        count(SEND_ALLOW_TAG, 0)
        r = f.send("sms", MessageStep.TEXT to "I am at {near}")
        env = f.ready(LocationAccess.NONE)
        count(SEND_ALLOW_TAG, 1)
    }

    /** One tap is one message, also when tapped again while it goes. */
    @Test fun aTestGoesOncePerTapAndOnlyWhenComplete() {
        show(f.send("sms", MessageStep.TO to "+32470000001"))
        count(SEND_TEST_TAG, 0)
        r = f.send("sms", MessageStep.TO to "+32470000001", MessageStep.TEXT to "Hello")
        count(SEND_TEST_TAG, 1)
        rule.onNodeWithText(str(R.string.msg_test_sub, "+32470000001")).assertExists()
        env = f.env
        count(SEND_TEST_TAG, 0)
        env = f.ready
        rule.waitForIdle()
        assertEquals("nothing by itself", 0, tested.size)
        tap(SEND_TEST_TAG); tap(SEND_TEST_TAG)
        assertEquals("Hello", tested.single()[MessageStep.TEXT])
        // Left while it goes: it goes on, is not sent again on the way back, and says there how it went.
        open = false
        rule.waitForIdle()
        open = true
        tap(SEND_TEST_TAG)
        assertEquals(1, tested.size)
        open = false
        rule.waitForIdle()
        gate.complete(Unit)
        rule.waitForIdle()
        open = true
        rule.waitForIdle()
        rule.onNodeWithText(app.resources.getQuantityString(R.plurals.msg_sent, 1, 1)).assertExists()
    }

    /** A chat and a conversation are chosen by name, only after a tap; the code is what is kept, the name what is shown. */
    @Test fun chatsAndConversationsByName() {
        show(f.send("telegram"))
        assertEquals(0, searches)
        tap(SEND_FIND_CHAT_TAG)
        rule.onNodeWithText("Garden club").performClick()
        rule.waitForIdle()
        assertEquals("-100200" to "Garden club", field(MessageStep.TO) to field(MessageStep.TO_NAME))
        rule.onNodeWithText("Garden club (-100200)").assertExists()
        r = f.send("nctalk")
        rule.waitForIdle()
        assertEquals(1, searches)
        tap(routineChipTag(path(MessageStep.TO)))
        rule.onNodeWithText("Bin night").performClick()
        rule.waitForIdle()
        assertEquals("ab12cd" to "Bin night", field(MessageStep.TO) to field(MessageStep.TO_NAME))
        assertNull("a code typed is not that name", Params.text(SendRows.set(r, path(MessageStep.TO),
            io.github.excusemi.pulsesquared.routine.model.Arg.Scalar("zz99")).steps.single().call.arg(MessageStep.TO_NAME)))
    }

    /** A name kept with an address that is not picked by name is not shown: a test says where it really goes. */
    @Test fun aNameNeverHidesTheAddress() {
        show(f.send("sms", MessageStep.TO to "+32470000001", MessageStep.TO_NAME to "Mum", MessageStep.TEXT to "Hello"))
        rule.onNodeWithText(str(R.string.msg_test_sub, "+32470000001")).assertExists()
        assertEquals(0, rule.onAllNodesWithText("Mum", substring = true).fetchSemanticsNodes().size)
        r = f.send("telegram", MessageStep.TO to "-100200", MessageStep.TO_NAME to "Mum", MessageStep.TEXT to "Hello")
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.msg_test_sub, "Mum (-100200)")).assertExists()
    }

    /** A start that says its values only when it fires (Tasker, Home Assistant): no {name} of a text or a number is called unknown. */
    @Test fun openValuesAreNotCalledUnknown() {
        val places = SendRows.words(app.resources).places
        assertEquals("a start with known values", listOf("who"), unknownNames("{who} rang, {near}", places, openValues = false))
        assertEquals(emptyList<String>(), unknownNames("{who} rang, {near}", places, openValues = true))
        assertEquals(emptyList<String>(), SendRows.wrong(io.github.excusemi.pulsesquared.messages.ChannelKind.SMS, "{number}", emptyList(), open = true))
        assertEquals(listOf("{number}"), SendRows.wrong(io.github.excusemi.pulsesquared.messages.ChannelKind.SMS, "{number}", emptyList()))
    }

    /** Added from nothing: the way to send is the first and only thing asked, no window for a recipient of a way not picked. */
    @Test fun aNewStepAsksHowToSendFirst() {
        val start = f.on(B.TIME_AT).let { it.copy(trigger = it.trigger.with("time", io.github.excusemi.pulsesquared.routine.model.Arg.Scalar("08:00"))) }
        fun add() { tap(ROUTINE_ADD_STEP_TAG); rule.onNodeWithTag("routine-steps-pick:" + B.SEND).performScrollTo().performClick(); rule.waitForIdle() }
        fun id() = r.steps.last().id
        fun chip(p: String) = routineChipTag(ArgPath(Part.Step(id()), p))
        fun windows() = rule.onAllNodes(androidx.compose.ui.test.isDialog()).fetchSemanticsNodes().size
        fun with(ways: Set<String>) = RoutinePageEnv(f.catalog, f.env.refs, f.env.all, waysToSetUp = f.env.waysToSetUp - ways, waysSetUp = ways)
        fun missing() = RoutineHealth.of(r, f.catalog, f.env.refs).problems.map { it.param }
        show(start, f.env)
        add()
        assertEquals("nothing is set up: nothing is picked for the person", null, r.steps.last().call.arg(MessageStep.CHANNEL))
        assertEquals(listOf(MessageStep.CHANNEL), missing())
        for (p in listOf(MessageStep.TO, MessageStep.SUBJECT, MessageStep.METHOD, MessageStep.BODY)) count(chip(p), 0)
        // Its choices are what opened; the SMS way brings its own rows.
        assertEquals(1, windows())
        rule.onNodeWithText(f.ways.first { it.id == "sms" }.label).performClick()
        rule.waitForIdle()
        assertEquals("sms", Params.ids(r.steps.last().call.arg(MessageStep.CHANNEL)).single())
        assertEquals("no window after it", 0, windows())
        assertEquals(listOf(MessageStep.TO), missing())
        count(chip(MessageStep.TO), 1)
        // The one way that is set up is picked; the recipient waits for a tap.
        r = start; env = with(setOf("telegram"))
        rule.waitForIdle()
        add()
        assertEquals("telegram", Params.ids(r.steps.last().call.arg(MessageStep.CHANNEL)).single())
        assertEquals(0, windows())
        // Two: the person says which.
        r = start; env = with(setOf("telegram", "sms"))
        rule.waitForIdle()
        add()
        assertEquals(null, r.steps.last().call.arg(MessageStep.CHANNEL))
        assertEquals(1, windows())
        val sms = f.ways.first { it.id == "sms" }
        assertEquals("a web link alone is not set up by anyone", setOf("sms"), RoutineData.waysSetUp(listOf(
            object : io.github.excusemi.pulsesquared.messages.MessageChannel by sms { override val ready = true },
            object : io.github.excusemi.pulsesquared.messages.MessageChannel by sms { override val ready = true; override val id = "web"; override val kind = io.github.excusemi.pulsesquared.messages.ChannelKind.WEB })))
    }

    /** Without a place the row itself is the way to one, and says so: there is no "Add a new place" button here. */
    @Test fun withNoPlacesTheRowAddsOne() {
        show(f.send("sms", MessageStep.TEXT to "{distance} away"), RoutinePageEnv(f.catalog, f.env.refs))
        rule.onNodeWithText(str(R.string.rp_no_places_tap)).assertExists()
        assertEquals(0, rule.onAllNodesWithText(str(R.string.rp_add_place), substring = true).fetchSemanticsNodes().size)
        tap(SEND_ZONE_TAG)
        assertEquals(listOf(RefAdd.PLACE), added)
    }

    /** The place row is there while the text says the distance, and keeps the place picked. */
    @Test fun distanceToAsLongAsTheTextSaysIt() {
        show(f.send("sms", MessageStep.TEXT to "Hello"))
        count(SEND_ZONE_TAG, 0)
        r = f.send("sms", MessageStep.TEXT to "{distance} away")
        count(SEND_ZONE_TAG, 1)
        rule.onNodeWithText(str(R.string.phoneev_place_home)).performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Allotment").performClick()
        rule.waitForIdle()
        assertEquals("p2", field(MessageStep.ZONE))
    }

    /** The values offered in the text: the start's own and the app's; none of them is called gone, nor a web body's message. */
    @Test fun theTextOffersItsValues() {
        val words = SendRows.words(app.resources)
        val call = f.send("sms", trigger = B.EMAIL).steps.single().call
        val start = f.catalog.trigger(B.EMAIL)!!.values
        val offered = SendRows.values(call, MessageStep.TEXT, start, words)
        assertEquals(start.map { it.id } + listOf("near", "distance"), offered.map { it.id })
        assertEquals("a number takes the start's only", start, SendRows.values(call, MessageStep.TO, start, words))
        val body = SendRows.values(call, MessageStep.BODY, start, words)
        val text = offered.joinToString(" ") { "{${it.id}}" }
        val web = f.send("web", MessageStep.TO to "https://example.org/hook", MessageStep.TEXT to text, MessageStep.BODY to body.joinToString(" ") { "{${it.id}}" }, trigger = B.EMAIL)
        assertEquals(emptyList<ProblemKind>(), RoutineHealth.of(web, f.catalog, f.env.refs).problems.map { it.kind }.filter { it == ProblemKind.VALUE_GONE })
        assertEquals(text, Params.text(RoutineEdit.get(web, path(MessageStep.TEXT))))
    }
}
