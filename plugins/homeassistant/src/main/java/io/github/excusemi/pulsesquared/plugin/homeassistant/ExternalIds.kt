package io.github.excusemi.pulsesquared.plugin.homeassistant

/**
 * Names Home Assistant keeps: entity registry unique ids, device identifiers and the dashboard's address. The old
 * names are read only: a watch published under one is moved to the new name once ([Bridge]: its old configs are
 * emptied first, so Home Assistant removes those entities and the new ones get the same entity ids), and adoption
 * ([Adoption]) still finds a device published under one after a reinstall.
 */
object ExternalIds {
    /** The prefix of unique_id ("<prefix>_<node>_<object>") and of the device identifier. */
    const val ID_PREFIX = "pulsesquared"

    /** The prefixes of older versions (the original project's, then the first name of this app); read only. */
    val OLD_ID_PREFIXES = listOf("smartsync", "squarewave")

    /** Every prefix a device of this plugin may have in Home Assistant: the new one first. */
    val PREFIXES = listOf(ID_PREFIX) + OLD_ID_PREFIXES

    /** The start of the client ids this version makes. */
    const val CLIENT_ID_PREFIX = "pulsesquared-"

    /** The start of the client ids older versions made: such an id is replaced once, one the person typed stays. */
    val OLD_CLIENT_ID_PREFIXES = listOf("smartsync-", "squarewave-")

    /** The base topic for a new setup. */
    const val BASE_TOPIC = "pulsesquared"

    /** The base topics older versions saved with each setup: such a saved one moves to [BASE_TOPIC] once. */
    val OLD_BASE_TOPICS = listOf("smartsync", "squarewave")

    /** The start of a dashboard's address ("<prefix>-aabbccddeeff") and the key of the marker in its config. */
    const val DASHBOARD_PREFIX = "pulsesquared"
    const val DASHBOARD_MARKER = "pulsesquared_plugin"

    /** The same of the version before the rename: such a dashboard the plugin still keeps moves to the new address. */
    const val OLD_DASHBOARD_PREFIX = "squarewave"
    const val OLD_DASHBOARD_MARKER = "squarewave_plugin"
}
