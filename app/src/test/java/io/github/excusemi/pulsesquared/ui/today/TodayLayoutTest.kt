package io.github.excusemi.pulsesquared.ui.today

import io.github.excusemi.pulsesquared.ui.today.TodayCards.ACTIVE
import io.github.excusemi.pulsesquared.ui.today.TodayCards.BREATHING
import io.github.excusemi.pulsesquared.ui.today.TodayCards.CARDIO
import io.github.excusemi.pulsesquared.ui.today.TodayCards.DISTANCE
import io.github.excusemi.pulsesquared.ui.today.TodayCards.ENERGY
import io.github.excusemi.pulsesquared.ui.today.TodayCards.HEART
import io.github.excusemi.pulsesquared.ui.today.TodayCards.HOURS
import io.github.excusemi.pulsesquared.ui.today.TodayCards.HRV
import io.github.excusemi.pulsesquared.ui.today.TodayCards.INSIGHT
import io.github.excusemi.pulsesquared.ui.today.TodayCards.NIGHT
import io.github.excusemi.pulsesquared.ui.today.TodayCards.RECOVERY
import io.github.excusemi.pulsesquared.ui.today.TodayCards.STEPS
import io.github.excusemi.pulsesquared.ui.today.TodayCards.TABLE
import io.github.excusemi.pulsesquared.ui.today.TodayCards.TIDE
import io.github.excusemi.pulsesquared.ui.today.TodayCards.TIMELINE
import io.github.excusemi.pulsesquared.ui.today.TodayCards.TRENDS
import io.github.excusemi.pulsesquared.ui.today.TodayCards.WORKOUT
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.WatchStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Today's rows: the standard ones, an older layout as rows, moves (between, beside, swap), hide and show, and the store per watch. */
class TodayLayoutTest {
    private val stress = TodayCards.plugin("jsruntime", "stress", "stress")
    private val chart = TodayCards.plugin("weather", null, "chart")
    private val all = TodayCards.ALL + listOf(stress, chart)
    private val most: (String) -> Int = { if (it in TodayCards.FULL_ONLY || it == chart) 1 else if (TodayCards.isPlugin(it)) 2 else 3 }

    private fun shown(l: StoredLayout?, available: List<String> = all) = TodayCards.visible(TodayCards.complete(l, available, most), available, most)
    private fun rows(vararg r: List<String>, hidden: Set<String> = emptySet()) = TodayLayout(r.toList(), hidden)
    private fun drop(l: TodayLayout, id: String, d: Drop, available: List<String> = l.rows.flatten()) = TodayCards.drop(l, TodayCards.visible(l, available, most), id, d, most)
    private val a = DISTANCE; private val b = ENERGY; private val c = ACTIVE; private val d = NIGHT; private val e = HRV

    @Test fun nothingSavedShowsTheStandardRowsAndThePluginCards() {
        assertEquals(listOf(listOf(STEPS), listOf(DISTANCE, ENERGY, ACTIVE), listOf(NIGHT, RECOVERY, CARDIO), listOf(HEART), listOf(TIMELINE), listOf(HOURS), listOf(BREATHING),
            listOf(WORKOUT), listOf(TIDE), listOf(stress), listOf(chart), listOf(TRENDS), listOf(TABLE), listOf(INSIGHT)), shown(null))
        assertEquals(TodayCards.EXTRA, TodayCards.hidden(TodayCards.complete(null, all, most), all))
    }

    @Test fun onceSavedANewCardWaitsHidden() {
        val saved = TodayCards.complete(null, all - stress, most)
        val l = TodayCards.complete(StoredLayout.decode(saved.encode()), all, most)
        assertTrue(stress !in TodayCards.visible(l, all, most).flatten())
        assertTrue(stress in TodayCards.hidden(l, all))
        assertEquals(l, TodayCards.complete(l, all, most))
    }

