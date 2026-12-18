package io.github.excusemi.pulsesquared.conditions

import io.github.excusemi.pulsesquared.phoneevents.PhonePlaces
import io.github.excusemi.pulsesquared.phoneevents.PhoneSource
import io.github.excusemi.pulsesquared.phoneevents.Place
import io.github.excusemi.pulsesquared.providers.builtin.calendar.CalendarFacts
import java.time.DayOfWeek
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The When editor's pure side: rules kept before decode to the same rows and evaluate the same, presets fill the rows,
 * an edit makes the choice Custom (or the preset it now equals), the fact families map to the kept fact keys, and the
 * picker's groups and search.
 */
class WhenEditorTest {
    private val rain = { m: Int -> "$WEATHER_PLUGIN/rain_within_$m" }
    private val pollenKinds = listOf("alder", "birch", "grass", "mugwort", "olive", "ragweed")
    /** The weather plugin's conditions, in its manifest's order. */
    private val weatherIds = listOf(15, 30, 60).map { "rain_within_$it" } + listOf(0, 5, 10).map { "colder_than_$it" } +
        listOf("windy", "air_poor", "pollen_high") + pollenKinds.map { "pollen_high_$it" }
    private val home = Place(PhonePlaces.HOME_ID, "Home", 0.0, 0.0, 150)
    private val office = Place("area:o", "Office", 0.0, 0.0, 200)

    private fun weatherRows() = weatherIds.map { FactRow("$WEATHER_PLUGIN/$it", it, "Weather") }
    private fun calendarRows() = listOf("work", "family").map { FactRow(CalendarFacts.key(it), "In an event of $it", "Calendars") }
    private val haRows = (1..6).map { FactRow("plugin:home_assistant_mqtt/f$it", "Fact $it", "Home Assistant") }

    // Rules as they were kept by the editor before (the JSON of RuleCodec), one of each kind and family.
    private val kept = listOf(
        """{"base":true,"conditions":[{"kind":"ASLEEP","mode":"NOT_WHEN"},{"kind":"DRIVING","mode":"NOT_WHEN"}]}""",
        """{"base":true,"conditions":[{"kind":"TIME","mode":"ONLY_WHEN","start":540,"end":1020},{"kind":"DAYS","mode":"ONLY_WHEN","days":["MONDAY","FRIDAY"]}]}""",
        """{"base":true,"conditions":[{"kind":"IN_AREA","mode":"ONLY_WHEN","id":"home"},{"kind":"AWAY","mode":"NOT_WHEN"},{"kind":"FREE_DAY","mode":"NOT_WHEN"},{"kind":"DND","mode":"NOT_WHEN"}]}""",
        """{"base":false,"conditions":[{"kind":"PROVIDER_FACT","mode":"NOT_WHEN","key":"js:weather/rain_within_30"},{"kind":"PROVIDER_FACT","mode":"ONLY_WHEN","key":"js:weather/colder_than_5"}]}""",
        """{"base":true,"conditions":[{"kind":"PROVIDER_FACT","mode":"ONLY_WHEN","key":"js:weather/pollen_high"},{"kind":"PROVIDER_FACT","mode":"NOT_WHEN","key":"js:weather/pollen_high_birch"},{"kind":"PROVIDER_FACT","mode":"ONLY_WHEN","key":"app:calendar/in_event:work"},{"kind":"PROVIDER_FACT","mode":"ONLY_WHEN","key":"plugin:home_assistant_mqtt/f1"}]}""",
    )

    private val snapshots = listOf(
        ConditionsSnapshot(LocalDateTime.of(2026, 12, 4, 10, 0), asleep = false, driving = false, areas = setOf("home"), dnd = false, worn = true,
            facts = mapOf(rain(30) to false, "js:weather/colder_than_5" to true, "js:weather/pollen_high" to true, "js:weather/pollen_high_birch" to false,
                "app:calendar/in_event:work" to true, "plugin:home_assistant_mqtt/f1" to true)),
        ConditionsSnapshot(LocalDateTime.of(2026, 12, 6, 23, 0), asleep = true, driving = null, areas = emptySet(), dnd = true, worn = true,
            facts = mapOf(rain(30) to true)),
    )

    @Test fun keptRulesBecomeTheSameRowsAndEvaluateTheSame() {
        for (text in kept) {
            val rule = RuleCodec.decode(text)!!
            val choice = WhenChoice(on = true, preset = null, custom = rule)
            // The rows are the kept conditions, in their order, and each finds its entry in the editor.
            assertEquals(rule.conditions, WhenEdit.rule(WhenFeature.ROUTINE, choice).conditions)
            rule.conditions.forEach { c -> assertTrue(WhenPicker.entryId(c).isNotBlank()) }
            // Kept again unchanged, and no different answer at any moment.
            assertEquals(text, RuleCodec.encode(rule))
            for (s in snapshots) assertEquals(When.evaluate(rule, s), When.evaluate(WhenEdit.rule(WhenFeature.ROUTINE, choice), s))
        }
    }

