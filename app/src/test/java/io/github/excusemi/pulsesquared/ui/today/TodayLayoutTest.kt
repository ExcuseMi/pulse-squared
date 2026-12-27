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
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Today's rows: the standard ones, an older layout as rows, moves (between, beside, swap), hide and show, and the store per watch. */
class TodayLayoutTest {
    private val stress = TodayCards.plugin("jsruntime", "stress", "stress")
    private val chart = TodayCards.plugin("weather", null, "chart")
    private val all = TodayCards.ALL + listOf(stress, chart)
    private val pairs: (String) -> Boolean = { it !in TodayCards.FULL_ONLY && it != chart }

    private fun shown(l: StoredLayout?, available: List<String> = all) = TodayCards.visible(TodayCards.complete(l, available, pairs), available)
    private fun hiddenOf(l: TodayLayout, available: List<String>) = available.filter { it in l.hidden }
    private fun rows(vararg r: List<String>, hidden: Set<String> = emptySet()) = TodayLayout(r.toList(), hidden)
    private fun drop(l: TodayLayout, id: String, d: Drop, available: List<String> = l.rows.flatten()) = TodayCards.drop(l, TodayCards.visible(l, available), id, d)
    private val a = DISTANCE; private val b = ENERGY; private val c = ACTIVE; private val d = NIGHT; private val e = HRV

    @Test fun nothingSavedShowsTheStandardRowsAndThePluginCards() {
        assertEquals(listOf(listOf(STEPS), listOf(DISTANCE, ENERGY, ACTIVE), listOf(NIGHT, RECOVERY, CARDIO), listOf(HEART), listOf(TIMELINE), listOf(HOURS), listOf(BREATHING),
            listOf(WORKOUT), listOf(TIDE), listOf(stress), listOf(chart), listOf(TRENDS), listOf(TABLE), listOf(INSIGHT)), shown(null))
        assertEquals(TodayCards.EXTRA, hiddenOf(TodayCards.complete(null, all, pairs), all))
    }

    @Test fun onceSavedANewCardWaitsHidden() {
        val saved = TodayCards.complete(null, all - stress, pairs)
        val l = TodayCards.complete(StoredLayout.decode(saved.encode()), all, pairs)
        assertTrue(stress !in TodayCards.visible(l, all).flatten())
        assertTrue(stress in hiddenOf(l, all))
        assertEquals(l, TodayCards.complete(l, all, pairs))
    }

    @Test fun aPluginsCardThatWasNotThereYetAtTheFirstChangeShowsWhenItComes() {
        val on = setOf(TodayCards.pluginStart("jsruntime", "stress"), TodayCards.pluginStart("weather", null))
        // The app has just started: neither plugin runs, and the person hides a card.
        val saved = TodayCards.remove(TodayCards.complete(null, TodayCards.ALL, pairs, on), HRV)
        val stored = StoredLayout.decode(TodayCards.remove(saved, NIGHT).encode())
        assertEquals(on, (stored as TodayLayout).waiting)
        // One comes: it shows where the standard layout has it; the other is still waited for, also after a next change.
        val l = TodayCards.complete(stored, TodayCards.ALL + stress, pairs, on)
        val vis = TodayCards.visible(l, all)
        assertEquals(vis.indexOf(listOf(TIDE)) + 1, vis.indexOf(listOf(stress)))
        val moved = TodayCards.drop(l, vis, HEART, Drop.Between(STEPS))
        assertEquals(setOf(TodayCards.pluginStart("weather", null)), moved.waiting)
        assertTrue(chart in TodayCards.visible(TodayCards.complete(moved, all, pairs, on), all).flatten())
        // A plugin turned on long after, and a second plugin of the same runtime, wait hidden as before.
        val other = TodayCards.plugin("jsruntime", "stress2", "stress2")
        val later = TodayCards.complete(stored, TodayCards.ALL + other, pairs, on + TodayCards.pluginStart("jsruntime", "stress2"))
        assertTrue(other in later.hidden)
        // Hidden by the person: it stays so.
        assertTrue(stress in TodayCards.complete(StoredLayout.decode(TodayCards.remove(l, stress).encode()), all, pairs, on).hidden)
        // All there at the first change: nothing is waited for.
        assertEquals(emptySet<String>(), TodayCards.complete(null, all, pairs, on).waiting)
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
        assertEquals(setOf(TRENDS, TIMELINE, RECOVERY, CARDIO) + TodayCards.EXTRA, hiddenOf(TodayCards.complete(l, TodayCards.ALL, pairs), TodayCards.ALL).toSet())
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
        val l = TodayCards.complete(OldLayout(listOf(OldPlace(STEPS, shown = false), OldPlace(NIGHT))), all)
        assertEquals(listOf(listOf(NIGHT)), TodayCards.visible(l, all))
        assertTrue(hiddenOf(l, all).containsAll(listOf(STEPS, DISTANCE, ENERGY, ACTIVE, HOURS)))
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
        // A full row takes none; every card goes beside another.
        val full = rows(listOf(a, b, c), listOf(d), listOf(TRENDS))
        assertEquals(full, drop(full, d, Drop.Beside(a, after = true)))
        assertEquals(rows(listOf(a, b, c), listOf(TRENDS, d)), drop(full, d, Drop.Beside(TRENDS, after = true)))
        val p = rows(listOf(a, b), listOf(stress), listOf(d))
        assertEquals(rows(listOf(a, b, stress), listOf(d)), drop(p, stress, Drop.Beside(b, after = true)))
    }

