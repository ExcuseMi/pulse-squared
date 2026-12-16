// pulsesquared.d.ts for JS plugins, plugin interface 0.5.0.
// Generated from the Kotlin definitions (plugins/jsruntime JsApi.kt, plugin-api ActivityLog.kt): do not edit.

type EventKind = "WATCH_CONNECTION_CHANGED" | "WATCH_VALUES_CHANGED" | "WATCH_SETTING_CHANGED" | "WATCH_BUTTON_PRESSED" | "WATCH_WORKOUT_RECEIVED" | "WATCH_LAST_SEEN_CHANGED" | "WATCH_INFO_CHANGED" | "PHONE_NOTIFICATION_RECEIVED" | "DRIVING_STARTED" | "DRIVING_STOPPED" | "PHONE_ACTIVITY_CHANGED" | "SLEEP_STARTED" | "SLEEP_STOPPED" | "HOME_ENTERED" | "HOME_LEFT" | "AREA_ENTERED" | "AREA_LEFT" | "DND_CHANGED" | "HOLIDAY_STARTED" | "HOLIDAY_ENDED" | "CHARGING_CHANGED" | "PHONE_BATTERY_CHANGED" | "WATCH_READ_REQUESTED" | "WATCH_READ_DONE" | "WATCH_READ_FAILED" | "WATCH_HEALTH_READ_REQUESTED" | "WATCH_HEALTH_READ_DONE" | "WATCH_HEALTH_READ_FAILED" | "WATCH_SETTING_CHANGE_REQUESTED" | "WATCH_SETTING_CHANGE_DONE" | "WATCH_SETTING_CHANGE_FAILED" | "WATCH_NOTIFICATION_REQUESTED" | "WATCH_NOTIFICATION_DONE" | "WATCH_NOTIFICATION_FAILED" | "WATCH_COMMAND_REQUESTED" | "WATCH_COMMAND_DONE" | "WATCH_COMMAND_FAILED" | "PLUGIN_ERROR_RECEIVED" | "PLUGIN_STATUS_CHANGED" | "APP_ERROR_RECEIVED" | "PLUGIN_STATE_CHANGED" | "TIDE_PORT_CHANGED" | "LOCALE_CHANGED" | "UNITS_CHANGED" | "TIMEZONE_CHANGED" | "WATCH_MODEL_CHANGED" | "NOTIFICATION_RECEIVED" | "CONDITION_CHANGED" | "WAKEUP_ALARM_STOPPED" | "AWAKE_CHECK_CONFIRMED" | "AWAKE_CHECK_MISSED" | "TRIGGER_FIRED" | "LOCALE_CHANGED" | "TIMEZONE_CHANGED" | "UNITS_CHANGED" | "PLUGIN_STARTED" | "SETTINGS_CHANGED" | "CALENDAR_EVENT_SOON" | "WORKOUT_POSITION" | "WORKOUT_STARTED" | "WORKOUT_STOPPED";
type EventFamily = "WATCH" | "PHONE" | "APP";
type ActorType = "WATCH" | "PHONE" | "USER" | "APP" | "PLUGIN";
type PluginKind = "OFFICIAL" | "USER";

/** One event of the app's activity log. */
interface PulseSquaredEvent {
  /** Its id (a reaction names it as its cause). */
  readonly id: string;
  /** What happened. */
  readonly kind: EventKind;
  /** WATCH, PHONE or APP. */
  readonly family: EventFamily;
  /** Who did or asked it. */
  readonly actor: { type: ActorType; id: string; name: string; kind?: PluginKind };
  /** Its values by key. On SETTINGS_CHANGED: key, the setting's key. On WORKOUT_POSITION (a workout with the phone's GPS; needs the person's yes like every event): latitude, longitude (degrees), accuracy (metres, when known) and paused (true while the watch's workout is paused, at most one every 10 s); time is the position's. WORKOUT_STARTED and WORKOUT_STOPPED have none. */
  readonly fields: Readonly<Record<string, string | number | boolean>>;
  /** The asker's reason, when given. The app's own short change of a setting (heart rate measurement Always from a wake-up window until you are up, then back) has reason "wake-up" on its WATCH_SETTING_CHANGE_* and WATCH_SETTING_CHANGED: a plugin that follows the setting can leave it be. A change by Remote help (the developer's signed commands, switched on in App settings) has reason "remote help". */
  readonly reason: string | undefined;
  /** When it was made, epoch milliseconds. */
  readonly time: number;
  /** The watch it is about, when it is about one. */
  readonly watch: string | undefined;
  /** The new locale, on LOCALE_CHANGED, UNITS_CHANGED and TIMEZONE_CHANGED. */
  readonly locale: typeof locale | undefined;
  /** On CALENDAR_EVENT_SOON: the event (an all-day one has allDay: true) and the lead time that fired. */
  readonly payload: { event: CalendarEvent; leadMinutes: number } | undefined;
}

/** What a handler of on("plugin:<name>") gets. */
interface PluginMessage {
  readonly kind: `plugin:${string}`;
  /** The message name. */
  readonly name: string;
  /** The id of the plugin that sent it. */
  readonly from: string;
  /** What emit() was given (null when nothing). */
  readonly data: any;
  /** When it was sent, epoch milliseconds. */
  readonly time: number;
}

