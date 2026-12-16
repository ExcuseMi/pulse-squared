package io.github.excusemi.pulsesquared.plugin.jsruntime

import io.github.excusemi.pulsesquared.plugin.api.ActorType
import io.github.excusemi.pulsesquared.plugin.api.EventActor
import io.github.excusemi.pulsesquared.plugin.api.EventKind
import io.github.excusemi.pulsesquared.plugin.api.EventRecord
import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A JS plugin's routines declarations and calls (plugin interface 0.5.0) and its calendars: manifest.yaml `provides`
 * read and checked, `facts.set`, `moments.publish`, `triggers.*`, `options.set`, `routines.uses` and
 * `calendars.publish` passed to the host only for declared ids and valid values, and what the app's adapter reads.
 */
class ProvidesServiceTest {
    private val w = WatchId("gshock-aabbccddeeff")
    private val press = WatchEvent.Logged(
        EventRecord("e1", EventKind.WATCH_BUTTON_PRESSED, EventActor(ActorType.WATCH, w.key, "Watch"), 1_000L, "UTC", w, null, null, 0, null, null, emptyMap(), null, null, null, null, null, null),
    )

    private val manifest = """
        id: rota
        name: Rota
        version: 1.0.0
        spi: ${PluginApi.VERSION}
        permissions:
          events: [WATCH_BUTTON_PRESSED]
        provides:
          facts:
            - {id: on_call, type: bool, validMinutes: 30}
            - {id: next_at, type: time}
            - {id: level, type: enum, options: [low, high]}
          conditions:
            - {id: on_call, fact: on_call, name: cond_on_call, sentence: cond_on_call_s, notSentence: cond_on_call_not, line: cond_on_call_l, notLine: cond_on_call_l_not}
            - {id: soon, fact: next_at, op: within, name: Soon, sentence: "soon within {n}",
               params: [{id: n, type: duration, picks: [5, 15], default: 15, label: Within}]}
          moments:
            - id: shift
              group: agenda
              name: Shift
              sentence: "If a shift starts within {before}"
              lead: before
              tolerance: 10
              params:
                - {id: kinds, type: enum, multi: true, options: [any, early, late], labels: k_, default: [any], label: Kinds}
                - {id: before, type: duration, picks: [0, 15], default: 15, label: Before}
                - {id: who, type: enum, dynamic: true, label: Who}
              values: [{id: start, type: time, label: Start}, {id: title, type: text, label: Title}]
          triggers:
            - {id: paged, shape: mirror, group: messages, name: Paged, sentence: "If you are paged", values: [{id: text, type: text, label: Text}]}
            - {id: busy, name: Busy, sentence: "If busy for {minutes}", params: [{id: minutes, type: duration, picks: [10, 20], match: plugin, label: Minutes}]}
          actions:
            - {id: ack, name: Acknowledge, params: [{id: note, type: text, label: Note}]}
          suggestions:
            - id: shift_soon
              group: agenda
              title: sg_shift
              routine:
                trigger: {key: shift, args: {before: 15}}
                conditions: [{key: "app:sleep/asleep", not: true}]
                steps: [{key: "app:watch/message", args: {title: sg_shift, text: "{title} {start}"}}]
          calendars:
            - id: shifts
              name: Shifts
        strings:
          en:
            cond_on_call: On call
            cond_on_call_s: I am on call
            cond_on_call_not: I am not on call
            cond_on_call_l: I am on call
            cond_on_call_l_not: I am not on call
            sg_shift: Shift soon
            k_early: Early
          nl:
            cond_on_call: Van wacht
            cond_on_call_s: ik van wacht ben
            cond_on_call_not: ik niet van wacht ben
            cond_on_call_l: Ik ben van wacht
            cond_on_call_l_not: Ik ben niet van wacht
            sg_shift: Dienst begint
            k_early: Vroeg
    """.trimIndent() + "\n"

    private class Ran(val host: FakeHost, val rt: JsRuntimePlugin) {
        val runs get() = rt.views["rota"]?.runs.toString()
    }

    private fun run(code: String): Ran = runBlocking {
        val host = FakeHost()
        UserPluginStore(host.storage()).save(
            StoredPlugin("rota", PluginFiles(mapOf(Manifest.FILE to manifest, "index.js" to code)), on = true, approved = setOf("event:WATCH_BUTTON_PRESSED")),
        )
        val rt = JsRuntimePlugin(QuickJsEngine()) { 5_000L }
        rt.activate(host)
        rt.onEvent(press)
        Ran(host, rt)
    }

