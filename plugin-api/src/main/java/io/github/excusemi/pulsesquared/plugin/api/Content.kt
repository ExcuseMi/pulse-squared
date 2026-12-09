package io.github.excusemi.pulsesquared.plugin.api

/**
 * What this plugin can put on the watch (role content): one or more slot kinds ([ContentSlots]) under a [name] the
 * person sees ("Next meeting"). A watch slot has one owner at a time: the app's own feature by default; the person
 * picks another provider on the slot's page (Watch tab > On the watch). The plugin writes with
 * [PluginHost.setContent]; a write to a slot it does not own is refused. Plugins may fill [ContentSlots.FACE],
 * [ContentSlots.CUSTOM_ITEM] and [ContentSlots.WORLD_CITY] so far. Since 0.4.22; a plugin constructs it, so it never
 * gets a new constructor parameter.
 */
data class ContentSpec(val slots: List<String>, val name: String = "")

/**
 * The watch's content slots by kind. A slot is its kind, and for the numbered kinds its number from 1:
 * `FACE`, `CUSTOM_ITEM`, `WORLD_CITY:2`. Which slots a watch has comes from its model. Since 0.4.22.
 */
object ContentSlots {
    /** The watch face shown (a value of setting `watch_face`). */
    const val FACE = "FACE"

    /** The face's custom item (a value of setting `custom_slot`). */
    const val CUSTOM_ITEM = "CUSTOM_ITEM"

    /** A world time city, numbered from 1; its value is a time zone id ("Asia/Tokyo"). */
    const val WORLD_CITY = "WORLD_CITY"

    /** A tide port (numbered); filled by the app's tide feature, not by plugins yet. */
    const val TIDE_PORT = "TIDE_PORT"

    /** An alarm (numbered); filled by the app's wake-up alarms, not by plugins yet. */
    const val ALARM = "ALARM"

    /** A reminder on the watch (numbered); not by plugins yet. */
    const val WATCH_REMINDER = "WATCH_REMINDER"

    /** Every kind. */
    val KINDS = listOf(FACE, CUSTOM_ITEM, TIDE_PORT, WORLD_CITY, ALARM, WATCH_REMINDER)

    /** The kinds a plugin may declare and fill now. */
    val FOR_PLUGINS = setOf(FACE, CUSTOM_ITEM, WORLD_CITY)

    /** The numbered kinds. */
    val NUMBERED = setOf(TIDE_PORT, WORLD_CITY, ALARM, WATCH_REMINDER)

    /** Slot [n] (from 1) of [kind]: "WORLD_CITY:2"; a kind that is not numbered is its own slot. */
    fun of(kind: String, n: Int = 0): String = if (kind in NUMBERED) "$kind:$n" else kind

    /** The kind of [slot] ("WORLD_CITY:2" gives WORLD_CITY). */
    fun kind(slot: String): String = slot.substringBefore(':')
}
