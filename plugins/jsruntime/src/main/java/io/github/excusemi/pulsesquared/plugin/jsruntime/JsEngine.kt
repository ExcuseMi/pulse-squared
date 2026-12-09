package io.github.excusemi.pulsesquared.plugin.jsruntime

import com.dokar.quickjs.ModuleContent
import com.dokar.quickjs.QuickJs
import com.dokar.quickjs.moduleLoader
import com.dokar.quickjs.QuickJsInterruptedException
import com.dokar.quickjs.binding.function
import com.dokar.quickjs.evaluate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The limits of one JS plugin's context: each call (loading the code, one event) and the memory of the whole context.
 * [callMillis] counts the JS engine's own time only: the app's side of host calls (conditions, actions, logs) is not the
 * plugin's. [wallMillis] caps the whole call, host calls included.
 */
data class JsLimits(
    val callMillis: Long = 200,
    val memoryBytes: Long = 8L * 1024 * 1024,
    val stackBytes: Long = 256L * 1024,
    val wallMillis: Long = 5_000,
)

/** What a JS plugin's code reaches of the host: nothing else (no files; the network only through [request]). */
interface JsBridge {
    /** `on(kind, handler)` was called. */
    fun listen(kind: String)

    /** An action (`watch.notify`, `watch.setSetting`, `phone.notify`) with its arguments as JSON; throws [JsRefused] to refuse it. */
    fun act(name: String, argsJson: String)

    /** `log(text)`. */
    fun log(text: String)

    /** `t(key, args, count)`: the plugin's text in the app's language ([JsTexts.t]). */
    fun text(key: String, argsJson: String, count: Double?): String = key

    /** `format.<name>(...)` ([JsTexts.format]). */
    fun format(name: String, argsJson: String): String = ""

    /** The `locale` object as JSON ([JsTexts.localeJson]). */
    fun locale(): String = "{}"

    /** The `settings` object as JSON: the plugin's settings and the pack variables it uses ([PluginSettings]). */
    fun settings(): String = "{}"

    /**
     * A request the host answers later (`fetch`): checked now (permission, input, limits; throws [JsRefused]), its
     * ticket returned; the answer enters the context as a call of its own ([JsContext.resume]).
     */
    fun request(name: String, argsJson: String): String = throw JsRefused("$name: not available")

    /** `every(minutes, fn)` / `at("HH:MM", fn)` at the top level: the timer's id, or [JsRefused]. */
    fun timer(kind: String, value: String): String = throw JsRefused("timers: not available")

    /** `after(ms, fn)` inside a handler or timer: the delay's id (its function runs as [JsContext.fire] of it), or [JsRefused]. */
    fun after(ms: String): String = throw JsRefused("after(): not available")

    /** A call answered at once (`storage.*`): its JSON answer, or [JsRefused]. */
    fun service(name: String, argsJson: String): String = throw JsRefused("$name: not available")
}

/** An action refused by the host (not approved, over the rate limit): the JS code sees an Error with [message]. */
class JsRefused(message: String) : RuntimeException(message)

/** Why a call into JS failed. */
enum class JsFailure { TIME_LIMIT, MEMORY_LIMIT, ERROR }

class JsError(val failure: JsFailure, message: String) : Exception(message)

/**
 * One isolated JavaScript context. Behind this interface so the engine can change per platform (QuickJS on Android,
 * JavaScriptCore on iOS later) and the plugins stay the same.
 */
interface JsContext : AutoCloseable {
    /**
     * Runs the plugin's code once (its top level registers its handlers). [modules]: the plugin's `.js` files by path,
     * which [code] (as the file [file]) may import ([JsModules]); code with an import or export runs as an ES module.
     */
    suspend fun load(code: String, file: String, modules: Map<String, String> = emptyMap())

    /** Gives [eventJson] to the handlers of its kind; the number of handlers that ran. */
    suspend fun dispatch(eventJson: String): Int

    /**
     * The answer to request [ticket] ([JsBridge.request]): [payload] is its JSON when [ok], else the reason. The code
     * waiting on it (`await`, `then`) runs in this call, under the same limits. 0 when no request has that ticket.
     */
    suspend fun resume(ticket: String, ok: Boolean, payload: String): Int