    @Test fun aKeptFamilyFactIsOneRowWithItsValue() {
        assertEquals(WhenPicker.familyId(FactFamily.RAIN), WhenPicker.entryId(Condition.Fact(rain(30))))
        assertEquals(WhenPicker.familyId(FactFamily.CALENDAR), WhenPicker.entryId(Condition.Fact("app:calendar/in_event:work")))
        assertEquals("place", WhenPicker.entryId(Condition.Away()))
        assertEquals("place", WhenPicker.entryId(Condition.InArea("home")))
        assertEquals(WhenPicker.factId("js:weather/windy"), WhenPicker.entryId(Condition.Fact("js:weather/windy")))
        // A new value of the row is another kept key, the mode stays.
        val c = WhenChoice(on = true, preset = null, custom = Rule(listOf(Condition.Fact(rain(30), Mode.NOT_WHEN))))
        val changed = WhenEdit.replace(WhenFeature.ROUTINE, c, 0, Condition.Fact(rain(60), Mode.NOT_WHEN))
        assertEquals("""{"base":true,"conditions":[{"kind":"PROVIDER_FACT","mode":"NOT_WHEN","key":"js:weather/rain_within_60"}]}""", RuleCodec.encode(changed.custom))
    }

    @Test fun theFamiliesMapToTheKeptFactKeys() {
        val families = weatherIds.associateWith { FactFamily.of("$WEATHER_PLUGIN/$it") }
        listOf(15, 30, 60).forEach { assertEquals(FactFamily.RAIN to "$it", families["rain_within_$it"]) }
        listOf(0, 5, 10).forEach { assertEquals(FactFamily.COLD to "$it", families["colder_than_$it"]) }
        assertEquals(FactFamily.POLLEN to FactFamily.ANY, families["pollen_high"])
        pollenKinds.forEach { assertEquals(FactFamily.POLLEN to it, families["pollen_high_$it"]) }
        assertNull(families["windy"])
        assertNull(families["air_poor"])
        // The old built-in weather's keys are no family any more.
        assertNull(FactFamily.of("app:weather/rain_within_15"))
        assertEquals(FactFamily.CALENDAR to "cal:7", FactFamily.of(CalendarFacts.key("cal:7")))
        assertNull(FactFamily.of("plugin:home_assistant_mqtt/f1"))
    }

    @Test fun presetsFillTheRows() {
        for (f in listOf(WhenFeature.STEP_REMINDER, WhenFeature.HOURLY_SIGNAL)) for (p in WhenPresets.of(f)) {
            assertEquals(p.rule.conditions, WhenEdit.rule(f, WhenChoice(on = true, preset = p.id)).conditions)
        }
        assertEquals(emptyList<Condition>(), WhenEdit.rule(WhenFeature.STEP_REMINDER, WhenChoice(on = true, preset = WhenPresets.ALWAYS)).conditions)
    }

    @Test fun editingARowMakesItCustom() {
        val f = WhenFeature.HOURLY_SIGNAL
        val awake = WhenChoice(on = true, preset = "not_asleep")
        // Another mode: Custom, with the preset's conditions as they now are.
        val m = WhenEdit.mode(f, awake, 0, Mode.ONLY_WHEN)
        assertNull(m.preset)
        assertEquals(listOf(Condition.Asleep(Mode.ONLY_WHEN)), m.custom.conditions)
        // A condition added: Custom.
        val added = WhenEdit.add(f, awake, Condition.FreeDay(Mode.NOT_WHEN))
        assertNull(added.preset)
        assertEquals(2, added.custom.conditions.size)
        // The free day removed: that is the "Not asleep" preset, which is chosen.
        assertEquals("not_asleep", WhenEdit.remove(f, added, 1).preset)
        // Everything removed: Always.
        assertEquals(WhenPresets.ALWAYS, WhenEdit.remove(f, WhenEdit.remove(f, added, 1), 0).preset)
        // The same conditions are still that preset.
        assertEquals("not_asleep", WhenEdit.with(f, WhenChoice(on = true), Rule(listOf(Condition.Asleep(Mode.NOT_WHEN)))).preset)
        // A preset chip after Custom keeps the custom rule for later, the switch as it was.
        assertEquals(WhenChoice(on = true, preset = "daytime", custom = m.custom), WhenEdit.preset(m, "daytime"))
    }

