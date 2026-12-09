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
 * A JS plugin's conditions and calendars (plugin interface 0.4.19): manifest.yaml `provides.conditions` and
 * `provides.calendars` read and checked, `conditions.set` and `calendars.publish` passed to the host only for declared
 * ids and valid values, older plugins still loading, and what the app's adapter reads.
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
          conditions:
            - id: on_call
              name: cond_on_call
              description: You are on call
              validMinutes: 30
            - id: rain_soon
              name: Rain soon
          calendars:
            - id: shifts
              name: Shifts
        strings:
          en:
            cond_on_call: On call
          nl:
            cond_on_call: Van wacht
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

    @Test fun theManifestDeclaresConditionsAndCalendars() {
        val m = (ManifestParser.parse(manifest) as ManifestResult.Ok).manifest
        assertEquals(listOf("on_call", "rain_soon"), m.conditions.map { it.id })
        assertEquals(listOf(30, null), m.conditions.map { it.validMinutes })
        assertEquals("You are on call", m.conditions[0].description)
        assertEquals(listOf("shifts" to "Shifts"), m.calendars.map { it.id to it.name })
    }

    @Test fun aWrongDeclarationNamesItsField() {
        assertTrue(errors("  conditions:\n    - id: A\n      name: A\n").single().startsWith("provides.conditions[0].id:"))
        assertTrue(errors("  conditions:\n    - id: a\n      name: A\n      validMinutes: 0\n").single().startsWith("provides.conditions[0].validMinutes:"))
        assertTrue(errors("  conditions:\n    - id: a\n      name: A\n      urgent: true\n").single().startsWith("provides.conditions[0].urgent: unknown field"))
        assertTrue(errors("  conditions:\n    - id: a\n      name: A\n    - id: a\n      name: B\n").single().contains("a twice"))
        assertTrue(errors("  calendars:\n    - id: c\n").single().startsWith("provides.calendars[0].name:"))
        assertTrue(errors("  calendars: shifts\n").single().startsWith("provides.calendars:"))
    }

    @Test fun anOlderInterfaceCannotDeclareThemButStillLoads() {
        assertTrue(errors("  conditions:\n    - id: a\n      name: A\n", spi = "0.4.18").single().contains("needs spi: 0.4.19"))
        assertTrue(errors("  calendars:\n    - id: a\n      name: A\n", spi = "0.4.18").single().contains("needs spi: 0.4.19"))
        // Plugins of 0.4.17 and 0.4.18 keep loading on this host.
        assertTrue(ManifestParser.parse("id: x\nname: X\nversion: 1\nspi: 0.4.17\n") is ManifestResult.Ok)
        assertTrue(ManifestParser.parse("id: x\nname: X\nversion: 1\nspi: 0.4.18\npermissions:\n  actions: [watch.notify]\nprovides:\n  sources:\n    - id: a\n      name: A\n") is ManifestResult.Ok)
        assertTrue(PluginApi.compatible("0.4.17") && PluginApi.compatible("0.4.18"))
    }

    @Test fun setPassesTrueFalseAndUnknown() {
        val ran = run("on('WATCH_BUTTON_PRESSED', () => { conditions.set('on_call', true); conditions.set('rain_soon', false, { validMinutes: 15 }); conditions.set('on_call', null); });")
        assertEquals(
            listOf(Triple("on_call", true, 30 * 60_000L), Triple("rain_soon", false, 15 * 60_000L), Triple("on_call", null, 30 * 60_000L)),
            ran.host.conditions,
        )
    }

    @Test fun anUndeclaredIdOrAnotherValueIsRefused() {
        val ran = run(
            "on('WATCH_BUTTON_PRESSED', () => {" +
                " try { conditions.set('nope', true); } catch (e) { log('A ' + e.message); }" +
                " try { conditions.set('on_call', 'yes'); } catch (e) { log('B ' + e.message); }" +
                " try { conditions.set('on_call', true, { validMinutes: -5 }); } catch (e) { log('C ' + e.message); } });",
        )
        assertEquals(emptyList<Any>(), ran.host.conditions)
        assertTrue(ran.runs, ran.runs.contains("A conditions.set: id is one of on_call, rain_soon"))
        assertTrue(ran.runs, ran.runs.contains("B conditions.set(id, value): value is true, false or null"))
        assertTrue(ran.runs, ran.runs.contains("C conditions.set: validMinutes"))
    }

    @Test fun aPluginWithoutConditionsCannotSetOne() {
        val m = (ManifestParser.parse("id: x\nname: X\nversion: 1\nspi: ${PluginApi.VERSION}\n") as ManifestResult.Ok).manifest
        val e = runCatching { JsProvides.set(m, "{\"id\":\"a\",\"value\":true}") }.exceptionOrNull()
        assertTrue(e?.message.orEmpty(), e is JsRefused && e.message!!.contains("not declared"))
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

    @Test fun theAdapterReadsConditionsAndCalendarsInTheAppsLanguage() {
        val ran = run("on('WATCH_BUTTON_PRESSED', () => {});")
        val p = JsRuntimePlugin.providedSources()?.single { it.id == "rota" }!!
        assertFalse("no watch.notify: no source of its own", p.notifies)
        // FakeHost's locale is nl-BE.
        assertEquals(listOf("Van wacht", "Rain soon"), p.conditions.map { it.name })
        assertEquals(listOf("shifts"), p.calendars.map { it.id })
        runBlocking { ran.rt.deactivate() }
    }
}