    @Test fun aPluginsCardThatWasNotThereYetAtTheFirstChangeShowsWhenItComes() {
        val on = setOf(TodayCards.pluginStart("jsruntime", "stress"), TodayCards.pluginStart("weather", null))
        // The app has just started: neither plugin runs, and the person hides a card.
        val saved = TodayCards.hide(TodayCards.complete(null, TodayCards.ALL, most, on), HRV)
        val stored = StoredLayout.decode(TodayCards.hide(saved, NIGHT).encode())
        assertEquals(on, (stored as TodayLayout).waiting)
        // One comes: it shows where the standard layout has it; the other is still waited for, also after a next change.
        val l = TodayCards.complete(stored, TodayCards.ALL + stress, most, on)
        val vis = TodayCards.visible(l, all, most)
        assertEquals(vis.indexOf(listOf(TIDE)) + 1, vis.indexOf(listOf(stress)))
        val moved = TodayCards.drop(l, vis, HEART, Drop.Between(STEPS), most)
        assertEquals(setOf(TodayCards.pluginStart("weather", null)), moved.waiting)
        assertTrue(chart in TodayCards.visible(TodayCards.complete(moved, all, most, on), all, most).flatten())
        // A plugin turned on long after, and a second plugin of the same runtime, wait hidden as before.
        val other = TodayCards.plugin("jsruntime", "stress2", "stress2")
        val later = TodayCards.complete(stored, TodayCards.ALL + other, most, on + TodayCards.pluginStart("jsruntime", "stress2"))
        assertTrue(other in later.hidden)
        // Hidden by the person: it stays so.
        assertTrue(stress in TodayCards.complete(StoredLayout.decode(TodayCards.hide(l, stress).encode()), all, most, on).hidden)
        // All there at the first change: nothing is waited for.
        assertEquals(emptySet<String>(), TodayCards.complete(null, all, most, on).waiting)
    }

    // ---- a layout of an earlier release

    private val old = """[{"id":"heart","shown":true,"width":"full"},{"id":"night","shown":true,"width":"half"},{"id":"workout","shown":true,"width":"half"},""" +
        """{"id":"steps","shown":true,"width":"full"},{"id":"breathing","shown":true,"width":"full"},{"id":"tide","shown":true,"width":"half"},""" +
        """{"id":"trends","shown":false,"width":"full"},{"id":"table","shown":true,"width":"full"},{"id":"insight","shown":true,"width":"full"}]"""

    @Test fun anOlderLayoutKeepsItsOrderPairsAndHiddenCards() {
        val l = StoredLayout.decode(old)
        // The steps number was always at the top with the three under it; its card further down was the steps per hour.
        assertEquals(listOf(listOf(STEPS), listOf(DISTANCE, ENERGY, ACTIVE), listOf(HEART), listOf(NIGHT, WORKOUT), listOf(HOURS), listOf(BREATHING), listOf(TIDE), listOf(TABLE), listOf(INSIGHT)),
            shown(l, TodayCards.ALL))
        assertEquals(setOf(TRENDS, TIMELINE, RECOVERY, CARDIO) + TodayCards.EXTRA, TodayCards.hidden(TodayCards.complete(l, TodayCards.ALL, most), TodayCards.ALL).toSet())
        // Undo puts back the same stored text.
        assertEquals(old, l!!.encode())
    }

    @Test fun anOlderLayoutPairsAsItDidAroundACardThatIsNotThere() {
        val l = OldLayout(listOf(OldPlace(STEPS), OldPlace(NIGHT, half = true), OldPlace(TIDE), OldPlace(TRENDS, shown = false), OldPlace(WORKOUT, half = true), OldPlace(stress, half = true)))
        // The tide card between them is only not there now: they were not a pair and do not become one.
        assertEquals(listOf(listOf(HOURS), listOf(NIGHT), listOf(WORKOUT, stress)), shown(l, all - TIDE).drop(2))
        // The first of three halves is not there now: the other two do not pair instead.
        val halves = OldLayout(listOf(OldPlace(STEPS), OldPlace(stress, half = true), OldPlace(NIGHT, half = true), OldPlace(WORKOUT, half = true)))
        assertEquals(listOf(listOf(HOURS), listOf(NIGHT), listOf(WORKOUT)), shown(halves, all - stress).drop(2))
        assertEquals(listOf(listOf(HOURS), listOf(stress, NIGHT), listOf(WORKOUT)), shown(halves).drop(2))
        assertEquals(listOf(listOf(HOURS), listOf(NIGHT), listOf(TIDE), listOf(WORKOUT, stress)), shown(l).drop(2))
        // A card that can not be half never was: its stored half was shown full.
        assertEquals(listOf(listOf(TABLE), listOf(NIGHT)), shown(OldLayout(listOf(OldPlace(TABLE, half = true), OldPlace(NIGHT, half = true)))))
    }