    @Test fun swapChangesPlaces() {
        val l = rows(listOf(a, b, c), listOf(d), listOf(e, stress))
        assertEquals(rows(listOf(a, d, c), listOf(b), listOf(e, stress)), drop(l, d, Drop.Swap(b)))
        assertEquals(rows(listOf(e, b, c), listOf(d), listOf(a, stress)), drop(l, a, Drop.Swap(e)))
        assertEquals(rows(listOf(a, stress, c), listOf(d), listOf(e, b)), drop(l, stress, Drop.Swap(b)))
    }

    @Test fun cardsThatDoNotShowKeepTheirPlace() {
        val l = rows(listOf(a, e, b), listOf(TIDE), listOf(c), hidden = setOf(e))
        val there = listOf(a, b, c, e)
        assertEquals(listOf(listOf(a, b), listOf(c)), TodayCards.visible(l, there))
        val moved = TodayCards.drop(l, TodayCards.visible(l, there), c, Drop.Between(a))
        assertEquals(rows(listOf(c), listOf(a, e, b), listOf(TIDE), hidden = setOf(e)), moved)
        assertEquals(listOf(listOf(c), listOf(a, b), listOf(TIDE)), TodayCards.visible(moved, there + TIDE))
    }

    @Test fun aRowOfMoreThanFitShowsAsMoreRowsAndIsEditedAsShown() {
        // The fourth was not there when the row was filled.
        val l = rows(listOf(a, b, c, d), listOf(e))
        val vis = TodayCards.visible(l, listOf(a, b, c, d, e))
        assertEquals(listOf(listOf(a, b, c), listOf(d), listOf(e)), vis)
        assertEquals(rows(listOf(a, b, c), listOf(e), listOf(d)), TodayCards.drop(l, vis, e, Drop.Between(d)))
    }

    // ---- whole rows

    @Test fun aRowMovesWhole() {
        val l = rows(listOf(a, b, c), listOf(TIDE), listOf(d), listOf(e, HEART), hidden = setOf(TIDE))
        val vis = TodayCards.visible(l, all)
        assertEquals(rows(listOf(TIDE), listOf(d), listOf(a, b, c), listOf(e, HEART), hidden = setOf(TIDE)), TodayCards.moveRow(l, vis, 0, 2))
        assertEquals(rows(listOf(TIDE), listOf(d), listOf(e, HEART), listOf(a, b, c), hidden = setOf(TIDE)), TodayCards.moveRow(l, vis, 0, 3))
        assertEquals(rows(listOf(e, HEART), listOf(a, b, c), listOf(TIDE), listOf(d), hidden = setOf(TIDE)), TodayCards.moveRow(l, vis, 2, 0))
        for (same in listOf(1, 2)) assertEquals(l, TodayCards.moveRow(l, vis, 1, same))
        assertEquals(l, TodayCards.moveRow(l, vis, 7, 0))
    }

    // ---- added and removed, once in each size

    private fun add(l: TodayLayout, id: String) = TodayCards.add(l, TodayCards.visible(l, all), id)
    private fun room(l: TodayLayout, id: String) = TodayCards.room(l, TodayCards.visible(l, all), id)