    /** Runs timer [id]'s function ([JsBridge.timer]); 0 when it has none. */
    suspend fun fire(id: String): Int

    /** Gives an MQTT message to subscription [id]'s function, or ([id] "connect") runs the onConnect functions; 0 when none. */
    suspend fun mqtt(id: String, topic: String, payload: String): Int = 0

    /** Gives one update of `bluetooth.track` ([JsBluetooth.update]) to its function; 0 when it tracks nothing. */
    suspend fun bluetooth(updateJson: String): Int = 0

    /**
     * Runs the `actions.on` handler of action [id] with [paramsJson] and [ctxJson] ([JsActions]); its result (or its
     * error) comes back through the service `actions.done` with [ticket], now or after the code awaited something. 0
     * when the plugin has no handler for [id].
     */
    suspend fun action(id: String, ticket: String, paramsJson: String, ctxJson: String): Int = 0
}

fun interface JsEngine {
    fun create(limits: JsLimits, bridge: JsBridge): JsContext
}

/**
 * The host side of the JS API: `on`, `watch.*`, `log`, `t`. The bridge functions are taken into a closure and deleted
 * from the global scope (top level function bindings are configurable, an object binding is not), so the plugin's
 * code reaches them only through these functions.
 */
internal val PRELUDE = """
(function () {
  const names = ['listen', 'act', 'log', 't', 'format', 'locale', 'settings', 'request', 'timer', 'service', 'after'];
  const sw = {};
  for (const k of names) { sw[k] = globalThis['__sw_' + k]; delete globalThis['__sw_' + k]; }
  const handlers = {};
  const waiting = {};
  const timers = {};
  const timer = (kind, value, fn) => {
    if (typeof fn !== 'function') throw new TypeError(kind + '(..., fn): a function');
    timers[sw.timer(kind, String(value))] = fn;
  };
  const svc = (name, args) => JSON.parse(sw.service(name, JSON.stringify(args)));
  globalThis.storage = Object.freeze({
    get: function (key) { return svc('storage.get', { key: String(key) }).value; },
    set: function (key, value) {
      const v = JSON.stringify(value);
      if (v === undefined) throw new TypeError('storage.set(key, value): a value JSON can hold');
      svc('storage.set', { key: String(key), value: v });
    },
    remove: function (key) { svc('storage.remove', { key: String(key) }); },
    keys: function () { return svc('storage.keys', {}).keys; },
  });
  globalThis.every = function (minutes, fn) { timer('every', minutes, fn); };
  globalThis.at = function (time, fn) { timer('at', time, fn); };
  globalThis.after = function (ms, fn) {
    if (typeof fn !== 'function') throw new TypeError('after(ms, fn): a delay and a function');
    timers[sw.after(String(ms))] = fn;
  };
  const request = (name, args) => new Promise(function (resolve, reject) { waiting[sw.request(name, JSON.stringify(args))] = { resolve: resolve, reject: reject }; });
  const plain = (o) => { const out = {}; if (o && typeof o === 'object') for (const k of Object.keys(o)) out[k] = String(o[k]); return out; };
  const answer = function (r) {
    return Object.freeze({ status: r.status, ok: r.status >= 200 && r.status < 300, headers: Object.freeze(r.headers),
      text: function () { return Promise.resolve(r.body); }, json: function () { return Promise.resolve().then(function () { return JSON.parse(r.body); }); } });
  };
  const opt2 = (v) => (v === undefined || v === null) ? undefined : String(v);
  globalThis.fetch = function (url, init) {
    const i = init || {};
    return request('fetch', { url: String(url), method: i.method === undefined ? 'GET' : String(i.method), headers: plain(i.headers), body: (i.body === undefined || i.body === null) ? null : String(i.body) })
      .then(answer);
  };
  globalThis.upload = function (url, init) {
    const i = init || {};
    const f = (i.file && typeof i.file === 'object') ? i.file : {};
    return request('upload', { url: String(url), method: i.method === undefined ? 'POST' : String(i.method), headers: plain(i.headers), fields: plain(i.fields),
      file: { field: opt2(f.field), name: opt2(f.name), type: opt2(f.type), base64: opt2(f.base64) } }).then(answer);
  };
  globalThis.workoutFile = function (id, format, options) {
    const o = (options && typeof options === 'object') ? options : {};
    return request('workoutFile', { id: String(id), format: format === undefined ? 'fit' : String(format), watch: opt2(o.watch) })
      .then(function (a) { return Object.freeze(a); });
  };
  const signIn = function (options) {
    const o = (options && typeof options === 'object') ? options : {};
    return request('signIn', { authorizeUrl: opt2(o.authorizeUrl), redirectUri: opt2(o.redirectUri) }).then(function (a) { return Object.freeze(a); });
  };
  Object.defineProperty(signIn, 'redirectUri', { get: function () { return svc('signIn.redirectUri', {}).value; } });
  globalThis.signIn = Object.freeze(signIn);
  const mqttFns = {};
  const connectFns = [];
  globalThis.mqtt = Object.freeze({
    publish: function (topic, payload, options) {
      const p = (typeof payload === 'string') ? payload : JSON.stringify(payload);
      if (p === undefined) throw new TypeError('mqtt.publish(topic, payload): a text or a value JSON can hold');
      return svc('mqtt.publish', { topic: String(topic), payload: p, retain: !!(options && options.retain) }).value;
    },
    subscribe: function (filter, fn) {
      if (typeof fn !== 'function') throw new TypeError('mqtt.subscribe(filter, fn): a filter and a function');
      mqttFns[svc('mqtt.subscribe', { filter: String(filter) }).value] = fn;
    },
    will: function (topic, payload, options) {
      svc('mqtt.will', { topic: String(topic), payload: String(payload), retain: !(options && options.retain === false) });
    },
    onConnect: function (fn) {
      if (typeof fn !== 'function') throw new TypeError('mqtt.onConnect(fn): a function');
      svc('mqtt.onConnect', {});
      connectFns.push(fn);
    },
    get connected() { return svc('mqtt.connected', {}).value; },
    get hasWill() { return svc('mqtt.hasWill', {}).value; },
  });
  Object.defineProperty(globalThis, '__mqtt', { value: function (id, topic, payload) {
    if (id === 'connect') { for (const f of connectFns) f(); return connectFns.length; }
    const f = mqttFns[id];
    if (!f) return 0;
    f(topic, payload);
    return 1;
  } });
  globalThis.emit = function (name, data) {
    const j = data === undefined ? 'null' : JSON.stringify(data);
    if (j === undefined) throw new TypeError('emit(name, data): data JSON can hold');
    svc('emit', { name: String(name), data: j });
  };
  globalThis.ui = Object.freeze({
    show: function (blocks, options) {
      if (!Array.isArray(blocks)) throw new TypeError('ui.show(blocks): a list of blocks');
      const o = (options && typeof options === 'object') ? options : {};
      svc('ui.show', { blocks: JSON.stringify(blocks), today: o.today === undefined ? undefined : !!o.today });
    },
    clear: function () { svc('ui.clear', {}); },
  });
  globalThis.context = function () { return Object.freeze(svc('context', {})); };
  globalThis.history = function (kind, range) {
    const r = range || {};
    const day = (v) => (v === undefined || v === null) ? undefined : String(v);
    return request('history', { kind: String(kind), from: day(r.from), to: day(r.to), watch: day(r.watch) }).then(function (a) { return a.records; });
  };
  const instant = (v) => (v === undefined || v === null) ? undefined : (v instanceof Date ? v.getTime() : v);
  const foodEntry = function (e) {
    if (!e || typeof e !== 'object') throw new TypeError('food: an entry {time, kcal, ...}');
    const o = {};
    Object.keys(e).forEach(function (k) { const v = e[k]; if (v !== undefined) o[k] = (k === 'time') ? instant(v) : v; });
    return o;
  };
  globalThis.food = Object.freeze({
    add: function (entry) { return request('food.add', { entry: foodEntry(entry) }).then(function (a) { return a.id; }); },
    update: function (id, entry) { return request('food.update', { id: String(id), entry: foodEntry(entry) }).then(function () { return undefined; }); },
    remove: function (id) { return request('food.remove', { id: String(id) }).then(function () { return undefined; }); },
  });
  globalThis.calendar = Object.freeze({
    events: function (range) {
      const r = range || {};
      return request('calendar.events', { from: instant(r.from), to: instant(r.to), calendars: Array.isArray(r.calendars) ? r.calendars.map(function (c) { return c && typeof c === 'object' ? String(c.id) : String(c); }) : undefined }).then(function (a) { return a.events; });
    },
    list: function () { return request('calendar.list', {}).then(function (a) { return a.calendars; }); },
  });
  let trackFn = null;
  globalThis.bluetooth = Object.freeze({
    nearby: function (ms) {
      return request('bluetooth.nearby', { ms: (ms === undefined || ms === null) ? null : Number(ms) }).then(function (a) { return a.devices; });
    },
    track: function (id, fn) {
      if (typeof fn !== 'function') throw new TypeError('bluetooth.track(id, fn): an id and a function');
      svc('bluetooth.track', { id: String(id) });
      trackFn = fn;
    },
    untrack: function () { trackFn = null; svc('bluetooth.untrack', {}); },
  });
  Object.defineProperty(globalThis, '__bluetooth', { value: function (json) {
    const f = trackFn;
    if (!f) return 0;
    const u = Object.freeze(JSON.parse(json));
    if (u.ended) trackFn = null;
    f(u);
    return 1;
  } });
  globalThis.button = Object.freeze({
    hold: function (seconds) { svc('button.hold', { seconds: Number(seconds) }); },
    release: function () { svc('button.release', {}); },
  });
  const opt = (o) => (o && typeof o === 'object' && o.reason !== undefined) ? String(o.reason) : undefined;
  globalThis.on = function (kind, handler) {
    if (typeof kind !== 'string' || typeof handler !== 'function') throw new TypeError('on(kind, handler): an event kind and a function');
    (handlers[kind] = handlers[kind] || []).push(handler);
    sw.listen(kind);
  };
  globalThis.watch = Object.freeze({
    notify: function (title, message, options) {
      const o = (options && typeof options === 'object') ? options : {};
      sw.act('watch.notify', JSON.stringify({ title: String(title), message: String(message), reason: opt(options),
        kind: o.kind === undefined ? undefined : String(o.kind), app: o.app === undefined ? undefined : String(o.app),
        source: o.source === undefined ? undefined : String(o.source), key: o.key === undefined ? undefined : String(o.key),
        deadline: (o.deadline === undefined || o.deadline === null) ? undefined : Number(o.deadline instanceof Date ? o.deadline.getTime() : o.deadline) }));
    },
    setSetting: function (id, value, options) { sw.act('watch.setSetting', JSON.stringify({ id: String(id), value: value, reason: opt(options) })); },
    rhythm: function (beats, options) {
      if (!Array.isArray(beats)) throw new TypeError('watch.rhythm(beats): a list of gaps in milliseconds or {gap, buzz}');
      sw.act('watch.rhythm', JSON.stringify({ beats: beats, title: (options && options.title !== undefined) ? String(options.title) : undefined, reason: opt(options),
        source: (options && options.source !== undefined) ? String(options.source) : undefined }));
    },
  });
  globalThis.sources = Object.freeze({
    skipped: function (source, reason) { svc('sources.skipped', { source: String(source), reason: String(reason) }); },
    setup: function (source, watch) {
      const v = svc('sources.setup', { source: String(source), watch: (watch === undefined || watch === null) ? undefined : String(watch) }).value;
      return v === undefined || v === null ? null : Object.freeze(v);
    },
  });
  globalThis.conditions = Object.freeze({
    set: function (id, value, options) {
      const o = (options && typeof options === 'object') ? options : {};
      svc('conditions.set', { id: String(id), value: value === undefined ? null : value,
        validMinutes: (o.validMinutes === undefined || o.validMinutes === null) ? undefined : Number(o.validMinutes) });
    },
  });
  globalThis.content = Object.freeze({
    set: function (slot, value, options) {
      const o = (options && typeof options === 'object') ? options : {};
      svc('content.set', { slot: String(slot), value: (value === undefined || value === null) ? '' : String(value),
        watch: (o.watch === undefined || o.watch === null) ? undefined : String(o.watch) });
    },
  });
  globalThis.triggers = Object.freeze({
    fire: function (id, fields, options) {
      const o = (options && typeof options === 'object') ? options : {};
      svc('triggers.fire', { id: String(id), fields: (fields === undefined || fields === null) ? undefined : fields,
        watch: (o.watch === undefined || o.watch === null) ? undefined : String(o.watch) });
    },
  });
  const actionFns = {};
  globalThis.actions = Object.freeze({
    on: function (id, handler) {
      if (typeof handler !== 'function') throw new TypeError('actions.on(id, handler): an action id and a function');
      svc('actions.on', { id: String(id) });
      actionFns[String(id)] = handler;
    },
  });
  Object.defineProperty(globalThis, '__action', { value: function (id, ticket, params, ctx) {
    const f = actionFns[id];
    if (!f) return 0;
    const done = (ok, v) => svc('actions.done', { ticket: ticket, ok: ok, text: (v === undefined || v === null) ? '' : String(ok ? v : ((v && v.message) || v)) });
    try {
      Promise.resolve(f(Object.freeze(JSON.parse(params)), Object.freeze(JSON.parse(ctx)))).then(function (v) { done(true, v); }, function (e) { done(false, e); });
    } catch (e) { done(false, e); }
    return 1;
  } });
  globalThis.calendars = Object.freeze({
    publish: function (id, name, events) {
      if (!Array.isArray(events)) throw new TypeError('calendars.publish(id, name, events): events is a list');
      const ms = (v) => v instanceof Date ? v.getTime() : v;
      svc('calendars.publish', { id: String(id), name: (name === undefined || name === null) ? undefined : String(name),
        events: events.map(function (e) { return (e && typeof e === 'object') ? Object.assign({}, e, { start: ms(e.start), end: ms(e.end) }) : e; }) });
    },
  });
  globalThis.phone = Object.freeze({
    notify: function (title, message, options) { sw.act('phone.notify', JSON.stringify({ title: String(title), message: String(message), reason: opt(options) })); },
  });
  globalThis.log = function (text) { sw.log(String(text)); };
  globalThis.t = function (key, args, count) {
    return sw.t(String(key), JSON.stringify(args || {}), (count === undefined || count === null) ? null : Number(count));
  };
  Object.defineProperty(globalThis, 'locale', { get: function () { return Object.freeze(JSON.parse(sw.locale())); } });
  Object.defineProperty(globalThis, 'settings', { get: function () { return Object.freeze(JSON.parse(sw.settings())); } });
  const fmt = (name) => function () { return sw.format(name, JSON.stringify(Array.prototype.slice.call(arguments))); };
  globalThis.format = Object.freeze({ number: fmt('number'), date: fmt('date'), time: fmt('time'), distance: fmt('distance'), temperature: fmt('temperature'), energy: fmt('energy') });
  Object.defineProperty(globalThis, '__dispatch', { value: function (json) {
    const e = Object.freeze(JSON.parse(json));
    const list = handlers[e.kind] || [];
    for (const h of list) h(e);
    return list.length;
  } });
  Object.defineProperty(globalThis, '__fire', { value: function (id) {
    const f = timers[id];
    if (!f) return 0;
    // A delay (after) runs once.
    if (id.charAt(0) === 'a') delete timers[id];
    f();
    return 1;
  } });
  Object.defineProperty(globalThis, '__resume', { value: function (ticket, ok, payload) {
    const w = waiting[ticket];
    if (!w) return 0;
    delete waiting[ticket];
    if (ok) w.resolve(JSON.parse(payload)); else w.reject(new Error(payload));
    return 1;
  } });
})();
""".trimIndent()

