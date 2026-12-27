package io.github.excusemi.pulsesquared.ui.today

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive

/** What is stored of a watch's Today: the rows ([TodayLayout]), or the list an older version of the app saved ([OldLayout]). */
sealed interface StoredLayout {
    fun encode(): String

    companion object {
        /** A stored layout of either form; null for none or one that does not read (the standard layout shows then). */
        fun decode(raw: String?): StoredLayout? {
            if (raw.isNullOrBlank()) return null
            return runCatching {
                val e = JsonParser.parseString(raw)
                if (e.isJsonArray) OldLayout.read(e.asJsonArray) else TodayLayout.read(e.asJsonObject)
            }.getOrNull()
        }
    }
}

/**
 * Today's cards for one watch as rows of cards; a card's size follows from how many show in its row. [hidden]: the cards
 * that do not show. They, and cards that are not there now (a plugin turned off), stay in the row they had, so they come
 * back where they were. [waiting]: the plugins that were on when this was first saved but had no card yet (the app had just
 * started), as the start of their cards' ids ([TodayCards.pluginStart]): such a card shows when it comes. A card can be on
 * the page once in each size: each time is a place of its own with its own id ([TodayCards.place]). Pure.
 */
data class TodayLayout(val rows: List<List<String>>, val hidden: Set<String> = emptySet(), val waiting: Set<String> = emptySet()) : StoredLayout {
    // The JSON tree, not reflection: the release build renames fields.
    override fun encode(): String = JsonObject().apply {
        add("rows", JsonArray().apply { rows.forEach { r -> add(strings(r)) } })
        add("hidden", strings(hidden))
        if (waiting.isNotEmpty()) add("waiting", strings(waiting))
    }.toString()

    companion object {
        private fun strings(l: Iterable<String>) = JsonArray().apply { l.forEach { add(JsonPrimitive(it)) } }

        internal fun read(o: JsonObject): TodayLayout {
            val seen = mutableSetOf<String>()
            val rows = o.getAsJsonArray("rows").map { r -> r.asJsonArray.map { it.asString }.filter { seen.add(it) } }.filter { it.isNotEmpty() }
            fun set(name: String) = o.getAsJsonArray(name)?.map { it.asString }?.toSet().orEmpty()
            return TodayLayout(rows, set("hidden"), set("waiting"))
        }
    }
}

/** One card of an [OldLayout]: shown or not, and half or full width. */
data class OldPlace(val id: String, val shown: Boolean = true, val half: Boolean = false)

/** Today's layout as the app saved it before the rows: a list of cards, two half ones after each other side by side. */
data class OldLayout(val cards: List<OldPlace>) : StoredLayout {
    override fun encode(): String = JsonArray().apply {
        cards.forEach { c ->
            add(JsonObject().apply {
                addProperty("id", c.id)
                addProperty("shown", c.shown)
                addProperty("width", if (c.half) "half" else "full")
            })
        }
    }.toString()

    companion object {
        internal fun read(a: JsonArray) = OldLayout(a.mapNotNull { e ->
            val o = e.asJsonObject
            o.get("id")?.takeIf { it.isJsonPrimitive }?.asString?.let { OldPlace(it, o.get("shown")?.asBoolean ?: true, o.get("width")?.asString == "half") }
        }.distinctBy { it.id })
    }
}

/** Where a dragged card lands. */
sealed interface Drop {
    /** A row of its own, before the row that shows card [before]; null: under the last one. */
    data class Between(val before: String?) : Drop
    /** In the row of card [anchor], right after it or right before it. */
    data class Beside(val anchor: String, val after: Boolean) : Drop
    /** In the place of card [with], which takes this one's. */
    data class Swap(val with: String) : Drop
}