    @Test fun aRemovedCardIsAddedAtTheBottom() {
        val l = rows(listOf(a, b, c), listOf(d))
        val h = TodayCards.remove(l, b)
        assertEquals(listOf(listOf(a, c), listOf(d)), TodayCards.visible(h, all))
        assertEquals(rows(listOf(a, c), listOf(d), listOf(b)) to b, add(h, b))
        assertEquals("one the layout does not know", listOf(e), add(l, e)!!.first.rows.last())
    }

    @Test fun aCardIsThereOnceInEachSize() {
        val l = rows(listOf(a, b), listOf(c), listOf(d))
        val (two, second) = add(l, d)!!
        // Large already: into the last row of two; the large card "c" keeps its row.
        assertEquals("night#2", second)
        assertEquals(rows(listOf(a, b, second), listOf(c), listOf(d)), two)
        val (three, third) = add(two, d)!!
        // Only large cards are left to stand beside.
        assertEquals("night#3", third)
        assertEquals(rows(listOf(a, b, second), listOf(c, third), listOf(d)), three)
        assertEquals(TodayCards.Room.ALL_SIZES, room(three, d))
        assertNull(add(three, d))
        // Another one gone: the ids of the rest stay, and the free one is used again.
        val less = TodayCards.remove(three, second)
        assertEquals(rows(listOf(a, b), listOf(c, third), listOf(d)), less)
        assertEquals("night#2", add(less, d)!!.second)
        val own = TodayCards.remove(three, d)
        assertEquals(listOf(listOf(a, b, second), listOf(c, third)), TodayCards.visible(own, all))
        assertEquals(d, add(own, d)!!.second)
        // Small only: the next one is large, at the bottom.
        assertEquals(listOf("$a#2"), add(rows(listOf(a, b, c)), a)!!.first.rows.last())
        // The only card of the page has none to stand beside.
        assertEquals(TodayCards.Room.ALONE, room(rows(listOf(d)), d))
        assertEquals(three, StoredLayout.decode(three.encode()))
    }

    @Test fun roomIsMadeByARowOfThreeAndALargeCardKeepsItsRow() {
        // The last row of three becomes two of two, the added card in the second; a hidden card stays known.
        val l = rows(listOf(a, b, c), listOf(TIDE), listOf(e, HEART, RECOVERY), listOf(d), hidden = setOf(TIDE))
        assertEquals(rows(listOf(a, b, c), listOf(TIDE), listOf(e, HEART), listOf(RECOVERY, "night#2"), listOf(d), hidden = setOf(TIDE)), add(l, d)!!.first)
        // Half is there too: small, beside two of three, the third on its own row.
        val half = rows(listOf(a, b, c), listOf(d), listOf(e, "night#2"))
        assertEquals(rows(listOf(a, b, "night#3"), listOf(c), listOf(d), listOf(e, "night#2")), add(half, d)!!.first)
        // Split, the last row would make "e" half, as its twin is: the row before it is split.
        val rest = listOf(listOf("$e#2", TodayCards.CARDIO), listOf(d), listOf(TIMELINE, TodayCards.STEPS, "$d#2"))
        assertEquals(TodayLayout(listOf(listOf(a, b), listOf(c, "$d#3"), listOf(e, HEART, RECOVERY)) + rest),
            add(TodayLayout(listOf(listOf(a, b, c), listOf(e, HEART, RECOVERY)) + rest), d)!!.first)
    }

    /** A card beside one of its places moved away, so two of the three are small: half can still be added. */
    @Test fun twoPlacesOfOneSizeLeaveTheThirdSizeToAdd() {
        val l = rows(listOf(a, b, d), listOf(c, e, "$d#2"), listOf("$d#3"), listOf(HEART, RECOVERY, TodayCards.CARDIO))
        assertEquals(TodayCards.Room.FREE, room(l, d))
        val (four, place) = add(l, d)!!
        assertEquals("$d#4", place)
        assertEquals(rows(listOf(a, b, d), listOf(c, e, "$d#2"), listOf("$d#3"), listOf(HEART, RECOVERY), listOf(TodayCards.CARDIO, "$d#4")), four)
        assertEquals("it shows as the card it is", four.rows, TodayCards.visible(StoredLayout.decode(four.encode())!! as TodayLayout, all))
        assertEquals(TodayCards.Room.ALL_SIZES, room(four, d))
        assertEquals(l.rows.flatten().toSet(), TodayCards.remove(four, place).rows.flatten().toSet())
    }