    @Test fun thePickerGroupsFamiliesAndProviders() {
        val facts = weatherRows() + calendarRows() + haRows
        val e = WhenPicker.entries(WhenFeature.ROUTINE, facts, Rule(emptyList()))
        // Groups in order, one per plugin after the built-in ones.
        assertEquals(listOf(PickGroup.TIME, PickGroup.YOU, PickGroup.PLACE, PickGroup.CALENDAR, PickGroup.WEATHER, PickGroup.OTHER), e.map { it.group }.distinct())
        assertEquals(listOf("TIME", "YOU", "PLACE", "CALENDAR", "WEATHER", "other:Home Assistant"), WhenPicker.groups(e).map { it.first })
        // Rain 15/30/60 is one entry with its three facts; pollen any and the six kinds one; each calendar one value.
        val rainEntry = e.single { it.family == FactFamily.RAIN }
        assertEquals(listOf(15, 30, 60).map(rain), rainEntry.facts.map { it.key })
        assertEquals(1 + 6, e.single { it.family == FactFamily.POLLEN }.facts.size)
        assertEquals(2, e.single { it.family == FactFamily.CALENDAR }.facts.size)
        val weather = e.filter { it.group == PickGroup.WEATHER }
        assertEquals(listOf(FactFamily.RAIN, FactFamily.COLD, null, null, FactFamily.POLLEN), weather.map { it.family })
        // The tide's facts (app:tide) sit under Weather.
        assertEquals(PickGroup.WEATHER, WhenPicker.groupOf("app:tide/" + io.github.excusemi.pulsesquared.providers.builtin.content.TideFacts.HIGH))
        // Weather has 5 entries, Home Assistant 6: both start closed.
        assertTrue(weather.size > WhenPicker.OPEN_MAX)
        assertTrue(e.count { it.group == PickGroup.OTHER } > WhenPicker.OPEN_MAX)
    }

    @Test fun thePickerOffersOnlyWhatTheFeatureMayUseAndNotTwice() {
        val hourly = WhenPicker.entries(WhenFeature.HOURLY_SIGNAL, weatherRows(), Rule(emptyList()))
        // A free day, asleep and Do Not Disturb as two picks each: as it is, and not.
        assertEquals(listOf(ConditionKind.TIME, ConditionKind.DAYS, ConditionKind.FREE_DAY, ConditionKind.FREE_DAY, ConditionKind.ASLEEP, ConditionKind.ASLEEP,
            ConditionKind.DND, ConditionKind.DND), hourly.filter { it.preset == null }.map { it.kind })
        assertEquals(listOf(Mode.ONLY_WHEN, Mode.NOT_WHEN), hourly.filter { it.kind == ConditionKind.ASLEEP }.map { it.mode })
        val light = WhenPicker.entries(WhenFeature.AUTO_LIGHT, weatherRows(), Rule(emptyList()))
        // Day or night (sun) as two picks: by day, then at night.
        assertEquals(listOf(ConditionKind.TIME, ConditionKind.DAYS, ConditionKind.FREE_DAY, ConditionKind.FREE_DAY, ConditionKind.DARK, ConditionKind.DARK, ConditionKind.NIGHT_WINDOW,
            ConditionKind.ASLEEP, ConditionKind.ASLEEP, ConditionKind.DRIVING, ConditionKind.DRIVING, ConditionKind.IN_AREA), light.filter { it.preset == null }.map { it.kind })
        assertEquals(listOf(WhenPicker.darkId(false), WhenPicker.darkId(true)), light.filter { it.kind == ConditionKind.DARK }.map { it.id })
        // Asleep and a fact of its own are set already; a place and a family may come again with another value.
        val rule = Rule(listOf(Condition.Asleep(Mode.NOT_WHEN), Condition.InArea("home"), Condition.Fact(rain(30)), Condition.Fact("js:weather/windy")))
        val ids = WhenPicker.entries(WhenFeature.ROUTINE, weatherRows(), rule).map { it.id }
        assertTrue(WhenPicker.kindId(ConditionKind.ASLEEP) !in ids)
        assertTrue("nor its other way", WhenPicker.modeId(ConditionKind.ASLEEP, Mode.NOT_WHEN) !in ids)
        assertTrue(WhenPicker.factId("js:weather/windy") !in ids)
        assertTrue("place" in ids)
        assertTrue(WhenPicker.familyId(FactFamily.RAIN) in ids)
    }