/** QuickJS through quickjs-kt: one runtime and context per JS plugin, created once and kept warm. */
class QuickJsEngine(private val dispatcher: CoroutineDispatcher = Dispatchers.Default) : JsEngine {
    override fun create(limits: JsLimits, bridge: JsBridge): JsContext {
        val holder = ModuleHolder()
        val loader = moduleLoader {
            normalize { base, name -> holder.normalize(base, name) }
            load { name -> ModuleContent.Source(holder.source(name)) }
        }
        return QuickJsContext(QuickJs.create(dispatcher, loader), limits, bridge, holder)
    }
}

/** The files a context may import, and the import names resolved against them ([JsModules.resolve]). */
private class ModuleHolder {
    @Volatile var files: Map<String, String> = emptyMap()

    fun normalize(base: String, name: String): String = when (val r = JsModules.resolve(base, name, files.keys)) {
        is JsModules.Resolved.File -> r.path
        // Loads as a module that throws: the plugin sees an Error with the reason, nothing outside is read.
        is JsModules.Resolved.Refused -> REFUSED + r.reason
    }

    fun source(name: String): String =
        if (name.startsWith(REFUSED)) "throw new Error(${com.google.gson.Gson().toJson(name.removePrefix(REFUSED))});"
        else files[name] ?: "throw new Error(${com.google.gson.Gson().toJson("import: no such file in the plugin")});"