/** The cards of Today and the edits of its layout. Pure. */
object TodayCards {
    /** Today's steps against the goal. */
    const val STEPS = "steps"
    /** The steps per hour. */
    const val HOURS = "steps_hours"
    const val DISTANCE = "distance"
    const val ENERGY = "energy"
    const val ACTIVE = "active"
    /** Last night's sleep. */
    const val NIGHT = "night"
    const val RECOVERY = "recovery"
    const val CARDIO = "cardio"
    const val HEART = "heart"
    /** The newest moments of today ([TimelineModel]). */
    const val TIMELINE = "timeline"
    const val BREATHING = "breathing"
    const val WORKOUT = "workout"
    const val TIDE = "tide"
    const val TRENDS = "trends"
    const val TABLE = "table"
    const val INSIGHT = "insight"
    const val RESTING = "resting"
    const val HRV = "hrv"
    const val OXYGEN = "oxygen"
    const val BATTERY = "battery"
    const val STREAK = "streak"
    const val ALARM = "alarm"
    const val READINESS = "readiness"
    const val BREATHING_RATE = "breathing_rate"
    /** Last night's sleep score. */
    const val SCORE = "sleep_score"

    /** The app's own cards as Today shows them while nothing is changed. */
    val STANDARD_ROWS: List<List<String>> = listOf(
        listOf(STEPS), listOf(DISTANCE, ENERGY, ACTIVE), listOf(NIGHT, RECOVERY, CARDIO), listOf(HEART), listOf(TIMELINE),
        listOf(HOURS), listOf(BREATHING), listOf(WORKOUT), listOf(TIDE), listOf(TRENDS), listOf(TABLE), listOf(INSIGHT),
    )

    /** The app's own cards that show only once chosen. */
    val EXTRA: List<String> = listOf(RESTING, HRV, OXYGEN, BATTERY, STREAK, ALARM, READINESS, BREATHING_RATE, SCORE)

    val ALL: List<String> = STANDARD_ROWS.flatten() + EXTRA

    /** The most cards a row can have: alone a card is large, of two half, of three small. */
    const val ROW = 3

    /** The most places a card has: more than its sizes, as two of them can get the same size when a card beside one moves. */
    private const val PLACES = 9

    /** The id of a card's [n]th place on the page: its own id, then "night#2", "night#3" and so on. One stays what it is when another goes. */
    fun place(id: String, n: Int): String = if (n == 1) id else "$id#$n"

    /** The card at [place]. */
    fun base(place: String): String = (2..PLACES).firstOrNull { place.endsWith("#$it") }?.let { place.dropLast(2) } ?: place

    /** Cards an [OldLayout] never had beside another one, whatever it stored. */
    val FULL_ONLY: Set<String> = setOf(HOURS, TRENDS, TABLE, INSIGHT)

    /** Cards of this moment only: not on an earlier day (nor a plugin's card, which has no day). */
    val NOW_ONLY: Set<String> = setOf(ALARM, TIDE, BATTERY)

    /** The measurement of the watch's family profile a card needs that is only a value; a card not here is there for every watch. */
    val MEASUREMENT: Map<String, String> = mapOf(
        DISTANCE to "distance", ENERGY to "energy", ACTIVE to "active_time", RECOVERY to "nightly_recharge", CARDIO to "cardio_load",
        RESTING to "heart_rate", HRV to "nightly_recharge", OXYGEN to "blood_oxygen", BATTERY to "battery", STREAK to "steps",
        READINESS to "sleep", BREATHING_RATE to "nightly_recharge", SCORE to "sleep",
    )

    /** The id of a plugin's card: the plugin, the person's own plugin inside it (if any) and the card. */
    fun plugin(plugin: String, userPlugin: String?, card: String): String = "plugin:" + listOfNotNull(plugin, userPlugin, card).joinToString("/")

    /** How the ids of all cards of a plugin start ([plugin]). */
    fun pluginStart(plugin: String, userPlugin: String?): String = plugin(plugin, userPlugin, "")

    fun isPlugin(id: String): Boolean = id.startsWith("plugin:")

