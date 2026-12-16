package io.github.excusemi.pulsesquared.plugin.jsruntime

import com.google.gson.Gson
import io.github.excusemi.pulsesquared.plugin.api.ActorType
import io.github.excusemi.pulsesquared.plugin.api.CalendarEvent
import io.github.excusemi.pulsesquared.plugin.api.EventFamily
import io.github.excusemi.pulsesquared.plugin.api.EventKind
import io.github.excusemi.pulsesquared.plugin.api.EventRecord
import io.github.excusemi.pulsesquared.plugin.api.NotificationKind
import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import io.github.excusemi.pulsesquared.plugin.api.PluginKind

/**
 * The JavaScript API of JS plugins, defined once here: the prelude implements it ([PRELUDE]), `pulsesquared.d.ts` is
 * rendered from it and the plugin interface's tables ([dts]; JsApiDtsTest fails when the file drifts), and the
 * permission of each action is named here.
 */
object JsApi {
    /** One global of the API: its TypeScript declaration and its doc comment. */
    data class Member(val declaration: String, val doc: String)

    /** An action a plugin may call, with the permission it needs ([permissionOf]). */
    const val SET_SETTING = "watch.setSetting"
    const val PHONE_NOTIFY = "phone.notify"

    /** The permission of action [name] with its arguments: `phone.notify`, `watch.setSetting:<setting key>`. */
    fun permissionOf(name: String, settingId: String?): String = if (name == SET_SETTING) "$SET_SETTING:$settingId" else name

