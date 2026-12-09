package io.github.excusemi.pulsesquared.watchbutton

import io.github.excusemi.pulsesquared.watchbutton.ButtonStep.Plugin
import io.github.excusemi.pulsesquared.watchbutton.ButtonStep.Ring
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The watch button's list: the order of a press, a failing step, the card's line, and the edits. */
class ButtonPlanTest {
    /** The app's own steps that are offered, never in the list by themselves. */
    private val extras: List<ButtonStep> = listOf(ButtonStep.Waypoint, ButtonStep.PlayPause, ButtonStep.NextTrack, ButtonStep.PreviousTrack, ButtonStep.Flashlight, ButtonStep.Photo)
    private class Memory(var text: String? = null) : HoldMemory {
        override fun load() = text
        override fun save(text: String?) { this.text = text }
    }

    /** The process restarts during a game: the hold was kept with its end time, so the button is still the plugin's until then. */
    @Test fun aHoldOutlivesARestartUntilItsEndTime() {
        val memory = Memory()
        ButtonHold(memory).hold("lap_timer", 60_000, now = 1_000)
        // A new process: a new ButtonHold over the same memory.
        val again = ButtonHold(memory)
        assertEquals("lap_timer", again.current(30_000))
        assertEquals(null, again.current(61_000))
        assertEquals(null, memory.text)
        // Released, or ended: nothing is held after the next restart.
        ButtonHold(memory).apply { hold("lap_timer", 60_000, now = 1_000); release("lap_timer") }
        assertEquals(null, ButtonHold(memory).current(2_000))
        // Text that is not a hold, or an end time further away than a hold can last (the clock was set back): no hold.
        assertEquals(null, ButtonHold(Memory("nonsense")).current(1))
        assertEquals(null, ButtonHold(Memory(ButtonHeld("x", 10L * 3_600_000).encode())).current(1))
    }

    private val ha = Plugin("homeassistant")
    private val tasker = Plugin("tasker")

    @Test fun severalStepsAllRunOnOnePressInOrder() = runBlocking {
        val ran = mutableListOf<String>()
        val reported = mutableListOf<Pair<String, Throwable?>>()
        runInOrder(listOf("ring", "ha", "tasker"), run = { ran += it }, report = { s, e -> reported += s to e })
        assertEquals(listOf("ring", "ha", "tasker"), ran)
        assertEquals(listOf("ring" to null, "ha" to null, "tasker" to null), reported)
    }

    @Test fun oneFailureDoesNotBlockTheRest() = runBlocking {
        val ran = mutableListOf<String>()
        val reported = mutableListOf<Pair<String, String?>>()
        runInOrder(listOf("ring", "ha", "tasker"), run = { ran += it; if (it == "ring") error("no ringtone") },
            report = { s, e -> reported += s to e?.message })
        assertEquals(listOf("ring", "ha", "tasker"), ran)
        assertEquals(listOf("ring" to "no ringtone", "ha" to null, "tasker" to null), reported)
    }

    @Test fun aFailingReportDoesNotBlockTheRestEither() = runBlocking {
        val ran = mutableListOf<String>()
        runInOrder(listOf("a", "b"), run = { ran += it }, report = { _, _ -> error("log full") })
        assertEquals(listOf("a", "b"), ran)
    }

    @Test fun theSummaryForNoneOneAndMany() {
        assertEquals(ButtonSummary.Nothing, ButtonSummary.of(emptyList()))
        assertEquals(ButtonSummary.Names(listOf("find my phone")), ButtonSummary.of(listOf("find my phone")))
        assertEquals(ButtonSummary.Names(listOf("find my phone", "Tasker event")), ButtonSummary.of(listOf("find my phone", "Tasker event")))
        assertEquals(ButtonSummary.FirstAndMore("find my phone", 2), ButtonSummary.of(listOf("find my phone", "Home Assistant event", "Tasker event")))
        // One name never becomes "+ 0 more", however long.
        assertEquals(ButtonSummary.Names(listOf("x".repeat(80))), ButtonSummary.of(listOf("x".repeat(80))))
    }

