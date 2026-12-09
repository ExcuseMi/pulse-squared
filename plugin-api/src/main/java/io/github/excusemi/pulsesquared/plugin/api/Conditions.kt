package io.github.excusemi.pulsesquared.plugin.api

/**
 * A fact this plugin keeps for the person's "When" rules (role condition): "Someone home", "Rain ahead". The person
 * picks it in a custom rule under "From your providers" (Only when / Not when), shown under the plugin's name. The
 * plugin sets its value with [PluginHost.setCondition]; only declared ids are taken. [id]: lower case letters, digits
 * and `_`, unique within the plugin. [validMinutes]: how long one value holds when [PluginHost.setCondition] gives no
 * time of its own (null: until the plugin says otherwise); past it the fact is unknown, so a rule falls back to its
 * base value, never to "no". Declared with [WatchPlugin.conditions] or [PluginHost.declareConditions]. Since 0.4.19; a
 * plugin constructs it, so it never gets a new constructor parameter.
 */
data class ConditionSpec(
    val id: String,
    val name: String,
    val description: String = "",
    val validMinutes: Int? = null,
) {
    companion object {
        /** A valid condition id. */
        val ID = Regex("[a-z0-9_]{1,40}")

        /** The most conditions one plugin declares. */
        const val MAX = 40

        /** The longest a value holds (a week). */
        const val MAX_VALID_MINUTES = 7 * 24 * 60
    }
}

/**
 * One event of a calendar this plugin publishes ([PluginHost.publishCalendar]), in the shape the app gives events to
 * plugins: [start] and [end] epoch milliseconds ([end] excluded; an all-day event from local midnight to the midnight
 * after its last day), [reminders] minutes before the start, [todo] a to-do due at [start] (then [end] = [start]).
 * [id]: unique within its calendar (at most 200 characters). Since 0.4.19; a plugin constructs it, so it never gets a
 * new constructor parameter.
 */
data class CalendarEvent(
    val id: String,
    val title: String,
    val start: Long,
    val end: Long,
    val allDay: Boolean = false,
    val location: String = "",
    val reminders: List<Int> = emptyList(),
    val todo: Boolean = false,
) {
    companion object {
        /** A valid calendar id ([PluginHost.publishCalendar]). */
        val CALENDAR_ID = Regex("[a-z0-9_]{1,40}")

        /** The most calendars one plugin publishes. */
        const val MAX_CALENDARS = 10

        /** The most events in one calendar; a longer list is refused, not cut. */
        const val MAX_EVENTS = 2_000
    }
}