    private fun errors(provides: String, spi: String = PluginApi.VERSION) =
        (ManifestParser.parse("id: x\nname: X\nversion: 1\nspi: $spi\nprovides:\n$provides") as ManifestResult.Invalid).errors.map { "${it.field}: ${it.message}" }

    @Test fun theManifestDeclaresRoutinesAndCalendars() {
        val m = (ManifestParser.parse(manifest) as ManifestResult.Ok).manifest
        val r = m.routines
        assertEquals(listOf("on_call" to "bool", "next_at" to "time", "level" to "enum"), r.facts.map { it.id to it.type })
        assertEquals(listOf("on_call" to null, "soon" to "within"), r.conditions.map { it.id to it.op })
        assertEquals(listOf("shift" to "moment", "paged" to "mirror", "busy" to "event"), r.triggers.map { it.id to it.shape })
        val shift = r.trigger("shift")!!
        assertEquals("before", shift.lead)
        assertEquals(10, shift.tolerance)
        assertEquals(listOf("any"), shift.params[0].default)
        assertEquals("k_early", shift.params[0].optionLabels["early"])
        assertTrue(shift.params[2].dynamic)
        assertEquals("plugin", r.trigger("busy")!!.params.single().match)
        assertEquals(listOf("ack"), r.actions.map { it.id })
        assertTrue(r.suggestions.single().routine.contains("\"key\":\"shift\""))
        assertEquals(listOf("shifts" to "Shifts"), m.calendars.map { it.id to it.name })
    }

    @Test fun aWrongDeclarationNamesItsField() {
        assertTrue(errors("  facts:\n    - {id: A}\n").single().startsWith("provides.facts[0].id:"))
        assertTrue(errors("  facts:\n    - {id: a, type: colour}\n").single().startsWith("provides.facts[0].type:"))
        assertTrue(errors("  facts:\n    - {id: a, validMinutes: 0}\n").single().startsWith("provides.facts[0].validMinutes:"))
        assertTrue(errors("  facts:\n    - {id: a}\n  conditions:\n    - {id: c, fact: b, name: C}\n").single().contains("b is not one of provides.facts"))
        assertTrue(errors("  facts:\n    - {id: a, type: number}\n  conditions:\n    - {id: c, fact: a, name: C}\n").single().contains("is compared"))
        assertTrue(errors("  facts:\n    - {id: a, type: number}\n  conditions:\n    - {id: c, fact: a, op: within, name: C, params: [{id: n, type: duration, label: N}]}\n").single().contains("within compares a time fact"))
        assertTrue(errors("  moments:\n    - {id: m, name: M, lead: x}\n").single().contains("x is not a duration param"))
        assertTrue(errors("  triggers:\n    - {id: t, shape: moment, name: T}\n").single().startsWith("provides.triggers[0].shape:"))
        assertTrue(errors("  triggers:\n    - {id: t, name: T, params: [{id: p, type: colour, label: P}]}\n").single().startsWith("provides.triggers[0].params[0].type:"))
        assertTrue(errors("  triggers:\n    - {id: t, name: T, params: [{id: p, type: text, match: plugin, label: P}]}\n").single().contains("match plugin is for"))
        assertTrue(errors("  sources:\n    - id: a\n      name: A\n").single().startsWith("provides.sources: unknown field"))
        assertTrue(errors("  calendars:\n    - id: c\n").single().startsWith("provides.calendars[0].name:"))
        assertTrue(errors("  calendars: shifts\n").single().startsWith("provides.calendars:"))
    }

    @Test fun anOlderInterfaceIsRefused() {
        assertTrue(errors("  calendars:\n    - id: a\n      name: A\n", spi = "0.4.28").any { it.startsWith("spi:") })
        assertFalse(PluginApi.compatible("0.4.28"))
    }