    @Test fun aNewPressPluginJoinsAtTheEndAndATakenOutOneStaysOut() {
        val plan = ButtonPlan(listOf(Ring))
        assertEquals(listOf(Ring, ha, tasker), plan.resolve(listOf("homeassistant", "tasker")))
        val out = plan.remove(ha, listOf("homeassistant", "tasker"))
        assertEquals(listOf(Ring, tasker), out.resolve(listOf("homeassistant", "tasker")))
        assertEquals(extras + ha, out.addable(listOf("homeassistant", "tasker")))
        assertEquals(listOf(Ring, tasker, ha), out.add(ha, listOf("homeassistant", "tasker")).resolve(listOf("homeassistant", "tasker")))
    }

    @Test fun aPluginThatIsOffDoesNotRunButKeepsItsPlace() {
        val plan = ButtonPlan(listOf(ha, Ring, tasker))
        assertEquals(listOf(Ring, tasker), plan.resolve(listOf("tasker")))
        assertEquals(listOf(ha, Ring, tasker), plan.resolve(listOf("homeassistant", "tasker")))
    }

    @Test fun moveAndRemoveTheRing() {
        val ids = listOf("homeassistant")
        val plan = ButtonPlan(listOf(Ring, ha))
        assertEquals(listOf(ha, Ring), plan.move(Ring, 1, ids).resolve(ids))
        assertEquals(plan, plan.move(Ring, -1, ids))
        val none = plan.remove(Ring, ids).remove(ha, ids)
        assertEquals(emptyList<ButtonStep>(), none.resolve(ids))
        assertEquals(listOf(Ring) + extras + ha, none.addable(ids))
    }

    @Test fun theWaypointIsOfferedNeverInTheListByItselfAndStoredByItsKey() {
        // Off by default: a list never set is the ring alone, the waypoint only offered.
        assertEquals(listOf(Ring), ButtonPlan.decode(null).resolve(emptyList()))
        assertEquals(extras, ButtonPlan().addable(emptyList()))
        val plan = ButtonPlan().add(ButtonStep.Waypoint, emptyList())
        assertEquals(listOf(Ring, ButtonStep.Waypoint), plan.resolve(emptyList()))
        assertEquals(plan, ButtonPlan.decode(plan.encode()))
        assertEquals("ring\nwaypoint", plan.encode())
        assertEquals(extras - ButtonStep.Waypoint, plan.addable(emptyList()))
    }

    @Test fun mediaFlashlightAndPhotoAreOfferedAddedAndStoredByTheirKeys() {
        // Off by default: never in a list that was not set.
        assertEquals(listOf(Ring), ButtonPlan.decode(null).resolve(emptyList()))
        val plan = listOf(ButtonStep.PlayPause, ButtonStep.NextTrack, ButtonStep.PreviousTrack, ButtonStep.Flashlight, ButtonStep.Photo)
            .fold(ButtonPlan()) { p, s -> p.add(s, emptyList()) }
        assertEquals("ring\nmedia_play_pause\nmedia_next\nmedia_previous\nflashlight\nphoto", plan.encode())
        assertEquals(plan, ButtonPlan.decode(plan.encode()))
        assertEquals(listOf<ButtonStep>(ButtonStep.Waypoint), plan.addable(emptyList()))
        assertEquals(ButtonStep.Photo, ButtonStep.of("photo"))
        assertEquals(MediaKey.NEXT, MediaKey.of(ButtonStep.NextTrack))
        assertNull(MediaKey.of(ButtonStep.Photo))
        assertEquals(listOf(Ring, ButtonStep.Photo), ButtonPlan.decode("ring\nphoto\nunknown_step").resolve(emptyList()))
    }

    @Test fun storedAndReadBack() {
        assertEquals(ButtonPlan(listOf(Ring)), ButtonPlan.decode(null))
        assertEquals(ButtonPlan(emptyList()), ButtonPlan.decode(""))
        val plan = ButtonPlan(listOf(tasker, Ring), setOf("homeassistant"))
        assertEquals(plan, ButtonPlan.decode(plan.encode()))
        assertNull(ButtonStep.of("plugin:"))
        assertEquals(ButtonPlan(listOf(Ring)), ButtonPlan.decode("ring\nnonsense\nring"))
    }