    companion object {
        const val REFUSED = "refused:"
    }
}

private class QuickJsContext(private val js: QuickJs, private val limits: JsLimits, bridge: JsBridge, private val modules: ModuleHolder) : JsContext {
    init {
        js.memoryLimit = limits.memoryBytes
        js.maxStackSize = limits.stackBytes
        // The engine's own cap is the generous one for the whole call; the JS budget is [watch]'s, host calls left out.
        js.evaluationTimeoutMillis = limits.wallMillis
        host("__sw_listen") { args -> bridge.listen(args.getOrNull(0) as? String ?: ""); null }
        host("__sw_act") { args -> bridge.act(args.getOrNull(0) as? String ?: "", args.getOrNull(1) as? String ?: "{}"); null }
        host("__sw_log") { args -> bridge.log((args.getOrNull(0) as? String ?: "").take(MAX_LOG)); null }
        host("__sw_t") { args -> bridge.text(args.getOrNull(0) as? String ?: "", args.getOrNull(1) as? String ?: "{}", (args.getOrNull(2) as? Number)?.toDouble()) }
        host("__sw_format") { args -> bridge.format(args.getOrNull(0) as? String ?: "", args.getOrNull(1) as? String ?: "[]") }
        host("__sw_locale") { _ -> bridge.locale() }
        host("__sw_settings") { _ -> bridge.settings() }
        host("__sw_request") { args -> bridge.request(args.getOrNull(0) as? String ?: "", args.getOrNull(1) as? String ?: "{}") }
        host("__sw_service") { args -> bridge.service(args.getOrNull(0) as? String ?: "", args.getOrNull(1) as? String ?: "{}") }
        host("__sw_timer") { args -> bridge.timer(args.getOrNull(0) as? String ?: "", args.getOrNull(1) as? String ?: "") }
        host("__sw_after") { args -> bridge.after(args.getOrNull(0) as? String ?: "") }
    }

