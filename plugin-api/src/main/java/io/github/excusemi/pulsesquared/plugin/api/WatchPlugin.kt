package io.github.excusemi.pulsesquared.plugin.api

import androidx.compose.runtime.Composable

/**
 * A plugin: something the app runs for the watches (a Home Assistant link, a Health Connect writer, a webhook). Found
 * by the host through `META-INF/services/io.github.excusemi.pulsesquared.plugin.api.WatchPlugin` (java.util.ServiceLoader), so
 * it needs a public constructor without arguments.
 *
 * Threading and limits: the host calls [activate], [deactivate] and [onEvent] off the main thread, one at a time per
 * plugin, each with a time limit of at least: [activate] 15 s, [onEvent] 30 s, [deactivate] 5 s. Time spent waiting in
 * [PluginHost] calls does not count. A call over its limit is cancelled; one that ignores the cancellation (blocked in a
 * socket or a lock) turns the plugin off at once. An exception thrown here (also a CancellationException of the
 * plugin's own) is caught and counted; 5 failures in a row turn the plugin off and Settings says so.
 *
 * Events come one at a time and in order, on a bounded queue of this plugin's own (64 at least): a slow plugin delays
 * only itself. When the queue is full the oldest events that a newer one makes stale are dropped first, and the
 * plugin gets [WatchEvent.EventsLost]. Events are not kept across a process death: in [activate] a plugin reconciles
 * from [PluginHost.context] and [PluginHost.history] instead of relying on events it may have missed.
 */
interface WatchPlugin {
    /** Stable id, lower case letters, digits and `_` (for example "home_assistant"). Names its settings and storage. */
    val id: String

    /** The name the person sees (Settings, Actions). */
    val name: String

    /** One short line about what it does, for its row in Settings > Plugins; "" for none. */
    val summary: String get() = ""

    /** Two or three plain sentences of what it can do, first on its details page; "" for none (the [summary] shows). */
    val description: String get() = ""

    /** One short line of what the person must have, for "Needs: ..." ("Your Home Assistant URL and a token"); "" for none. */
    val setupNeeds: String get() = ""

    /** Its guide or documentation (https), the "Guide" link of its details page; null for none. */
    val infoUrl: String? get() = null

    /** Its source code (https); null for none. */
    val sourceUrl: String? get() = null

    /** Where to report a problem (https); null for none. */
    val issuesUrl: String? get() = null

    /** Who made it ("ExcuseMi"); "" for none. */
    val author: String get() = ""

    /** Its licence, an SPDX id ("MIT", "GPL-3.0-or-later"); "" for none. */
    val license: String get() = ""

    /** Still being tried out: the host marks it "Beta" by its name and says its numbers may change. Since 0.4.27. */
    val beta: Boolean get() = false

    /** The interface version this plugin was built against: write `override val apiVersion = PluginApi.VERSION`. */
    val apiVersion: String

    /** The plugin's own version, shown in Settings > Plugins ("0.1.0"). */
    val version: String

    /** What the plugin reads, controls, sends where and keeps ([PluginAccess]); the host keeps it to that. */
    val access: PluginAccess

    /** Its icon in Settings, its Actions card and the App log; null: the host's plugin icon. */
    val icon: PluginIcon? get() = null

    /**
     * What it cannot work without outside the app ([PluginDependency]): another app, an approval, a permission. The
     * host checks them, shows the plugin disabled with the reason while one is unmet, and pauses it when one goes.
     */
    val dependencies: List<PluginDependency> get() = emptyList()

    /**
     * The plugin's own texts: language tag to key to text ([PluginStrings]), read with [PluginHost.t]. Ship at least
     * "en". Since 0.2.5; an older host does not read it.
     */
    val strings: Map<String, Map<String, String>> get() = emptyMap()

    /**
     * Starts the plugin. [host] is valid until [deactivate] and revoked after it ([PluginHost]). Declare
     * [PluginHost.declareNeeds] here. Events that happen meanwhile are queued and come after this returns.
     */
    suspend fun activate(host: PluginHost)

    /**
     * Stops the plugin: end sockets and jobs. Never called while [onEvent] runs (the host cancels a running one and waits
     * up to 5 s first). Its queued events and commands are dropped by the host.
     */
    suspend fun deactivate()

    /** One event. Return when it is handled; long work belongs in the plugin's own scope. */
    suspend fun onEvent(event: WatchEvent)

    /**
     * True: a runtime for the person's own plugins (JavaScript), not a plugin the person sees. The host keeps it on,
     * lists none of it in Settings > Plugins but its [PluginUi.userPlugins] in the "User" section, and serves it the
     * activity log without a yes of its own: each user plugin's events and writes are approved on that plugin's page,
     * and the runtime delivers only those. Since 0.2.6.
     */
    val isRuntime: Boolean get() = false