    /** The timeline's rows are read only while its card is on the page. */
    @Test fun aCardIsOnThePageByWhatIsStored() {
        val standard = TodayCards.complete(null, all, pairs)
        assertTrue(TodayCards.shows(null, TIMELINE))
        assertTrue(TodayCards.shows(standard, TIMELINE))
        val gone = TodayCards.remove(standard, TIMELINE)
        assertEquals(false, TodayCards.shows(gone, TIMELINE))
        assertTrue("its second place", TodayCards.shows(gone.copy(rows = gone.rows + listOf(listOf(a, "$TIMELINE#2"))), TIMELINE))
        assertEquals("an older layout never had it", false, TodayCards.shows(OldLayout(listOf(OldPlace(HEART))), TIMELINE))
    }

    @Test fun onTheStandardLayoutEveryCardIsAddedInEverySize() {
        val standard = TodayCards.complete(null, all, pairs)
        val page = TodayCards.visible(standard, all)
        assertTrue(page.any { it.size == 3 } && page.none { it.size == 2 })
        for (id in all) {
            var l = standard
            var there = page.count { id in it }
            while (there < TodayCards.ROW) {
                assertEquals(id, TodayCards.Room.FREE, room(l, id))
                val (next, place) = add(l, id)!!
                val before = TodayCards.visible(l, all)
                l = next
                there++
                val now = TodayCards.visible(l, all)
                val sizes = now.flatMap { r -> r.filter { TodayCards.base(it) == id }.map { r.size } }
                assertEquals("$id $place $now", there, sizes.toSet().size)
                assertEquals("$id: nothing is lost", before.flatten().toSet() + place, now.flatten().toSet())
                assertEquals("$id: no card twice in one size", now.flatten().size, now.flatMap { r -> r.map { TodayCards.base(it) to r.size } }.toSet().size)
                assertEquals("$id: the large cards keep their rows", emptyList<List<String>>(), before.filter { it.size == 1 } - now.toSet())
            }
            assertEquals(TodayCards.Room.ALL_SIZES, room(l, id))
        }
    }

    @Test fun aCardIsNotDroppedWhereItsTwinHasThatSize() {
        val twin = "$d#2"
        val l = rows(listOf(a, b, twin), listOf(c), listOf(d), listOf(e, HEART))
        assertEquals("large is taken", l, drop(l, twin, Drop.Between(c)))
        assertEquals(rows(listOf(a, b), listOf(c, twin), listOf(d), listOf(e, HEART)), drop(l, twin, Drop.Beside(c, after = true)))
        assertEquals("small is taken", l, drop(l, d, Drop.Beside(HEART, after = true)))
        assertEquals("not in one row with its twin of the same size", l, drop(l, twin, Drop.Beside(d, after = true)))
        // Its own size elsewhere is no change of size.
        assertEquals(rows(listOf(d), listOf(a, b, twin), listOf(c), listOf(e, HEART)), drop(l, d, Drop.Between(a)))
        // A screen reader is not offered it either.
        assertNull(TodayCards.step(l.rows, twin, TodayCards.Step.OWN_ROW))
        // Another card that joins makes two of one size by itself: both stay.
        val pair = rows(listOf(a, twin), listOf(d, b), listOf(c))
        assertEquals(rows(listOf(a, twin), listOf(d, b), listOf(c)), pair)
        assertEquals(listOf(listOf(twin), listOf(d)), TodayCards.visible(TodayCards.remove(TodayCards.remove(pair, a), b), listOf(a, b, d)))
        assertEquals("and either can still move", rows(listOf(d, b), listOf(a, twin), listOf(c)), TodayCards.moveRow(pair, pair.rows, 0, 2))
    }

    /** What 0.1.506 shows of a stored layout: it knows neither a second place nor more than one of these in a row. */
    @Test fun anOlderVersionStillReadsIt() {
        fun shownBy506(l: TodayLayout, knows: List<String>): List<List<String>> {
            val most: (String) -> Int = { if (it in TodayCards.FULL_ONLY || it == chart) 1 else if (TodayCards.isPlugin(it)) 2 else 3 }
            return l.rows.flatMap { r ->
                val out = mutableListOf<List<String>>()
                r.filter { it in knows && it !in l.hidden }.forEach { id ->
                    val row = out.lastOrNull()?.plus(id)
                    if (row != null && row.size <= row.minOf(most)) out[out.lastIndex] = row else out += listOf(id)
                }
                out
            }
        }
        val l = StoredLayout.decode(rows(listOf(TodayCards.SCORE, a, "$d#2"), listOf(TRENDS, TIMELINE, b), listOf(d)).encode()) as TodayLayout
        assertEquals(listOf(listOf(a), listOf(TRENDS), listOf(TIMELINE, b), listOf(d)), shownBy506(l, TodayCards.ALL - TodayCards.SCORE))
    }

