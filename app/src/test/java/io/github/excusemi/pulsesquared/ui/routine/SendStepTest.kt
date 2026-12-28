package io.github.excusemi.pulsesquared.ui.routine

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.messages.ChannelKind
import io.github.excusemi.pulsesquared.messages.MessageChannel
import io.github.excusemi.pulsesquared.messages.MessageSend
import io.github.excusemi.pulsesquared.messages.MessageStep
import io.github.excusemi.pulsesquared.messages.MessagesRunner
import io.github.excusemi.pulsesquared.messages.OutMessage
import io.github.excusemi.pulsesquared.messages.WebSend
import io.github.excusemi.pulsesquared.messages.SendOutcome
import io.github.excusemi.pulsesquared.messages.SendResult
import io.github.excusemi.pulsesquared.messages.TalkSend
import io.github.excusemi.pulsesquared.messages.TelegramSend
import io.github.excusemi.pulsesquared.permissions.AppPermission
import io.github.excusemi.pulsesquared.phoneevents.PhonePlaces
import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.Companion as B
import io.github.excusemi.pulsesquared.routine.model.Arg
import io.github.excusemi.pulsesquared.routine.model.Params
import io.github.excusemi.pulsesquared.routine.model.Part
import io.github.excusemi.pulsesquared.routine.model.ProblemKind
import io.github.excusemi.pulsesquared.routine.model.Ref
import io.github.excusemi.pulsesquared.routine.model.RefKinds
import io.github.excusemi.pulsesquared.routine.model.Routine
import io.github.excusemi.pulsesquared.routine.model.RoutineHealth
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.withLock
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
    private val titles = mutableListOf<String>()
    private val tested = mutableListOf<Map<String, String>>()
    private val asked = mutableListOf<AppPermission>()
    private var searches = 0
    private val added = mutableListOf<RefAdd>()
    private var open by mutableStateOf(true)

    @org.junit.Before fun noTestsYet() = TestSends.clear()

    private val gate = CompletableDeferred<Unit>()
    /** Where the phone is for the preview; [looked]: how often it was asked. */
    private var where: MessagesRunner.Where? = null
    private var looked = 0

    private fun str(id: Int, vararg a: Any) = app.getString(id, *a)
    private fun path(p: String) = ArgPath(Part.Step("s1"), p)
    private fun field(p: String) = Params.text(r.steps.single().call.arg(p))
    private fun tap(tag: String) { rule.onNodeWithTag(tag, useUnmergedTree = true).performScrollTo().performClick(); rule.waitForIdle() }
    private fun count(tag: String, n: Int) { rule.waitForIdle(); rule.onAllNodesWithTag(tag, useUnmergedTree = true).assertCountEquals(n) }

    private fun show(start: Routine, e: RoutinePageEnv = f.ready) {
        r = start; env = e
        val tools = SendTools({ it, title -> tested += it; titles += title; gate.await(); SendOutcome(SendResult.Sent, 1) },
            { searches++; Result.success(listOf(TelegramSend.Chat("-100200", "Garden club"))) },
            { searches++; TalkSend.Rooms(listOf(TalkSend.Room("ab12cd", "Bin night"))) }, { looked++; where })
        restoration.setContent { CompositionLocalProvider(LocalSendTools provides tools) { if (open) RoutinePageContent(RoutinePageUi(r), env, RoutinePageLinks(askAccess = { asked += it }, addNew = { added += it }), onChange = { r = it }) } }
        rule.waitForIdle()
    }

    private val restoration by lazy { StateRestorationTester(rule) }
    private fun node(p: String) = rule.onNodeWithTag(SEND_FIELD_TAG + p, useUnmergedTree = true)
    /** Typed without the cursor in it: a focused field blinks for ever, never idle. */
    private fun write(p: String, text: String) { node(p).performSemanticsAction(SemanticsActions.SetText) { it(AnnotatedString(text)) }; rule.waitForIdle() }
    private fun cursor(p: String, at: Int) { node(p).performSemanticsAction(SemanticsActions.SetSelection) { it(at, at, false) }; rule.waitForIdle() }
    private fun preview(): List<String> = rule.onAllNodes(hasAnyAncestor(hasTestTag(SEND_PREVIEW_TAG)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
        .fetchSemanticsNodes().map { n -> n.config[SemanticsProperties.Text].joinToString("") { it.text } }

    /** What a real send of [fields] gives its channel, with the phone where the preview has it. */
    private fun sent(fields: Map<String, String>, title: String): List<String> {
        var out: List<String> = emptyList()
        val kind = SendRows.kind(fields[MessageStep.CHANNEL])!!
        val channel = object : MessageChannel {
            override val id = kind.id; override val label = kind.id; override val logLabel = kind.id; override val kind = kind
            override suspend fun send(message: OutMessage): SendResult {
                out = if (kind == ChannelKind.WEB) WebSend.request(message.to.single(), message.options[MessageStep.METHOD]!!, message.options[MessageStep.BODY], message.text).let { listOf(it.body ?: it.url) }
                    else listOf(message.subject, message.text).filter { it.isNotBlank() }
                return SendResult.Sent
            }
        }
        val result = runBlocking { MessageSend({ channel }, { where?.link }, { true }, {}, { zone -> where?.values?.invoke(zone) }).run(fields, "test", title = title) }.result
        return if (result is SendResult.Failed) listOf(str(R.string.msg_fail_no_text)) else out
    }

    /** The preview is the sent message, with the location, without it, without a Home, and with a value only the start has. */
    @Test fun thePreviewIsWhatIsSent() {
        fun at(near: String, km: String, link: String?) = MessagesRunner.Where({ mapOf("near" to near, "distance" to km) }, link)
        val text = "On my way, near {near}, {distance} to go."
        val sms = f.send("sms", MessageStep.TO to "+32470000001", MessageStep.TEXT to text, MessageStep.LOCATION to "true")
        val mail = f.send("email", MessageStep.TO to "ann@example.org", MessageStep.TEXT to "{subject}: $text", trigger = B.EMAIL)
        val web = f.send("web", MessageStep.TO to "https://example.org/hook", MessageStep.TEXT to text, MessageStep.BODY to """{"say": "{text}", "at": "{near}"}""")
        val get = f.send("web", MessageStep.TO to "https://example.org/hook?m={text}", MessageStep.TEXT to text, MessageStep.METHOD to "GET")
        val only = f.send("sms", MessageStep.TO to "+32470000001", MessageStep.TEXT to "{near}")
        // A subject with nothing left: the routine's title, in the preview as in the send.
        val placeOnly = f.send("email", MessageStep.TO to "ann@example.org", MessageStep.SUBJECT to "{near}", MessageStep.TEXT to "Hi")
        show(sms)
        for ((name, w) in listOf("known" to at("Oakvale", "3.2 km", "https://map.example/1"), "no Home" to at("Oakvale", "", "https://map.example/1"), "nowhere" to null)) for (start in listOf(sms, mail, web, get, only, placeOnly)) {
            open = false
            rule.waitForIdle()
            where = w; r = start; open = true
            rule.waitForIdle()
            val step = r.steps.single().call
            val trigger = f.catalog.trigger(r.trigger.key)!!
            val fields = SendRows.fields(step, SendRows.shown(step, f.catalog.step(step.key)!!.params, SendRows.words(app.resources)), trigger.values, title = trigger.name)
            assertEquals("$name ${step.args}", sent(fields, trigger.name), preview())
            if (start === placeOnly && w == null) assertEquals(trigger.name, preview().first())
        }
        where = at("Oakvale", "3.2 km", null); open = false; rule.waitForIdle(); r = mail; open = true; rule.waitForIdle()
        assertTrue("${preview()}", preview().last().startsWith("[" + f.catalog.trigger(B.EMAIL)!!.values.first { it.id == "subject" }.label + "]: On my way, near Oakvale"))
    }

    /** Where the phone is is asked for only once the message says it, and once, however much is typed or whichever place is picked. */
    @Test fun theLocationIsReadOnceAndOnlyWhenAsked() {
        where = MessagesRunner.Where({ zone -> mapOf("near" to "Oakvale", "distance" to if (zone == "p2") "9 km" else "3 km") }, null)
        show(f.send("sms", MessageStep.TEXT to "Hello"))
        write(MessageStep.TEXT, "Hello there")
        assertEquals(0, looked)
        write(MessageStep.TEXT, "Still {distance}")
        assertEquals(listOf("Still 3 km"), preview())
        r = RoutineEdit.set(r, path(MessageStep.ZONE), Arg.Scalar("p2"))
        rule.waitForIdle()
        write(MessageStep.TEXT, "Hello")
        write(MessageStep.TEXT, "Just {distance}")
        assertEquals(listOf("Just 9 km"), preview())
        assertEquals(1, looked)
        env = f.ready(LocationAccess.NONE)
        rule.waitForIdle()
        assertEquals("not allowed: not read", 1, looked)
        assertEquals(listOf(str(R.string.msg_fail_no_text)), preview())
    }

    /** A test sends the place of that moment; the preview had an older one and follows it. */
    @Test fun afterATestThePreviewHasThePlaceItWasSentWith() {
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(5))
        where = MessagesRunner.Where({ mapOf("near" to "Oakvale", "distance" to "3 km") }, null)
        show(f.send("sms", MessageStep.TO to "+32470000001", MessageStep.TEXT to "Still {distance}"))
        assertEquals(listOf("Still 3 km"), preview())
        where = MessagesRunner.Where({ mapOf("near" to "Oakvale", "distance" to "2 km") }, null)
        tap(SEND_TEST_TAG)
        assertEquals("not while it goes", 1, looked)
        gate.complete(Unit)
        rule.waitForIdle()
        assertEquals(listOf("Still 2 km"), preview())
        assertEquals(2, looked)
    }

    /** Not known when the page opened: looked for once more when it is back on screen, never by itself. */
    @Test fun aPlaceNotKnownIsLookedForAgainOnTheWayBack() {
        show(f.send("sms", MessageStep.TEXT to "Still {distance}"))
        assertEquals(1, looked)
        write(MessageStep.TEXT, "Now {distance}")
        assertEquals(1, looked)
        where = MessagesRunner.Where({ mapOf("near" to "Oakvale", "distance" to "3 km") }, null)
        rule.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
        rule.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        rule.waitForIdle()
        assertEquals(listOf("Now 3 km"), preview())
        assertEquals(2, looked)
    }

    /** A value goes where the cursor is, in the field last typed in; the page made anew keeps the text and the cursor. */
    @Test fun aValueGoesAtTheCursorAlsoAfterRecreation() {
        show(f.send("sms", MessageStep.TEXT to "Hello"))
        write(MessageStep.TEXT, "I am at , see you")
        cursor(MessageStep.TEXT, 8)
        restoration.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        tap("routine-value:near")
        assertEquals("I am at {near}, see you", field(MessageStep.TEXT))
        count(SEND_ZONE_TAG, 0)
        tap("routine-value:distance")
        assertEquals("I am at {near}{distance}, see you", field(MessageStep.TEXT))
        count(SEND_ZONE_TAG, 1)
        write(MessageStep.TEXT, "See you")
        count(SEND_ZONE_TAG, 0)
    }

    /** What comes back from the routine late is not put over newer typing; a change made elsewhere is. */
    @Test fun lateAnswersDoNotUndoTyping() {
        val d = SendDraft()
        for (t in listOf("a", "ab", "abc")) d.type("text", TextFieldValue(t), "")
        d.kept("text", "a")
        assertEquals("abc", d.value("text", "a").text)
        d.kept("text", "abc")
        d.kept("text", "from elsewhere")
        assertEquals("from elsewhere", d.value("text", "from elsewhere").text)
    }

    /** Typed and the page read again at once (back from another app): the read waits for the typing. */
    @Test fun typedTextIsStoredWhenThePageIsLeft() {
        val store = io.github.excusemi.pulsesquared.routine.store.RoutineStore.of(app)
        store.put(f.send("web", MessageStep.TEXT to "Old"))
        val vm = RoutinePageViewModel(app, androidx.lifecycle.SavedStateHandle())
        fun settle(until: () -> Boolean) = rule.waitUntil(20_000) { shadowOf(android.os.Looper.getMainLooper()).idle(); until() }
        rule.runOnUiThread { vm.open("r1") }
        settle { vm.ui.value != null }
        fun typed(t: String) = SendRows.set(vm.ui.value!!.second.routine, path(MessageStep.TEXT), Arg.Scalar(t))
        fun stored() = Params.text(store.get("r1")!!.steps.single().call.arg(MessageStep.TEXT))
        rule.runOnUiThread { vm.type(typed("New"), path(MessageStep.TEXT)); assertEquals("Old", stored()); vm.open("r1") }
        settle { stored() == "New" }
        assertEquals("New", Params.text(vm.ui.value!!.second.routine.steps.single().call.arg(MessageStep.TEXT)))
        rule.runOnUiThread { vm.type(typed("Newer"), path(MessageStep.TEXT)); vm.rest() }
        settle { stored() == "Newer" }
    }

    /** The view model of the page over [start] in the store, and what the store has of the step's field. */
    private inner class Page(start: Routine, val kept: androidx.lifecycle.SavedStateHandle = androidx.lifecycle.SavedStateHandle(), put: Boolean = true) {
        val store = io.github.excusemi.pulsesquared.routine.store.RoutineStore.of(app)
        val vm: RoutinePageViewModel
        val r get() = vm.ui.value!!.second.routine
        init {
            if (put) store.put(start)
            vm = RoutinePageViewModel(app, kept)
            rule.runOnUiThread { vm.open("r1") }
            settle { vm.ui.value != null }
        }
        fun settle(until: () -> Boolean) = rule.waitUntil(20_000) { shadowOf(android.os.Looper.getMainLooper()).idle(); until() }
        fun stored(p: String) = Params.text(store.get("r1")!!.steps.single().call.arg(p))
        fun shown(p: String) = Params.text(r.steps.single().call.arg(p))
        fun type(p: String, t: String) = rule.runOnUiThread { vm.type(SendRows.set(r, path(p), t.takeIf { it.isNotEmpty() }?.let { Arg.Scalar(it) }), path(p)) }
        /** Longer than the pause after which a text is stored, and the save done. */
        fun pause() { shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(3)); saved() }
        fun saved() { val done = RoutineData.saves.launch { RoutineData.writing.withLock { } }; settle { done.isCompleted } }
        fun <T> ui(b: () -> T) { rule.runOnUiThread { b() }; saved() }
    }

    /** Half a number or address, or an emptied field, is never what a routine that is on runs with; a text is stored after a pause. */
    @Test fun aRecipientIsStoredOnlyWhenItsFieldIsLeft() {
        val old = "+32470000001"
        val p = Page(f.send("sms", MessageStep.TO to old, MessageStep.TO_NAME to "Ann", MessageStep.TEXT to "Old"))
        for (half in listOf("", "047", "+32470000002")) {
            p.type(MessageStep.TO, half); p.pause()
            assertEquals("'$half' on the page", half, p.shown(MessageStep.TO).orEmpty())
            assertEquals("'$half' not stored", old, p.stored(MessageStep.TO))
            assertEquals("the old number keeps its name", "Ann", p.stored(MessageStep.TO_NAME))
        }
        // The page read again (back from another page) keeps what was typed.
        p.type(MessageStep.TO, "+3247"); p.type(MessageStep.TO, "+")
        p.ui { p.vm.open("r1") }
        p.settle { true }
        assertEquals("+", p.shown(MessageStep.TO))
        assertEquals("the app left with half of it", old, p.stored(MessageStep.TO))
        // Another change on the page does not take the half number along.
        p.ui { p.vm.change(RoutineEdit.set(p.r, path(MessageStep.LOCATION), Arg.Scalar("true"))) }
        assertEquals("true", p.stored(MessageStep.LOCATION))
        assertEquals(old, p.stored(MessageStep.TO))
        assertEquals("+", p.shown(MessageStep.TO))
        // Complete and the app left: stored. The field left: stored as it is.
        p.type(MessageStep.TO, "+32470000002"); p.ui { p.vm.rest() }
        assertEquals("+32470000002", p.stored(MessageStep.TO))
        assertNull(p.stored(MessageStep.TO_NAME))
        p.type(MessageStep.TO, "+3247000000x"); p.ui { p.vm.left() }
        assertEquals("+3247000000x", p.stored(MessageStep.TO))
        p.type(MessageStep.TO, ""); p.ui { p.vm.left() }
        assertEquals("", p.stored(MessageStep.TO).orEmpty())
    }

    @Test fun anEmptiedTextWaitsAndATypedOneIsStoredAfterAPause() {
        val p = Page(f.send("sms", MessageStep.TO to "+32470000001", MessageStep.TEXT to "Old"))
        p.type(MessageStep.TEXT, ""); p.pause()
        assertEquals("Old", p.stored(MessageStep.TEXT))
        p.type(MessageStep.TEXT, "New"); p.pause()
        assertEquals("New", p.stored(MessageStep.TEXT))
        // A picked contact is a change of the field itself.
        p.type(MessageStep.TO, "047")
        p.ui { p.vm.change(SendRows.set(p.r, path(MessageStep.TO), Arg.Scalar("+32470000003"))) }
        assertEquals("+32470000003", p.stored(MessageStep.TO))
    }

    @Test fun aWebAddressWaitsToo() {
        val p = Page(f.send("web", MessageStep.TO to "https://example.org/a", MessageStep.TEXT to "Hi"))
        p.type(MessageStep.TO, "https://ex"); p.pause()
        assertEquals("https://example.org/a", p.stored(MessageStep.TO))
        p.ui { p.vm.left() }
        assertEquals("https://ex", p.stored(MessageStep.TO))
    }

    /** Android ended the app with half a number typed: the page has it again, the routine still the old one. */
    @Test fun whatWaitsIsThereAgainAfterTheAppWasEnded() {
        val start = f.send("sms", MessageStep.TO to "+32470000001", MessageStep.TEXT to "Old")
        val p = Page(start)
        p.type(MessageStep.TO, "+"); p.ui { p.vm.rest() }
        assertEquals("+32470000001", p.stored(MessageStep.TO))
        val again = Page(start, androidx.lifecycle.SavedStateHandle(mapOf("typed" to p.kept.get<ArrayList<String>>("typed"))), put = false)
        assertEquals("+", again.shown(MessageStep.TO))
        assertEquals("+32470000001", again.stored(MessageStep.TO))
        again.ui { again.vm.left() }
        assertEquals("+", again.stored(MessageStep.TO))
    }

    /** The page tells when a field is left: moving to the next one is enough. */
    @Test fun thePageSaysWhenAFieldIsLeft() {
        var left = 0
        r = f.send("sms", MessageStep.TO to "+32470000001")
        rule.mainClock.autoAdvance = false
        rule.setContent { RoutinePageContent(RoutinePageUi(r), env, RoutinePageLinks(), onChange = { r = it }, onLeft = { left++ }) }
        fun focus(p: String) { node(p).performSemanticsAction(SemanticsActions.RequestFocus); rule.mainClock.advanceTimeBy(500) }
        rule.mainClock.advanceTimeBy(500)
        focus(MessageStep.TO)
        assertEquals(0, left)
        focus(MessageStep.TEXT)
        assertEquals(1, left)
    }

    /** The chip of a notification's own text says that text; in a web body {text} is the message, so there it goes to the message. */
    @Test fun aStartsTextChipNeverMeansTheMessage() {
        show(f.send("web", MessageStep.TO to "https://example.org", MessageStep.TEXT to "", MessageStep.BODY to "", trigger = B.NOTIFICATION))
        write(MessageStep.BODY, "b ")
        rule.mainClock.autoAdvance = false
        node(MessageStep.BODY).performSemanticsAction(SemanticsActions.RequestFocus); rule.mainClock.advanceTimeBy(500)
        // The first is the row under the message, the second the body's own.
        fun chip(id: String) { rule.onAllNodesWithTag("routine-value:$id", useUnmergedTree = true)[0].performScrollTo().performClick(); rule.mainClock.advanceTimeBy(500) }
        chip("title")
        assertEquals("b {title}", field(MessageStep.BODY))
        chip("text")
        assertEquals("b {title}", field(MessageStep.BODY))
        assertEquals("{text}", field(MessageStep.TEXT))
    }

    /** The message is typed on the page, each field in its way's own words; no window. */
    @Test fun everyTextIsAFieldOnThePage() {
        show(f.send("sms"))
        rule.onNodeWithText(str(R.string.msg_to_sms)).assertExists()
        rule.onNodeWithText(str(R.string.msg_to_sms_about)).assertExists()
        for ((way, fields) in listOf("sms" to listOf(MessageStep.TO, MessageStep.TEXT), "email" to listOf(MessageStep.TO, MessageStep.SUBJECT, MessageStep.TEXT),
            "web" to listOf(MessageStep.TO, MessageStep.TEXT, MessageStep.BODY))) {
            r = f.send(way)
            for (p in SendRows.TYPED) { count(SEND_FIELD_TAG + p, if (p in fields) 1 else 0); count(routineChipTag(path(p)), 0) }
        }
        write(MessageStep.TO, "https://example.org")
        assertEquals("https://example.org", field(MessageStep.TO))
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
        assertEquals("the field has it too", field(MessageStep.TO), node(MessageStep.TO).fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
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
        rule.onNodeWithText("Garden club").assertExists()
        r = f.send("nctalk")
        rule.waitForIdle()
        assertEquals(1, searches)
        tap(SEND_ROOM_TAG)
        rule.onNodeWithText("Bin night").performClick()
        rule.waitForIdle()
        assertEquals("ab12cd" to "Bin night", field(MessageStep.TO) to field(MessageStep.TO_NAME))
        assertNull("a code typed is not that name", Params.text(SendRows.set(r, path(MessageStep.TO),
            Arg.Scalar("zz99")).steps.single().call.arg(MessageStep.TO_NAME)))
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
        val start = f.on(B.TIME_AT).let { it.copy(trigger = it.trigger.with("time", Arg.Scalar("08:00"))) }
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
        count(chip(MessageStep.METHOD), 0)
        for (p in listOf(MessageStep.TO, MessageStep.SUBJECT, MessageStep.BODY)) count(SEND_FIELD_TAG + p, 0)
        // Its choices are what opened; the SMS way brings its own rows.
        assertEquals(1, windows())
        rule.onNodeWithText(f.ways.first { it.id == "sms" }.label).performClick()
        rule.waitForIdle()
        assertEquals("sms", Params.ids(r.steps.last().call.arg(MessageStep.CHANNEL)).single())
        assertEquals("no window after it", 0, windows())
        assertEquals(listOf(MessageStep.TO), missing())
        count(SEND_FIELD_TAG + MessageStep.TO, 1)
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
