package io.github.excusemi.pulsesquared.plugin.api

/**
 * What a plugin provides to the app beside its own work ([WatchPlugin.provides]): notification sources now; later
 * 0.4.x releases add their roles as new types and host calls, never as new parameters here. Since 0.4.18.
 */
data class Provides(val sources: List<SourceSpec> = emptyList())

/**
 * A notification source of a plugin: a kind of message the person sets up on its own (on or off per watch, remind on
 * the watch, the phone or both, a "When" rule, a wait limit and skip words). [id]: lower case letters, digits and `_`,
 * unique within the plugin. [urgent]: the defaults When Always, no wait and Remind on both (shown as "Urgent"; the
 * person may change all of it). [defaultWhen]: the rule of a source never set up, [WHEN_ALWAYS] or
 * [WHEN_NOT_ASLEEP_DRIVING] (null: not asleep or driving, Always when urgent). [defaultWait]: its wait limit in minutes,
 * 0, 15, 30, 60 or [WAIT_UNTIL_DEADLINE] (null: 30, none when urgent). [fields]: the source's own settings, drawn by the
 * app on the source's page and read with [PluginHost.sourceSettings]. [phoneCapable]: its messages may go to the phone.
 * Since 0.4.18; a plugin constructs it, so it never gets a new constructor parameter.
 */
data class SourceSpec(
    val id: String,
    val name: String,
    val description: String = "",
    val urgent: Boolean = false,
    val kind: NotificationKind = NotificationKind.GENERIC,
    val fields: List<SourceField> = emptyList(),
    val defaultWhen: String? = null,
    val defaultWait: Int? = null,
    val phoneCapable: Boolean = true,
) {
    companion object {
        /** The implicit source of a plugin that declares none: its `notify` and `notificationReceived` go there. */
        const val DEFAULT = "default"
        const val WHEN_ALWAYS = "always"
        const val WHEN_NOT_ASLEEP_DRIVING = "not_asleep_driving"
        const val WAIT_UNTIL_DEADLINE = -1

        /** A valid source id. */
        val ID = Regex("[a-z0-9_]{1,40}")
    }
}

/** One setting of a source ([SourceSpec.fields]); values are kept as text. [choices]: the values of a [SourceFieldType.CHOICE]. Since 0.4.18. */
data class SourceField(
    val id: String,
    val name: String,
    val type: SourceFieldType = SourceFieldType.TEXT,
    val default: String? = null,
    val description: String = "",
    val choices: List<String> = emptyList(),
) {
    /** An action can't do anything without it: a routine whose step leaves it empty is not finished. Set by [needed]; not a constructor parameter. */
    var required: Boolean = false
        private set

    /** This field, needed by its action ([required]). */
    fun needed(): SourceField = apply { required = true }
}

enum class SourceFieldType { TEXT, NUMBER, SWITCH, CHOICE }

/**
 * A message of a source ([PluginHost.message]). [key]: makes it one message (the host gives a key once per watch within
 * 24 h; null: none). [deadline]: epoch milliseconds after which it is of no use (null: the source's wait limit, at most
 * a day). [reason]: why now, shown in Recent and the App log (never the title or text there). Since 0.4.18; a plugin
 * constructs it, so it never gets a new constructor parameter.
 */
data class SourceMessage(
    val title: String,
    val text: String,
    val kind: NotificationKind = NotificationKind.GENERIC,
    val app: String? = null,
    val key: String? = null,
    val deadline: Long? = null,
    val reason: String? = null,
)

/**
 * A source's setup on one watch as the person set it ([PluginHost.sourceSettings]): [remindOn] "watch", "phone" or
 * "both"; [waitMinutes] as [SourceSpec.defaultWait]; [fields] its own settings by id; [isDefault] never changed. Made
 * by the host: read its fields only (new ones may come last). Since 0.4.18.
 */
data class SourceSettings(
    val on: Boolean,
    val remindOn: String,
    val waitMinutes: Int,
    val fields: Map<String, String>,
    val isDefault: Boolean,
)
