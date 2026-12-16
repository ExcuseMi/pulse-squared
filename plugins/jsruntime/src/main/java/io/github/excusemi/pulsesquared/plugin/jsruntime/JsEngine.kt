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
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * The limits of one JS plugin's context: each call (loading the code, one event) and the memory of the whole context.
 * [callMillis] counts the CPU time of the thread that runs the JS engine, the app's side of host calls (conditions,
 * actions, logs) left out: a busy or throttled phone that runs the thread less does not use up the plugin's time.
 * [jsWallMillis] caps that same JS time by the clock (a loop the phone barely runs, or a phone whose CPU time cannot be
 * read). [wallMillis] caps the whole call, host calls included.
 */
data class JsLimits(
    val callMillis: Long = 200,
    val memoryBytes: Long = 8L * 1024 * 1024,
    val stackBytes: Long = 256L * 1024,
    val wallMillis: Long = 5_000,
    val jsWallMillis: Long = 1_000,
)

/** The CPU time of one thread of this process, read from /proc (Linux and Android); null where it cannot be read. */
internal object ThreadCpu {
    /** The kernel id of the calling thread, or null. */
    fun currentTid(): Int? =
        runCatching { File("/proc/thread-self").canonicalFile.name.toInt() }.getOrNull()?.takeIf { it > 0 }
            ?: runCatching { android.os.Process.myTid() }.getOrNull()?.takeIf { it > 0 }

    /** Nanoseconds thread [tid] has run on a CPU so far: schedstat to the nanosecond, else stat in clock ticks. */
    fun nanos(tid: Int): Long? {
        runCatching { File("/proc/self/task/$tid/schedstat").readText().trim().substringBefore(' ').toLong() }.getOrNull()?.let { return it }
        return runCatching {
            // After the name in parentheses, field 3 (state) comes first: utime (14) and stime (15) are the 12th and 13th.
            val f = File("/proc/self/task/$tid/stat").readText().substringAfterLast(") ").split(' ')
            (f[11].toLong() + f[12].toLong()) * TICK_NANOS
        }.getOrNull()
    }