    private val lap = ButtonStep.UserPlugin("lap_timer")
    private val note = ButtonStep.UserPlugin("button_note")

    @Test fun aJsPluginIsAddedRemovedAndMovedLikeTheOthers() {
        val js = listOf("lap_timer", "button_note")
        val plan = ButtonPlan(listOf(Ring))
        // A JS plugin never joins by itself, it is offered.
        assertEquals(listOf(Ring), plan.resolve(emptyList(), js))
        assertEquals(extras + lap + note, plan.addable(emptyList(), js))
        val two = plan.add(lap, emptyList(), js).add(note, emptyList(), js)
        assertEquals(listOf(Ring, lap, note), two.resolve(emptyList(), js))
        assertEquals(listOf(Ring, note, lap), two.move(note, -1, emptyList(), js).resolve(emptyList(), js))
        assertEquals(listOf(lap, Ring, note), two.move(lap, -1, emptyList(), js).resolve(emptyList(), js))
        val without = two.remove(lap, emptyList(), js)
        assertEquals(listOf(Ring, note), without.resolve(emptyList(), js))
        assertEquals(extras + lap, without.addable(emptyList(), js))
        // A plugin that is off keeps its place but does not run; back on, it is where it was.
        assertEquals(listOf(Ring, note), two.resolve(emptyList(), listOf("button_note")))
        assertEquals(listOf(Ring, lap, note), two.resolve(emptyList(), js))
    }

    @Test fun aJsStepIsStoredAndReadBack() {
        val plan = ButtonPlan(listOf(lap, Ring, ha))
        assertEquals(plan, ButtonPlan.decode(plan.encode()))
        assertEquals("js:lap_timer", lap.key)
        assertNull(ButtonStep.of("js:"))
    }

    @Test fun aHoldSendsThePressToItsPluginAloneAndEnds() {
        val steps = listOf(Ring, ha, lap)
        assertEquals(PressRun(steps, null), PressRun.of(steps, null))
        assertEquals(PressRun(listOf(lap), lap), PressRun.of(steps, "lap_timer"))
        // A holder that is not in the list holds nothing.
        assertEquals(PressRun(steps, null), PressRun.of(steps, "other"))
        val hold = ButtonHold()
        hold.hold("lap_timer", 60_000, now = 1_000)
        assertEquals("lap_timer", hold.current(30_000))
        assertEquals(null, hold.current(61_000))
        assertEquals(null, hold.current(30_000))
        hold.hold("lap_timer", 60_000, now = 0)
        hold.release("other")
        assertEquals("lap_timer", hold.current(1))
        hold.release("lap_timer")
        assertEquals(null, hold.current(1))
    }

    // The watch button is the first binding: its list takes the providers' actions too.
    private val buzz = ButtonStep.Action(io.github.excusemi.pulsesquared.providers.core.ActionStep("app:automations/buzz_watch", mapOf("buzzes" to "3")))
    private val msg = ButtonStep.Action(io.github.excusemi.pulsesquared.providers.core.ActionStep("app:automations/message",
        mapOf("title" to "Gate & door", "text" to "Line one\nline=two?"), io.github.excusemi.pulsesquared.providers.core.OnFail.STOP))

    @Test fun anActionStepIsStoredReadBackAndEditedInItsPlace() {
        val plan = ButtonPlan(listOf(Ring, buzz, ha, msg), setOf("tasker"))
        // One line per step, whatever the fields hold.
        assertEquals(5, plan.encode().lines().size)
        assertEquals(plan, ButtonPlan.decode(plan.encode()))
        val changed = ButtonStep.Action(buzz.step.copy(params = mapOf("buzzes" to "1")))
        assertEquals(listOf(Ring, changed, ha, msg), plan.replace(buzz, changed, listOf("homeassistant", "tasker")).steps)
        assertEquals(listOf(Ring, ha, buzz, msg), plan.move(buzz, 1, listOf("homeassistant")).steps)
        assertEquals(listOf(Ring, ha, msg), plan.remove(buzz, listOf("homeassistant")).steps)
        // An action never joins by itself, and it is not "addable" (the page lists the actions on their own).
        assertEquals(listOf(Ring, buzz, ha, msg), plan.resolve(listOf("homeassistant", "tasker")))
    }