    // The clock of the current call: when it began, the host time so far, and when the running host call began (0: none).
    private val clock = Any()
    private var callStart = 0L
    private var hostNanos = 0L
    private var hostSince = 0L
    @Volatile private var overBudget = false

    /** A host function whose time is the app's, not the plugin's. */
    private fun <R> host(name: String, body: (Array<Any?>) -> R) {
        js.function(name) { args ->
            synchronized(clock) { hostSince = System.nanoTime() }
            try { body(args) } finally {
                synchronized(clock) { if (hostSince != 0L) hostNanos += System.nanoTime() - hostSince; hostSince = 0L }
            }
        }
    }

    /** Nanoseconds of the current call spent in the JS engine itself, and in host calls. */
    private fun split(): Pair<Long, Long> = synchronized(clock) {
        val now = System.nanoTime()
        val host = hostNanos + if (hostSince != 0L) now - hostSince else 0L
        (now - callStart - host) to host
    }

    /** Interrupts the call once its JS time passes [JsLimits.callMillis]; sleeps while host calls run. */
    private suspend fun watch() {
        val budget = limits.callMillis * 1_000_000
        while (true) {
            val left = budget - split().first
            if (left <= 0) { overBudget = true; runCatching { js.interruptEvaluation() }; return }
            delay((left / 1_000_000).coerceAtLeast(1))
        }
    }

