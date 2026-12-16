package io.github.excusemi.pulsesquared.plugin.jsruntime

import com.google.gson.GsonBuilder
import io.github.excusemi.pulsesquared.plugin.api.EventKind
import io.github.excusemi.pulsesquared.plugin.api.PluginApi

/**
 * The files for the root of a plugin repository on GitHub: `AGENTS.md` (how to write a plugin, for an AI or a
 * person), `README.md` (for people), `pulsesquared.d.ts` ([JsApi.dts]) and the JSON schemas of both manifests.
 * Rendered from the Kotlin definitions; the repo keeps a copy in `plugins/jsruntime/folder/` (FolderDocsTest).
 */
object PluginDocs {
    const val AGENTS = "AGENTS.md"
    const val README = "README.md"
    const val DTS = "pulsesquared.d.ts"

    const val MANIFEST_SCHEMA = "manifest.schema.json"
    const val PACK_SCHEMA = "pack.schema.json"
    val FILES = setOf(AGENTS, README, DTS, MANIFEST_SCHEMA, PACK_SCHEMA)

    private val gson = GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create()

    fun files(): Map<String, String> = mapOf(AGENTS to agents(), README to readme(), DTS to JsApi.dts(), MANIFEST_SCHEMA to manifestSchema(), PACK_SCHEMA to packSchema())

    private const val ID_PATTERN = "^(?!.*__)[a-z0-9_]{1,40}$"
    private val text = mapOf("type" to "string", "minLength" to 1)

    /** One field of `settings` (manifest.yaml) and `variables` (pack.yaml): [SettingFieldsParser]. */
    private fun fields(perWatch: Boolean) = mapOf(
        "type" to "array",
        "items" to linkedMapOf(
            "type" to "object", "additionalProperties" to false, "required" to listOf("key", "type"),
            "properties" to linkedMapOf(
                "key" to mapOf("type" to "string", "pattern" to ID_PATTERN, "description" to "The key the code reads: settings.<key>."),
                "type" to mapOf("enum" to SettingField.Type.entries.map { it.name.lowercase() }, "description" to "boolean is an on/off switch; choice shows its options; secret is never exported or logged; calendar (one) and calendars (several) are picked from the shared calendars."),
                "label" to mapOf("type" to "string", "description" to "What the person sees; a key of strings is shown in the app's language."),
                "default" to mapOf("type" to listOf("string", "number", "boolean")),
                "options" to mapOf("type" to "array", "items" to mapOf("type" to "string"), "description" to "The values of a choice."),
                "min" to mapOf("type" to "number"),
                "max" to mapOf("type" to "number"),
                "description" to mapOf("type" to "string"),
                SettingField.REQUIRED to mapOf("type" to "boolean", "description" to "true: the plugin cannot be switched on while this setting is empty (or, for a key ending in url or naming a webhook, not an http(s) address); the switch says which one. Cleared while it runs: it stops with that reason. Since plugin interface 0.4.23."),
            ) + (if (perWatch) mapOf(
                SettingField.PER_WATCH to mapOf("type" to "boolean", "description" to "true: a value per paired watch, one field each on its page; the code reads settings.<key> as {watchId: value}, a watch with no value set left out."),
                SettingField.SHARED to mapOf("type" to "boolean", "description" to "true: one value for all the plugin's instances when several watches are on at once (a connection setting: a URL, a token, a broker). Without it each instance (each watch the plugin is on for) has its own value. Not with per_watch."),
            ) else emptyMap()),
        ),
    )