interface ActionOptions {
  /** Why it is asked, shown in Recent under the line. */
  reason?: string;
}

/** One event of a shared calendar ([calendar.events]; the payload of CALENDAR_EVENT_SOON). */
interface CalendarEvent {
  readonly id: string;
  /** The calendar's name. */
  readonly calendar: string;
  /** The calendar's id (phone:<n> or link:<id>): the same after the calendar is renamed. */
  readonly calendarId: string;
  readonly title: string;
  /** Epoch milliseconds; an all-day event starts at local midnight. */
  readonly start: number;
  /** Epoch milliseconds, excluded; an all-day event ends at the midnight after its last day. */
  readonly end: number;
  readonly allDay: boolean;
  readonly location: string;
  /** The person marked its calendar as work: no CALENDAR_EVENT_SOON for it in the weekend or on holiday. */
  readonly work: boolean;
  /** Minutes before the start: the phone event's own reminders; [] for an ICS link. */
  readonly reminders: number[];
}

interface CalendarInfo {
  readonly id: string;
  readonly name: string;
  readonly source: "phone" | "link";
  /** The person marked it as a work calendar. */
  readonly work: boolean;
}

/** What fetch() resolves to. */
interface FetchResponse {
  readonly status: number;
  /** status 200 to 299. */
  readonly ok: boolean;
  /** By lower case name; never Set-Cookie. */
  readonly headers: Readonly<Record<string, string>>;
  text(): Promise<string>;
  json(): Promise<any>;
}

type UiTone = "normal" | "good" | "warn" | "bad";

/** A point of a chart: all with t (epoch milliseconds) or all with x; y null is a gap. */
type UiPoint = { t: number; y: number | null } | { x: number; y: number | null };

/** An id with your text for it: an option of a choice, an action of a row. */
type UiOption = { id: string; label: string };

/**
 * One block of ui.show(): a text is never empty; an optional field may be left out. An id is 1 to 40 letters, digits, _ . -,
 * unique among the blocks; it comes back in the block's ui:* event (UiEvent). Plugin interface 0.4.27: input, choice, toggle, scan,
 * list and row ids with actions, chart series, goal and ranges.
 */
type UiBlock =
  /** A big number. */
  | { type: "value"; label: string; value: string | number; unit?: string; sub?: string; tone?: UiTone }
  /** value of max (above 0) as a bar. */
  | { type: "meter"; label: string; value: number; max: number; sub?: string }
  /**
   * The app's chart, as its own: points (at most 500, in their order, evenly spaced) or series in their place: up to 2 named
   * series of the same slots with a legend (eaten and burned), in the app's series colours. goal: a dashed level with its label. ranges (time
   * points only): switches for the last 7 (week), 30 (month) or 365 (year) days of the points, range first: give all the points, the app
   * windows them. A tap or drag on a slot shows its date and values under the chart; pinch zooms time points.
   */
  | { type: "chart"; label: string; kind: "line" | "bar"; points?: UiPoint[]; series?: Array<{ label: string; points: UiPoint[] }>; yUnit?: string; goal?: { y: number; label?: string }; ranges?: Array<"week" | "month" | "year">; range?: "week" | "month" | "year" }
  /** Rows, at most 50: a title, a line under it, a value at the end. With an id on the list, a row with an id is tapped (ui:item) and its actions (at most 4) are its menu. */
  | { type: "list"; label?: string; id?: string; items: Array<{ title: string; sub?: string; trailing?: string; id?: string; actions?: UiOption[] }> }
  | { type: "text"; text: string }
  /** A small remark; tone warn or bad marks a warning. */
  | { type: "note"; text: string; tone?: UiTone }
  /** A row to tap: ui:button with its id. */
  | { type: "button"; id: string; label: string }
  /**
   * A field of kind: a number (unit, min, max, step; the app refuses a number outside min and max before it sends it), a text (at most 500
   * characters), a date ("YYYY-MM-DD", a date picker) or a time ("HH:MM", a time picker). value: what it holds now. button: the save
   * button's text (default the app's "Save"). Saved: ui:input with id and value (a number as a number).
   */
  | { type: "input"; id: string; label: string; kind: "number" | "text" | "date" | "time"; value?: string | number; unit?: string; min?: number; max?: number; step?: number; placeholder?: string; button?: string }
  /** One of the options (at most 20); value the id picked now. Picked: ui:choice with id and value. */
  | { type: "choice"; id: string; label: string; options: UiOption[]; value?: string }
  /** An on/off switch. Switched: ui:toggle with id and value. */
  | { type: "toggle"; id: string; label: string; value?: boolean }
  /**
   * A row that opens the app's camera (asking for it once, with one line why) to read one barcode or QR code of formats (default all).
   * Read: ui:scan with id, value (the code's text) and format. The plugin never gets the camera or a picture; cancelled: nothing.
   */
  | { type: "scan"; id: string; label: string; formats?: Array<"ean13" | "ean8" | "upca" | "upce" | "code128" | "qr"> };