    /** "Send a message": the way to send, several addresses, a subject and text with line breaks and '&', the location switch. */
    @Test fun aSendAMessageStepIsStoredOnOneLineAndReadBack() {
        val send = ButtonStep.Action(io.github.excusemi.pulsesquared.providers.core.ActionStep(
            io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider.key(io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider.SEND),
            mapOf("channel" to "email:a1b2c3d4", "to" to "ann@example.org, bob@example.org", "subject" to "Help? & now",
                "text" to "I pressed the button.\nCall me=please", "location" to "true", "tell_sent" to "false", "tell_failed" to "true")))
        val plan = ButtonPlan(listOf(Ring, send))
        val text = plan.encode()
        assertEquals(2, text.lines().size)
        assertEquals("act app%3Aautomations%2Fsend_message?", text.lines()[1].substringBefore("channel"))
        assertEquals(plan, ButtonPlan.decode(text))
        assertEquals(send, ButtonStep.of(send.key))
    }

    @Test fun aListOfBeforeReadsTheSameAndAnUnknownActionLineIsLeftOut() {
        // What an older version stored reads exactly as before (the migration test above stays as it was).
        assertEquals(ButtonPlan(listOf(Ring, ha, ButtonStep.UserPlugin("lap_timer")), setOf("tasker")), ButtonPlan.decode("ring\nplugin:homeassistant\njs:lap_timer\n-tasker"))
        assertEquals(ButtonPlan(listOf(Ring)), ButtonPlan.decode("ring\nact nokey"))
    }

    /**
     * The step that sends the press to Home Assistant is shown under another name and in the Home Assistant group of
     * "Add an action"; what is stored (the plugin's id) and what it does stay: a saved list reads and writes the same.
     */
    @Test fun theHomeAssistantStepKeepsItsStoredIdUnderItsNewName() {
        val stored = "ring\nplugin:home_assistant_mqtt\nact app%3Aautomations%2Fbuzz_watch?buzzes=3\n-tasker"
        val real = Plugin(io.github.excusemi.pulsesquared.providers.ui.ActionGroups.HOME_ASSISTANT_PLUGIN)
        val plan = ButtonPlan.decode(stored)
        assertEquals(ButtonPlan(listOf(Ring, real, buzz), setOf("tasker")), plan)
        assertEquals(stored, plan.encode())
        assertEquals("plugin:home_assistant_mqtt", real.key)
        assertEquals(io.github.excusemi.pulsesquared.plugin.homeassistant.HomeAssistantPlugin.ID, real.id)
        // Still a press plugin's step: it runs while the plugin takes the press, joins by itself, and is added back the same.
        assertEquals(listOf(Ring, real, buzz), plan.resolve(listOf("home_assistant_mqtt")))
        assertEquals(listOf(Ring, real), ButtonPlan().resolve(listOf("home_assistant_mqtt")))
        val out = plan.remove(real, listOf("home_assistant_mqtt"))
        assertEquals(extras + real, out.addable(listOf("home_assistant_mqtt")))
        assertEquals(listOf(Ring, buzz, real), out.add(real, listOf("home_assistant_mqtt")).steps)
    }

    /** "Find my phone" chosen on the page: the ring comes back first, the others keep their order; once is enough. */
    @Test fun findMyPhonePutsTheRingFirst() {
        val plan = ButtonPlan(listOf(tasker, ha))
        val out = plan.addFirst(Ring, listOf("tasker", "homeassistant"))
        assertEquals(listOf(Ring, tasker, ha), out.resolve(listOf("tasker", "homeassistant")))
        assertEquals(out.steps, out.addFirst(Ring, listOf("tasker", "homeassistant")).steps)
        // The ring somewhere else in the list: moved to the top.
        assertEquals(listOf(Ring, tasker), ButtonPlan(listOf(tasker, Ring)).addFirst(Ring, listOf("tasker")).resolve(listOf("tasker")))
    }
}