    /** One clock tick of /proc (USER_HZ, 100 on Linux and Android). */
    private const val TICK_NANOS = 10_000_000L
}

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
  const store = (p) => Object.freeze({
    get: function (key) { return svc(p + 'get', { key: String(key) }).value; },
    set: function (key, value) {
      const v = JSON.stringify(value);
      if (v === undefined) throw new TypeError('storage.set(key, value): a value JSON can hold');
      svc(p + 'set', { key: String(key), value: v });
    },
    remove: function (key) { svc(p + 'remove', { key: String(key) }); },
    keys: function () { return svc(p + 'keys', {}).keys; },
  });
  globalThis.storage = Object.freeze(Object.assign({}, store('storage.'), { shared: store('storage.shared.') }));
  // Configurable, and a set replaces it: code of before 0.4.28 with its own top level "plugin" keeps working.
  Object.defineProperty(globalThis, 'plugin', { configurable: true,
    get: function () { const p = svc('plugin', {}); if (p.watch) Object.freeze(p.watch); return Object.freeze(p); },
    set: function (v) { Object.defineProperty(globalThis, 'plugin', { value: v, writable: true, configurable: true, enumerable: true }); } });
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
    setSetting: function (id, value, options) { sw.act('watch.setSetting', JSON.stringify({ id: String(id), value: value, reason: opt(options) })); },
  });
  globalThis.content = Object.freeze({
    set: function (slot, value, options) {
      const o = (options && typeof options === 'object') ? options : {};
      svc('content.set', { slot: String(slot), value: (value === undefined || value === null) ? '' : String(value),
        watch: (o.watch === undefined || o.watch === null) ? undefined : String(o.watch) });
    },
  });
  const ms = function (v) { return (v === undefined || v === null) ? undefined : Number(v instanceof Date ? v.getTime() : v); };
  const occ = function (f) {
    const o = (f && typeof f === 'object') ? f : {};
    return { key: o.key === undefined ? undefined : String(o.key), at: ms(o.at), end: ms(o.end), until: ms(o.until),
      attrs: o.attrs, values: o.values, watch: (o.watch === undefined || o.watch === null) ? undefined : String(o.watch) };
  };
  globalThis.moments = Object.freeze({
    publish: function (trigger, list) {
      if (!Array.isArray(list)) throw new TypeError('moments.publish(trigger, list): a list of {key, at}');
      svc('moments.publish', { trigger: String(trigger), list: list.map(occ) });
    },
  });
  globalThis.triggers = Object.freeze({
    fire: function (trigger, f) { svc('triggers.fire', Object.assign(occ(f), { trigger: String(trigger) })); },
    update: function (trigger, f) { svc('triggers.update', Object.assign(occ(f), { trigger: String(trigger) })); },
    end: function (trigger, key) { svc('triggers.end', { trigger: String(trigger), key: String(key) }); },
  });
  globalThis.facts = Object.freeze({
    set: function (id, value, options) {
      const o = (options && typeof options === 'object') ? options : {};
      svc('facts.set', { id: String(id), value: value === undefined ? null : (value instanceof Date ? value.getTime() : value),
        validMinutes: (o.validMinutes === undefined || o.validMinutes === null) ? undefined : Number(o.validMinutes) });
    },
  });
  globalThis.options = Object.freeze({
    set: function (trigger, param, list) {
      if (!Array.isArray(list)) throw new TypeError('options.set(trigger, param, list): a list of {id, label}');
      svc('options.set', { trigger: String(trigger), param: String(param), list: list });
    },
  });
  globalThis.routines = Object.freeze({
    uses: function (trigger) { return Object.freeze((svc('routines.uses', { trigger: String(trigger) }).value || []).map(Object.freeze)); },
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

    /**
     * The context's own thread: every call runs on it from start to end, so its CPU time is the plugin's ([ThreadCpu]).
     * It ends when idle for a while and starts again with the next call.
     */
    private val executor = ThreadPoolExecutor(1, 1, IDLE_SECONDS, TimeUnit.SECONDS, LinkedBlockingQueue()) { r ->
        Thread(r, "js-plugin").apply { isDaemon = true; jsThread = this }
    }.apply { allowCoreThreadTimeOut(true) }
    private val jsDispatcher = executor.asCoroutineDispatcher()
    @Volatile private var jsThread: Thread? = null
    // The kernel id of the thread (0: not known) and the thread it belongs to.
    @Volatile private var tid = 0
    private var tidOf: Thread? = null

    // The clock of the current call: when it began, the host time so far, and when the running host call began (0: none);
    // the same for the thread's CPU time (-1: not read).
    private val clock = Any()
    private var callStart = 0L
    private var hostNanos = 0L
    private var hostSince = 0L
    private var cpuStart = -1L
    private var hostCpu = 0L
    private var hostCpuSince = -1L
    @Volatile private var over: Over? = null

    private enum class Over { CPU, JS_WALL }

    /** The CPU time of the call's thread so far, or null. */
    private fun cpuNow(): Long? = tid.takeIf { it > 0 }?.let { ThreadCpu.nanos(it) }

    /** A host function whose time is the app's, not the plugin's. */
    private fun <R> host(name: String, body: (Array<Any?>) -> R) {
        js.function(name) { args ->
            val cpu0 = cpuNow()
            synchronized(clock) { hostSince = System.nanoTime(); hostCpuSince = cpu0 ?: -1L }
            try { body(args) } finally {
                val cpu1 = cpuNow()
                synchronized(clock) {
                    if (hostSince != 0L) hostNanos += System.nanoTime() - hostSince
                    hostSince = 0L
                    if (hostCpuSince >= 0 && cpu1 != null) hostCpu += cpu1 - hostCpuSince
                    hostCpuSince = -1L
                }
            }
        }
    }

    /** The current call so far: CPU time in the JS engine (null: not readable), its time by the clock, host calls' time. */
    private class Spent(val jsCpu: Long?, val jsWall: Long, val host: Long) {
        override fun toString() =
            (jsCpu?.let { "${it / 1_000_000} ms CPU in JS, " } ?: "") + "${jsWall / 1_000_000} ms in JS by the clock, ${host / 1_000_000} ms in app calls"
    }

    private fun spent(): Spent {
        val cpu = cpuNow()
        return synchronized(clock) {
            val now = System.nanoTime()
            val host = hostNanos + if (hostSince != 0L) now - hostSince else 0L
            // While a host call runs the JS time stands still at its start.
            val upTo = if (hostCpuSince >= 0) hostCpuSince else cpu
            val jsCpu = if (upTo == null || cpuStart < 0) null else (upTo - cpuStart - hostCpu).coerceAtLeast(0)
            Spent(jsCpu, now - callStart - host, host)
        }
    }

    /**
     * Interrupts the call once its JS time passes [JsLimits.callMillis] of CPU or [JsLimits.jsWallMillis] by the clock;
     * sleeps while host calls run. The clock never runs slower than the CPU time, so sleeping what is left of either is safe.
     */
    private suspend fun watch() {
        val cpuBudget = limits.callMillis * 1_000_000
        val wallBudget = limits.jsWallMillis * 1_000_000
        while (true) {
            val s = spent()
            val cpuLeft = s.jsCpu?.let { cpuBudget - it } ?: Long.MAX_VALUE
            val wallLeft = wallBudget - s.jsWall
            val reason = if (cpuLeft <= 0) Over.CPU else if (wallLeft <= 0) Over.JS_WALL else null
            if (reason != null) { over = reason; runCatching { js.interruptEvaluation() }; return }
            delay((minOf(cpuLeft, wallLeft) / 1_000_000).coerceAtLeast(1))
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

    // The arguments go in as JSON string literals (the plugin's code never sees host objects), made before the call so
    // that writing them out is not the plugin's time.
    override suspend fun dispatch(eventJson: String): Int = call("__dispatch(${gson.toJson(eventJson)})", "event.js")

    override suspend fun resume(ticket: String, ok: Boolean, payload: String): Int =
        call("__resume(${gson.toJson(ticket)}, $ok, ${gson.toJson(payload)})", "resume.js")

    override suspend fun mqtt(id: String, topic: String, payload: String): Int =
        call("__mqtt(${gson.toJson(id)}, ${gson.toJson(topic)}, ${gson.toJson(payload)})", "mqtt.js")

    override suspend fun bluetooth(updateJson: String): Int = call("__bluetooth(${gson.toJson(updateJson)})", "bluetooth.js")

    override suspend fun action(id: String, ticket: String, paramsJson: String, ctxJson: String): Int =
        call("__action(${gson.toJson(id)}, ${gson.toJson(ticket)}, ${gson.toJson(paramsJson)}, ${gson.toJson(ctxJson)})", "action.js")

    override suspend fun fire(id: String): Int = call("__fire(${gson.toJson(id)})", "timer.js")

    private suspend fun call(script: String, file: String): Int = guarded { (js.evaluate<Any?>(script, file) as? Number)?.toInt() ?: 0 }

    /** Runs [block] on the context's thread (already there: at once) under the limits. */
    private suspend fun <T> guarded(block: suspend () -> T): T =
        if (Thread.currentThread() === jsThread) limited(block) else withContext(jsDispatcher) { limited(block) }

    private suspend fun <T> limited(block: suspend () -> T): T = try {
        val t = Thread.currentThread()
        if (t !== tidOf) { tid = ThreadCpu.currentTid() ?: 0; tidOf = t }
        val cpu = cpuNow()
        synchronized(clock) { callStart = System.nanoTime(); hostNanos = 0L; hostSince = 0L; cpuStart = cpu ?: -1L; hostCpu = 0L; hostCpuSince = -1L }
        over = null
        coroutineScope {
            val watcher = launch(Dispatchers.Default) { watch() }
            try { block() } finally { watcher.cancel() }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: QuickJsInterruptedException) {
        val s = spent()
        when (over) {
            Over.CPU -> throw JsError(JsFailure.TIME_LIMIT, "stopped: used more than ${limits.callMillis} ms of CPU ($s)")
            Over.JS_WALL -> throw JsError(JsFailure.TIME_LIMIT, "stopped: ran longer than ${limits.jsWallMillis} ms ($s)")
            null -> throw JsError(JsFailure.TIME_LIMIT, "stopped: the call took longer than ${limits.wallMillis} ms in all ($s)")
        }
    } catch (e: Throwable) {
        val text = e.message ?: e.javaClass.simpleName
        // QuickJS throws "out of memory", or null when it cannot even make that error.
        if (text.contains("out of memory", ignoreCase = true) || text == "null") throw JsError(JsFailure.MEMORY_LIMIT, "stopped: used more than ${limits.memoryBytes / 1024 / 1024} MB")
        throw JsError(JsFailure.ERROR, text.lines().take(3).joinToString(" ").removePrefix("Error: ").take(300))
    }

    override fun close() {
        try { js.close() } finally { executor.shutdown() }
    }

    companion object {
        const val MAX_LOG = 500
        /** Seconds the context's thread stays without a call before it ends. */
        const val IDLE_SECONDS = 60L
        private val gson = com.google.gson.Gson()
    }
}