/** What a handler of on("ui:...") gets: the fields of its kind (UiBlock). */
interface UiEvent {
  readonly kind: "ui:button" | "ui:input" | "ui:choice" | "ui:toggle" | "ui:item" | "ui:scan";
  /** The block's id; on ui:item the row's. */
  readonly id: string;
  /** ui:input: a number, a text, "YYYY-MM-DD" or "HH:MM"; ui:choice: the option's id; ui:toggle: on or off; ui:scan: the code's text. */
  readonly value?: string | number | boolean;
  /** ui:item: the list's id. */
  readonly list?: string;
  /** ui:item: the id of the action picked from the row's menu; absent for a tap on the row. */
  readonly action?: string;
  /** ui:scan: the code's format. */
  readonly format?: "ean13" | "ean8" | "upca" | "upce" | "code128" | "qr";
  /** When it happened, epoch milliseconds. */
  readonly time: number;
}

/** from and to: "YYYY-MM-DD" (to included) or "YYYY-MM-DDTHH:MM" (watch local time); watch: another watch's id. */
interface HistoryRange { from: string; to: string; watch?: string }

/** One day of the watch (history("days")). */
interface DayRecord {
  /** "YYYY-MM-DD". */
  readonly date: string;
  readonly steps?: number;
  /** Metres. */
  readonly distanceM?: number;
  /** The watch's energy of the day, kcal (burned): the one energy value it counts; it has no separate resting or active value. Today's so far is context() values health.kcal_today (STEPS). */
  readonly kcal?: number;
  /** Active minutes as the watch counts them. */
  readonly activeMin?: number;
  /** Seconds walking, running, cycling and other activity (together the active time). */
  readonly walkSec?: number;
  readonly runSec?: number;
  readonly cycleSec?: number;
  readonly otherSec?: number;
  /** Resting, lowest and highest heart rate of the day, bpm. */
  readonly hrRest?: number;
  readonly hrMin?: number;
  readonly hrMax?: number;
  /** The day's latest blood oxygen, percent. */
  readonly spo2?: number;
  readonly stairsUp?: number;
  readonly stairsDown?: number;
  /** The kcal of the day's food entries, every plugin's (history("food")), summed by the app (plugin interface 0.4.27). Only with food under permissions.history; a day with food but no watch data has only date and this. */
  readonly eatenKcal?: number;
}

/** One hour (history("hours")). */
interface HourRecord {
  /** The hour's start, "YYYY-MM-DDTHH:MM". */
  readonly start: string;
  readonly steps?: number;
  /** bpm. */
  readonly heartRate?: number;
  /** The watch's energy of that hour, kcal (plugin interface 0.4.27): absent for an hour without (and for hours read before the app kept it). */
  readonly kcal?: number;
}

/** One heart rate sample (history("heart_rate")), about 2 minutes apart. */
interface HeartRateSample {
  /** "YYYY-MM-DDTHH:MM" (":SS" when not 0). */
  readonly time: string;
  readonly bpm: number;
}

/** One night (history("nights")), by the date it belongs to. */
interface NightRecord {
  readonly date: string;
  readonly score?: number;
  /** "YYYY-MM-DDTHH:MM" (":SS" when not 0). */
  readonly fellAsleep?: string;
  readonly wokeUp?: string;
  /** Minutes asleep, and of each stage. */
  readonly totalMin?: number;
  readonly deepMin?: number;
  readonly lightMin?: number;
  readonly remMin?: number;
  readonly awakeMin?: number;
  /** bpm. */
  readonly heartRate?: number;
  /** Breaths a minute. */
  readonly breathing?: number;
  /** Each stage from its start on: stage "awake", "light", "deep" or "rem". Empty when none were read. */
  readonly stages: ReadonlyArray<{ readonly start: string; readonly stage: string }>;
  /** The stages are proven for this night (checked against its totals). */
  readonly stagesConfirmed: boolean;
  /** Heart rate variability of the night, ms, as the watch gives it, and the watch's usual value it compares the night with (plugin interface 0.4.27). */
  readonly hrv?: number;
  readonly hrvUsual?: number;
  /** The watch's nightly recharge, 0 to 100, and its nervous system charge, -10 to +10 (plugin interface 0.4.27). */
  readonly rechargeLevel?: number;
  readonly ansCharge?: number;
}

/** One workout (history("workouts")). */
interface WorkoutRecord {
  /** Stable: the same workout read again has the same id (workoutFile takes it). */
  readonly id: string;
  /** Epoch milliseconds. */
  readonly start: number;
  readonly end?: number;
  /** The watch's sport number and its name. */
  readonly sport: number;
  readonly sportName: string;
  readonly totalSec?: number;
  /** As the watch gives it, km; distanceM only when its unit is proven. */
  readonly distance?: number;
  readonly distanceM?: number;
  /** Energy of the workout as the watch gives it, kcal; listed in unconfirmed while its scale is not proven. */
  readonly kcal?: number;
  readonly hrAvg?: number;
  readonly hrMax?: number;
  readonly hrMin?: number;
  /** Metres. */
  readonly ascent?: number;
  readonly descent?: number;
  /** Field names (distance, kcal) whose unit is likely but not proven. */
  readonly unconfirmed: string[];
}

/**
 * One food entry (history("food"), plugin interface 0.4.27): the app's, written by any plugin with food.add, of every
 * watch (range.watch is not used). Macros in grams; a field the writer did not give is left out.
 */
