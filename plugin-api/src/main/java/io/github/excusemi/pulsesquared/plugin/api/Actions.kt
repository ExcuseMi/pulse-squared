package io.github.excusemi.pulsesquared.plugin.api

/**
 * Something this plugin can do when one of the person's triggers fires (role action): "Run a Tasker task", "Turn on a
 * scene". The person adds it to a binding (a trigger and its ordered actions, Watch tab > Automations) and fills its
 * [fields] there; the host runs it with [WatchPlugin.runAction]. [id]: lower case letters, digits and `_`, unique within
 * the plugin. A binding must involve the watch in its trigger or in one of its actions; a plugin action alone does not.
 * Since 0.4.20; a plugin constructs it, so it never gets a new constructor parameter.
 */
data class ActionSpec(
    val id: String,
    val name: String,
    val description: String = "",
    val fields: List<SourceField> = emptyList(),
) {
    companion object {
        /** A valid action id. */
        val ID = Regex("[a-z0-9_]{1,40}")

        /** The most actions one plugin declares. */
        const val MAX = 20

        /** How long one run may take before the host gives up on it. */
        const val TIMEOUT_MS = 30_000L
    }
}

/**
 * Why an action runs ([WatchPlugin.runAction]): [watch] the watch it is about (null: none), [trigger] the trigger in
 * words ("Watch button", "Arrived home"), [binding] the binding's id, [causedBy] the activity log event that fired it
 * (null: none). The host constructs it, so it may get new parameters in a compatible release: a plugin reads it and
 * constructs it only in its tests.
 */
data class ActionContext(
    val watch: WatchId?,
    val trigger: String,
    val binding: String,
    val causedBy: String? = null,
)