    @Test fun anOlderLayoutWithTheStepsHiddenHidesAllOfThem() {
        val l = TodayCards.complete(OldLayout(listOf(OldPlace(STEPS, shown = false), OldPlace(NIGHT))), all, most)
        assertEquals(listOf(listOf(NIGHT)), TodayCards.visible(l, all, most))
        assertTrue(TodayCards.hidden(l, all).containsAll(listOf(STEPS, DISTANCE, ENERGY, ACTIVE, HOURS)))
    }

    @Test fun breathingFollowsTheHeartCardInALayoutFromBeforeIt() {
        assertEquals(listOf(listOf(HEART), listOf(BREATHING), listOf(HOURS)), shown(OldLayout(listOf(OldPlace(HEART), OldPlace(STEPS)))).drop(2))
        assertTrue(BREATHING !in shown(OldLayout(listOf(OldPlace(HEART, shown = false), OldPlace(STEPS)))).flatten())
    }

    @Test fun aCardThatIsGoneFromTheAppLeavesNoGap() {
        val l = OldLayout(listOf(OldPlace(NIGHT, half = true), OldPlace("day"), OldPlace(WORKOUT, half = true)))
        assertEquals(listOf(listOf(NIGHT, WORKOUT)), shown(l))
    }

    // ---- moves

    @Test fun betweenGivesACardItsOwnRow() {
        val l = rows(listOf(a, b, c), listOf(d))
        assertEquals(rows(listOf(a, c), listOf(b), listOf(d)), drop(l, b, Drop.Between(d)))
        assertEquals(rows(listOf(b), listOf(a, c), listOf(d)), drop(l, b, Drop.Between(a)))
        assertEquals(rows(listOf(a, c), listOf(d), listOf(b)), drop(l, b, Drop.Between(null)))
        assertEquals(rows(listOf(d), listOf(a, b, c)), drop(l, d, Drop.Between(a)))
        // Its own place: nothing changes.
        assertEquals(l, drop(l, d, Drop.Between(null)))
        assertEquals(l, drop(l, a, Drop.Between("gone")))
        assertEquals(l, drop(l, "gone", Drop.Between(a)))
    }

    @Test fun besideJoinsTheRow() {
        val l = rows(listOf(a, b), listOf(c), listOf(d))
        assertEquals(rows(listOf(a, c, b), listOf(d)), drop(l, c, Drop.Beside(a, after = true)))
        assertEquals(rows(listOf(c, a, b), listOf(d)), drop(l, c, Drop.Beside(a, after = false)))
        assertEquals(rows(listOf(b, a), listOf(c), listOf(d)), drop(l, a, Drop.Beside(b, after = true)))
        // A full row, and a card that needs the whole width, take none.
        val full = rows(listOf(a, b, c), listOf(d), listOf(TRENDS))
        assertEquals(full, drop(full, d, Drop.Beside(a, after = true)))
        assertEquals(full, drop(full, d, Drop.Beside(TRENDS, after = true)))
        assertEquals(full, drop(full, TRENDS, Drop.Beside(d, after = true)))
        // A plugin's card goes beside one other card, not two.
        val p = rows(listOf(a, b), listOf(stress), listOf(d))
        assertEquals(p, drop(p, stress, Drop.Beside(b, after = true)))
        assertEquals(rows(listOf(a, b), listOf(d, stress)), drop(p, stress, Drop.Beside(d, after = true)))
    }

    @Test fun swapChangesPlaces() {
        val l = rows(listOf(a, b, c), listOf(d), listOf(e, stress))
        assertEquals(rows(listOf(a, d, c), listOf(b), listOf(e, stress)), drop(l, d, Drop.Swap(b)))
        assertEquals(rows(listOf(e, b, c), listOf(d), listOf(a, stress)), drop(l, a, Drop.Swap(e)))
        assertEquals(l, drop(l, stress, Drop.Swap(b)))
    }

    @Test fun cardsThatDoNotShowKeepTheirPlace() {
        val l = rows(listOf(a, e, b), listOf(TIDE), listOf(c), hidden = setOf(e))
        val there = listOf(a, b, c, e)
        assertEquals(listOf(listOf(a, b), listOf(c)), TodayCards.visible(l, there, most))
        val moved = TodayCards.drop(l, TodayCards.visible(l, there, most), c, Drop.Between(a), most)
        assertEquals(rows(listOf(c), listOf(a, e, b), listOf(TIDE), hidden = setOf(e)), moved)
        assertEquals(listOf(listOf(c), listOf(a, b), listOf(TIDE)), TodayCards.visible(moved, there + TIDE, most))
    }