    @Test fun whatAScreenReaderCanDo() {
        val vis = listOf(listOf(a, b), listOf(c), listOf(TRENDS))
        fun s(id: String) = TodayCards.Step.entries.associateWith { TodayCards.step(vis, id, it) }.filterValues { it != null }
        assertEquals(mapOf(TodayCards.Step.UP to Drop.Between(b), TodayCards.Step.DOWN to Drop.Between(c), TodayCards.Step.OWN_ROW to Drop.Between(c)), s(a))
        assertEquals(Drop.Beside(c, after = false), s(b)[TodayCards.Step.BESIDE_NEXT])
        assertEquals(mapOf(TodayCards.Step.UP to Drop.Between(a), TodayCards.Step.DOWN to Drop.Between(null), TodayCards.Step.BESIDE_PREVIOUS to Drop.Beside(b, after = true),
            TodayCards.Step.BESIDE_NEXT to Drop.Beside(TRENDS, after = false)), s(c))
        assertEquals(mapOf(TodayCards.Step.UP to Drop.Between(c), TodayCards.Step.BESIDE_PREVIOUS to Drop.Beside(c, after = true)), s(TRENDS))
        assertEquals(emptyMap<TodayCards.Step, Drop>(), s("gone"))
    }

    // ---- stored

    @Test fun encodeAndDecode() {
        val l = TodayCards.remove(TodayCards.complete(null, all, pairs), HEART)
        assertEquals(l, StoredLayout.decode(l.encode()))
        assertNull(StoredLayout.decode(null))
        assertNull(StoredLayout.decode("not json"))
        assertNull(StoredLayout.decode("{}"))
        // A place named twice shows once.
        assertEquals(rows(listOf(a, b)), StoredLayout.decode("""{"rows":[["distance","energy"],["energy"]],"hidden":[]}"""))
    }

    private class Mem : KeyValueStore {
        val map = mutableMapOf<String, String>()
        override fun get(key: String) = map[key]
        override fun put(key: String, value: String) { map[key] = value }
        override fun delete(key: String) { map.remove(key) }
        override fun keys() = map.keys.toSet()
    }

    /** A slow phone: three quick changes and the page left at once. The next page has the last one, and so has the store. */
    @Test fun changesAreWrittenInOrderAlsoWhenThePageIsLeft() {
        val release = java.util.concurrent.CountDownLatch(1)
        val done = java.util.concurrent.CountDownLatch(3)
        val written = java.util.Collections.synchronizedList(mutableListOf<String>())
        val kv = object : KeyValueStore {
            val map = java.util.concurrent.ConcurrentHashMap<String, String>()
            override fun get(key: String) = map[key]
            override fun put(key: String, value: String) { release.await(10, java.util.concurrent.TimeUnit.SECONDS); map[key] = value; written += value; done.countDown() }
            override fun delete(key: String) { map.remove(key) }
            override fun keys() = map.keys.toSet()
        }
        val store = TodayLayoutStore(WatchStore(kv))
        val writer = TodayLayoutWriter()
        val changes = listOf(rows(listOf(a)), rows(listOf(a, b)), rows(listOf(a, b, c)))
        val page = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)
        page.launch { changes.forEach { writer.write(store, "w", it) } }
        page.cancel()
        assertEquals("the page opened again", changes.last(), writer.load(store, "w"))
        release.countDown()
        assertTrue(done.await(10, java.util.concurrent.TimeUnit.SECONDS))
        assertEquals(changes.last(), store.load("w"))
        assertEquals(listOf(1, 2, 3), written.map { v -> changes.indexOfFirst { l -> l.rows.single().size == Regex("distance|energy|active").findAll(v).count() } + 1 })
    }

    @Test fun storedPerWatch() {
        val kv = Mem()
        val store = TodayLayoutStore(WatchStore(kv))
        val one = "gshock-aabbccddeeff"
        val l = TodayCards.remove(TodayCards.complete(null, all, pairs), HEART)
        store.save(one, l)
        assertEquals(l, store.load(one))
        assertNull(store.load("gshock-112233445566"))
        assertTrue(kv.map.keys.single().startsWith(TodayLayoutStore.NAME + "@"))
        store.reset(one)
        assertNull(store.load(one))
    }
}
