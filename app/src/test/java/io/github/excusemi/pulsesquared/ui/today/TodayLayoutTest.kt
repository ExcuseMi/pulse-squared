package io.github.excusemi.pulsesquared.ui.today

import io.github.excusemi.pulsesquared.ui.today.TodayCards.BREATHING
import io.github.excusemi.pulsesquared.ui.today.TodayCards.HEART
import io.github.excusemi.pulsesquared.ui.today.TodayCards.INSIGHT
import io.github.excusemi.pulsesquared.ui.today.TodayCards.NIGHT
import io.github.excusemi.pulsesquared.ui.today.TodayCards.STEPS
import io.github.excusemi.pulsesquared.ui.today.TodayCards.TABLE
import io.github.excusemi.pulsesquared.ui.today.TodayCards.TIDE
import io.github.excusemi.pulsesquared.ui.today.TodayCards.TRENDS
import io.github.excusemi.pulsesquared.ui.today.TodayCards.WORKOUT
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.WatchStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Today's layout: the standard one, new cards waiting under Add a card, moves, widths, the pairs, and its store per watch. */
class TodayLayoutTest {
    private val stress = TodayCards.plugin("jsruntime", "stress", "stress")
    private val weather = TodayCards.plugin("weather", null, "now")
    private val all = TodayCards.STANDARD + listOf(stress, weather)
    private val fullOnly: (String) -> Boolean = { it in TodayCards.FULL_ONLY }

    private fun ids(l: List<CardPlace>) = l.map { it.id }

    /** Today as it was before it could be changed: the app's cards, the plugins' cards after Tide, then the trends. */
    private val before = listOf(STEPS, HEART, BREATHING, NIGHT, WORKOUT, TIDE, stress, weather, TRENDS, TABLE, INSIGHT)

    @Test fun nothingSavedShowsEveryCardOfTodayInItsOrderPluginCardsToo() {
        val l = TodayCards.complete(null, all)
        assertEquals(before, ids(TodayCards.shown(l, all)))
        assertEquals(emptyList<String>(), TodayCards.hidden(l, all))
        assertTrue(TodayCards.shown(l, all).all { it.width == CardWidth.FULL })
        // A plugin turned on while nothing is saved shows too.
        assertEquals(TodayCards.STANDARD, ids(TodayCards.shown(TodayCards.complete(null, TodayCards.STANDARD), TodayCards.STANDARD)))
    }

    @Test fun onceSavedAPluginCardThatComesLaterWaitsUnderAddACard() {
        // Saved while only the stress plugin was on; the weather plugin is turned on after.
        val saved = TodayCards.step(TodayCards.complete(null, TodayCards.STANDARD + stress), TodayCards.STANDARD + stress, STEPS, 1)
        val l = TodayCards.complete(TodayLayout.decode(saved.encode()), all)
        assertTrue(stress in ids(TodayCards.shown(l, all)))
        assertTrue(weather !in ids(TodayCards.shown(l, all)))
        assertEquals(listOf(weather), TodayCards.hidden(l, all))
    }

    @Test fun aNewCardStartsHiddenEvenABuiltInOne() {
        val stored = TodayLayout(listOf(CardPlace(HEART), CardPlace(STEPS)))
        val l = TodayCards.complete(stored, listOf(STEPS, HEART, "new_card", stress))
        assertEquals(listOf(HEART, STEPS), ids(TodayCards.shown(l, listOf(STEPS, HEART, "new_card", stress))))
        assertEquals(listOf("new_card", stress), TodayCards.hidden(l, listOf(STEPS, HEART, "new_card", stress)))
    }

    @Test fun breathingFollowsTheHeartCardInASavedLayoutThatDoesNotKnowIt() {
        // Saved before breathing had its own card: it comes right after the heart card, shown as that card is.
        val stored = TodayLayout(listOf(CardPlace(HEART), CardPlace(STEPS)))
        val there = listOf(STEPS, HEART, BREATHING)
        assertEquals(listOf(HEART, BREATHING, STEPS), ids(TodayCards.shown(TodayCards.complete(stored, there), there)))
        val heartHidden = TodayLayout(listOf(CardPlace(STEPS), CardPlace(HEART, shown = false)))
        assertEquals(listOf(STEPS), ids(TodayCards.shown(TodayCards.complete(heartHidden, there), there)))
        assertEquals(listOf(HEART, BREATHING), TodayCards.hidden(TodayCards.complete(heartHidden, there), there))
        // Once saved, its own place and choice hold.
        val moved = TodayLayout(listOf(CardPlace(BREATHING, shown = false), CardPlace(HEART), CardPlace(STEPS)))
        assertEquals(listOf(HEART, STEPS), ids(TodayCards.shown(TodayCards.complete(moved, there), there)))
        // Without an exercise this week the card is not there.
        assertEquals(listOf(HEART, STEPS), ids(TodayCards.shown(TodayCards.complete(stored, listOf(STEPS, HEART)), listOf(STEPS, HEART))))
    }

