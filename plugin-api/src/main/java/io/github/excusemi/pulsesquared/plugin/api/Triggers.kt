package io.github.excusemi.pulsesquared.plugin.api

/**
 * Something this plugin tells the app has happened (role trigger): "Doorbell rang", "Washing machine done". The person
 * picks it on the Watch tab (Automations) as the trigger of a binding, listed under the plugin's name, and adds actions
 * to it; the plugin fires it with [PluginHost.fireTrigger]. Only declared ids are taken. [id]: lower case letters,
 * digits and `_`, unique within the plugin. [fields]: the names of the values a fire may carry ([FIELD]); an action's
 * text uses them as `{name}` placeholders ("{title} starts"). A binding must involve the watch in its trigger or in one
 * of its actions: a plugin trigger needs an action on the watch. Declared with [WatchPlugin.triggers] or
 * [PluginHost.declareTriggers]. Since 0.4.21; a plugin constructs it, so it never gets a new constructor parameter.
 */
data class TriggerSpec(
    val id: String,
    val name: String,
    val description: String = "",
    val fields: List<String> = emptyList(),
) {
    companion object {
        /** A valid trigger id. */
        val ID = Regex("[a-z0-9_]{1,40}")

        /** A valid field name. */
        val FIELD = Regex("[a-z0-9_]{1,40}")

        /** The most triggers one plugin declares. */
        const val MAX = 20

        /** The most fields one fire carries. */
        const val MAX_FIELDS = 10

        /** The longest value of a field; a longer one is cut. */
        const val VALUE_MAX = 500
    }
}