    fun manifestSchema(): String = gson.toJson(
        linkedMapOf(
            "\$schema" to "https://json-schema.org/draft/2020-12/schema",
            "title" to "Pulse Squared plugin manifest.yaml (plugin interface ${PluginApi.VERSION})",
            "type" to "object",
            "additionalProperties" to false,
            "required" to listOf("id", "name", "version", "spi"),
            "properties" to linkedMapOf(
                "id" to mapOf("type" to "string", "pattern" to ID_PATTERN, "description" to "Stable id; keep it when you change the plugin."),
                "name" to text + ("description" to "The name the person sees."),
                "version" to text + ("description" to "Raise it with every change."),
                "spi" to text + ("description" to "The plugin interface it was written for: ${PluginApi.VERSION}."),
                "main" to mapOf("type" to "string", "pattern" to "^[A-Za-z0-9._-]+\\.js$", "description" to "Its code file next to the manifest; default ${Manifest.DEFAULT_MAIN}."),
                "description" to mapOf("type" to "string"),
                "author" to mapOf("type" to "string"),
                "beta" to mapOf("type" to "boolean", "description" to "true: still being tried out; the app marks it Beta and says its numbers may change (${Manifest.BETA_SINCE}). Leave out when it is not."),
                "permissions" to linkedMapOf(
                    "type" to "object", "additionalProperties" to false,
                    "properties" to linkedMapOf(
                        "events" to mapOf("type" to "array", "items" to mapOf("enum" to EventKind.entries.map { it.name } + JsTexts.LOCALE_KINDS.sorted() + JsLifecycle.KINDS.sorted() + JsCalendar.SOON)),
                        "actions" to mapOf("type" to "array", "items" to mapOf("type" to "string", "pattern" to "^(watch\\.notify|watch\\.setSetting:[a-z0-9_.]+|phone\\.notify)$")),
                        "storage" to mapOf("type" to "boolean", "description" to "true to use storage."),
                        "reads" to mapOf("type" to "array", "items" to mapOf("enum" to JsState.USES.map { it.name }), "description" to "The kinds of data context() gives."),
                        "history" to mapOf("type" to "array", "items" to mapOf("enum" to JsHistory.KINDS.keys.toList()), "description" to "The record kinds history() may read."),
                        "emits" to mapOf("type" to "array", "items" to mapOf("type" to "string", "pattern" to "^[a-z][a-z0-9_.]{0,${JsMessages.MAX_NAME - 1}}$"), "description" to "The message names emit() may send."),
                        "listens" to mapOf("type" to "array", "items" to mapOf("type" to "string", "pattern" to "^[a-z][a-z0-9_.]{0,${JsMessages.MAX_NAME - 1}}$"), "description" to "The message names on(\"plugin:<name>\") receives."),
                        "mqtt" to mapOf("type" to "array", "items" to mapOf("type" to "string", "pattern" to "^[A-Za-z0-9_-]+(/[A-Za-z0-9_-]+)*$"), "description" to "The topic prefixes mqtt.* may use."),
                        "timers" to mapOf("type" to "boolean", "description" to "true to use every(), at() and after()."),
                        "bluetooth" to mapOf("type" to "boolean", "description" to "true to use bluetooth.nearby() and bluetooth.track()."),
                        "fetch" to mapOf("type" to "array", "items" to mapOf("type" to "string", "pattern" to "^([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z][a-z0-9-]{0,61}[a-z0-9]$"), "description" to "The hosts fetch may reach (HTTPS)."),
                        "ui" to mapOf("type" to "array", "items" to mapOf("enum" to JsUi.PLACES), "description" to "Where ui.show() shows: page (implied, no permission) and today (a card on the Today screen)."),
                        "files" to mapOf("type" to "array", "items" to mapOf("enum" to JsWorkoutFile.KINDS), "description" to "The stored records workoutFile() may read as files; each also under history."),
                        "signin" to mapOf("type" to "boolean", "description" to "true to use signIn() (the page's host under fetch)."),
                        "food" to mapOf("enum" to listOf(JsFood.WRITE), "description" to "write to use food.add(), food.update() and food.remove() (plugin interface 0.4.27); reading is food under history."),
                    ),
                ),
                "calendarLeadMinutes" to mapOf(
                    "type" to "array", "maxItems" to JsCalendar.MAX_LEADS, "items" to mapOf("type" to "integer", "minimum" to 0, "maximum" to JsCalendar.MAX_LEAD),
                    "description" to "Minutes before an event that CALENDAR_EVENT_SOON is delivered (needs permissions.reads: [CALENDAR]).",
                ),
                "strings" to mapOf(
                    "type" to "object", "description" to "Texts per BCP 47 language tag (en, nl, nl-BE) for t(); strings/<tag>.json adds to them. A setting label, description or option that is a key shows in the app's language; plugin.name and plugin.description are the name and description in that language.",
                    "additionalProperties" to mapOf("type" to "object", "additionalProperties" to mapOf("type" to "string")),
                ),
                "settings" to fields(perWatch = true) + ("description" to "Its own settings, set on its page; the code reads settings.<key>."),
                "uses" to mapOf("type" to "array", "items" to mapOf("type" to "string"), "description" to "The variables of its pack.yaml it reads (as settings.<key>)."),
                "provides" to mapOf(
                    "type" to "object", "additionalProperties" to false, "description" to "What it provides to the app: routines (plugin interface ${ManifestRoutines.SINCE}), calendars and watch content.",
                    "properties" to mapOf(
                        "facts" to mapOf(
                            "type" to "array", "maxItems" to ManifestRoutines.MAX,
                            "description" to "Its typed facts: {id, type (${ManifestRoutines.FACT_TYPES.joinToString()}), unit, options (enum), validMinutes}; set with facts.set(id, value).",
                            "items" to mapOf("type" to "object", "required" to listOf("id")),
                        ),
                        "conditions" to mapOf(
                            "type" to "array", "maxItems" to ManifestRoutines.MAX,
                            "description" to "What the person can pick under And if: {id, fact, op (${ManifestRoutines.OPS.joinToString()}; none for a bool fact), name, sentence, notSentence (after Only if), line, notLine (standing alone, as a row says it), params}; texts are keys of strings.",
                            "items" to mapOf("type" to "object", "required" to listOf("id")),
                        ),
                        "moments" to mapOf(
                            "type" to "array", "maxItems" to ManifestRoutines.MAX,
                            "description" to "Moment triggers the app schedules: {id, group, name, sentence, lead (a duration param), late, tolerance, otherwise (wait or skip), params, values}; published with moments.publish.",
                            "items" to mapOf("type" to "object", "required" to listOf("id")),
                        ),
                        "triggers" to mapOf(
                            "type" to "array", "maxItems" to ManifestRoutines.MAX,
                            "description" to "Event or mirror triggers: {id, group, shape (event or mirror), name, sentence, params, values}; fired with triggers.fire, update and end.",
                            "items" to mapOf("type" to "object", "required" to listOf("id")),
                        ),
                        "actions" to mapOf(
                            "type" to "array", "maxItems" to ManifestRoutines.MAX,
                            "description" to "Steps for routines: {id, name, watch, params}; handled with actions.on(id, (params, ctx) => result).",
                            "items" to mapOf("type" to "object", "required" to listOf("id")),
                        ),
                        "suggestions" to mapOf(
                            "type" to "array", "maxItems" to ManifestRoutines.MAX,
                            "description" to "Ready-made routines, made off: {id, group, title, about, routine {trigger, conditions, steps}, asks}; a key without a provider is this plugin own.",
                            "items" to mapOf("type" to "object", "required" to listOf("id")),
                        ),
                        "calendars" to mapOf(
                            "type" to "array", "maxItems" to ManifestCalendar.MAX,
                            "description" to "Its calendars (plugin interface 0.4.19): published with calendars.publish(id, name, events); listed in Manage calendars, with reminders and When facts like the person's own.",
                            "items" to mapOf(
                                "type" to "object", "additionalProperties" to false, "required" to listOf("id", "name"),
                                "properties" to mapOf(
                                    "id" to mapOf("type" to "string", "pattern" to ID_PATTERN),
                                    "name" to mapOf("type" to "string", "description" to "Its name, or a key of strings."),
                                ),
                            ),
                        ),
                        "content" to mapOf(
                            "type" to "array", "maxItems" to ManifestContent.MAX,
                            "description" to "What it can put on the watch (plugin interface ${ManifestContent.SINCE}): written with content.set(slot, value) once the person picks it for that slot (Watch tab > On the watch).",
                            "items" to mapOf(
                                "type" to "object", "additionalProperties" to false, "required" to listOf("slots"),
                                "properties" to mapOf(
                                    "slots" to mapOf("type" to "array", "items" to mapOf("type" to "string", "enum" to listOf("FACE", "CUSTOM_ITEM", "WORLD_CITY"))),
                                    "name" to mapOf("type" to "string", "description" to "Its name on the slot page, or a key of strings."),
                                ),
                            ),
                        ),
                    ),
                ),
            ),
        ),
    ) + "\n"