    @Test fun aSavedLayoutWithTheOldDayCardShowsTheRestWithoutAGap() {
        // The "Your day" card is gone; a layout that still names it, shown or hidden, reads on.
        for (dayShown in listOf(true, false)) {
            val stored = TodayLayout(listOf(CardPlace(STEPS), CardPlace(NIGHT, width = CardWidth.HALF), CardPlace("day", shown = dayShown), CardPlace(WORKOUT, width = CardWidth.HALF)))
            val there = listOf(STEPS, NIGHT, WORKOUT)
            val l = TodayCards.complete(TodayLayout.decode(stored.encode()), there)
            assertEquals(listOf(STEPS, NIGHT, WORKOUT), ids(TodayCards.shown(l, there)))
            assertEquals(emptyList<String>(), TodayCards.hidden(l, there))
            assertEquals(listOf(listOf(STEPS), listOf(NIGHT, WORKOUT)), TodayCards.rows(TodayCards.shown(l, there)) { it == STEPS }.map { ids(it) })
            assertEquals(listOf(NIGHT, STEPS, WORKOUT), ids(TodayCards.shown(TodayCards.step(l, there, NIGHT, -1), there)))
        }
    }

    @Test fun aCardNotThereNowIsSkippedAndKeepsItsPlace() {
        val l = TodayCards.complete(null, all)
        val withoutPlugins = TodayCards.STANDARD
        assertEquals(TodayCards.STANDARD, ids(TodayCards.shown(l, withoutPlugins)))
        // Moved while the plugins are off: they keep their places in the layout, the cards that show move around them.
        val moved = TodayCards.move(l, withoutPlugins, INSIGHT, 0)
        assertEquals(listOf(INSIGHT, STEPS, HEART, BREATHING, NIGHT, WORKOUT, stress, weather, TIDE, TRENDS, TABLE), ids(TodayCards.shown(moved, all)))
        // No tide on this watch: skipped, nothing else changes.
        assertEquals(TodayCards.STANDARD - TIDE, ids(TodayCards.shown(TodayCards.complete(null, TodayCards.STANDARD - TIDE), TodayCards.STANDARD - TIDE)))
    }

    @Test fun moveAndStep() {
        val l = TodayCards.complete(null, all)
        val down = TodayCards.step(l, all, STEPS, 1)
        assertEquals(listOf(HEART, STEPS, BREATHING), ids(TodayCards.shown(down, all)).take(3))
        val up = TodayCards.step(down, all, STEPS, -1)
        assertEquals(before, ids(TodayCards.shown(up, all)))
        // Past the ends nothing moves.
        assertEquals(l, TodayCards.step(l, all, STEPS, -1))
        assertEquals(l, TodayCards.step(l, all, INSIGHT, 1))
        assertEquals(STEPS, ids(TodayCards.shown(TodayCards.move(l, all, STEPS, 99), all)).last())
    }

    @Test fun hideAndAdd() {
        val l = TodayCards.hide(TodayCards.complete(null, all), stress)
        val hidden = TodayCards.hide(l, NIGHT)
        assertTrue(NIGHT !in ids(TodayCards.shown(hidden, all)))
        assertEquals(listOf(NIGHT, stress), TodayCards.hidden(hidden, all))
        val added = TodayCards.add(hidden, stress)
        assertEquals(stress, ids(TodayCards.shown(added, all)).last())
        assertEquals(listOf(NIGHT), TodayCards.hidden(added, all))
    }


    @Test fun widthOnlyWhereACardCanBeHalf() {
        val l = TodayCards.complete(null, all)
        assertEquals(l, TodayCards.toggleWidth(l, STEPS, fullOnly))
        val half = TodayCards.toggleWidth(l, NIGHT, fullOnly)
        assertEquals(CardWidth.HALF, half.cards.first { it.id == NIGHT }.width)
        assertEquals(CardWidth.FULL, TodayCards.toggleWidth(half, NIGHT, fullOnly).cards.first { it.id == NIGHT }.width)
        // A stored half for a full only card shows full.
        assertEquals(CardWidth.FULL, TodayCards.widthOf(CardPlace(STEPS, width = CardWidth.HALF), fullOnly))
    }

    @Test fun twoHalfCardsShareARowALoneOneHasItsOwn() {
        val half = { id: String -> CardPlace(id, width = CardWidth.HALF) }
        val rows = TodayCards.rows(listOf(CardPlace(STEPS), half(NIGHT), half(WORKOUT), half(TIDE), CardPlace(TRENDS), half(stress), CardPlace(STEPS + "x", width = CardWidth.FULL)), fullOnly)
        assertEquals(listOf(listOf(STEPS), listOf(NIGHT, WORKOUT), listOf(TIDE), listOf(TRENDS), listOf(stress), listOf(STEPS + "x")), rows.map(::ids))
        // A full only card stored as half never pairs.
        assertEquals(listOf(listOf(STEPS), listOf(NIGHT)), TodayCards.rows(listOf(half(STEPS), half(NIGHT)), fullOnly).map(::ids))
    }

    @Test fun encodeAndDecode() {
        val l = TodayCards.toggleWidth(TodayCards.hide(TodayCards.add(TodayCards.complete(null, all), stress), HEART), NIGHT, fullOnly)
        assertEquals(l, TodayLayout.decode(l.encode()))
        assertNull(TodayLayout.decode(null))
        assertNull(TodayLayout.decode("not json"))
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
        val a = "gshock-aabbccddeeff"
        val b = "gshock-112233445566"
        val l = TodayCards.hide(TodayCards.complete(null, all), HEART)
        store.save(a, l)
        assertEquals(l, store.load(a))
        assertNull(store.load(b))
        assertTrue(kv.map.keys.single().startsWith(TodayLayoutStore.NAME + "@"))
        store.reset(a)
        assertNull(store.load(a))
    }
}