    val members = listOf(
        Member(
            "declare function on<K extends EventKind>(kind: K, handler: (event: PulseSquaredEvent) => void): void;",
            "Runs handler for each event of kind. Needs that kind under permissions.events in manifest.yaml, but the locale events and the plugin's own " +
                "(plugin interface ${JsLifecycle.SINCE}): PLUGIN_STARTED once per instance each time it starts (turned on, installed or updated, the app started, " +
                "its watches changed), SETTINGS_CHANGED once per instance when the person changes one of its settings (fields.key the setting's key, never its " +
                "value; a per-watch setting has watch and reaches only that watch's instance).",
        ),
        Member(
            "declare function on(kind: `plugin:${'$'}{string}`, handler: (message: PluginMessage) => void): void;",
            "Runs handler for each message another plugin (or this one) sends with emit(name, data), kind \"plugin:<name>\". " +
                "Needs the name under permissions.listens in manifest.yaml (approved by the person). Delivered after the sender's call ends, " +
                "to every running plugin that listens.",
        ),
        Member(
            "declare function emit(name: string, data?: any): void;",
            "Sends the message name (lower case letters, digits, . and _, at most ${JsMessages.MAX_NAME} characters, e.g. \"stress.detected\") with data " +
                "(anything JSON can hold, at most ${JsMessages.MAX_DATA_BYTES / 1024} KB) to the plugins that listen to it. Inside a handler or timer only. " +
                "Throws for a name not under permissions.emits in manifest.yaml (approved by the person) or data too big. At most ${JsMessages.PER_MINUTE} " +
                "a minute (more are dropped and logged once); a message handled more than ${JsMessages.MAX_DEPTH} messages deep in a chain is dropped. One line in the App log.",
        ),
        Member(
            "declare const watch: {\n" +
                "  /** Changes one watch setting by its catalog key. Needs permission watch.setSetting:<id>. */\n" +
                "  setSetting(id: string, value: string | number | boolean, options?: ActionOptions): void;\n" +
                "};",
            "Asks the app for watch actions. They run after the handler returns, through the app's watch queue, as " +
                "requests with this plugin as actor (PLUGIN, kind USER) and the reason given.",
        ),
        Member(
            "declare const facts: {\n" +
                "  /** Sets this plugin's fact id (one of manifest.yaml provides.facts) to a value of its type (bool true or false, number, text, enum one of its options, time epoch ms or a Date), or null when not known (a condition on it then does not hold a routine back). validMinutes: how long it holds (default the manifest's validMinutes, else until the next set; at most ${ManifestRoutines.MAX_VALID_MINUTES}). Kept across a restart of the app. Throws for an undeclared id or a value of another type. */\n" +
                "  set(id: string, value: boolean | number | string | Date | null, options?: { validMinutes?: number }): void;\n" +
                "};",
            "The plugin's facts (manifest.yaml provides.facts, plugin interface ${ManifestRoutines.SINCE}): the conditions it declares under provides.conditions compare them " +
                "(op lt, gt, eq, in; within for a time fact: at most the param's minutes ahead, a passed one counting while the fact holds). A change is an App log line and waiting routines are checked again.",
        ),
        Member(
            "declare const moments: {\n" +
                "  /** Replaces the feed of moment trigger (one of manifest.yaml provides.moments) with list, at least 48 h ahead: each {key, at, end?, attrs?, values?}. key is the plugin's own identity of the thing; the same key and instant is the same occurrence (a moment moved within the trigger's tolerance too). attrs tags it for the routine's params ({param: [option ids]}); values are its {placeholders} (time as epoch ms). At most ${JsRoutines.MAX_MOMENTS}. */\n" +
                "  publish(trigger: string, list: Array<{ key: string; at: number | Date; end?: number | Date; attrs?: Record<string, string[]>; values?: Record<string, string | number> }>): void;\n" +
                "};",
            "The plugin's moments (manifest.yaml provides.moments, plugin interface ${ManifestRoutines.SINCE}): the app schedules each routine on one, takes off its lead and fires it once per occurrence, " +
                "also when the phone sleeps. The plugin never sends to the watch itself.",
        ),
        Member(
            "declare const options: {\n" +
                "  /** The options of dynamic enum param of trigger (dynamic: true), each {id, label} in the app's language; given again after a start or a change. At most ${JsRoutines.MAX_OPTIONS}. */\n" +
                "  set(trigger: string, param: string, list: Array<{ id: string; label: string }>): void;\n" +
                "};",
            "The choices of a param that the plugin knows only at run time (a tradition's prayers). A routine keeps the picked ones with their labels.",
        ),
        Member(
            "declare const routines: {\n" +
                "  /** The args of the routines that are on with trigger: one object per routine, each param by its id (a text, or a list of ids for an enum). For params with match: plugin (a threshold or a check time the plugin works with). */\n" +
                "  uses(trigger: string): ReadonlyArray<Readonly<Record<string, string | string[]>>>;\n" +
                "};",
            "What the person's routines ask of this plugin's triggers, read when the plugin works out its fires.",
        ),
        Member(
            "declare const content: {\n" +
                "  /** Puts value in watch slot slot (FACE, CUSTOM_ITEM or WORLD_CITY:<n>, a kind of manifest.yaml provides.content); WORLD_CITY takes a time zone id. Written only while the person picked this plugin for the slot (Watch tab > On the watch); the app logs every write, wait and refusal. Throws for an undeclared kind. */\n" +
                "  set(slot: string, value: string, options?: { watch?: string }): void;\n" +
                "};",
            "What the plugin puts on the watch (manifest.yaml provides.content, plugin interface ${ManifestContent.SINCE}). One owner per slot: the app's own feature unless the person picks the plugin.",
        ),
        Member(
            "declare const actions: {\n" +
                "  /** Handles action id (one of manifest.yaml provides.actions) when a routine's step runs it. params: the step's args by param id (a number or duration as a number, a switch as true or false, else a text); ctx: { watch, trigger, binding } (binding the routine's id). Return (or resolve to) a short result text; throw to fail it. The app waits at most ${io.github.excusemi.pulsesquared.plugin.api.ActionSpec.TIMEOUT_MS / 1000} s. */\n" +
                "  on(id: string, handler: (params: Record<string, string | number | boolean>, ctx: { watch: string | null; trigger: string; binding: string }) => string | void | Promise<string | void>): void;\n" +
                "};",
            "The plugin's steps for routines (manifest.yaml provides.actions, plugin interface ${ManifestRoutines.SINCE}). Each run and its result is an App log line.",
        ),
        Member(
            "declare const triggers: {\n" +
                "  /** Fires event or mirror trigger (one of manifest.yaml provides.triggers): the routines on it run. key is the thing's own identity (fired once per key); attrs tags it for the routines' params; values are its {placeholders}; until when it is of no use any more; watch the watch it is about. */\n" +
                "  fire(trigger: string, f: { key: string; attrs?: Record<string, string[]>; values?: Record<string, string | number>; until?: number | Date; watch?: string }): void;\n" +
                "  /** A mirror trigger's thing with key changed: what the routines put on the watch is changed in place. */\n" +
                "  update(trigger: string, f: { key: string; attrs?: Record<string, string[]>; values?: Record<string, string | number>; until?: number | Date }): void;\n" +
                "  /** The thing with key is over (a mirror: gone, its message is taken off the watch). */\n" +
                "  end(trigger: string, key: string): void;\n" +
                "};",
            "The plugin's triggers (manifest.yaml provides.triggers, plugin interface ${ManifestRoutines.SINCE}). Each fire is an App log line with the trigger and the key's routine, never the values.",
        ),
        Member(
            "declare const calendars: {\n" +
                "  /** Publishes this plugin's calendar id (one of manifest.yaml provides.calendars) with all its events, replacing the ones before; name its name (default the manifest's). At most ${CalendarEvent.MAX_EVENTS} events; throws for an undeclared id or a bad event. Inside a handler or timer only. No permission. */\n" +
                "  publish(id: string, name: string | null, events: Array<{ id: string; title: string; start: number | Date; end?: number | Date; allDay?: boolean; location?: string; reminders?: number[]; todo?: boolean }>): void;\n" +
                "};",
            "The plugin's calendars (manifest.yaml provides.calendars, plugin interface 0.4.19). An event has the shape calendar.events gives: " +
                "id (unique in the calendar), title, start and end (epoch milliseconds or a Date; end excluded, an all-day event from local midnight), allDay, location, " +
                "reminders (minutes before the start) and todo (a to-do due at start; end may be left out). The calendar shows in Manage calendars with the plugin's name " +
                "and gets reminders on the watch and the \"In an event of\" fact like the person's own calendars; it is not in calendar.events of plugins.",
        ),
        Member(
            "declare const phone: {\n" +
                "  /** Shows a notification on this phone from the app, the plugin's name under it; tapping it opens the app. Needs permission phone.notify. */\n" +
                "  notify(title: string, message: string, options?: ActionOptions): void;\n" +
                "};",
            "Asks the phone for actions. They run after the handler returns and count as actions (the same limits); " +
                "a new notification of this plugin takes the place of the one before. Nothing shows while the app may not post notifications.",
        ),
        Member("declare function log(text: string): void;", "A line in the App log under this plugin."),
        Member(
            "declare function t(key: string, args?: Record<string, string | number>, count?: number): string;",
            "This plugin's text for key in the app's language (strings in manifest.yaml or strings/<tag>.json; fallback " +
                "nl-BE, nl, en; {name} placeholders; with count the plural key key.one / key.other); the key when none has it.",
        ),
        Member(
            "declare const locale: Readonly<{\n" +
                "  languageTags: string[]; appLanguage: string | null; region: string | null; timeZone: string; hour24: boolean;\n" +
                "  firstDayOfWeek: string; measurementSystem: \"METRIC\" | \"US\" | \"UK\"; temperatureUnit: \"CELSIUS\" | \"FAHRENHEIT\";\n" +
                "  units: Readonly<Record<string, string>>;\n" +
                "}>;",
            "The app's language, region, time zone, clock and units now. Changes come as LOCALE_CHANGED, UNITS_CHANGED " +
                "and TIMEZONE_CHANGED (no permission needed).",
        ),
        Member(
            "declare const format: {\n" +
                "  number(value: number, decimals?: number): string;\n" +
                "  /** epochMillis in the app's time zone; style \"short\" (default) or \"long\". */\n" +
                "  date(epochMillis: number, style?: \"short\" | \"long\"): string;\n" +
                "  time(epochMillis: number): string;\n" +
                "  distance(meters: number, decimals?: number): string;\n" +
                "  temperature(celsius: number, decimals?: number): string;\n" +
                "  /** kcal in the app's energy unit (kcal or kJ), a whole number: \"1,450 kcal\" or \"6,067 kJ\". locale.units.energy says which (\"kcal\" or \"kj\"); UNITS_CHANGED when it changes. Plugin interface 0.4.27. */\n" +
                "  energy(kcal: number): string;\n" +
                "};",
            "Numbers, dates, times and units in the words of the app's locale; never format them by hand.",
        ),
        Member(
            "declare const settings: Readonly<Record<string, any>>;",
            "The values the person set on the plugin's page: its own settings (manifest.yaml settings) and the variables " +
                "of its pack it uses (manifest.yaml uses, pack.yaml variables), by key; a default until set. Read it in the handler. " +
                "A setting with per_watch: true is an object by watch id ({ [watchId]: value }); a watch with no value set is " +
                "left out, so give a fallback (settings.goal[event.watch] ?? 8000). With several watches at once each instance (each watch the plugin is on for) " +
                "reads its own value of every other setting, but one with shared: true (a URL, a token), one value for all. A setting of type calendar is the calendar the person " +
                "picked from the shared ones, { id, name } (undefined while none is picked); one of type calendars is a list of them ([] while none " +
                "is picked). The id stays when the calendar is renamed: compare it with an event's calendarId, or pass the list as " +
                "calendar.events({ calendars }). A setting with required: true is filled while the plugin runs: the app does not switch it on " +
                "without it, and stops it when it is cleared (plugin interface 0.4.23).",
        ),
        Member(
            "declare const storage: {\n" +
                "  /** The value under key, undefined when none. */\n" +
                "  get(key: string): any;\n" +
                "  /** Keeps value (anything JSON can hold) under key; over the quota it throws. */\n" +
                "  set(key: string, value: any): void;\n" +
                "  remove(key: string): void;\n" +
                "  keys(): string[];\n" +
                "  /** The same calls on one store of all this plugin's instances (plugin interface ${JsLifecycle.SINCE}), apart from storage's own: with several watches at once each instance has its own storage, this one they share. */\n" +
                "  readonly shared: { get(key: string): any; set(key: string, value: any): void; remove(key: string): void; keys(): string[] };\n" +
                "};",
            "This plugin's own store, and storage.shared (each ${JsStorage.MAX_BYTES / 1024 / 1024} MB, a value ${JsStorage.MAX_VALUE / 1024 / 1024} MB, ${JsStorage.MAX_KEYS} keys of at most ${JsStorage.MAX_KEY} characters): kept across restarts and in Export " +
                "data, so never a token (use a setting of type secret). Needs permissions.storage: true in manifest.yaml.",
        ),
        Member(
            "declare const plugin: Readonly<{\n" +
                "  /** This plugin's id as the app writes it: \"js:\" + the id of manifest.yaml (\"js:calories\"), the plugin field of its food entries. */\n" +
                "  id: string;\n" +
                "  /** The version of manifest.yaml. */\n" +
                "  version: string;\n" +
                "  /** The watch this instance runs for (several watches at once): id as in context() and event.watch, address its Bluetooth address (null when unknown), name and model. Null for an instance of no one watch (one watch at a time: it follows the connected watch). */\n" +
                "  watch: { id: string; address: string | null; name: string; model: string } | null;\n" +
                "}>;",
            "Who this plugin and this instance are (plugin interface ${JsLifecycle.SINCE}). No permission.",
        ),
        Member(
            "declare function every(minutes: number, fn: () => void): void;",
            "Runs fn every minutes (15 to 1440), also in the background (the app wakes every 15 minutes, so a run may be " +
                "that late). At the top level only, at most 4 timers. Needs permissions.timers: true in manifest.yaml.",
        ),
        Member(
            "declare function at(time: string, fn: () => void): void;",
            "Runs fn daily at time \"HH:MM\" in the app's time zone (missed by more than an hour: the next day). At the top " +
                "level only. Needs permissions.timers: true in manifest.yaml. Actions in fn are about the watch connected then (several watches at once: the instance's watch).",
        ),
        Member(
            "declare function after(ms: number, fn: () => void): void;",
            "Runs fn once, ms later (whole milliseconds, ${JsTimers.AFTER_MIN_MS} to ${JsTimers.AFTER_MAX_MS}), as a call of its own. " +
                "Inside a handler or timer only, never at the top level; at most ${JsTimers.MAX_AFTER} waiting per plugin (one more throws). " +
                "Only while the app runs: lost when the plugin stops or the app's process ends. Actions in fn are about the " +
                "watch of the call that set it. Needs permissions.timers: true in manifest.yaml.",
        ),
        Member(
            "declare function context(): Readonly<{ watches: Array<{ id: string; name: string; model: string; connected: boolean; values: Record<string, any>; settings?: Record<string, any>; profile?: { heightCm?: number; weightKg?: number; birthDate?: string; sex?: \"male\" | \"female\" } }>; phone?: { holiday: boolean; holidayUntil?: string; time?: string; date?: string; day?: string; freeDay?: boolean; dayKind?: \"work\" | \"weekend\" | \"holiday\"; asleep?: boolean; driving?: boolean; areas?: string[]; away?: boolean; dark?: boolean; dnd?: boolean; worn?: boolean } }>;",
            "The app's state now, as its events built it (never a read of the watch): every paired watch with its name, model " +
                "and connection, and its values of the kinds under permissions.reads in manifest.yaml (approved by the person), " +
                "by key (watch.battery, health.steps_today, ...; with STEPS health.kcal_today, the watch's energy of today so far in kcal, new after each read of the watch (WATCH_VALUES_CHANGED; WATCH_HEALTH_READ_DONE after a health read); " +
                "every health.* value is of one read, health.recorded_at (watch local time, \"YYYY-MM-DDTHH:MM:SS\"), given with any of them, and the values of today (health.kcal_today, health.steps_today, the active times, the day's heart rate) " +
                "are of a read of today only: after midnight they are absent until the first read of the day (plugin interface ${JsLifecycle.SINCE}); with PHONE_LOCATION phone.location, {latitude, longitude} to 2 decimals, about 1 km). A value the watch did not give is left out. With WATCH_SETTINGS " +
                "approved, each watch also has settings: its watch settings by catalog key, as the app last read them (else no settings field). With BODY_PROFILE approved, each watch has profile: the body profile set on the watch (heightCm, weightKg, birthDate \"YYYY-MM-DD\", sex \"male\" or \"female\"; plugin interface 0.4.27), for example for a resting energy estimate (Mifflin-St Jeor); a value not read yet is absent. With PHONE_STATE approved there is also phone: {holiday, holidayUntil} (holiday mode; holidayUntil is the last day, \"YYYY-MM-DD\", absent when it lasts until the person turns it off), " +
                "and the facts the app's own \"When\" rules use: time (\"HH:MM\"), date (\"YYYY-MM-DD\"), day (\"monday\" ...), freeDay and dayKind (the weekend window or a holiday), " +
                "asleep, driving, dnd (from the Phone events sources), dark (the sun, as auto light counts it), worn (the connected watch's heart rate or steps of the last 2 hours); " +
                "with PHONE_LOCATION also areas (the names of home and the areas the phone is in) and away (in none of them). A fact that is not known (its source is off or said nothing yet) is absent: never read it as false.",
        ),
        Member(
            "declare const mqtt: {\n" +
                "  /** Publishes payload (a text, or a value as JSON) to topic; false when not connected. Inside a handler. */\n" +
                "  publish(topic: string, payload: any, options?: { retain?: boolean }): boolean;\n" +
                "  /** At the top level: fn gets each message of filter (+ one level, # the rest). */\n" +
                "  subscribe(filter: string, fn: (topic: string, payload: string) => void): void;\n" +
                "  /** At the top level: fn runs after every (re)connect; publish everything again there. */\n" +
                "  onConnect(fn: () => void): void;\n" +
                "  /** At the top level: the broker publishes this when the connection drops (retained unless retain: false); also the goodbye when the plugin stops. */\n" +
                "  will(topic: string, payload: string, options?: { retain?: boolean }): void;\n" +
                "  readonly connected: boolean;\n" +
                "  /** Whether the connection carries this plugin's will (it opened it first). */\n" +
                "  readonly hasWill: boolean;\n" +
                "};",
            "MQTT through the app's one connection (the broker Home Assistant connects to). " +
                "Topics and filters only under a prefix listed in permissions.mqtt in manifest.yaml (approved by the person).",
        ),
        Member(
            JsHistory.DTS_KINDS.entries.joinToString("\n") { (kind, record) -> "declare function history(kind: \"$kind\", range: HistoryRange): Promise<$record[]>;" },
            "The app's stored records of kind for the watch of the call (or range.watch; several watches at once: the instance's watch, " +
                "outside an instance the watch the app shows), oldest first: from and to as " +
                "\"YYYY-MM-DD\" (to included) or \"YYYY-MM-DDTHH:MM\" (watch local time), at most ${JsHistory.MAX_DAYS} days and " +
                "${JsHistory.MAX_RECORDS} records. Each record has the fields of its kind (dates and local times as text, a workout's " +
                "start and end in epoch milliseconds, its id for workoutFile); a value the watch did not give is left out, never 0. Needs the kind " +
                "under permissions.history in manifest.yaml (approved by the person). ${JsHistory.MAX_WAITING} waiting, ${JsHistory.PER_MINUTE} a minute " +
                "and ${JsHistory.PER_HOUR} an hour, apart from fetch's limits. Rejects with the reason when refused. " +
                "food (plugin interface 0.4.27): the app's food entries of every plugin and watch (range.watch is not used); with it, days records have eatenKcal.",
        ),
        Member(
            "declare const food: {\n" +
                "  /** Writes an entry and gives its id. time: epoch milliseconds or a Date, within a year back and a day ahead; kcal 0 to ${io.github.excusemi.pulsesquared.plugin.api.FoodEntry.MAX_KCAL.toInt()}; texts at most ${io.github.excusemi.pulsesquared.plugin.api.FoodEntry.MAX_TEXT} characters (unit ${io.github.excusemi.pulsesquared.plugin.api.FoodEntry.MAX_UNIT}); macros in grams. */\n" +
                "  add(entry: FoodEntry): Promise<string>;\n" +
                "  /** Replaces your entry id (all its fields). */\n" +
                "  update(id: string, entry: FoodEntry): Promise<void>;\n" +
                "  /** Removes your entry id. */\n" +
                "  remove(id: string): Promise<void>;\n" +
                "};\n" +
                "interface FoodEntry { time: number | Date; kcal: number; name?: string; amount?: number; unit?: string; protein?: number; carbs?: number; fat?: number }",
            "The app's food entries (plugin interface 0.4.27): what the person ate is the app's data, not this plugin's, so every plugin " +
                "with food under permissions.history reads it (history(\"food\"), days eatenKcal), and it is in Export data, the backup and, with the " +
                "Health Connect plugin on, Health Connect (as nutrition). A plugin changes and removes only its own entries (another's id rejects). " +
                "Needs permissions.food: write in manifest.yaml (approved by the person). Inside a handler only; ${JsFood.MAX_WAITING} waiting, " +
                "${JsFood.PER_MINUTE} a minute and ${JsFood.PER_HOUR} an hour. Keep your own caches (recent foods, products) in storage. Rejects with the reason when refused.",
        ),
        Member(
            "declare const calendar: {\n" +
                "  /** The events overlapping [from, to) of the calendars shared with plugins (calendars: names or ids to keep, or what a calendar setting gives), oldest first. from and to: epoch milliseconds, a Date, \"YYYY-MM-DD\" (to included) or \"YYYY-MM-DDTHH:MM\" (local time); at most ${JsCalendar.MAX_DAYS} days. */\n" +
                "  events(range: { from: number | string | Date; to: number | string | Date; calendars?: Array<string | { id: string }> }): Promise<CalendarEvent[]>;\n" +
                "  /** The calendars shared with plugins: the phone calendars the person switched on and the ICS links. */\n" +
                "  list(): Promise<CalendarInfo[]>;\n" +
                "};",
            "Your calendars that the person shared with plugins (App settings > Manage calendars): phone calendars and ICS links, nothing else. " +
                "Needs CALENDAR under permissions.reads in manifest.yaml (approved by the person). An event: id, calendar (its name), calendarId, title, start and end " +
                "(epoch milliseconds; an all-day event starts at local midnight and ends at the midnight after), allDay, location, reminders (minutes before " +
                "the start, the phone event's own reminders; [] for an ICS link). ${JsCalendar.MAX_WAITING} waiting, ${JsCalendar.PER_MINUTE} a minute and " +
                "${JsCalendar.PER_HOUR} an hour. Rejects with the reason when refused. To act some minutes before an event without a timer, listen to " +
                "CALENDAR_EVENT_SOON (calendarLeadMinutes in manifest.yaml): event.payload is { event, leadMinutes }.",
        ),
        Member(
            "declare function fetch(url: string, init?: { method?: ${union(JsFetch.METHODS.toList())}; headers?: Record<string, string>; body?: string }): Promise<FetchResponse>;",
            "An HTTPS request to a host under permissions.fetch in manifest.yaml (approved by the person). No redirects " +
                "followed, no cookies. Rejects with the reason when refused (permission, input, limits), offline, without an " +
                "answer in time or with an answer too large. Read tokens from a setting of type secret.",
        ),
        Member(
            "declare function upload(url: string, init: { method?: ${union(JsFetch.UPLOAD_METHODS.toList())}; headers?: Record<string, string>; fields?: Record<string, string>; file: { name: string; base64: string; type?: string; field?: string } }): Promise<FetchResponse>;",
            "An HTTPS multipart/form-data request (default POST) to a host under permissions.fetch in manifest.yaml (approved by the person): the text " +
                "fields, then the file (base64, at most ${JsFetch.MAX_UPLOAD_BYTES / 1024 / 1024} MB, as the part field, default \"file\"; type default " +
                "application/octet-stream). The app sets the Content-Type. A fetch as for its permission and limits (waiting, a minute, an hour), " +
                "${JsFetch.UPLOAD_TIMEOUT_MS / 1000} s; no redirects followed, no cookies. Rejects with the reason when refused.",
        ),
        Member(
            "declare function workoutFile(id: string, format?: ${union(JsWorkoutFile.FORMATS)}, options?: { watch?: string }): Promise<Readonly<{ name: string; type: string; size: number; base64: string }>>;",
            "The app's file of a stored workout (id: a workout's id of history(\"workouts\")), the same as Export makes: fit (default), gpx (only " +
                "with a route) or tcx, with the route where there is one. name the file name, type its media type, base64 its bytes (at most " +
                "${JsWorkoutFile.MAX_BYTES / 1024 / 1024} MB); give it to upload(). The watch of the call unless options.watch names one. Needs " +
                "permissions.files: [workouts] and workouts under permissions.history in manifest.yaml (approved by the person). " +
                "${JsWorkoutFile.MAX_WAITING} waiting, ${JsWorkoutFile.PER_MINUTE} a minute and ${JsWorkoutFile.PER_HOUR} an hour. Rejects with the reason when refused.",
        ),
        Member(
            "declare const signIn: {\n" +
                "  (options: { authorizeUrl: string; redirectUri?: string }): Promise<Readonly<Record<string, string>>>;\n" +
                "  /** This plugin's own redirect address, pulsesquared://plugin-signin/<plugin id>: register it with the service and put it in authorizeUrl and the code exchange. */\n" +
                "  readonly redirectUri: string;\n" +
                "};",
            "Signs the person in at a service with the person's own app there (OAuth): the browser opens authorizeUrl (HTTPS, a host under permissions.fetch), " +
                "the service sends the browser back to signIn.redirectUri and the promise resolves to that answer's query values (code, state, scope, " +
                "error, ...). Without a state in authorizeUrl the app adds one; an answer with another state rejects. Exchange the code with fetch, " +
                "the client secret in a setting of type secret; the tokens it gets can only go in storage, which is part of Export data. Inside a handler, while the app is open " +
                "(a button on the plugin's page); one sign-in at a time in the app, ${JsSignIn.TIMEOUT_MS / 60_000} minutes at most, ${JsSignIn.PER_MINUTE} a minute " +
                "and ${JsSignIn.PER_HOUR} an hour. Needs permissions.signin: true in manifest.yaml (approved by the person). Rejects with the reason when refused.",
        ),
        Member(
            "declare const ui: {\n" +
                "  /** Shows blocks in place of the ones before. today: false keeps them off Today; true asks for the card (refused without the permission). */\n" +
                "  show(blocks: UiBlock[], options?: { today?: boolean }): void;\n" +
                "  /** Removes this plugin's blocks. */\n" +
                "  clear(): void;\n" +
                "};",
            "This plugin's own blocks, drawn by the app in its design (light, dark): at the top of the plugin's page and, with " +
                "permissions.ui: [today] in manifest.yaml (approved by the person), as one card on Today (its first 3 blocks that are no field, button or scan; a chart counts as one; a tap opens the page). " +
                "Inside a handler or timer only. Kept across restarts: they show while the plugin does not run. At most ${JsUi.MAX_BYTES / 1024} KB " +
                "and ${JsUi.MAX_BLOCKS} blocks; an unknown type or a bad field throws with the block and the field; ids are unique among the blocks. ${JsUi.PER_SECOND} shows a second, " +
                "more are coalesced to the last. Every text is yours (t(), format.*). What the person does comes as a ui:* event (UiEvent), no permission needed: " +
                "${JsUi.KINDS.joinToString()}; only while the plugin runs, only for blocks it shows then.",
        ),
        Member(
            "declare function on(kind: ${union(JsUi.KINDS)}, handler: (event: UiEvent) => void): void;",
            "Runs handler when the person uses one of this plugin's blocks (plugin interface 0.4.27; ui:button since 0.4.14): " +
                "ui:button a button (id), ui:input a saved field (id, value: a number, a text, \"YYYY-MM-DD\" or \"HH:MM\"; a number outside min and max never comes), " +
                "ui:choice a picked option (id, value: its id), ui:toggle a switch (id, value: true or false), ui:item a tapped row of a list with an id " +
                "(list, id: the row's id, action: the id of the row's action picked from its menu, else absent), ui:scan a code the camera read " +
                "(id, value: its text, format). Cancelling the camera gives nothing. No permission.",
        ),
        Member(
            "declare const bluetooth: {\n" +
                "  /** Scans ms (${JsBluetooth.NEARBY_MIN_MS} to ${JsBluetooth.NEARBY_MAX_MS}, default ${JsBluetooth.NEARBY_DEFAULT_MS}) and resolves to the devices heard, strongest first (rssi: the strongest advertisement of the device in dBm, mean: the mean of all of them, which is what a track's smoothed rssi compares with; at most ${JsBluetooth.NEARBY_MAX_DEVICES}), without the paired watches. Inside a handler; rejects with the reason (no permission, Bluetooth off). */\n" +
                "  nearby(ms?: number): Promise<Array<{ id: string; name?: string; rssi: number; mean: number }>>;\n" +
                "  /** Follows one device (an id of nearby): fn gets an update about every second, rssi smoothed, null once it was not heard for ${JsBluetooth.LOST_MS / 1000} s (age: ms since it was last heard, null when never). Inside a handler; one device at a time; stops by itself after ${JsBluetooth.TRACK_MAX_MS / 60_000} minutes or when it cannot scan, with a last update ended: true. Each track is a scan: nearby and track together at most ${JsBluetooth.PER_MINUTE} a minute and ${JsBluetooth.PER_HOUR} an hour, and after a track that ended by itself a new one throws for ${JsBluetooth.RETRACK_MS / 1000} s. */\n" +
                "  track(id: string, fn: (update: { rssi: number | null; age: number | null; ended: boolean }) => void): void;\n" +
                "  untrack(): void;\n" +
                "};",
            "Bluetooth LE devices near the phone and how strong one's signal is. The phone scans only while asked. Only " +
                "devices that advertise show (never a classic-only speaker, or earbuds in a closed case); a device that changes " +
                "its address is followed by its name or manufacturer data, else it counts as lost. Actions in fn are about the " +
                "watch of the call that started the track. Needs permissions.bluetooth: true in manifest.yaml.",
        ),
        Member(
            "declare const button: {\n" +
                "  /** Takes the watch's Find Phone button for this long (1 to ${JsButton.MAX_SECONDS} seconds): presses go to this plugin only, the other steps of the list (the ring too) are skipped. Ends by itself after the time, when the plugin stops, or on release(). Inside a handler; refused unless this plugin is in the Watch button list. */\n" +
                "  hold(seconds: number): void;\n" +
                "  /** Gives the button back. */\n" +
                "  release(): void;\n" +
                "};",
            "For a plugin that is busy, a game for example: while it holds the button, a press does not ring the phone or reach " +
                "other plugins. The person adds the plugin to the Watch button list (Watch tab) first; no permission in manifest.yaml. " +
                "The App log says that the press went to this plugin only.",
        ),
    )

