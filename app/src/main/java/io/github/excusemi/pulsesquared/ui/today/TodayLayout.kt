package io.github.excusemi.pulsesquared.ui.today

/** How wide a card is on Today: the whole width, or half (two half cards side by side). */
enum class CardWidth { FULL, HALF }

/** One card of Today's layout: its [id] ([TodayCards]), whether it is [shown], and its [width]. */
data class CardPlace(val id: String, val shown: Boolean = true, val width: CardWidth = CardWidth.FULL)

/**
 * The order of Today's cards, which show and how wide, for one watch. It also keeps cards that are not there now (a
 * plugin turned off), in their place, so they come back where they were. Pure.
 */
data class TodayLayout(val cards: List<CardPlace>) {
    // The JSON tree, not reflection: the release build renames fields.
    fun encode(): String = com.google.gson.JsonArray().apply {
        cards.forEach { c ->
            add(com.google.gson.JsonObject().apply {
                addProperty("id", c.id)
                addProperty("shown", c.shown)
                addProperty("width", c.width.name.lowercase())
            })
        }
    }.toString()

    companion object {
        /** A stored layout; null for none or one that does not read (the standard layout shows then). */
        fun decode(raw: String?): TodayLayout? {
            if (raw.isNullOrBlank()) return null
            return runCatching {
                val list = com.google.gson.JsonParser.parseString(raw).asJsonArray
                TodayLayout(list.mapNotNull { e ->
                    val o = e.asJsonObject
                    o.get("id")?.takeIf { it.isJsonPrimitive }?.asString?.let { id ->
                        CardPlace(id, o.get("shown")?.asBoolean ?: true, if (o.get("width")?.asString == "half") CardWidth.HALF else CardWidth.FULL)
                    }
                }.distinctBy { it.id })
            }.getOrNull()
        }
    }
}

/** The cards of Today and the edits of its layout. Pure. */
object TodayCards {
    const val STEPS = "steps"
    const val HEART = "heart"
    const val BREATHING = "breathing"
    const val NIGHT = "night"
    const val DAY = "day"
    const val WORKOUT = "workout"
    const val TIDE = "tide"
    const val TRENDS = "trends"
    const val TABLE = "table"
    const val INSIGHT = "insight"

    /** The app's own cards in their standard order: all shown, all full width. */
    val STANDARD: List<String> = listOf(STEPS, HEART, BREATHING, NIGHT, DAY, WORKOUT, TIDE, TRENDS, TABLE, INSIGHT)

    /** Cards with a chart or a table that needs the width: never half. */
    val FULL_ONLY: Set<String> = setOf(STEPS, HEART, BREATHING, DAY, TRENDS, TABLE, INSIGHT)

    /**
     * Cards that were a part of another card before: a saved layout that does not know one yet gets it right after that
     * card, shown as that card is, so what was there stays in view. Any other new card waits hidden.
     */
    private val SPLIT_FROM: Map<String, String> = mapOf(BREATHING to HEART)

    /** The id of a plugin's card: the plugin, the person's own plugin inside it (if any) and the card. */
    fun plugin(plugin: String, userPlugin: String?, card: String): String = "plugin:" + listOfNotNull(plugin, userPlugin, card).joinToString("/")

    fun isPlugin(id: String): Boolean = id.startsWith("plugin:")

    val STANDARD_LAYOUT = TodayLayout(STANDARD.map { CardPlace(it) })

    /**
     * Every card the layout knows. Nothing saved yet: the standard layout with every plugin card of [available] shown
     * after Tide, as Today showed them before it could be changed. Once saved: [stored], and a card of [available] it
     * does not know is added hidden at the end, so a new card waits under Add a card.
     */
    fun complete(stored: TodayLayout?, available: List<String>): TodayLayout {
        if (stored == null) {
            val plugins = available.filter(::isPlugin).distinct().map { CardPlace(it) }
            val at = STANDARD.indexOf(TIDE) + 1
            val base = STANDARD_LAYOUT.cards.take(at) + plugins + STANDARD_LAYOUT.cards.drop(at)
            val known = base.map { it.id }.toSet()
            return TodayLayout(base + available.filter { it !in known }.distinct().map { CardPlace(it, shown = false) })
        }
        val base = TodayLayout(stored.cards.flatMap { c ->
            listOf(c) + SPLIT_FROM.filter { (part, from) -> from == c.id && part in available && stored.cards.none { it.id == part } }
                .map { (part, _) -> CardPlace(part, shown = c.shown) }
        })
        val known = base.cards.map { it.id }.toSet()
        return TodayLayout(base.cards + available.filter { it !in known }.distinct().map { CardPlace(it, shown = false) })
    }