interface FoodRecord {
  readonly id: string;
  /** When it was eaten, epoch milliseconds. */
  readonly time: number;
  readonly kcal: number;
  readonly name?: string;
  readonly amount?: number;
  readonly unit?: string;
  readonly protein?: number;
  readonly carbs?: number;
  readonly fat?: number;
  /** Who wrote it: "js:<id>" for a JS plugin (yours is "js:" + your id), "plugin:<id>" for a built-in one. Only the writer changes or removes it. */
  readonly plugin: string;
  /** The watch it was written for, if any. */
  readonly watch?: string;
}

/** One blood oxygen reading (history("oxygen")). */
interface OxygenReading {
  /** "YYYY-MM-DDTHH:MM" (":SS" when not 0), watch local time. */
  readonly time: string;
  readonly percent: number;
}


/** Runs handler for each event of kind. Needs that kind under permissions.events in manifest.yaml, but the locale events and the plugin's own (plugin interface 0.4.28): PLUGIN_STARTED once per instance each time it starts (turned on, installed or updated, the app started, its watches changed), SETTINGS_CHANGED once per instance when the person changes one of its settings (fields.key the setting's key, never its value; a per-watch setting has watch and reaches only that watch's instance). */
declare function on<K extends EventKind>(kind: K, handler: (event: PulseSquaredEvent) => void): void;

/** Runs handler for each message another plugin (or this one) sends with emit(name, data), kind "plugin:<name>". Needs the name under permissions.listens in manifest.yaml (approved by the person). Delivered after the sender's call ends, to every running plugin that listens. */
declare function on(kind: `plugin:${string}`, handler: (message: PluginMessage) => void): void;

/** Sends the message name (lower case letters, digits, . and _, at most 64 characters, e.g. "stress.detected") with data (anything JSON can hold, at most 8 KB) to the plugins that listen to it. Inside a handler or timer only. Throws for a name not under permissions.emits in manifest.yaml (approved by the person) or data too big. At most 30 a minute (more are dropped and logged once); a message handled more than 5 messages deep in a chain is dropped. One line in the App log. */
declare function emit(name: string, data?: any): void;

/** Asks the app for watch actions. They run after the handler returns, through the app's watch queue, as requests with this plugin as actor (PLUGIN, kind USER) and the reason given. */
declare const watch: {
  /** Changes one watch setting by its catalog key. Needs permission watch.setSetting:<id>. */
  setSetting(id: string, value: string | number | boolean, options?: ActionOptions): void;
};

/** The plugin's facts (manifest.yaml provides.facts, plugin interface 0.5.0): the conditions it declares under provides.conditions compare them (op lt, gt, eq, in; within for a time fact: at most the param's minutes ahead, a passed one counting while the fact holds). A change is an App log line and waiting routines are checked again. */
declare const facts: {
  /** Sets this plugin's fact id (one of manifest.yaml provides.facts) to a value of its type (bool true or false, number, text, enum one of its options, time epoch ms or a Date), or null when not known (a condition on it then does not hold a routine back). validMinutes: how long it holds (default the manifest's validMinutes, else until the next set; at most 10080). Kept across a restart of the app. Throws for an undeclared id or a value of another type. */
  set(id: string, value: boolean | number | string | Date | null, options?: { validMinutes?: number }): void;
};

/** The plugin's moments (manifest.yaml provides.moments, plugin interface 0.5.0): the app schedules each routine on one, takes off its lead and fires it once per occurrence, also when the phone sleeps. The plugin never sends to the watch itself. */
declare const moments: {
  /** Replaces the feed of moment trigger (one of manifest.yaml provides.moments) with list, at least 48 h ahead: each {key, at, end?, attrs?, values?}. key is the plugin's own identity of the thing; the same key and instant is the same occurrence (a moment moved within the trigger's tolerance too). attrs tags it for the routine's params ({param: [option ids]}); values are its {placeholders} (time as epoch ms). At most 500. */
  publish(trigger: string, list: Array<{ key: string; at: number | Date; end?: number | Date; attrs?: Record<string, string[]>; values?: Record<string, string | number> }>): void;
};

/** The choices of a param that the plugin knows only at run time (a tradition's prayers). A routine keeps the picked ones with their labels. */
declare const options: {
  /** The options of dynamic enum param of trigger (dynamic: true), each {id, label} in the app's language; given again after a start or a change. At most 100. */
  set(trigger: string, param: string, list: Array<{ id: string; label: string }>): void;
};

/** What the person's routines ask of this plugin's triggers, read when the plugin works out its fires. */
declare const routines: {
  /** The args of the routines that are on with trigger: one object per routine, each param by its id (a text, or a list of ids for an enum). For params with match: plugin (a threshold or a check time the plugin works with). */
  uses(trigger: string): ReadonlyArray<Readonly<Record<string, string | string[]>>>;
};

/** What the plugin puts on the watch (manifest.yaml provides.content, plugin interface 0.4.22). One owner per slot: the app's own feature unless the person picks the plugin. */
declare const content: {
  /** Puts value in watch slot slot (FACE, CUSTOM_ITEM or WORLD_CITY:<n>, a kind of manifest.yaml provides.content); WORLD_CITY takes a time zone id. Written only while the person picked this plugin for the slot (Watch tab > On the watch); the app logs every write, wait and refusal. Throws for an undeclared kind. */
  set(slot: string, value: string, options?: { watch?: string }): void;
};