    /**
     * What it provides to the app ([Provides]): its notification sources. Null: none declared; a plugin with
     * [Control.NOTIFICATIONS] then has one implicit source named after it ([SourceSpec.DEFAULT]). Since 0.4.18.
     */
    val provides: Provides? get() = null

    /**
     * Its conditions ([ConditionSpec]): facts it keeps for the person's "When" rules, set with
     * [PluginHost.setCondition]. A plugin whose conditions change at run time declares them with
     * [PluginHost.declareConditions] instead. A new role is a new member, not a parameter of [Provides] (a plugin
     * constructs that). Since 0.4.19.
     */
    val conditions: List<ConditionSpec> get() = emptyList()

    /**
     * Its actions ([ActionSpec]): what it can do when one of the person's triggers fires (Watch tab > Automations). The
     * host calls [runAction] with the person's field values. Since 0.4.20.
     */
    val actions: List<ActionSpec> get() = emptyList()

    /**
     * Its triggers ([TriggerSpec]): what it tells the app has happened, for the person's bindings (Watch tab >
     * Automations), fired with [PluginHost.fireTrigger]. A plugin whose triggers change at run time declares them with
     * [PluginHost.declareTriggers] instead. Since 0.4.21.
     */
    val triggers: List<TriggerSpec> get() = emptyList()

    /**
     * Runs action [id] (one of [actions]) with the person's [params] (field id to value, as text). Returns a short
     * result in words ("Scene on"), shown in the binding's last run and the App log, or `Failed` with why. The host
     * gives up after [ActionSpec.TIMEOUT_MS]. Since 0.4.20; by default NOT_SUPPORTED.
     */
    suspend fun runAction(id: String, params: Map<String, String>, ctx: ActionContext): PluginResult<String> =
        PluginResult.Failed(FailReason.NOT_SUPPORTED, "no action $id")

    /**
     * The name of its first required setting that is empty or not valid ("Webhook URL"), read from [settings] (its
     * stored settings, readable while it is off); null when every required one is filled. While it names one, the
     * plugin cannot be switched on (the switch says "Fill in <name> first"), and one that is on pauses with that
     * reason (logged and shown) until it is filled again. Keep it cheap: no network, no blocking beyond the store.
     * Since 0.4.23; by default none.
     */
    fun missingSetting(settings: StoredSettings): String? = null

    /**
     * What it can put on the watch ([ContentSpec]): slot kinds it may fill with [PluginHost.setContent] once it owns
     * the slot (Watch tab > On the watch). Since 0.4.22.
     */
    val content: List<ContentSpec> get() = emptyList()

    /** What the plugin shows in the app; null for none. */
    val ui: PluginUi? get() = null

    /**
     * A permission flow of its own (Health Connect's permission screen): the host starts this intent instead of the
     * runtime request, then checks again. Null: the host asks for the runtime permissions itself.
     */
    fun permissionIntent(context: android.content.Context): android.content.Intent? = null

    /**
     * Which of its own [PluginAccess.androidPermissions] are missing, for permissions the host cannot check itself
     * (Health Connect before Android 14: `getGrantedPermissions()`). Null: the host checks each one with the system.
     * The host calls it off the main thread with a limit of 5 s (at start, after a turn-on, after an answer, when the
     * app comes to the front) and keeps the answer; a call over the limit keeps the answer before. It counts only for
     * names in [PluginAccess.androidPermissions]: the host checks the location permission itself.
     */
    suspend fun missingPermissions(context: android.content.Context): Set<String>? = null
}

/**
 * What a plugin shows in the app. The host lists it in Settings > Plugins (icon, name and one status line, from the
 * text of its last [PluginStatus.Ok]; a tap opens its page: the on/off switch, its status, [PageContent] and its
 * [PluginAccess]) and, with
 * [hasActionsRow], in the Actions tab (icon, name, the same switch, and below it [ActionsRow] while the plugin is on).
 * Screens run in the app's theme.
 *
 * The composables run on the main thread and must not block (no storage writes: [PluginStorage] may block). They may
 * run while the plugin is off, before [WatchPlugin.activate] or after [WatchPlugin.deactivate]: show what can be shown
 * then. An exception thrown in a composable is not caught: Compose cannot isolate it, so it ends the app.
 */
interface PluginUi {
    /** The plugin's own screen, full size; [onBack] closes it (the back gesture does too). */
    @Composable
    fun SettingsScreen(onBack: () -> Unit)

    /**
     * True: the host draws [PageContent] on the plugin's page, under its switch and status, and [SettingsScreen] opens
     * only when the plugin asks for it ([opensOnTurnOn]). False: the page has a "Settings" row that opens [SettingsScreen].
     */
    val hasPageContent: Boolean get() = false

    /**
     * The plugin's settings and status as part of its page: no back button, no title and no scrolling of its own (the
     * page scrolls). Action buttons show their progress and result inline ("Connecting...", then the outcome).
     */
    @Composable
    fun PageContent() {}