    /** The width a card shows at: half only where it can be. */
    fun widthOf(c: CardPlace, fullOnly: (String) -> Boolean): CardWidth = if (fullOnly(c.id)) CardWidth.FULL else c.width

    /** The cards that show, in order: shown and [available] (a card not there now is skipped). */
    fun shown(layout: TodayLayout, available: List<String>): List<CardPlace> {
        val there = available.toSet()
        return layout.cards.filter { it.shown && it.id in there }
    }

    /** The cards to add: [available] but hidden, the app's own first, then the plugins' in [available]'s order. */
    fun hidden(layout: TodayLayout, available: List<String>): List<String> {
        val off = layout.cards.filter { !it.shown }.map { it.id }.toSet()
        val known = layout.cards.map { it.id }.toSet()
        return available.filter { it in off || it !in known }.distinct().sortedBy { if (isPlugin(it)) 1 else 0 }
    }

    /** The rows of [shown]: two half cards in a row share it; a half card without a half one next to it has a row alone. */
    fun rows(shown: List<CardPlace>, fullOnly: (String) -> Boolean): List<List<CardPlace>> {
        val out = mutableListOf<List<CardPlace>>()
        var i = 0
        while (i < shown.size) {
            val c = shown[i]
            val next = shown.getOrNull(i + 1)
            if (widthOf(c, fullOnly) == CardWidth.HALF && next != null && widthOf(next, fullOnly) == CardWidth.HALF) {
                out += listOf(c, next)
                i += 2
            } else {
                out += listOf(c)
                i += 1
            }
        }
        return out
    }

    /**
     * [id] moved to place [to] among the cards that show: the cards that show are put in their new order in the
     * places they had, the others stay where they are.
     */
    fun move(layout: TodayLayout, available: List<String>, id: String, to: Int): TodayLayout {
        val shownIds = shown(layout, available).map { it.id }
        val from = shownIds.indexOf(id)
        if (from < 0) return layout
        val target = to.coerceIn(0, shownIds.size - 1)
        if (target == from) return layout
        val order = shownIds.toMutableList().apply { removeAt(from); add(target, id) }
        val byId = layout.cards.associateBy { it.id }
        val slots = shownIds.toSet()
        val next = order.iterator()
        return TodayLayout(layout.cards.map { c -> if (c.id in slots) byId.getValue(next.next()) else c })
    }

    /** [id] one place up ([by] -1) or down (+1) among the cards that show. */
    fun step(layout: TodayLayout, available: List<String>, id: String, by: Int): TodayLayout {
        val at = shown(layout, available).indexOfFirst { it.id == id }
        return if (at < 0) layout else move(layout, available, id, at + by)
    }

    fun hide(layout: TodayLayout, id: String): TodayLayout = TodayLayout(layout.cards.map { if (it.id == id) it.copy(shown = false) else it })

    /** [id] shown again, at the end of the cards that show. */
    fun add(layout: TodayLayout, id: String): TodayLayout {
        val c = layout.cards.firstOrNull { it.id == id } ?: CardPlace(id, shown = false)
        return TodayLayout(layout.cards.filter { it.id != id } + c.copy(shown = true))
    }

    /** Full becomes half and half full; a card that can't be half stays full. */
    fun toggleWidth(layout: TodayLayout, id: String, fullOnly: (String) -> Boolean): TodayLayout =
        if (fullOnly(id)) layout
        else TodayLayout(layout.cards.map { if (it.id == id) it.copy(width = if (it.width == CardWidth.HALF) CardWidth.FULL else CardWidth.HALF) else it })
}