/** The plugin's steps for routines (manifest.yaml provides.actions, plugin interface 0.5.0). Each run and its result is an App log line. */
declare const actions: {
  /** Handles action id (one of manifest.yaml provides.actions) when a routine's step runs it. params: the step's args by param id (a number or duration as a number, a switch as true or false, else a text); ctx: { watch, trigger, binding } (binding the routine's id). Return (or resolve to) a short result text; throw to fail it. The app waits at most 30 s. */
  on(id: string, handler: (params: Record<string, string | number | boolean>, ctx: { watch: string | null; trigger: string; binding: string }) => string | void | Promise<string | void>): void;
};

/** The plugin's triggers (manifest.yaml provides.triggers, plugin interface 0.5.0). Each fire is an App log line with the trigger and the key's routine, never the values. */
declare const triggers: {
  /** Fires event or mirror trigger (one of manifest.yaml provides.triggers): the routines on it run. key is the thing's own identity (fired once per key); attrs tags it for the routines' params; values are its {placeholders}; until when it is of no use any more; watch the watch it is about. */
  fire(trigger: string, f: { key: string; attrs?: Record<string, string[]>; values?: Record<string, string | number>; until?: number | Date; watch?: string }): void;
  /** A mirror trigger's thing with key changed: what the routines put on the watch is changed in place. */
  update(trigger: string, f: { key: string; attrs?: Record<string, string[]>; values?: Record<string, string | number>; until?: number | Date }): void;
  /** The thing with key is over (a mirror: gone, its message is taken off the watch). */
  end(trigger: string, key: string): void;
};

/** The plugin's calendars (manifest.yaml provides.calendars, plugin interface 0.4.19). An event has the shape calendar.events gives: id (unique in the calendar), title, start and end (epoch milliseconds or a Date; end excluded, an all-day event from local midnight), allDay, location, reminders (minutes before the start) and todo (a to-do due at start; end may be left out). The calendar shows in Manage calendars with the plugin's name and gets reminders on the watch and the "In an event of" fact like the person's own calendars; it is not in calendar.events of plugins. */
declare const calendars: {
  /** Publishes this plugin's calendar id (one of manifest.yaml provides.calendars) with all its events, replacing the ones before; name its name (default the manifest's). At most 2000 events; throws for an undeclared id or a bad event. Inside a handler or timer only. No permission. */
  publish(id: string, name: string | null, events: Array<{ id: string; title: string; start: number | Date; end?: number | Date; allDay?: boolean; location?: string; reminders?: number[]; todo?: boolean }>): void;
};

/** Asks the phone for actions. They run after the handler returns and count as actions (the same limits); a new notification of this plugin takes the place of the one before. Nothing shows while the app may not post notifications. */
declare const phone: {
  /** Shows a notification on this phone from the app, the plugin's name under it; tapping it opens the app. Needs permission phone.notify. */
  notify(title: string, message: string, options?: ActionOptions): void;
};

/** A line in the App log under this plugin. */
declare function log(text: string): void;

/** This plugin's text for key in the app's language (strings in manifest.yaml or strings/<tag>.json; fallback nl-BE, nl, en; {name} placeholders; with count the plural key key.one / key.other); the key when none has it. */
declare function t(key: string, args?: Record<string, string | number>, count?: number): string;

/** The app's language, region, time zone, clock and units now. Changes come as LOCALE_CHANGED, UNITS_CHANGED and TIMEZONE_CHANGED (no permission needed). */
declare const locale: Readonly<{
  languageTags: string[]; appLanguage: string | null; region: string | null; timeZone: string; hour24: boolean;
  firstDayOfWeek: string; measurementSystem: "METRIC" | "US" | "UK"; temperatureUnit: "CELSIUS" | "FAHRENHEIT";
  units: Readonly<Record<string, string>>;
}>;

/** Numbers, dates, times and units in the words of the app's locale; never format them by hand. */
declare const format: {
  number(value: number, decimals?: number): string;
  /** epochMillis in the app's time zone; style "short" (default) or "long". */
  date(epochMillis: number, style?: "short" | "long"): string;
  time(epochMillis: number): string;
  distance(meters: number, decimals?: number): string;
  temperature(celsius: number, decimals?: number): string;
  /** kcal in the app's energy unit (kcal or kJ), a whole number: "1,450 kcal" or "6,067 kJ". locale.units.energy says which ("kcal" or "kj"); UNITS_CHANGED when it changes. Plugin interface 0.4.27. */
  energy(kcal: number): string;
};

/** The values the person set on the plugin's page: its own settings (manifest.yaml settings) and the variables of its pack it uses (manifest.yaml uses, pack.yaml variables), by key; a default until set. Read it in the handler. A setting with per_watch: true is an object by watch id ({ [watchId]: value }); a watch with no value set is left out, so give a fallback (settings.goal[event.watch] ?? 8000). With several watches at once each instance (each watch the plugin is on for) reads its own value of every other setting, but one with shared: true (a URL, a token), one value for all. A setting of type calendar is the calendar the person picked from the shared ones, { id, name } (undefined while none is picked); one of type calendars is a list of them ([] while none is picked). The id stays when the calendar is renamed: compare it with an event's calendarId, or pass the list as calendar.events({ calendars }). A setting with required: true is filled while the plugin runs: the app does not switch it on without it, and stops it when it is cleared (plugin interface 0.4.23). */
declare const settings: Readonly<Record<string, any>>;