    @Test fun theCallsReachTheHostChecked() {
        val ran = run(
            "on('WATCH_BUTTON_PRESSED', () => {" +
                " facts.set('on_call', true); facts.set('next_at', new Date(5000), { validMinutes: 15 }); facts.set('level', null);" +
                " moments.publish('shift', [{ key: 's1', at: 60000, attrs: { kinds: ['early'] }, values: { start: 60000, title: 'Early' } }]);" +
                " triggers.fire('paged', { key: 'p1', values: { text: 'Call' } }); triggers.update('paged', { key: 'p1' }); triggers.end('paged', 'p1');" +
                " options.set('shift', 'who', [{ id: 'a', label: 'Ann' }]);" +
                " log('uses ' + JSON.stringify(routines.uses('busy'))); });",
        )
        val calls = ran.host.routineCalls
        assertEquals(listOf("facts.set", "facts.set", "facts.set", "moments.publish", "triggers.fire", "triggers.update", "triggers.end", "options.set", "routines.uses"), calls.map { it.first })
        assertTrue(calls[0].second, calls[0].second.contains("\"value\":true") && calls[0].second.contains("\"validMs\":1800000"))
        assertTrue(calls[1].second, calls[1].second.contains("\"value\":5000") && calls[1].second.contains("\"type\":\"time\""))
        assertTrue(calls[3].second, calls[3].second.contains("\"at\":60000") && calls[3].second.contains("\"start\":\"60000\""))
        // One watch at a time: no watch on the fire, so a routine runs for its own watches.
        assertFalse(calls[4].second, calls[4].second.contains("\"watch\""))
        assertTrue(ran.runs, ran.runs.contains("uses [{\"minutes\":\"10\"}]"))
    }

    @Test fun aFactSetAsItStartsMeetsTheDeclaredConditions() = runBlocking {
        val host = FakeHost()
        // What the app checks a fact against while it is set: the plugin listed as running, with its declared conditions.
        val seen = mutableListOf<String>()
        host.onRoutineCall = { name ->
            val p = JsRuntimePlugin.providedSources()?.singleOrNull { it.id == "rota" }
            seen += "$name ${p?.running} ${p?.routines?.conditions?.map { it.id }}"
        }
        UserPluginStore(host.storage()).save(
            StoredPlugin("rota", PluginFiles(mapOf(Manifest.FILE to manifest, "index.js" to
                "on('PLUGIN_STARTED', () => { facts.set('on_call', true); });")),
                on = true, approved = setOf("event:WATCH_BUTTON_PRESSED")),
        )
        val rt = JsRuntimePlugin(QuickJsEngine()) { 5_000L }
        rt.activate(host)
        assertEquals(listOf("facts.set true [on_call, soon]"), seen)
        assertEquals(listOf("facts.set"), host.routineCalls.map { it.first })
        rt.deactivate()
    }

    @Test fun anUndeclaredIdOrAnotherValueIsRefused() {
        val ran = run(
            "on('WATCH_BUTTON_PRESSED', () => {" +
                " try { facts.set('nope', true); } catch (e) { log('A ' + e.message); }" +
                " try { facts.set('on_call', 'yes'); } catch (e) { log('B ' + e.message); }" +
                " try { facts.set('level', 'mid'); } catch (e) { log('C ' + e.message); }" +
                " try { moments.publish('paged', []); } catch (e) { log('D ' + e.message); }" +
                " try { triggers.fire('shift', { key: 'x' }); } catch (e) { log('E ' + e.message); }" +
                " try { triggers.update('busy', { key: 'x' }); } catch (e) { log('F ' + e.message); }" +
                " try { moments.publish('shift', [{ key: 'x', at: 1, attrs: { size: ['l'] } }]); } catch (e) { log('G ' + e.message); }" +
                " try { triggers.fire('paged', { key: 'x', values: { who: 'me' } }); } catch (e) { log('H ' + e.message); }" +
                " try { options.set('shift', 'kinds', []); } catch (e) { log('I ' + e.message); } });",
        )
        assertEquals(listOf<Any>(), ran.host.routineCalls)
        assertTrue(ran.runs, ran.runs.contains("A facts.set: id is one of on_call, next_at, level"))
        assertTrue(ran.runs, ran.runs.contains("B facts.set: on_call is true, false or null"))
        assertTrue(ran.runs, ran.runs.contains("C facts.set: level is one of low, high"))
        assertTrue(ran.runs, ran.runs.contains("D moments.publish: trigger is one of shift"))
        assertTrue(ran.runs, ran.runs.contains("E triggers.fire: trigger is one of paged, busy"))
        assertTrue(ran.runs, ran.runs.contains("F triggers.update: busy is not a mirror trigger"))
        assertTrue(ran.runs, ran.runs.contains("G moments.publish: list[0].attrs: size is not a param of shift"))
        assertTrue(ran.runs, ran.runs.contains("H triggers.fire.values: who is not declared"))
        assertTrue(ran.runs, ran.runs.contains("I options.set: kinds is not a dynamic enum"))
    }