    private var prelude = false

    override suspend fun load(code: String, file: String, modules: Map<String, String>) {
        guarded {
            if (!prelude) { js.evaluate<Any?>(PRELUDE, "prelude.js"); prelude = true }
            this.modules.files = modules
            js.evaluate<Any?>(code, file, JsModules.isModule(code))
        }
    }

    override suspend fun dispatch(eventJson: String): Int = guarded {
        // The event goes in as a JSON string literal: the plugin's code never sees host objects.
        (js.evaluate<Any?>("__dispatch(${com.google.gson.Gson().toJson(eventJson)})", "event.js") as? Number)?.toInt() ?: 0
    }

    override suspend fun resume(ticket: String, ok: Boolean, payload: String): Int = guarded {
        val g = com.google.gson.Gson()
        (js.evaluate<Any?>("__resume(${g.toJson(ticket)}, $ok, ${g.toJson(payload)})", "resume.js") as? Number)?.toInt() ?: 0
    }

    override suspend fun mqtt(id: String, topic: String, payload: String): Int = guarded {
        val g = com.google.gson.Gson()
        (js.evaluate<Any?>("__mqtt(${g.toJson(id)}, ${g.toJson(topic)}, ${g.toJson(payload)})", "mqtt.js") as? Number)?.toInt() ?: 0
    }