/** This plugin's own store, and storage.shared (each 4 MB, a value 1 MB, 4096 keys of at most 100 characters): kept across restarts and in Export data, so never a token (use a setting of type secret). Needs permissions.storage: true in manifest.yaml. */
declare const storage: {
  /** The value under key, undefined when none. */
  get(key: string): any;
  /** Keeps value (anything JSON can hold) under key; over the quota it throws. */
  set(key: string, value: any): void;
  remove(key: string): void;
  keys(): string[];
  /** The same calls on one store of all this plugin's instances (plugin interface 0.4.28), apart from storage's own: with several watches at once each instance has its own storage, this one they share. */
  readonly shared: { get(key: string): any; set(key: string, value: any): void; remove(key: string): void; keys(): string[] };
};

/** Who this plugin and this instance are (plugin interface 0.4.28). No permission. */
declare const plugin: Readonly<{
  /** This plugin's id as the app writes it: "js:" + the id of manifest.yaml ("js:calories"), the plugin field of its food entries. */
  id: string;
  /** The version of manifest.yaml. */
  version: string;
  /** The watch this instance runs for (several watches at once): id as in context() and event.watch, address its Bluetooth address (null when unknown), name and model. Null for an instance of no one watch (one watch at a time: it follows the connected watch). */
  watch: { id: string; address: string | null; name: string; model: string } | null;
}>;

/** Runs fn every minutes (15 to 1440), also in the background (the app wakes every 15 minutes, so a run may be that late). At the top level only, at most 4 timers. Needs permissions.timers: true in manifest.yaml. */
declare function every(minutes: number, fn: () => void): void;

/** Runs fn daily at time "HH:MM" in the app's time zone (missed by more than an hour: the next day). At the top level only. Needs permissions.timers: true in manifest.yaml. Actions in fn are about the watch connected then (several watches at once: the instance's watch). */
declare function at(time: string, fn: () => void): void;

/** Runs fn once, ms later (whole milliseconds, 1000 to 900000), as a call of its own. Inside a handler or timer only, never at the top level; at most 4 waiting per plugin (one more throws). Only while the app runs: lost when the plugin stops or the app's process ends. Actions in fn are about the watch of the call that set it. Needs permissions.timers: true in manifest.yaml. */
declare function after(ms: number, fn: () => void): void;

/** The app's state now, as its events built it (never a read of the watch): every paired watch with its name, model and connection, and its values of the kinds under permissions.reads in manifest.yaml (approved by the person), by key (watch.battery, health.steps_today, ...; with STEPS health.kcal_today, the watch's energy of today so far in kcal, new after each read of the watch (WATCH_VALUES_CHANGED; WATCH_HEALTH_READ_DONE after a health read); every health.* value is of one read, health.recorded_at (watch local time, "YYYY-MM-DDTHH:MM:SS"), given with any of them, and the values of today (health.kcal_today, health.steps_today, the active times, the day's heart rate) are of a read of today only: after midnight they are absent until the first read of the day (plugin interface 0.4.28); with PHONE_LOCATION phone.location, {latitude, longitude} to 2 decimals, about 1 km). A value the watch did not give is left out. With WATCH_SETTINGS approved, each watch also has settings: its watch settings by catalog key, as the app last read them (else no settings field). With BODY_PROFILE approved, each watch has profile: the body profile set on the watch (heightCm, weightKg, birthDate "YYYY-MM-DD", sex "male" or "female"; plugin interface 0.4.27), for example for a resting energy estimate (Mifflin-St Jeor); a value not read yet is absent. With PHONE_STATE approved there is also phone: {holiday, holidayUntil} (holiday mode; holidayUntil is the last day, "YYYY-MM-DD", absent when it lasts until the person turns it off), and the facts the app's own "When" rules use: time ("HH:MM"), date ("YYYY-MM-DD"), day ("monday" ...), freeDay and dayKind (the weekend window or a holiday), asleep, driving, dnd (from the Phone events sources), dark (the sun, as auto light counts it), worn (the connected watch's heart rate or steps of the last 2 hours); with PHONE_LOCATION also areas (the names of home and the areas the phone is in) and away (in none of them). A fact that is not known (its source is off or said nothing yet) is absent: never read it as false. */
declare function context(): Readonly<{ watches: Array<{ id: string; name: string; model: string; connected: boolean; values: Record<string, any>; settings?: Record<string, any>; profile?: { heightCm?: number; weightKg?: number; birthDate?: string; sex?: "male" | "female" } }>; phone?: { holiday: boolean; holidayUntil?: string; time?: string; date?: string; day?: string; freeDay?: boolean; dayKind?: "work" | "weekend" | "holiday"; asleep?: boolean; driving?: boolean; areas?: string[]; away?: boolean; dark?: boolean; dnd?: boolean; worn?: boolean } }>;

/** MQTT through the app's one connection (the broker Home Assistant connects to). Topics and filters only under a prefix listed in permissions.mqtt in manifest.yaml (approved by the person). */
declare const mqtt: {
  /** Publishes payload (a text, or a value as JSON) to topic; false when not connected. Inside a handler. */
  publish(topic: string, payload: any, options?: { retain?: boolean }): boolean;
  /** At the top level: fn gets each message of filter (+ one level, # the rest). */
  subscribe(filter: string, fn: (topic: string, payload: string) => void): void;
  /** At the top level: fn runs after every (re)connect; publish everything again there. */
  onConnect(fn: () => void): void;
  /** At the top level: the broker publishes this when the connection drops (retained unless retain: false); also the goodbye when the plugin stops. */
  will(topic: string, payload: string, options?: { retain?: boolean }): void;
  readonly connected: boolean;
  /** Whether the connection carries this plugin's will (it opened it first). */
  readonly hasWill: boolean;
};