    private fun union(names: List<String>) = names.joinToString(" | ") { "\"$it\"" }

    /** `pulsesquared.d.ts`, from [members] and the plugin interface's enums. */
    fun dts(): String = buildString {
        appendLine("// pulsesquared.d.ts for JS plugins, plugin interface ${PluginApi.VERSION}.")
        appendLine("// Generated from the Kotlin definitions (plugins/jsruntime JsApi.kt, plugin-api ActivityLog.kt): do not edit.")
        appendLine()
        appendLine("type EventKind = ${union(EventKind.entries.map { it.name } + JsTexts.LOCALE_KINDS.sorted() + JsLifecycle.KINDS.sorted() + JsCalendar.SOON + JsWorkout.KINDS.sorted())};")
        appendLine("type EventFamily = ${union(EventFamily.entries.map { it.name })};")
        appendLine("type ActorType = ${union(ActorType.entries.map { it.name })};")
        appendLine("type PluginKind = ${union(PluginKind.entries.map { it.name })};")
        appendLine()
        appendLine("/** One event of the app's activity log. */")
        appendLine("interface PulseSquaredEvent {")
        EVENT_FIELDS.forEach { (name, type, doc) -> appendLine("  /** $doc */"); appendLine("  readonly $name: $type;") }
        appendLine("}")
        appendLine()
        appendLine("/** What a handler of on(\"plugin:<name>\") gets. */")
        appendLine("interface PluginMessage {")
        appendLine("  readonly kind: `plugin:${'$'}{string}`;")
        appendLine("  /** The message name. */")
        appendLine("  readonly name: string;")
        appendLine("  /** The id of the plugin that sent it. */")
        appendLine("  readonly from: string;")
        appendLine("  /** What emit() was given (null when nothing). */")
        appendLine("  readonly data: any;")
        appendLine("  /** When it was sent, epoch milliseconds. */")
        appendLine("  readonly time: number;")
        appendLine("}")
        appendLine()
        appendLine("interface ActionOptions {")
        appendLine("  /** Why it is asked, shown in Recent under the line. */")
        appendLine("  reason?: string;")
        appendLine("}")
        appendLine()
        appendLine("/** One event of a shared calendar ([calendar.events]; the payload of CALENDAR_EVENT_SOON). */")
        appendLine("interface CalendarEvent {")
        appendLine("  readonly id: string;")
        appendLine("  /** The calendar's name. */")
        appendLine("  readonly calendar: string;")
        appendLine("  /** The calendar's id (phone:<n> or link:<id>): the same after the calendar is renamed. */")
        appendLine("  readonly calendarId: string;")
        appendLine("  readonly title: string;")
        appendLine("  /** Epoch milliseconds; an all-day event starts at local midnight. */")
        appendLine("  readonly start: number;")
        appendLine("  /** Epoch milliseconds, excluded; an all-day event ends at the midnight after its last day. */")
        appendLine("  readonly end: number;")
        appendLine("  readonly allDay: boolean;")
        appendLine("  readonly location: string;")
        appendLine("  /** The person marked its calendar as work: no CALENDAR_EVENT_SOON for it in the weekend or on holiday. */")
        appendLine("  readonly work: boolean;")
        appendLine("  /** Minutes before the start: the phone event's own reminders; [] for an ICS link. */")
        appendLine("  readonly reminders: number[];")
        appendLine("}")
        appendLine()
        appendLine("interface CalendarInfo {")
        appendLine("  readonly id: string;")
        appendLine("  readonly name: string;")
        appendLine("  readonly source: \"phone\" | \"link\";")
        appendLine("  /** The person marked it as a work calendar. */")
        appendLine("  readonly work: boolean;")
        appendLine("}")
        appendLine()
        appendLine("/** What fetch() resolves to. */")
        appendLine("interface FetchResponse {")
        appendLine("  readonly status: number;")
        appendLine("  /** status 200 to 299. */")
        appendLine("  readonly ok: boolean;")
        appendLine("  /** By lower case name; never Set-Cookie. */")
        appendLine("  readonly headers: Readonly<Record<string, string>>;")
        appendLine("  text(): Promise<string>;")
        appendLine("  json(): Promise<any>;")
        appendLine("}")
        appendLine()
        appendLine("type UiTone = ${union(JsUi.TONES.keys.toList())};")
        appendLine()
        appendLine("/** A point of a chart: all with t (epoch milliseconds) or all with x; y null is a gap. */")
        appendLine("type UiPoint = { t: number; y: number | null } | { x: number; y: number | null };")
        appendLine()
        appendLine("/** An id with your text for it: an option of a choice, an action of a row. */")
        appendLine("type UiOption = { id: string; label: string };")
        appendLine()
        appendLine("/**")
        appendLine(" * One block of ui.show(): a text is never empty; an optional field may be left out. An id is 1 to ${JsUi.MAX_ID} letters, digits, _ . -,")
        appendLine(" * unique among the blocks; it comes back in the block's ui:* event (UiEvent). Plugin interface 0.4.27: input, choice, toggle, scan,")
        appendLine(" * list and row ids with actions, chart series, goal and ranges.")
        appendLine(" */")
        appendLine("type UiBlock =")
        appendLine("  /** A big number. */")
        appendLine("  | { type: \"value\"; label: string; value: string | number; unit?: string; sub?: string; tone?: UiTone }")
        appendLine("  /** value of max (above 0) as a bar. */")
        appendLine("  | { type: \"meter\"; label: string; value: number; max: number; sub?: string }")
        appendLine("  /**")
        appendLine("   * The app's chart, as its own: points (at most ${JsUi.MAX_POINTS}, in their order, evenly spaced) or series in their place: up to ${JsUi.MAX_SERIES} named")
        appendLine("   * series of the same slots with a legend (eaten and burned), in the app's series colours. goal: a dashed level with its label. ranges (time")
        appendLine("   * points only): switches for the last 7 (week), 30 (month) or 365 (year) days of the points, range first: give all the points, the app")
        appendLine("   * windows them. A tap or drag on a slot shows its date and values under the chart; pinch zooms time points.")
        appendLine("   */")
        appendLine("  | { type: \"chart\"; label: string; kind: \"line\" | \"bar\"; points?: UiPoint[]; series?: Array<{ label: string; points: UiPoint[] }>; yUnit?: string; goal?: { y: number; label?: string }; ranges?: Array<${union(JsUi.RANGES.keys.toList())}>; range?: ${union(JsUi.RANGES.keys.toList())} }")
        appendLine("  /** Rows, at most ${JsUi.MAX_ITEMS}: a title, a line under it, a value at the end. With an id on the list, a row with an id is tapped (ui:item) and its actions (at most ${JsUi.MAX_ACTIONS}) are its menu. */")
        appendLine("  | { type: \"list\"; label?: string; id?: string; items: Array<{ title: string; sub?: string; trailing?: string; id?: string; actions?: UiOption[] }> }")
        appendLine("  | { type: \"text\"; text: string }")
        appendLine("  /** A small remark; tone warn or bad marks a warning. */")
        appendLine("  | { type: \"note\"; text: string; tone?: UiTone }")
        appendLine("  /** A row to tap: ui:button with its id. */")
        appendLine("  | { type: \"button\"; id: string; label: string }")
        appendLine("  /**")
        appendLine("   * A field of kind: a number (unit, min, max, step; the app refuses a number outside min and max before it sends it), a text (at most ${JsUi.MAX_TEXT}")
        appendLine("   * characters), a date (\"YYYY-MM-DD\", a date picker) or a time (\"HH:MM\", a time picker). value: what it holds now. button: the save")
        appendLine("   * button's text (default the app's \"Save\"). Saved: ui:input with id and value (a number as a number).")
        appendLine("   */")
        appendLine("  | { type: \"input\"; id: string; label: string; kind: ${union(JsUi.INPUT_TYPES.keys.toList())}; value?: string | number; unit?: string; min?: number; max?: number; step?: number; placeholder?: string; button?: string }")
        appendLine("  /** One of the options (at most ${JsUi.MAX_OPTIONS}); value the id picked now. Picked: ui:choice with id and value. */")
        appendLine("  | { type: \"choice\"; id: string; label: string; options: UiOption[]; value?: string }")
        appendLine("  /** An on/off switch. Switched: ui:toggle with id and value. */")
        appendLine("  | { type: \"toggle\"; id: string; label: string; value?: boolean }")
        appendLine("  /**")
        appendLine("   * A row that opens the app's camera (asking for it once, with one line why) to read one barcode or QR code of formats (default all).")
        appendLine("   * Read: ui:scan with id, value (the code's text) and format. The plugin never gets the camera or a picture; cancelled: nothing.")
        appendLine("   */")
        appendLine("  | { type: \"scan\"; id: string; label: string; formats?: Array<${union(JsUi.SCAN_FORMATS.keys.toList())}> };")
        appendLine()
        appendLine("/** What a handler of on(\"ui:...\") gets: the fields of its kind (UiBlock). */")
        appendLine("interface UiEvent {")
        appendLine("  readonly kind: ${union(JsUi.KINDS)};")
        appendLine("  /** The block's id; on ui:item the row's. */")
        appendLine("  readonly id: string;")
        appendLine("  /** ui:input: a number, a text, \"YYYY-MM-DD\" or \"HH:MM\"; ui:choice: the option's id; ui:toggle: on or off; ui:scan: the code's text. */")
        appendLine("  readonly value?: string | number | boolean;")
        appendLine("  /** ui:item: the list's id. */")
        appendLine("  readonly list?: string;")
        appendLine("  /** ui:item: the id of the action picked from the row's menu; absent for a tap on the row. */")
        appendLine("  readonly action?: string;")
        appendLine("  /** ui:scan: the code's format. */")
        appendLine("  readonly format?: ${union(JsUi.SCAN_FORMATS.keys.toList())};")
        appendLine("  /** When it happened, epoch milliseconds. */")
        appendLine("  readonly time: number;")
        appendLine("}")
        appendLine()
        append(JsHistory.DTS_RECORDS)
        members.forEach { m -> appendLine(); appendLine("/** ${m.doc} */"); appendLine(m.declaration) }
    }