    @Test fun theCommonGroupIsThePresets() {
        val e = WhenPicker.entries(WhenFeature.STEP_REMINDER, emptyList(), Rule(emptyList()))
        assertEquals(WhenPresets.of(WhenFeature.STEP_REMINDER).map { it.id }, e.filter { it.group == PickGroup.COMMON }.map { it.preset })
        assertEquals(PickGroup.COMMON, e.first().group)
        // A preset adds no condition: it replaces them (the editor asks first).
        assertNull(WhenPicker.make(e.first(), emptyList()))
        assertTrue(e.any { it.preset == WhenPresets.ALWAYS })
    }

    @Test fun searchMatchesNamesGroupsAndValues() {
        val e = WhenPicker.entries(WhenFeature.ROUTINE, weatherRows() + haRows, Rule(emptyList()))
        val texts = { x: PickEntry ->
            listOf(x.family?.name ?: x.kind?.name ?: x.fact?.name.orEmpty(), x.provider ?: x.group.name) + x.facts.map { it.name }
        }
        assertEquals(listOf(FactFamily.RAIN), WhenPicker.search(e, "RAIN", texts).map { it.family })
        assertEquals(6, WhenPicker.search(e, "home assistant", texts).size)
        assertEquals(e, WhenPicker.search(e, "  ", texts))
        // Words in any order, accents aside.
        assertEquals(listOf("plugin:home_assistant_mqtt/f3"), WhenPicker.search(e, "3 fäct", texts).map { it.fact?.key })
        assertEquals(emptyList<PickEntry>(), WhenPicker.search(e, "nothing like it", texts))
    }

    @Test fun aPickedEntryStartsSensibly() {
        fun entry(k: ConditionKind) = PickEntry(WhenPicker.kindId(k), PickGroup.YOU, kind = k)
        assertEquals(Condition.Asleep(Mode.NOT_WHEN), WhenPicker.make(entry(ConditionKind.ASLEEP), emptyList()))
        assertEquals(Condition.TimeWindow(540, 1020), WhenPicker.make(entry(ConditionKind.TIME), emptyList()))
        assertEquals(5, (WhenPicker.make(entry(ConditionKind.DAYS), emptyList()) as Condition.Days).days.size)
        assertTrue(DayOfWeek.SATURDAY !in (WhenPicker.make(entry(ConditionKind.DAYS), emptyList()) as Condition.Days).days)
        // The place: home first, else the first area, else away from all of them.
        assertEquals(Condition.InArea(PhonePlaces.HOME_ID), WhenPicker.make(entry(ConditionKind.IN_AREA), listOf(office, home)))
        assertEquals(Condition.InArea("area:o"), WhenPicker.make(entry(ConditionKind.IN_AREA), listOf(office)))
        assertEquals(Condition.Away(), WhenPicker.make(entry(ConditionKind.IN_AREA), emptyList()))
        val rainEntry = WhenPicker.entries(WhenFeature.ROUTINE, weatherRows(), Rule(emptyList())).single { it.family == FactFamily.RAIN }
        assertEquals(Condition.Fact(rain(15)), WhenPicker.make(rainEntry, emptyList()))
        assertEquals(PhoneSource.SLEEP, WhenPicker.source(ConditionKind.ASLEEP))
        assertEquals(PhoneSource.HOME, WhenPicker.source(ConditionKind.AWAY))
        assertNull(WhenPicker.source(ConditionKind.TIME))
    }

    @Test fun aConditionPickedForASettingsCaseHoldsAsPicked() {
        fun entry(k: ConditionKind) = PickEntry(WhenPicker.kindId(k), PickGroup.YOU, kind = k)
        listOf(WhenFeature.ROUTINE, WhenFeature.ROUTINE_FACE, WhenFeature.AUTO_LIGHT).forEach { f ->
            assertEquals(Condition.Dnd(Mode.ONLY_WHEN), WhenPicker.make(entry(ConditionKind.DND), emptyList(), f))
            assertEquals(Condition.Asleep(Mode.ONLY_WHEN), WhenPicker.make(entry(ConditionKind.ASLEEP), emptyList(), f))
            assertEquals(Condition.Driving(Mode.ONLY_WHEN), WhenPicker.make(entry(ConditionKind.DRIVING), emptyList(), f))
            assertEquals(Condition.FreeDay(Mode.ONLY_WHEN), WhenPicker.make(entry(ConditionKind.FREE_DAY), emptyList(), f))
        }
        // A plain rule keeps its start: "not when".
        assertEquals(Condition.Asleep(Mode.NOT_WHEN), WhenPicker.make(entry(ConditionKind.ASLEEP), emptyList(), WhenFeature.STEP_REMINDER))
    }
}