/** The app's stored records of kind for the watch of the call (or range.watch; several watches at once: the instance's watch, outside an instance the watch the app shows), oldest first: from and to as "YYYY-MM-DD" (to included) or "YYYY-MM-DDTHH:MM" (watch local time), at most 400 days and 5000 records. Each record has the fields of its kind (dates and local times as text, a workout's start and end in epoch milliseconds, its id for workoutFile); a value the watch did not give is left out, never 0. Needs the kind under permissions.history in manifest.yaml (approved by the person). 8 waiting, 60 a minute and 1200 an hour, apart from fetch's limits. Rejects with the reason when refused. food (plugin interface 0.4.27): the app's food entries of every plugin and watch (range.watch is not used); with it, days records have eatenKcal. */
declare function history(kind: "days", range: HistoryRange): Promise<DayRecord[]>;
declare function history(kind: "hours", range: HistoryRange): Promise<HourRecord[]>;
declare function history(kind: "heart_rate", range: HistoryRange): Promise<HeartRateSample[]>;
declare function history(kind: "nights", range: HistoryRange): Promise<NightRecord[]>;
declare function history(kind: "workouts", range: HistoryRange): Promise<WorkoutRecord[]>;
declare function history(kind: "oxygen", range: HistoryRange): Promise<OxygenReading[]>;
declare function history(kind: "food", range: HistoryRange): Promise<FoodRecord[]>;

/** The app's food entries (plugin interface 0.4.27): what the person ate is the app's data, not this plugin's, so every plugin with food under permissions.history reads it (history("food"), days eatenKcal), and it is in Export data, the backup and, with the Health Connect plugin on, Health Connect (as nutrition). A plugin changes and removes only its own entries (another's id rejects). Needs permissions.food: write in manifest.yaml (approved by the person). Inside a handler only; 8 waiting, 60 a minute and 600 an hour. Keep your own caches (recent foods, products) in storage. Rejects with the reason when refused. */
declare const food: {
  /** Writes an entry and gives its id. time: epoch milliseconds or a Date, within a year back and a day ahead; kcal 0 to 20000; texts at most 100 characters (unit 20); macros in grams. */
  add(entry: FoodEntry): Promise<string>;
  /** Replaces your entry id (all its fields). */
  update(id: string, entry: FoodEntry): Promise<void>;
  /** Removes your entry id. */
  remove(id: string): Promise<void>;
};
interface FoodEntry { time: number | Date; kcal: number; name?: string; amount?: number; unit?: string; protein?: number; carbs?: number; fat?: number }

/** Your calendars that the person shared with plugins (App settings > Manage calendars): phone calendars and ICS links, nothing else. Needs CALENDAR under permissions.reads in manifest.yaml (approved by the person). An event: id, calendar (its name), calendarId, title, start and end (epoch milliseconds; an all-day event starts at local midnight and ends at the midnight after), allDay, location, reminders (minutes before the start, the phone event's own reminders; [] for an ICS link). 4 waiting, 30 a minute and 600 an hour. Rejects with the reason when refused. To act some minutes before an event without a timer, listen to CALENDAR_EVENT_SOON (calendarLeadMinutes in manifest.yaml): event.payload is { event, leadMinutes }. */
declare const calendar: {
  /** The events overlapping [from, to) of the calendars shared with plugins (calendars: names or ids to keep, or what a calendar setting gives), oldest first. from and to: epoch milliseconds, a Date, "YYYY-MM-DD" (to included) or "YYYY-MM-DDTHH:MM" (local time); at most 62 days. */
  events(range: { from: number | string | Date; to: number | string | Date; calendars?: Array<string | { id: string }> }): Promise<CalendarEvent[]>;
  /** The calendars shared with plugins: the phone calendars the person switched on and the ICS links. */
  list(): Promise<CalendarInfo[]>;
};

/** An HTTPS request to a host under permissions.fetch in manifest.yaml (approved by the person). No redirects followed, no cookies. Rejects with the reason when refused (permission, input, limits), offline, without an answer in time or with an answer too large. Read tokens from a setting of type secret. */
declare function fetch(url: string, init?: { method?: "GET" | "POST" | "PUT" | "PATCH" | "DELETE" | "HEAD"; headers?: Record<string, string>; body?: string }): Promise<FetchResponse>;

/** An HTTPS multipart/form-data request (default POST) to a host under permissions.fetch in manifest.yaml (approved by the person): the text fields, then the file (base64, at most 2 MB, as the part field, default "file"; type default application/octet-stream). The app sets the Content-Type. A fetch as for its permission and limits (waiting, a minute, an hour), 30 s; no redirects followed, no cookies. Rejects with the reason when refused. */
declare function upload(url: string, init: { method?: "POST" | "PUT"; headers?: Record<string, string>; fields?: Record<string, string>; file: { name: string; base64: string; type?: string; field?: string } }): Promise<FetchResponse>;