    private val EVENT_FIELDS = listOf(
        Triple("id", "string", "Its id (a reaction names it as its cause)."),
        Triple("kind", "EventKind", "What happened."),
        Triple("family", "EventFamily", "WATCH, PHONE or APP."),
        Triple("actor", "{ type: ActorType; id: string; name: string; kind?: PluginKind }", "Who did or asked it."),
        Triple("fields", "Readonly<Record<string, string | number | boolean>>", "Its values by key. On SETTINGS_CHANGED: key, the setting's key. On WORKOUT_POSITION (a workout with the phone's GPS; needs the person's yes like every event): latitude, longitude (degrees), accuracy (metres, when known) and paused (true while the watch's workout is paused, at most one every 10 s); time is the position's. WORKOUT_STARTED and WORKOUT_STOPPED have none."),
        Triple("reason", "string | undefined", "The asker's reason, when given. The app's own short change of a setting (heart rate measurement Always from a wake-up window until you are up, then back) has reason \"wake-up\" on its WATCH_SETTING_CHANGE_* and WATCH_SETTING_CHANGED: a plugin that follows the setting can leave it be. A change by Remote help (the developer's signed commands, switched on in App settings) has reason \"remote help\"."),
        Triple("time", "number", "When it was made, epoch milliseconds."),
        Triple("watch", "string | undefined", "The watch it is about, when it is about one."),
        Triple("locale", "typeof locale | undefined", "The new locale, on LOCALE_CHANGED, UNITS_CHANGED and TIMEZONE_CHANGED."),
        Triple("payload", "{ event: CalendarEvent; leadMinutes: number } | undefined", "On CALENDAR_EVENT_SOON: the event (an all-day one has allDay: true) and the lead time that fired."),
    )