    /**
     * The rows of every card there is. Nothing saved yet: the standard rows, every plugin card of [available] after Tide
     * and the [EXTRA] ones hidden. Once saved: [stored] (an [OldLayout] as rows, [fromOld]), and a card of [available] it
     * does not know hidden at the end; one it waited for ([TodayLayout.waiting]) shows where the standard layout has it.
     * [pluginsOn]: the plugins that are on ([pluginStart]). [pairs]: the cards an [OldLayout] could have side by side.
     */
    fun complete(stored: StoredLayout?, available: List<String>, pairs: (String) -> Boolean = { it !in FULL_ONLY }, pluginsOn: Set<String> = emptySet()): TodayLayout {
        val base = when (stored) {
            null -> {
                val at = STANDARD_ROWS.indexOf(listOf(TIDE)) + 1
                TodayLayout(STANDARD_ROWS.take(at) + available.filter(::isPlugin).distinct().map { listOf(it) } + STANDARD_ROWS.drop(at),
                    waiting = pluginsOn.filter { p -> available.none { it.startsWith(p) } }.toSet())
            }
            is OldLayout -> fromOld(stored, pairs)
            is TodayLayout -> stored
        }
        val known = base.rows.flatten().toSet()
        val (late, new) = available.filter { it !in known }.distinct().partition { id -> base.waiting.any { id.startsWith(it) } }
        val at = base.rows.indexOfFirst { TIDE in it }.let { if (it < 0) base.rows.size else it + 1 }
        return TodayLayout(base.rows.take(at) + late.map { listOf(it) } + base.rows.drop(at) + new.map { listOf(it) }, base.hidden + new,
            base.waiting.filter { p -> late.none { it.startsWith(p) } }.toSet())
    }

    /**
     * An older layout as rows, so the page stays as the person made it: a full card has its own row, two half ones share
     * one, hidden cards stay hidden. The steps were always at the top with distance, energy and active time under them,
     * and their card further down was the steps per hour. A layout from before breathing had its own card has it after
     * the heart rate, which held it.
     */
    fun fromOld(old: OldLayout, pairs: (String) -> Boolean): TodayLayout {
        val cards = old.cards.flatMap { c ->
            if (c.id == HEART && old.cards.none { it.id == BREATHING }) listOf(c, OldPlace(BREATHING, c.shown)) else listOf(c)
        }.map { if (it.id == STEPS) it.copy(id = HOURS) else it }
        val rows = mutableListOf<List<String>>()
        // A half card waits for the next one that shows; one that does not show, or that the app no longer has, does not part
        // two halves. One that is only not there now does: the pairs are the saved ones, whatever runs at this moment.
        var half: Int? = null
        cards.forEach { c ->
            val there = c.shown && (c.id in ALL || isPlugin(c.id))
            val isHalf = c.half && pairs(c.id)
            val open = half
            if (there && isHalf && open != null) {
                rows[open] = rows[open] + c.id
                half = null
            } else {
                rows += listOf(c.id)
                if (there) half = if (isHalf) rows.lastIndex else null
            }
        }
        val hidden = cards.filter { !it.shown }.map { it.id }.toSet()
        val steps = cards.firstOrNull { it.id == HOURS } ?: return TodayLayout(rows, hidden)
        val top = listOf(listOf(STEPS), listOf(DISTANCE, ENERGY, ACTIVE))
        return TodayLayout(top + rows, if (steps.shown) hidden else hidden + top.flatten())
    }

    /** Whether card [id] is on the page by what is [stored], in any size (null: the standard layout). */
    fun shows(stored: StoredLayout?, id: String): Boolean = complete(stored, emptyList()).let { l -> l.rows.any { r -> r.any { base(it) == id && it !in l.hidden } } }

    /** The rows as they show: only cards that are shown and [available]. A row that has more than fit in one (a card that is there again) shows as more rows. */
    fun visible(layout: TodayLayout, available: List<String>): List<List<String>> {
        val there = available.toSet()
        return layout.rows.flatMap { r -> r.filter { base(it) in there && it !in layout.hidden }.chunked(ROW) }
    }

    /** [layout] with each row that shows ([shown]) as a stored row, so an edit of it is an edit of what the person sees. */
    private fun settle(layout: TodayLayout, shown: List<List<String>>): List<List<String>> {
        val startsRow = shown.map { it.first() }.toSet()
        return layout.rows.flatMap { r ->
            val out = mutableListOf(mutableListOf<String>())
            r.forEach { id -> if (id in startsRow && out.last().any { x -> shown.any { x in it } }) out += mutableListOf(id) else out.last() += id }
            out
        }
    }