/** The app's file of a stored workout (id: a workout's id of history("workouts")), the same as Export makes: fit (default), gpx (only with a route) or tcx, with the route where there is one. name the file name, type its media type, base64 its bytes (at most 2 MB); give it to upload(). The watch of the call unless options.watch names one. Needs permissions.files: [workouts] and workouts under permissions.history in manifest.yaml (approved by the person). 2 waiting, 10 a minute and 120 an hour. Rejects with the reason when refused. */
declare function workoutFile(id: string, format?: "fit" | "gpx" | "tcx", options?: { watch?: string }): Promise<Readonly<{ name: string; type: string; size: number; base64: string }>>;

/** Signs the person in at a service with the person's own app there (OAuth): the browser opens authorizeUrl (HTTPS, a host under permissions.fetch), the service sends the browser back to signIn.redirectUri and the promise resolves to that answer's query values (code, state, scope, error, ...). Without a state in authorizeUrl the app adds one; an answer with another state rejects. Exchange the code with fetch, the client secret in a setting of type secret; the tokens it gets can only go in storage, which is part of Export data. Inside a handler, while the app is open (a button on the plugin's page); one sign-in at a time in the app, 5 minutes at most, 3 a minute and 10 an hour. Needs permissions.signin: true in manifest.yaml (approved by the person). Rejects with the reason when refused. */
declare const signIn: {
  (options: { authorizeUrl: string; redirectUri?: string }): Promise<Readonly<Record<string, string>>>;
  /** This plugin's own redirect address, pulsesquared://plugin-signin/<plugin id>: register it with the service and put it in authorizeUrl and the code exchange. */
  readonly redirectUri: string;
};

/** This plugin's own blocks, drawn by the app in its design (light, dark): at the top of the plugin's page and, with permissions.ui: [today] in manifest.yaml (approved by the person), as one card on Today (its first 3 blocks that are no field, button or scan; a chart counts as one; a tap opens the page). Inside a handler or timer only. Kept across restarts: they show while the plugin does not run. At most 256 KB and 30 blocks; an unknown type or a bad field throws with the block and the field; ids are unique among the blocks. 2 shows a second, more are coalesced to the last. Every text is yours (t(), format.*). What the person does comes as a ui:* event (UiEvent), no permission needed: ui:button, ui:input, ui:choice, ui:toggle, ui:item, ui:scan; only while the plugin runs, only for blocks it shows then. */
declare const ui: {
  /** Shows blocks in place of the ones before. today: false keeps them off Today; true asks for the card (refused without the permission). */
  show(blocks: UiBlock[], options?: { today?: boolean }): void;
  /** Removes this plugin's blocks. */
  clear(): void;
};

/** Runs handler when the person uses one of this plugin's blocks (plugin interface 0.4.27; ui:button since 0.4.14): ui:button a button (id), ui:input a saved field (id, value: a number, a text, "YYYY-MM-DD" or "HH:MM"; a number outside min and max never comes), ui:choice a picked option (id, value: its id), ui:toggle a switch (id, value: true or false), ui:item a tapped row of a list with an id (list, id: the row's id, action: the id of the row's action picked from its menu, else absent), ui:scan a code the camera read (id, value: its text, format). Cancelling the camera gives nothing. No permission. */
declare function on(kind: "ui:button" | "ui:input" | "ui:choice" | "ui:toggle" | "ui:item" | "ui:scan", handler: (event: UiEvent) => void): void;

/** Bluetooth LE devices near the phone and how strong one's signal is. The phone scans only while asked. Only devices that advertise show (never a classic-only speaker, or earbuds in a closed case); a device that changes its address is followed by its name or manufacturer data, else it counts as lost. Actions in fn are about the watch of the call that started the track. Needs permissions.bluetooth: true in manifest.yaml. */
declare const bluetooth: {
  /** Scans ms (1000 to 10000, default 3000) and resolves to the devices heard, strongest first (rssi: the strongest advertisement of the device in dBm, mean: the mean of all of them, which is what a track's smoothed rssi compares with; at most 20), without the paired watches. Inside a handler; rejects with the reason (no permission, Bluetooth off). */
  nearby(ms?: number): Promise<Array<{ id: string; name?: string; rssi: number; mean: number }>>;
  /** Follows one device (an id of nearby): fn gets an update about every second, rssi smoothed, null once it was not heard for 6 s (age: ms since it was last heard, null when never). Inside a handler; one device at a time; stops by itself after 15 minutes or when it cannot scan, with a last update ended: true. Each track is a scan: nearby and track together at most 6 a minute and 60 an hour, and after a track that ended by itself a new one throws for 30 s. */
  track(id: string, fn: (update: { rssi: number | null; age: number | null; ended: boolean }) => void): void;
  untrack(): void;
};

/** For a plugin that is busy, a game for example: while it holds the button, a press does not ring the phone or reach other plugins. The person adds the plugin to the Watch button list (Watch tab) first; no permission in manifest.yaml. The App log says that the press went to this plugin only. */
declare const button: {
  /** Takes the watch's Find Phone button for this long (1 to 1800 seconds): presses go to this plugin only, the other steps of the list (the ring too) are skipped. Ends by itself after the time, when the plugin stops, or on release(). Inside a handler; refused unless this plugin is in the Watch button list. */
  hold(seconds: number): void;
  /** Gives the button back. */
  release(): void;
};