    @Test fun watchNotifyAndTheOldCallsAreGone() {
        val ran = run(
            "on('WATCH_BUTTON_PRESSED', () => {" +
                " log('notify ' + typeof watch.notify); log('rhythm ' + typeof watch.rhythm); log('sources ' + typeof sources); log('conditions ' + typeof conditions); });",
        )
        assertTrue(ran.runs, ran.runs.contains("notify undefined") && ran.runs.contains("rhythm undefined"))
        assertTrue(ran.runs, ran.runs.contains("sources undefined") && ran.runs.contains("conditions undefined"))
        assertTrue(errors("  calendars: []\npermissions:\n  actions: [watch.notify]\n").any { it.contains("unknown action watch.notify") })
    }

    @Test fun publishGivesTheEventsInTheShapeOfCalendarEvents() {
        val ran = run(
            "on('WATCH_BUTTON_PRESSED', () => { calendars.publish('shifts', 'My shifts', [" +
                "{ id: 'a', title: 'Early', start: 3600000, end: 7200000, location: 'Ward 3', reminders: [15] }," +
                "{ id: 'b', title: 'Hand in rota', start: new Date(86400000), todo: true }," +
                "{ id: 'c', title: 'Leave', start: 0, end: 172800000, allDay: true } ]); });",
        )
        val (id, name, events) = ran.host.calendarsPublished.single()
        assertEquals("shifts" to "My shifts", id to name)
        assertEquals(listOf("a", "b", "c"), events.map { it.id })
        assertEquals(listOf(3_600_000L, 7_200_000L, "Ward 3", listOf(15)), events[0].let { listOf(it.start, it.end, it.location, it.reminders) })
        assertTrue(events[1].todo)
        assertEquals("a to-do ends at its due moment", events[1].start, events[1].end)
        assertTrue(events[2].allDay)
    }

    @Test fun aBadEventOrAnUndeclaredCalendarIsRefused() {
        val ran = run(
            "on('WATCH_BUTTON_PRESSED', () => {" +
                " try { calendars.publish('other', null, []); } catch (e) { log('A ' + e.message); }" +
                " try { calendars.publish('shifts', null, [{ id: 'x', title: 'T', start: 10, end: 5 }]); } catch (e) { log('B ' + e.message); }" +
                " try { calendars.publish('shifts', null, [{ id: 'x', title: 'T', start: 1, end: 2 }, { id: 'x', title: 'U', start: 1, end: 2 }]); } catch (e) { log('C ' + e.message); }" +
                " try { calendars.publish('shifts', null, [{ title: 'T', start: 1, end: 2 }]); } catch (e) { log('D ' + e.message); } });",
        )
        assertEquals(emptyList<Any>(), ran.host.calendarsPublished)
        assertTrue(ran.runs, ran.runs.contains("A calendars.publish: id is one of shifts"))
        assertTrue(ran.runs, ran.runs.contains("B calendars.publish: events[0].end before its start"))
        assertTrue(ran.runs, ran.runs.contains("C calendars.publish: events[1].id x twice"))
        assertTrue(ran.runs, ran.runs.contains("D calendars.publish: events[0].id missing"))
    }

    @Test fun theAdapterReadsRoutinesAndCalendarsInTheAppsLanguage() {
        val ran = run("on('WATCH_BUTTON_PRESSED', () => {});")
        val p = JsRuntimePlugin.providedSources()?.single { it.id == "rota" }!!
        // FakeHost's locale is nl-BE.
        assertEquals(listOf("Van wacht", "Soon"), p.routines.conditions.map { it.name })
        // After "Alleen als" and standing alone (a row): no line, the sentence stands.
        assertEquals(listOf("ik niet van wacht ben" to "Ik ben niet van wacht", "soon within {n}" to ""), p.routines.conditions.map { it.notSentence to it.notLine })
        assertEquals("Vroeg", p.routines.trigger("shift")!!.params[0].optionLabels["early"])
        assertEquals("Dienst begint", p.routines.suggestions.single().title)
        assertTrue(p.routines.suggestions.single().routine, p.routines.suggestions.single().routine.contains("\"title\":\"Dienst begint\""))
        assertEquals(listOf("shifts"), p.calendars.map { it.id })
        runBlocking { ran.rt.deactivate() }
    }
}