    private val gson = Gson()

    /** A sample event of [kind] for a dry run: from a watch "sample", no fields. */
    fun sampleJson(kind: String, time: Long): String = if (kind == JsCalendar.SOON) JsCalendar.sampleSoon(time) else gson.toJson(
        mapOf(
            "id" to "sample", "kind" to kind, "family" to (EventKind.entries.firstOrNull { it.name == kind }?.family?.name ?: "APP"),
            "actor" to mapOf("type" to "WATCH", "id" to "sample", "name" to "Watch"), "fields" to emptyMap<String, Any>(), "time" to time, "watch" to "sample",
        ),
    )

    /** [e] as the JSON the handlers get (the fields of [PulseSquaredEvent]). */
    fun eventJson(e: EventRecord): String = gson.toJson(
        buildMap {
            put("id", e.id)
            put("kind", e.kind.name)
            put("family", e.kind.family.name)
            put("actor", buildMap { put("type", e.actor.type.name); put("id", e.actor.id); put("name", e.actor.name); e.actor.pluginKind?.let { put("kind", it.name) } })
            put("fields", e.fields.mapValues { it.value.value })
            e.reason?.let { put("reason", it) }
            put("time", e.createdAt)
            e.watch?.let { put("watch", it.key) }
        },
    )
}