    /**
     * [id] dropped at [drop] on the rows that show ([shown]); [layout] itself when that cannot be: no room, or it would get
     * the size another place of the same card has already.
     */
    fun drop(layout: TodayLayout, shown: List<List<String>>, id: String, drop: Drop): TodayLayout {
        val from = shown.firstOrNull { id in it } ?: return layout
        val rows = settle(layout, shown)
        val without = rows.map { it - id }
        val next = when (drop) {
            is Drop.Between -> {
                if (drop.before == id) return layout
                val at = drop.before?.let { b -> without.indexOfFirst { b in it }.takeIf { it >= 0 } ?: return layout } ?: afterShown(without, shown)
                without.take(at) + listOf(listOf(id)) + without.drop(at)
            }
            is Drop.Beside -> {
                val row = shown.firstOrNull { drop.anchor in it } ?: return layout
                if (drop.anchor == id || (row - id).size >= ROW) return layout
                without.map { r -> r.indexOf(drop.anchor).let { i -> if (i < 0) r else r.toMutableList().apply { add(if (drop.after) i + 1 else i, id) } } }
            }
            is Drop.Swap -> {
                if (drop.with == id || shown.none { drop.with in it }) return layout
                rows.map { r -> r.map { if (it == id) drop.with else if (it == drop.with) id else it } }
            }
        }.filter { it.isNotEmpty() }
        val cards = shown.flatten().toSet()
        fun size(card: String) = next.first { card in it }.count { it in cards }
        val gets = size(id)
        if (gets != from.size && cards.any { it != id && base(it) == base(id) && size(it) == gets }) return layout
        return if (next == rows) layout else layout.copy(rows = next)
    }

    /** The place in [rows] right under the last one that shows. */
    private fun afterShown(rows: List<List<String>>, shown: List<List<String>>): Int = rows.indexOfLast { r -> r.any { c -> shown.any { c in it } } } + 1

    /** Row [from] of the rows that show, whole, before row [before] of them (their number: under the last). */
    fun moveRow(layout: TodayLayout, shown: List<List<String>>, from: Int, before: Int): TodayLayout {
        if (from !in shown.indices || before == from || before == from + 1) return layout
        val rows = settle(layout, shown)
        val row = rows.first { shown[from].first() in it }
        val without = rows - setOf(row)
        val at = shown.getOrNull(before)?.let { b -> without.indexOfFirst { b.first() in it } } ?: afterShown(without, shown)
        return layout.copy(rows = without.take(at) + listOf(row) + without.drop(at))
    }

    /** The place [id] off the page. The card's own one is only hidden, so it stays known; a further one is gone. */
    fun remove(layout: TodayLayout, id: String): TodayLayout =
        if (base(id) == id) layout.copy(hidden = layout.hidden + id) else layout.copy(rows = layout.rows.map { it - id }.filter { it.isNotEmpty() })

    /** Whether card [id] can still be added, once in each size; [ALONE]: a size is left, but no other cards to stand beside. */
    enum class Room { FREE, ALONE, ALL_SIZES }

    fun room(layout: TodayLayout, shown: List<List<String>>, id: String): Room =
        if (shown.filter { r -> r.any { base(it) == id } }.map { it.size }.toSet().size >= ROW) Room.ALL_SIZES else if (add(layout, shown, id) == null) Room.ALONE else Room.FREE

    /**
     * Card [id] put on the page, with the place it got: alone at the bottom; when it is there large already, beside other
     * cards in a size it does not have yet ([beside]). Null: no such place.
     */
    fun add(layout: TodayLayout, shown: List<List<String>>, id: String): Pair<TodayLayout, String>? {
        val here = shown.flatMap { r -> r.filter { base(it) == id }.map { r.size } }
        val cards = shown.flatten()
        val place = (1..PLACES).map { place(id, it) }.firstOrNull { it !in cards } ?: return null
        val rows = settle(layout, shown).map { it - place }
        val next = if (1 !in here) afterShown(rows, shown).let { rows.take(it) + listOf(listOf(place)) + rows.drop(it) }
            else beside(rows, shown, place, (2..ROW).filter { it !in here }) ?: return null
        return layout.copy(rows = next.filter { it.isNotEmpty() }, hidden = layout.hidden - place) to place
    }