    @Test fun aRowThatNoLongerGoesTogetherShowsAsMoreRowsAndIsEditedAsShown() {
        val l = rows(listOf(a, chart), listOf(b))
        val vis = TodayCards.visible(l, listOf(a, chart, b), most)
        assertEquals(listOf(listOf(a), listOf(chart), listOf(b)), vis)
        assertEquals(rows(listOf(a), listOf(b), listOf(chart)), TodayCards.drop(l, vis, b, Drop.Between(chart), most))
        assertEquals(rows(listOf(a, b), listOf(chart)), TodayCards.drop(l, vis, b, Drop.Beside(a, after = true), most))
    }

    @Test fun hideAndShowPutsACardBackWhereItWas() {
        val l = rows(listOf(a, b, c), listOf(d))
        val there = listOf(a, b, c, d, e)
        val h = TodayCards.hide(l, b)
        assertEquals(listOf(listOf(a, c), listOf(d)), TodayCards.visible(h, there, most))
        assertEquals(l, TodayCards.show(h, there, b, most))
        // Alone in its row: back at that place too.
        assertEquals(l, TodayCards.show(TodayCards.hide(l, d), there, d, most))
        // Its row was filled meanwhile: a row of its own at the end.
        val filled = TodayCards.drop(h, TodayCards.visible(h, there, most), d, Drop.Beside(c, after = true), most)
        assertEquals(listOf(listOf(a, c, d), listOf(b)), TodayCards.visible(TodayCards.show(filled, there, b, most), there, most))
        // One the layout does not know.
        assertEquals(listOf(e), TodayCards.show(l, there, e, most).rows.last())
    }

    @Test fun whatAScreenReaderCanDo() {
        val vis = listOf(listOf(a, b), listOf(c), listOf(TRENDS))
        fun s(id: String) = TodayCards.Step.entries.associateWith { TodayCards.step(vis, id, it, most) }.filterValues { it != null }
        assertEquals(mapOf(TodayCards.Step.UP to Drop.Between(b), TodayCards.Step.DOWN to Drop.Between(c), TodayCards.Step.OWN_ROW to Drop.Between(c)), s(a))
        assertEquals(mapOf(TodayCards.Step.UP to Drop.Between(a), TodayCards.Step.DOWN to Drop.Between(null), TodayCards.Step.BESIDE_PREVIOUS to Drop.Beside(b, after = true)), s(c))
        assertEquals(mapOf(TodayCards.Step.UP to Drop.Between(c)), s(TRENDS))
        assertEquals(emptyMap<TodayCards.Step, Drop>(), s("gone"))
    }

    // ---- stored

    @Test fun encodeAndDecode() {
        val l = TodayCards.hide(TodayCards.complete(null, all, most), HEART)
        assertEquals(l, StoredLayout.decode(l.encode()))
        assertNull(StoredLayout.decode(null))
        assertNull(StoredLayout.decode("not json"))
        assertNull(StoredLayout.decode("{}"))
        // A card named twice shows once.
        assertEquals(rows(listOf(a, b)), StoredLayout.decode("""{"rows":[["distance","energy"],["energy"]],"hidden":[]}"""))
    }

    private class Mem : KeyValueStore {
        val map = mutableMapOf<String, String>()
        override fun get(key: String) = map[key]
        override fun put(key: String, value: String) { map[key] = value }
        override fun delete(key: String) { map.remove(key) }
        override fun keys() = map.keys.toSet()
    }

    @Test fun storedPerWatch() {
        val kv = Mem()
        val store = TodayLayoutStore(WatchStore(kv))
        val one = "gshock-aabbccddeeff"
        val l = TodayCards.hide(TodayCards.complete(null, all, most), HEART)
        store.save(one, l)
        assertEquals(l, store.load(one))
        assertNull(store.load("gshock-112233445566"))
        assertTrue(kv.map.keys.single().startsWith(TodayLayoutStore.NAME + "@"))
        store.reset(one)
        assertNull(store.load(one))
    }
}