    fun packSchema(): String = gson.toJson(
        linkedMapOf(
            "\$schema" to "https://json-schema.org/draft/2020-12/schema",
            "title" to "Pulse Squared plugin pack pack.yaml",
            "type" to "object",
            "additionalProperties" to false,
            "required" to listOf("id", "name", "version"),
            "properties" to linkedMapOf(
                "id" to mapOf("type" to "string", "pattern" to ID_PATTERN, "description" to "The pack's id; its plugins' ids become <pack id>__<plugin id>."),
                "name" to text,
                "version" to text,
                "author" to mapOf("type" to "string"),
                "description" to mapOf("type" to "string"),
                "plugins" to mapOf("type" to "array", "items" to mapOf("type" to "string"), "description" to "The plugin folders in the pack; leave out for all."),
                "variables" to fields(perWatch = false) + ("description" to "Values shared by its plugins (those that list them under uses), set on their pages."),
            ),
        ),
    ) + "\n"

    private fun example(): String {
        val ex = DocsExample.plugin
        return ex.files.files.entries.joinToString("\n") { (name, t) -> "`button_note/$name`:\n```${if (name.endsWith(".js")) "js" else "yaml"}\n${t.trimEnd()}\n```\n" }
    }

    fun agents(): String = """
# Pulse Squared plugins: how to write one

This is a Pulse Squared plugin repository: a public GitHub repository the person adds in the app (Add plugin, by its
owner/name or link). Pulse Squared (an Android app for G-Shock watches) runs every plugin in it in JavaScript
(QuickJS). This file, `README.md`, `pulsesquared.d.ts` and the two schemas come from the app (`plugins/jsruntime/folder/`
in its repository): copy them when they change, do not edit them.

## Layout

```
<plugin-id>/
  manifest.yaml          required (schema: $MANIFEST_SCHEMA)
  index.js               the code (manifest "main" may name another .js file)
  strings/en.json        optional: texts per language for t() (BCP 47 file names: nl.json, nl-BE.json)
  lib/*.js               optional: helpers the code imports
<pack-id>/               optional: plugins installed and updated together
  pack.yaml              id, name, version, author, description, plugins, variables (schema: $PACK_SCHEMA)
  lib/*.js               optional: helpers every plugin of the pack may import
  <plugin-id>/manifest.yaml, index.js
```

- Imports: ES modules between the plugin's own files, by relative path with `.js`: `import { x } from './lib/util.js'`;
  a plugin in a pack also `'../lib/shared.js'` (the pack's `lib/`). Nothing else: no path outside the plugin's
  folder, no URL, no package names (no node_modules).

- A folder is a plugin when it holds `manifest.yaml`. Its id is `<id>`, in a pack `<pack id>__<id>` (at most 40).
- Files: ${PluginTree.TEXT_EXTENSIONS.sorted().joinToString(", ") { ".$it" }} only, UTF-8, names of letters, digits, `.`, `_`, `-`; at most ${PluginTree.MAX_FILES} files and ${PluginTree.MAX_PLUGIN_BYTES / 1024} KB a plugin.

## manifest.yaml

| Field | |
|---|---|
| id | `[a-z0-9_]`, no `__`; keep it when changing a plugin (a new id is a new plugin) |
| name, version | raise `version` with every change |
| spi | `${PluginApi.VERSION}` (the plugin interface; a plugin of an earlier 0.4 version keeps running, a newer or another minor is refused) |
| main | the code file, default `${Manifest.DEFAULT_MAIN}` |
| description, author | optional |
| beta | `true`: still being tried out; the app shows a Beta mark by its name (lists, its page, its Today card) and one line on its page that its numbers may change (${Manifest.BETA_SINCE}); leave out when it is not |
| permissions.events | the event kinds it listens to with `on()` (`EventKind` in `pulsesquared.d.ts`) |
| permissions.actions | `${JsApi.SET_SETTING}:<setting key>`, `${JsApi.PHONE_NOTIFY}` (a notification on the phone) |
| permissions.fetch | the hosts `fetch` may reach, each by name (`api.example.com`; HTTPS, no IP address) |
| permissions.timers | `true` to use `every`, `at` and `after` |
| permissions.storage | `true` to use `storage` |
| permissions.bluetooth | `true` to use `bluetooth` (which devices are near the phone, how strong one's signal is) |
| permissions.mqtt | the topic prefixes `mqtt.*` may publish and subscribe under (`pulsesquared/myplugin`, `homeassistant`), no wildcard |
| permissions.reads | the kinds of data `context()` gives: ${JsState.USES.joinToString { "`${it.name}`" }} |
| permissions.emits | the message names `emit` may send (`stress.detected`: lower case letters, digits, `.` and `_`, at most ${JsMessages.MAX_NAME} characters) |
| permissions.listens | the message names `on("plugin:<name>", fn)` receives; a name is global, any plugin may listen to it |
| permissions.history | the record kinds `history` may read: ${JsHistory.KINDS.keys.joinToString { "`$it`" }} |
| calendarLeadMinutes | with the event `CALENDAR_EVENT_SOON`: minutes before an event it is delivered, at most ${JsCalendar.MAX_LEADS} values from 0 to ${JsCalendar.MAX_LEAD} (`[10]`); needs `permissions.reads: [CALENDAR]` |
| permissions.ui | where `ui.show` shows besides the plugin's page: `${JsUi.TODAY}` (a card on the Today screen); `${JsUi.PAGE}` is implied |
| permissions.files | `workouts`: `workoutFile` reads a stored workout as a FIT, GPX or TCX file; needs `workouts` under `permissions.history` too |
| permissions.signin | `true` to use `signIn` (the person signs in at a service in the browser); the page's host under `permissions.fetch` |
| permissions.food | `write` to use `food.add`, `food.update` and `food.remove` (0.4.27); reading them is `food` under `permissions.history` |
| strings | `{ en: { key: text }, nl: { ... } }` for `t()`; setting labels that are keys, `plugin.name` and `plugin.description` show in the app's language |
| settings | its own settings, set on its page: a list of `key`, `type` (${SettingField.Type.entries.joinToString { it.name.lowercase() }}), `label`, `default`, `options` (choice), `min` / `max` (number), `description`, `${SettingField.PER_WATCH}` (`true`: one value per paired watch), `${SettingField.SHARED}` (`true`: one value for all instances with several watches at once), `${SettingField.REQUIRED}` (`true`: the plugin cannot be switched on while it is empty, or for a key ending in url or naming a webhook not an http(s) address; cleared while it runs, it stops with that reason) |
| uses | the keys of its pack's `variables` it reads |
| provides.facts | its typed facts (plugin interface ${ManifestRoutines.SINCE}): `id`, `type` (${ManifestRoutines.FACT_TYPES.joinToString { "`$it`" }}), `unit`, `options`, `validMinutes`; set with `facts.set` |
| provides.conditions | what the person picks under And if: `id`, `fact`, `op` (${ManifestRoutines.OPS.joinToString { "`$it`" }}), `name`, `sentence`, `notSentence` (after Only if), `line`, `notLine` (standing alone, as a row says it; keys of its strings) and `params` |
| provides.moments | moments the app schedules: `id`, `group` (${ManifestRoutines.GROUPS.joinToString { "`$it`" }}), `name`, `sentence` (`{param}` places), `lead`, `late`, `tolerance`, `otherwise`, `params`, `values` |
| provides.triggers | event and mirror triggers: `id`, `group`, `shape` (`event`, `mirror`), `name`, `sentence`, `params`, `values` |
| provides.actions | steps for routines: `id`, `name`, `watch`, `params`; handled with `actions.on` |
| provides.suggestions | ready-made routines, made off: `id`, `group`, `title`, `about`, `routine` (`trigger`, `conditions`, `steps`, each `{key, args}`), `asks` |
| params | `id`, `type` (${ManifestRoutines.PARAM_TYPES.sorted().joinToString { "`$it`" }}), `label`, `required`, `default`, `help`; enum `options`, `labels`, `multi`, `dynamic`; duration `picks`, `min`, `max`; number `min`, `max`, `step`, `unit`; text `placeholders`, `lines`; `match` (`attr` the app filters on the fire's tags, `plugin` the plugin reads `routines.uses`) |
| provides.calendars | its calendars (plugin interface 0.4.19): a list of `id` and `name`; published with `calendars.publish(id, name, events)`, listed in Manage calendars with reminders and When facts like the person's own |
| provides.content | what it can put on the watch (plugin interface ${ManifestContent.SINCE}): a list of `slots` (`FACE`, `CUSTOM_ITEM`, `WORLD_CITY`) and `name`; written with `content.set(slot, value, {watch})` ("WORLD_CITY:2" takes a time zone id) only once the person picks the plugin for that slot (Watch tab > On the watch) |

`pack.yaml` `variables`: the same fields as `settings`, shared by the pack's plugins that list them under `uses`. The
code reads both as `settings.<key>` (the default until the person sets one). A boolean is an on/off switch; a choice
shows its options. A `secret` (a token, a password) is never exported and is masked in every log line and run record.
A setting with `${SettingField.PER_WATCH}: true` (manifest.yaml only) has one field per paired watch on its page, named after
the watch; the code reads it as `{watchId: value}` (`settings.goal[event.watch]`), a watch with no value set left out,
so give your own fallback (`?? 8000`). A secret per-watch value is kept, masked and left out of exports like any secret.
With several watches at once each instance of the plugin (one per watch it is on for) has its own value of every other
setting and reads it as one value; mark a connection setting (a URL, a token, a broker) `shared: true` to keep one
value for all instances.
A `calendar` (one) or `calendars` (several) setting shows the calendars the person shared (App settings > Manage calendars), by
name, to pick from; it has no `default`. The code reads `{id, name}` (`calendar`, undefined while none is picked) or a
list of them (`calendars`, `[]` while none is picked; decide yourself what empty means, "all" for example). The id
stays when the calendar is renamed: compare it with an event's `calendarId`, or pass the list as
`calendar.events({calendars: settings.<key>})`.

LOCALE_CHANGED, UNITS_CHANGED and TIMEZONE_CHANGED need no permission, and neither do the plugin's own events
(plugin interface ${JsLifecycle.SINCE}): `PLUGIN_STARTED` once per instance each time it starts (turned on, installed or
updated, the app started, its watches changed; fill its page there instead of waiting for a timer) and
`SETTINGS_CHANGED` once per instance when the person changes one of its settings (`event.fields.key` the setting's key,
never its value; a per-watch one has `event.watch` and reaches only that watch's instance).

`CALENDAR_EVENT_SOON` needs `permissions.reads: [CALENDAR]` (that is its permission) and `calendarLeadMinutes: [10]`: the
app delivers it at each event's start minus each lead, for the events of the next 24 hours of the shared calendars, once
each (in the background up to 15 minutes late, never after the event started). `event.payload` is `{ event, leadMinutes }`;
an all-day event has `allDay: true`, so a handler can skip it. No timer needed. A work calendar (`work: true`, set on the
Calendars page) gives no `CALENDAR_EVENT_SOON` in the weekend window or on holiday (the app's rule, nothing to declare;
`calendar.events` still returns its events, so a plugin can decide for itself).

Holiday mode: `HOLIDAY_STARTED` and `HOLIDAY_ENDED` are events like any other (declare them under `events`), and with
`permissions.reads: [PHONE_STATE]` approved `context().phone` is `{holiday: boolean, holidayUntil?: "YYYY-MM-DD"}`.

The same `context().phone` has the facts the app's own "When" rules use, as they are now: `time` ("HH:MM"), `date`,
`day` ("monday" ...), `freeDay` and `dayKind` ("work", "weekend", "holiday"), `asleep`, `driving` and `dnd` (from the
Phone events sources), `dark` (the sun, as auto light counts it) and `worn` (the connected watch gave a heart rate or
steps in the last 2 hours). With `PHONE_LOCATION` approved too: `areas` (the names of home and the areas the phone is
in) and `away` (in none of them). A fact that is not known (its source is off, or it said nothing yet) is absent, never
`false`: an unknown location is not away.

## The API

`pulsesquared.d.ts` in this repository: `on(kind, handler)`, `moments.publish(trigger, list)`, `triggers.fire(trigger, {key, attrs, values, until})`, `triggers.update`, `triggers.end(trigger, key)`, `facts.set(id, value, {validMinutes})`, `options.set(trigger, param, list)`, `routines.uses(trigger)` (plugin interface ${ManifestRoutines.SINCE}: a plugin never sends to the watch itself, a routine does), `calendars.publish(id, name, events)` (a calendar of `provides.calendars`), `watch.setSetting(id, value, {reason})`,
`phone.notify(title, message, {reason})` (a notification on the phone, counted as an action), `log(text)`,
`t(key, args, count)`, `locale`, `format.*`, `settings`, `plugin` (${JsLifecycle.SINCE}: `id`, this plugin's id as the app writes it, `"js:<id>"`, the `plugin` of its food entries; `version`; `watch`, the watch of this instance, `{id, address, name, model}`, or `null` for an instance of no one watch), `ui.show(blocks)` / `ui.clear()` (Blocks, below), and the services below. Each service needs its permission in
manifest.yaml; the person approves it.

## Services

| Service | Permission | Limits |
|---|---|---|
| `fetch(url, {method, headers, body})`: a `Promise` of `{status, ok, headers, text(), json()}` | `permissions.fetch: [<host>]` | HTTPS to a listed host only; no redirects followed, no cookies; a `User-Agent` header of your own is sent as set (Open Food Facts asks for `AppName/Version (contact)`), else `PulseSquared-plugin/<id> <version>`; body ${JsFetch.MAX_REQUEST_BYTES / 1024} KB, answer ${JsFetch.MAX_RESPONSE_BYTES / 1024} KB, ${JsFetch.TIMEOUT_MS / 1000} s; ${UserPluginRunner.MAX_WAITING} waiting, ${UserPluginRunner.REQUESTS_PER_MINUTE} a minute, ${UserPluginRunner.REQUESTS_PER_HOUR} an hour |
| `upload(url, {method, headers, fields, file: {name, type, base64, field}})`: a multipart/form-data request, a `Promise` like `fetch`'s | `permissions.fetch: [<host>]` | as `fetch` (the same waiting count and rates); `POST` (default) or `PUT`; the app sets the Content-Type; fields ${JsFetch.MAX_REQUEST_BYTES / 1024} KB, ${Multipart.MAX_FIELDS} at most; the file ${JsFetch.MAX_UPLOAD_BYTES / 1024 / 1024} MB; ${JsFetch.UPLOAD_TIMEOUT_MS / 1000} s |
| `workoutFile(id, format, {watch})`: a `Promise` of `{name, type, size, base64}`, the app's file of a stored workout (`id` of `history("workouts")`; `fit` (default), `gpx` with a route only, `tcx`) | `permissions.files: [workouts]` and `permissions.history: [workouts]` | ${JsWorkoutFile.MAX_BYTES / 1024 / 1024} MB; ${JsWorkoutFile.MAX_WAITING} waiting, ${JsWorkoutFile.PER_MINUTE} a minute, ${JsWorkoutFile.PER_HOUR} an hour |
| `signIn({authorizeUrl, redirectUri})`: opens the sign-in page in the browser; a `Promise` of the answer's query values (`code`, `state`, `error`, ...); `signIn.redirectUri` is `${JsSignIn.SCHEME}://${JsSignIn.HOST}/<plugin id>` | `permissions.signin: true`, the page's host under `permissions.fetch` | inside a handler while the app is open (a button on the page); one sign-in at a time in the app, ${JsSignIn.TIMEOUT_MS / 60_000} minutes; ${JsSignIn.PER_MINUTE} a minute, ${JsSignIn.PER_HOUR} an hour; a state is added when the page's address has none, and an answer with another state rejects; exchange the code yourself with `fetch` (the client secret in a `secret` setting) |
| `storage.get(key)`, `storage.set(key, value)`, `storage.remove(key)`, `storage.keys()`: values JSON can hold, kept across restarts and in Export data; `storage.shared.*` (${JsLifecycle.SINCE}) the same calls on one store of all the plugin's instances | `permissions.storage: true` | each store (its own, the shared one) has its own limits: ${JsStorage.MAX_BYTES / 1024 / 1024} MB keys and values together, a value (as JSON) ${JsStorage.MAX_VALUE / 1024 / 1024} MB, ${JsStorage.MAX_KEYS} keys, a key 1 to ${JsStorage.MAX_KEY} characters; the changes of a call are written once at its end; a dry run stores nothing; a value read is held in the plugin's memory (8 MB): keep many small keys (one a day) rather than one big value |
| `context()`: `{watches: [{id, name, model, connected, values, settings}]}`, the app's state now | `permissions.reads: [<kind>]` | values of the approved kinds only; `settings` (the watch settings by key) only with `WATCH_SETTINGS`; name, model and connection for every plugin; never a read of the watch; `health.recorded_at` (when the watch's health values were read, watch local time) with any `health.*` value, and the values of today (`health.kcal_today`, `health.steps_today`, ...) only of a read of today (${JsLifecycle.SINCE}): after midnight they are absent until the first read of the day |
| `history(kind, {from, to, watch})`: a `Promise` of the stored records, oldest first (`from`/`to` `"YYYY-MM-DD"`, `to` included, or `"YYYY-MM-DDTHH:MM"`; the watch of the call unless `watch` names one) | `permissions.history: [<kind>]` | ${JsHistory.MAX_DAYS} days, ${JsHistory.MAX_RECORDS} records; a value the watch did not give is left out (never 0); ${JsHistory.MAX_WAITING} waiting, ${JsHistory.PER_MINUTE} a minute, ${JsHistory.PER_HOUR} an hour (its own limits, apart from `fetch`'s) |
| `food.add({time, kcal, name, amount, unit, protein, carbs, fat})`: a `Promise` of the new entry's id; `food.update(id, {...})`, `food.remove(id)` (0.4.27) | `permissions.food: write` | inside a handler only; the app's data, not the plugin's: every plugin with `food` under `permissions.history` reads it, Export data, the backup and Health Connect (nutrition, with its plugin on) have it; only your own entries change; `time` in epoch milliseconds (or a `Date`) within a year back and a day ahead, `kcal` 0 to ${io.github.excusemi.pulsesquared.plugin.api.FoodEntry.MAX_KCAL.toInt()}, macros in grams; ${JsFood.MAX_WAITING} waiting, ${JsFood.PER_MINUTE} a minute, ${JsFood.PER_HOUR} an hour |
| `calendar.events({from, to, calendars})`: a `Promise` of the events overlapping the range, oldest first, and `calendar.list()`: a `Promise` of `{id, name, source, work}` (`phone` or `link`; `work`: the person marked it as a work calendar). An event: `{id, calendar, calendarId, title, start, end, allDay, location, work, reminders}` (epoch milliseconds; an all-day event from local midnight, `end` excluded; `reminders` the phone event's own minutes before, `[]` for an ICS link; a link's to-do (VTODO) comes as an event at its due time, `start` = `end`, unless it is completed) | `permissions.reads: [CALENDAR]` | only the calendars the person shared with plugins (phone calendars switched on, ICS links; App settings > Manage calendars); `from` and `to` epoch milliseconds, a `Date`, `"YYYY-MM-DD"` or `"YYYY-MM-DDTHH:MM"`, at most ${JsCalendar.MAX_DAYS} days, ${JsCalendar.MAX_EVENTS} events; ${JsCalendar.MAX_WAITING} waiting, ${JsCalendar.PER_MINUTE} a minute, ${JsCalendar.PER_HOUR} an hour (its own limits); `calendars` keeps the calendars of those names or ids (or of a `calendars` setting's `{id, name}` items) |
| `mqtt.publish(topic, payload, {retain})` (true when sent), `mqtt.subscribe(filter, fn(topic, payload))`, `mqtt.onConnect(fn)`, `mqtt.will(topic, payload)`, `mqtt.connected`, `mqtt.hasWill`: through the app's one MQTT connection | `permissions.mqtt: [<prefix>]` | topics and filters under a listed prefix only; subscribe, onConnect and will at the top level only, ${JsMqtt.MAX_SUBSCRIPTIONS} subscriptions; payload ${JsMqtt.MAX_PAYLOAD / 1024} KB, ${JsMqtt.PER_MINUTE} messages a minute, ${JsMqtt.PER_HOUR} an hour; the broker is the one Home Assistant connects to (none: not connected); the will counts only when this plugin opened the connection (`mqtt.hasWill`), else publish your own status; onConnect runs after every (re)connect: publish everything again there |
| `emit(name, data)`, `on("plugin:<name>", fn(message))`: a message to the other plugins; `message` is `{name, from, data, time}`, `from` the sender's id | `permissions.emits: [<name>]` to send, `permissions.listens: [<name>]` to receive | inside a handler or timer; data JSON, ${JsMessages.MAX_DATA_BYTES / 1024} KB; ${JsMessages.PER_MINUTE} a minute (more are dropped and logged once); delivered after the sender's call, also to the sender when it listens; a message more than ${JsMessages.MAX_DEPTH} deep in a chain of messages is dropped and logged; one App log line per emit |
| `every(minutes, fn)`, `at("HH:MM", fn)` (daily, the app's time zone) | `permissions.timers: true` | at the top level only; ${JsTimers.MAX_PER_PLUGIN} a plugin; ${JsTimers.MIN_MINUTES} to ${JsTimers.MAX_MINUTES} minutes; a run is one call; in the background the app wakes every ${JsTimers.MIN_MINUTES} minutes, so a timer may run up to that late; a daily one missed by more than an hour waits for the next day |
| `bluetooth.nearby(ms)`: a `Promise` of `[{id, name, rssi, mean}]` (`rssi` the strongest advertisement, `mean` of all of them), strongest first, without the paired watches; `bluetooth.track(id, fn({rssi, age, ended}))`, `bluetooth.untrack()`: one device's smoothed signal about every second | `permissions.bluetooth: true` | inside a handler only; a scan of ${JsBluetooth.NEARBY_MIN_MS} to ${JsBluetooth.NEARBY_MAX_MS} ms (default ${JsBluetooth.NEARBY_DEFAULT_MS}), one at a time, ${JsBluetooth.PER_MINUTE} a minute, ${JsBluetooth.PER_HOUR} an hour (each track counts as a scan), ${JsBluetooth.NEARBY_MAX_DEVICES} devices; one track a plugin, `rssi` null once not heard for ${JsBluetooth.LOST_MS / 1000} s, ended by itself after ${JsBluetooth.TRACK_MAX_MS / 60_000} minutes (a last update `ended: true`; a new track then throws for ${JsBluetooth.RETRACK_MS / 1000} s); only while the app runs; only devices that advertise show, and one that changes its address is followed by its name or manufacturer data, else it is lost |
| `button.hold(seconds)`, `button.release()`: take the watch's Find Phone button (presses go to this plugin only, the ring and the other steps are skipped) and give it back | none, but the person adds the plugin to the Watch button list (Watch tab) first | inside a handler only; 1 to ${JsButton.MAX_SECONDS} seconds (30 minutes); ends by itself after the time, when the plugin stops or on `release()`; a plugin that is not in the list is refused |
| `after(ms, fn)`: fn runs once, `ms` later | `permissions.timers: true` | inside a handler or timer only, never at the top level; ${JsTimers.AFTER_MIN_MS} to ${JsTimers.AFTER_MAX_MS} ms; ${JsTimers.MAX_AFTER} waiting a plugin (one more throws); a run is one call; only while the app runs: lost when the plugin stops or the app's process ends, so keep what must survive in `storage` |
| `ui.show(blocks, {today})`, `ui.clear()`: the plugin's own blocks, drawn by the app in its design at the top of the plugin's page | none for the page; `permissions.ui: [${JsUi.TODAY}]` for one card on Today (the first 3 blocks that are no field, button or scan; a chart counts as one; a tap opens the page) | inside a handler or timer only; ${JsUi.MAX_BYTES / 1024} KB of JSON, ${JsUi.MAX_BLOCKS} blocks; ${JsUi.PER_SECOND} shows a second, more are coalesced to the last; kept across restarts (they show while the plugin does not run); a dry run shows nothing |

## Blocks

`ui.show([...])` takes a list of blocks (`UiBlock` in `pulsesquared.d.ts`) in place of the ones before; an unknown type,
an unknown field or a bad value throws with the block and the field. No HTML, no colours, no layout: the app draws
them, in light and dark. Every text is the plugin's own (`t()`, `format.*`); the app adds none.

| Block | Fields |
|---|---|
| `value` | a big number: `label`, `value` (a text or a number), `unit`, `sub` (a line under it), `tone` (${JsUi.TONES.keys.joinToString { "`$it`" }}) |
| `meter` | a bar: `label`, `value`, `max` (above 0), `sub` |
| `chart` | the app's chart, as its own: `label`, `kind` (`line`, `bar`), `points` (at most ${JsUi.MAX_POINTS}: `{t, y}` with `t` in epoch milliseconds, or `{x, y}`; all one or the other; drawn in their order, evenly spaced; `y: null` is a gap) or `series` in its place (0.4.27: up to ${JsUi.MAX_SERIES} `{label, points}` of the same slots, with a legend, in the app's series colours), `yUnit`, `goal` (`{y, label}`: a dashed level), `ranges` (${JsUi.RANGES.keys.joinToString { "`$it`" }}: switches for the last 7, 30 or 365 days of time points; give all the points, the app windows them) and `range` (the one shown first). A tap or drag shows a slot's date and values; pinch zooms time points |
| `list` | rows: `label`, `id` (0.4.27: a list with an id has rows to tap), `items` (at most ${JsUi.MAX_ITEMS}: `title`, `sub`, `trailing`, `id` (a row with one is tapped), `actions` (at most ${JsUi.MAX_ACTIONS} `{id, label}`: the row's menu, edit and delete for example)) |
| `text` | `text` |
| `note` | a small remark: `text`, `tone` (`warn` and `bad` mark a warning) |
| `button` | a row to tap: `id`, `label` |
| `input` | 0.4.27, a field: `id`, `label`, `kind` (${JsUi.INPUT_TYPES.keys.joinToString { "`$it`" }}), `value` (what it holds now), `unit`, `min`, `max`, `step` (number only), `placeholder`, `button` (the save button's text; default the app's "Save"). A number outside `min` and `max` is refused on the screen and never sent; a date and a time are picked with the app's pickers and sent at once |
| `choice` | 0.4.27, one of: `id`, `label`, `options` (at most ${JsUi.MAX_OPTIONS} `{id, label}`), `value` (the id picked now) |
| `toggle` | 0.4.27, a switch: `id`, `label`, `value` |
| `scan` | 0.4.27, a row that opens the app's camera to read one barcode or QR code: `id`, `label`, `formats` (${JsUi.SCAN_FORMATS.keys.joinToString { "`$it`" }}; default all). The app asks for the camera the first time, with one line why; the plugin gets only the code's text, never the camera or a picture. Cancelled: nothing |

An id is 1 to ${JsUi.MAX_ID} letters, digits, `_`, `.`, `-`, unique among the blocks. What the person does comes as
an event of the block (`UiEvent` in `pulsesquared.d.ts`), no permission, only while the plugin runs, only for a block
it shows then, a call like any event:

| Event | Fields |
|---|---|
| `ui:button` | `id` |
| `ui:input` | `id`, `value` (a number as a number, a text, a date `"YYYY-MM-DD"`, a time `"HH:MM"`) |
| `ui:choice` | `id`, `value` (the option's id) |
| `ui:toggle` | `id`, `value` (`true` or `false`) |
| `ui:item` | `list`, `id` (the row's), `action` (the action picked from the row's menu; absent for a tap on the row) |
| `ui:scan` | `id`, `value` (the code's text), `format` |

Show the blocks again from the handler (the value saved, the row gone): the page shows what the last `ui.show` gave.
`ui.show(blocks, {today: false})` keeps the blocks off Today; `{today: true}` throws without the permission.

## Energy, the body profile and units (plugin interface 0.4.27)

- Burned energy: `history("days")` records have `kcal`, the watch's one energy value of the day (it counts no separate
  resting or active value); `history("hours")` records have `kcal` per hour (absent
  for hours read before the app kept it). Today so far: `context()` values `health.kcal_today` (`permissions.reads: [STEPS]`), new after each read
  of the watch: listen to `WATCH_VALUES_CHANGED` (or `WATCH_HEALTH_READ_DONE` after a health read). It is today's only:
  after midnight it is absent until the first read of the day (${JsLifecycle.SINCE}); `health.recorded_at` says when the
  values were read.
- With `permissions.reads: [BODY_PROFILE]` each watch of `context()` has `profile`: `heightCm`, `weightKg`, `birthDate`
  (`"YYYY-MM-DD"`) and `sex` (`male`, `female`), as set on the watch: enough for a resting energy estimate
  (Mifflin-St Jeor). A value not read yet is absent.
- Eaten energy is the app's: write each entry with `food.add` (`permissions.food: write`) and read them back, yours and
  other plugins', with `history("food")`; `history("days")` records then have `eatenKcal`, the day's sum. Keep only
  caches (recent foods, looked-up products, settings) in `storage`.
- `format.energy(kcal)` writes energy in the app's unit (kcal or kJ); `locale.units.energy` is `kcal` or `kj`.

- A request is refused at once (the `Promise` rejects with the reason): no permission, bad input, over a limit. Offline,
  no answer in time or an answer too large also reject; catch them (`try { await fetch(...) } catch (e) { ... }`).
- The code after `await` runs as a call of its own, under the same limits; actions there are about the event's watch.
- A timer's actions are about the watch connected at that moment (none connected: nothing is sent); an `after`
  function's are about the watch of the call that set it.
- An event about no watch (a phone event such as HOME_ENTERED or DRIVING_STARTED): its actions go to the watch
  connected at that moment, the same as a timer's.
- Several watches at once (Devices > Advanced): the plugin runs once per watch it is on for (its page has a switch per
  watch; the first watch's is on, a watch added later's off). Each instance is its own: its timers, its `storage`, its
  settings (but those with `shared: true`, for a URL, token or broker), and every action without a watch goes to its
  watch, never to another. A phone event, a calendar reminder and an MQTT message reach every instance (one MQTT
  subscription, shared); an event about a watch only that watch's instance. `history` without `watch` reads the
  instance's watch (outside an instance: the watch the app shows). With one watch at a time: one instance, as above.
  `plugin.watch` is the instance's watch (`null` with one watch at a time). What must happen once, not once per watch
  (a daily reminder on the phone), keeps its mark in `storage.shared`, one store for all instances (${JsLifecycle.SINCE}):
  `if (storage.shared.get("day") === today) return; storage.shared.set("day", today);`. The calls of all instances run
  one after another, never at once.
- Put tokens and passwords in a setting of type `secret` and read them from `settings`; never log them.
- Messages between plugins, a sender and a receiver (each declares its side in `manifest.yaml`):

```js
// sender: permissions.emits: [stress.detected]
on("WATCH_BUTTON_PRESSED", (e) => emit("stress.detected", { level: 3 }));
// receiver: permissions.listens: [stress.detected]
on("plugin:stress.detected", (m) => {
  log("stress level " + m.data.level + " from " + m.from);
});
```

## Rules and limits

- No files; the network only through `fetch`; no `setTimeout`, timers only through `every`, `at` and `after`. Actions and
  requests only inside a handler or timer, never at the top level.
- `watch.setSetting` takes the setting key as a text in quotes (the app reads it from the code for the permission).
- The person can pin the watch face on Today: while pinned, `watch.setSetting` of `watch_face` or `custom_slot` is not done
  (the run says so). Set the face again on a later event rather than once.
- Give every action a short `reason`: the person sees it in Recent.
- Texts through `t()`, numbers, dates and units through `format.*`: never by hand.
- ${JsLimits().callMillis} ms of CPU time in JS per call (the app's side of its calls not counted; ${JsLimits().jsWallMillis / 1000} s of JS by the clock, ${JsLimits().wallMillis / 1000} s in all), ${JsLimits().memoryBytes / 1024 / 1024} MB per plugin, ${UserPluginRunner.MAX_ACTIONS_PER_CALL} actions per call, 10 a minute, 60 an hour. A plugin over its
  time or memory limit is turned off with the reason.

## How a change reaches the app

The app reads the repository's branch (`main` unless the person named another) when it opens and at most every
${JsRuntimePlugin.SYNC_MINUTES} minutes while open: commit and push a change. Every new plugin waits for the person's OK in the app (a
summary, the code diff and the new permissions); an update that asks for no new permission installs by itself, one
that asks for more waits for the OK. The version before stays one tap away (rollback). A plugin with an error is not
taken; the app names the file, line and field. A plugin whose folder is deleted from the repository is removed after
the person's OK and kept 7 days to restore.

## Example

${example()}
""".trimStart()

    fun readme(): String = """
# Pulse Squared plugins

A public GitHub repository of plugins for Pulse Squared. Each folder with a `manifest.yaml` is one plugin.

- Use them: in the app, Plugins > Add plugin, add this repository by its owner/name or link.
- Add or change one: commit its folder to the branch. The app finds it at its next look.
- Remove one: delete its folder. The app asks first and keeps it 7 days, to restore.
- Change one with an AI: give it `AGENTS.md`, `pulsesquared.d.ts` and the plugin's folder.
- Nothing new runs before you say OK in the app: you see what changed and any new permission. The version before
  stays one tap away.

`AGENTS.md`, this file, `pulsesquared.d.ts` and the schemas come from the app.
""".trimStart()
}