    /** True: the host opens [SettingsScreen] each time the plugin is turned on, once it is active (to ask for permissions). */
    val opensOnTurnOn: Boolean get() = false

    /** True: the plugin has a card in the Actions tab. */
    val hasActionsRow: Boolean get() = false

    /** The plugin's part of its Actions card (what a watch button press does); [onOpenSettings] opens [SettingsScreen]. */
    @Composable
    fun ActionsRow(onOpenSettings: () -> Unit) {}

    /**
     * The person's own plugins this plugin runs (user scripts), for the "User" section of Settings > Plugins. Read from
     * a composable: back it with Compose state so the list updates. Since 0.2.6.
     */
    fun userPlugins(): List<UserPluginRow> = emptyList()

    /** The page of the user plugin [id] (one of [userPlugins]), full size; [onBack] closes it. Since 0.2.6. */
    @Composable
    fun UserPluginScreen(id: String, onBack: () -> Unit) {}

    /**
     * The cards this plugin adds to the Today screen, under the app's own: the host draws their blocks ([UiBlock]) in
     * its design, at most the first [PluginCard.MAX_TODAY_BLOCKS] of each, sorted by title. Read from a composable: back
     * it with Compose state so the cards update. Since 0.4.14.
     */
    fun todayCards(): List<PluginCard> = emptyList()

    /**
     * The title of this plugin's card on the page of [view] (a past workout, or the one that runs now: the live card
     * and page); null: no card there. Asked only of a plugin that is on and declares [DataUse.ROUTES]. Keep it cheap: no
     * storage, no network. Since 0.4.26.
     */
    fun workoutCard(view: WorkoutView): String? = null

    /**
     * Its card on the workout page, under the host's title ([workoutCard]): the host draws the card around it. [full]
     * true: the whole page under the host's top bar (the plugin draws all of it: on the live page the space above the
     * live figures); [onOpenFull] opens that page from the card (null: on the full page, or when there is none). Since
     * 0.4.26.
     */
    @Composable
    fun WorkoutCard(view: WorkoutView, full: Boolean, onOpenFull: (() -> Unit)?) {}
}

/** A user plugin (a script) as the host knows it: its own stable [id] (`[a-z0-9_]`), [name] and [version]. Since 0.2.6. */
data class UserPlugin(val id: String, val name: String, val version: String)

/** A user plugin's row in Settings > Plugins: [status] its one line ("On", "Off", "Error: ..."); [beta] still being tried out (since 0.4.27). Since 0.2.6. */
data class UserPluginRow(val id: String, val name: String, val status: String, val on: Boolean, val beta: Boolean = false)

/**
 * What a plugin needs from the host. The host keeps the union over the active plugins: a need of a plugin that is off
 * or failed counts for nothing, and so does a need its [PluginAccess] does not cover. This type gets no new field in
 * a compatible release (README): a new need comes as a new type and host call.
 */
data class PluginNeeds(
    /**
     * Value keys ([PluginHost.valueCatalog]) the host should read for this plugin; empty = none, null = every key of a
     * kind it declared ([PluginAccess.reads]; the full read takes link time on every connection). The union is read:
     * a plugin with an empty set still gets [WatchEvent.ValuesUpdated] when another plugin asked for values.
     */
    val values: Set<String>? = emptySet(),
    /**
     * The host reads the watch settings of the catalogue ([PluginHost.settingCatalog]) at each connection, for the
     * context ([EventContext.settings]; needs [DataUse.WATCH_SETTINGS] or [DataUse.BODY_PROFILE], only the rows of the
     * declared kind are served). False: the context holds only what another plugin or the app happened to read.
     */
    val settings: Boolean = false,
    /** The plugin wants [WatchEvent.ButtonPressed] (needs [Control.BUTTON_PRESS]): it is listed among the actions a press runs. */
    val buttonPress: Boolean = false,
    /** The plugin uses health data (needs a health [DataUse]): the host reads the watch's health log in the background as well. */
    val healthReads: Boolean = false,
    /**
     * Send [WatchEvent.Wake] about every this many minutes (15 at least; null = never), also when the app was stopped:
     * the host's one periodic job starts the plugins first. Not exact: Android may delay it (Doze). The host keeps the
     * process (and the job's network) until [WatchPlugin.onEvent] of that [WatchEvent.Wake] returns, 60 s at most.
     */
    val wakeEveryMinutes: Int? = null,
    /**
     * Send [WatchEvent.Wake] at this time (epoch milliseconds; null = no alarm), also when the app was stopped or the
     * device sleeps: the host sets one exact alarm for the earliest time of all plugins, when Android allows exact
     * alarms to the app, and ignores this otherwise (the periodic [wakeEveryMinutes] still runs). Declare again after
     * each wake-up to plan the next one. Only for a time the person waits for (a reminder before an event).
     */
    val exactAlarmAt: Long? = null,
)