    /**
     * [rows] with [place] beside other cards, in one of the [sizes]: in the last row of two with room, else in one made by
     * splitting the last row of three. A large card gets it beside it only when there are no such rows. Where it can be,
     * no other card gets the size its own twin has.
     */
    private fun beside(rows: List<List<String>>, shown: List<List<String>>, place: String, sizes: List<Int>): List<List<String>>? {
        fun twins(all: List<List<String>>) = all.flatMap { r -> r.map { base(it) to r.size } }.let { it.size - it.toSet().size }
        // The rows [from] that show become [to], where the first of them was; a hidden card of theirs stays in the first.
        fun with(from: List<List<String>>, to: List<List<String>>, all: List<List<String>>): List<List<String>> {
            val gone = from.flatten().toSet()
            val at = all.indexOfFirst { r -> r.any { it in gone } }
            val rest = all.map { it - gone }
            return rest.take(at) + listOf(to.first() + rest[at]) + to.drop(1) + rest.drop(at + 1)
        }
        fun pick(ways: List<Pair<List<List<String>>, List<List<String>>>>) =
            (ways.firstOrNull { (from, to) -> twins(with(from, to, shown)) <= twins(shown) } ?: ways.firstOrNull())?.let { (from, to) -> with(from, to, rows) }
        val others = shown.filter { r -> r.none { base(it) == base(place) } }.asReversed()
        val threes = others.filter { it.size == ROW }
        val ones = others.filter { it.size == 1 }
        return pick(
            others.filter { it.size == 2 && 3 in sizes }.map { listOf(it) to listOf(it + place) } +
                threes.filter { 2 in sizes }.map { r -> listOf(r) to listOf(r.take(2), r.drop(2) + place) } +
                threes.filter { 3 in sizes }.flatMap { r -> r.asReversed().map { out -> listOf(r) to listOf(r - out + place, listOf(out)) } },
        ) ?: pick(sizes.filter { ones.size >= it - 1 }.map { n -> ones.take(n - 1).asReversed().let { from -> from to listOf(from.flatten() + place) } })
    }

    /** What a screen reader can do with a card without dragging it; null where it cannot. */
    enum class Step { UP, DOWN, BESIDE_PREVIOUS, BESIDE_NEXT, OWN_ROW }

    fun step(shown: List<List<String>>, id: String, step: Step): Drop? {
        val at = shown.indexOfFirst { id in it }
        if (at < 0) return null
        val row = shown[at]
        val shared = row.size > 1
        val under = Drop.Between(shown.getOrNull(at + 1)?.first())
        val drop = when (step) {
            Step.UP -> if (shared) Drop.Between((row - id).first()) else shown.getOrNull(at - 1)?.let { Drop.Between(it.first()) }
            Step.DOWN -> if (shared) under else if (at == shown.lastIndex) null else Drop.Between(shown.getOrNull(at + 2)?.first())
            Step.BESIDE_PREVIOUS -> shown.getOrNull(at - 1)?.takeIf { row.first() == id }?.let { Drop.Beside(it.last(), after = true) }
            Step.BESIDE_NEXT -> shown.getOrNull(at + 1)?.takeIf { row.last() == id }?.let { Drop.Beside(it.first(), after = false) }
            Step.OWN_ROW -> under.takeIf { shared }
        }
        return drop?.takeIf { can(shown, id, it) }
    }

    /** Whether [id] can be dropped at [drop] on the rows [shown] and that changes something. */
    fun can(shown: List<List<String>>, id: String, drop: Drop): Boolean = TodayLayout(shown).let { drop(it, shown, id, drop) != it }
}