    override suspend fun bluetooth(updateJson: String): Int = guarded {
        (js.evaluate<Any?>("__bluetooth(${com.google.gson.Gson().toJson(updateJson)})", "bluetooth.js") as? Number)?.toInt() ?: 0
    }

    override suspend fun action(id: String, ticket: String, paramsJson: String, ctxJson: String): Int = guarded {
        val g = com.google.gson.Gson()
        (js.evaluate<Any?>("__action(${g.toJson(id)}, ${g.toJson(ticket)}, ${g.toJson(paramsJson)}, ${g.toJson(ctxJson)})", "action.js") as? Number)?.toInt() ?: 0
    }

    override suspend fun fire(id: String): Int = guarded {
        (js.evaluate<Any?>("__fire(${com.google.gson.Gson().toJson(id)})", "timer.js") as? Number)?.toInt() ?: 0
    }

    private suspend fun <T> guarded(block: suspend () -> T): T = try {
        synchronized(clock) { callStart = System.nanoTime(); hostNanos = 0L; hostSince = 0L }
        overBudget = false
        coroutineScope {
            val watcher = launch(Dispatchers.Default) { watch() }
            try { block() } finally { watcher.cancel() }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: QuickJsInterruptedException) {
        val (jsNanos, hostNanos) = split()
        val spent = "${jsNanos / 1_000_000} ms in JS, ${hostNanos / 1_000_000} ms in app calls"
        if (overBudget) throw JsError(JsFailure.TIME_LIMIT, "stopped: ran longer than ${limits.callMillis} ms ($spent)")
        throw JsError(JsFailure.TIME_LIMIT, "stopped: the call took longer than ${limits.wallMillis} ms in all ($spent)")
    } catch (e: Throwable) {
        val text = e.message ?: e.javaClass.simpleName
        // QuickJS throws "out of memory", or null when it cannot even make that error.
        if (text.contains("out of memory", ignoreCase = true) || text == "null") throw JsError(JsFailure.MEMORY_LIMIT, "stopped: used more than ${limits.memoryBytes / 1024 / 1024} MB")
        throw JsError(JsFailure.ERROR, text.lines().take(3).joinToString(" ").removePrefix("Error: ").take(300))
    }

    override fun close() = js.close()

    companion object {
        const val MAX_LOG = 500
    }
}
