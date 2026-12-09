// Each watch's values to a TRMNL private plugin (webhook strategy), the same request bodies as the Kotlin TRMNL plugin
// (plugins/trmnl/README.md, "Payload"). Only changed watches are sent, at most once per interval, with a backoff per
// kind of failure. The URLs are secrets: never logged.

const BUDGET = 3000;
const ENVELOPE = utf8('{"merge_variables":{"w":{}},"merge_strategy":"deep_merge"}') + 16;
const CURVE_STEPS = [15, 30, 60];
const NAME_MAX = 40;
const FACE_MAX = 24;
const TIDE_MAX = 600;
const MIN = 60000;
const HOUR = 3600000;
const KINDS = {
  RATE_LIMITED: { base: 15 * MIN, cap: 2 * HOUR, words: 'rate limited' },
  REFUSED: { base: HOUR, cap: 24 * HOUR, words: 'refused' },
  UNAVAILABLE: { base: 2 * MIN, cap: HOUR, words: 'not reachable' },
};
const HOSTS = ['trmnl.com', 'usetrmnl.com'];
// Changes that come close together go out in one request: the check runs this long after the first.
const COALESCE = 60000;
// The longest after() allows; a later try is left to the 15 minute timer.
const AFTER_MAX = 900000;
// Keys of the plugin before 0.2.0 (one URL), dropped once.
const OLD_KEYS = ['url', 'last', 'until', 'fails', 'kind', 'fp'];

// In memory, as the Kotlin plugin keeps them: the watches due at the next check, and its scheduled wake-up.
const dirty = new Set();
let allDirty = false;
let busySince = 0;
let wakeAt = 0;
let wakeGen = 0;

function utf8(s) {
  let n = 0;
  for (let i = 0; i < s.length; i++) {
    const c = s.charCodeAt(i);
    if (c < 0x80) n += 1;
    else if (c < 0x800) n += 2;
    else if (c >= 0xd800 && c <= 0xdbff) { n += 4; i++; } else n += 3;
  }
  return n;
}

function hash(s) {
  let a = 0x811c9dc5, b = 0x01000193;
  for (let i = 0; i < s.length; i++) {
    const c = s.charCodeAt(i);
    a = Math.imul(a ^ c, 16777619) >>> 0;
    b = Math.imul(b + c, 2654435761) >>> 0;
  }
  return a.toString(16) + '.' + b.toString(16);
}

function validUrl(u) {
  if (!u.startsWith('https://') || u.length < 12 || u.length > 300 || /\s/.test(u) || u.indexOf('/', 8) === 8) return false;
  const host = u.slice(8).split(/[/?#]/)[0];
  return HOSTS.includes(host);
}

function int(x) {
  if (typeof x === 'number') return Number.isNaN(x) ? null : Math.round(x);
  if (typeof x === 'string') {
    const s = x.trim();
    return /^[+-]?(\d+\.?\d*|\.\d+)([eE][+-]?\d+)?$/.test(s) ? Math.round(Number(s)) : null;
  }
  return null;
}

const minutes = (x) => { const n = int(x); return n === null ? null : Math.trunc(n / 60); };
const div60 = (n) => (n === undefined || n === null ? null : Math.trunc(n / 60));
const pad = (n) => String(n).padStart(2, '0');
const dateOf = (d) => d.getFullYear() + '-' + pad(d.getMonth() + 1) + '-' + pad(d.getDate());

/** "2026-11-22T19:36:00+01:00" (or without offset: local time) to epoch seconds. */
function epochSec(x) {
  if (typeof x === 'number') return Math.trunc(x);
  if (typeof x !== 'string') return null;
  const m = /^(\d{4})-(\d\d)-(\d\d)T(\d\d):(\d\d)(?::(\d\d)(?:\.\d+)?)?(Z|[+-]\d\d:\d\d)?$/.exec(x.trim());
  if (!m) return null;
  const [y, mo, d, h, mi, s] = [1, 2, 3, 4, 5, 6].map((i) => Number(m[i] || 0));
  if (m[7] === undefined) return Math.floor(new Date(y, mo - 1, d, h, mi, s).getTime() / 1000);
  const off = m[7] === 'Z' ? 0 : (m[7][0] === '-' ? -1 : 1) * (Number(m[7].slice(1, 3)) * 60 + Number(m[7].slice(4, 6)));
  return Math.floor(Date.UTC(y, mo - 1, d, h, mi, s) / 1000) - off * 60;
}

/** Mean bpm per `step` minutes from 00:00, trailing empty entries cut. */
function curve(hr, step) {
  const n = 1440 / step;
  const sum = new Array(n).fill(0), count = new Array(n).fill(0);
  for (const s of hr) {
    const idx = Math.floor((Number(s.time.slice(11, 13)) * 60 + Number(s.time.slice(14, 16))) / step);
    if (idx >= 0 && idx < n) { sum[idx] += s.bpm; count[idx]++; }
  }
  const out = sum.map((v, i) => (count[i] === 0 ? null : Math.round(v / count[i])));
  while (out.length && out[out.length - 1] === null) out.pop();
  return out;
}

function stepsByHour(i) {
  const today = i.hours.filter((h) => h.start.slice(0, 10) === i.today);
  if (today.length) {
    const slots = new Array(24).fill(null);
    for (const h of today) {
      if (h.steps === undefined || h.steps === null) continue;
      const hr = Number(h.start.slice(11, 13));
      slots[hr] = (slots[hr] ?? 0) + h.steps;
    }
    return slots;
  }
  let list = i.values['health.steps_by_hour'];
  if (typeof list === 'string') { try { list = JSON.parse(list); } catch (e) { list = null; } }
  if (!Array.isArray(list)) return null;
  return list.map(int).concat(new Array(24).fill(null)).slice(0, 24);
}

function tide(v) {
  const t = {};
  let any = false;
  for (const k of Object.keys(v)) {
    if (!k.startsWith('tide.')) continue;
    const x = v[k];
    const ok = typeof x === 'number' || typeof x === 'boolean' || (typeof x === 'string' && x.length <= 32) ||
      (Array.isArray(x) && x.every((e) => e === null || typeof e === 'number'));
    if (ok) { t[k.slice(5)] = x; any = true; }
  }
  return any && utf8(JSON.stringify(t)) <= TIDE_MAX ? t : null;
}

function body(i, sentAt, step, hours, withTide) {
  const v = i.values, day = i.day, out = {};
  const put = (k, x) => { if (x !== null && x !== undefined) out[k] = x; };
  const name = i.name ?? v['watch.name'];
  put('n', typeof name === 'string' ? name.slice(0, NAME_MAX) : null);
  put('t', sentAt);
  put('c', i.connected ?? (typeof v['watch.connected'] === 'boolean' ? v['watch.connected'] : null));
  put('b', int(v['watch.battery']));
  put('bl', int(v['watch.battery_level']));
  put('tc', int(v['watch.temperature']));
  put('ls', epochSec(v['app.last_sync']));
  put('f', typeof v['watch.face'] === 'string' ? v['watch.face'].slice(0, FACE_MAX) : int(v['watch.face_index']));
  const sh = hours ? stepsByHour(i) : null;
  const shSum = sh ? sh.filter((x) => x !== null) : [];
  put('st', int(v['health.steps_today']) ?? day?.steps ?? (shSum.length ? shSum.reduce((a, b) => a + b, 0) : null));
  put('sg', int(v['health.step_goal']) ?? int(v['watch.step_goal']));
  put('sh', sh);
  put('kc', int(v['health.kcal_today']) ?? day?.kcal);
  put('am', int(v['health.active_minutes']) ?? day?.activeMin);
  put('wm', minutes(v['health.walk_seconds']) ?? div60(day?.walkSec));
  put('rm', minutes(v['health.run_seconds']) ?? div60(day?.runSec));
  const hr = i.hr, last = hr[hr.length - 1];
  put('hn', last?.bpm);
  put('ht', last ? last.time.slice(11, 16) : null);
  put('hl', hr.length ? Math.min(...hr.map((s) => s.bpm)) : int(v['health.hr_min']) ?? day?.hrMin);
  put('hx', hr.length ? Math.max(...hr.map((s) => s.bpm)) : int(v['health.hr_max']) ?? day?.hrMax);
  put('hrr', int(v['health.hr_rest']) ?? day?.hrRest);
  if (step > 0 && hr.length) { put('hc', curve(hr, step)); put('hm', step); }
  put('ra', typeof v['health.recorded_at'] === 'string' ? v['health.recorded_at'] : null);
  if (withTide) put('td', tide(v));
  return out;
}

/** Short id of a watch: the last 6 letters or digits of its key. */
function shortId(id) {
  return (id.replace(/[^A-Za-z0-9]/g, '').toLowerCase().slice(-6)) || 'watch';
}

/** The payload that fits `budget`: a coarser curve first, then no curve, no hourly steps, no tide. */
function build(i, sentAt, budget) {
  const key = shortId(i.id);
  const tries = CURVE_STEPS.concat([0]).map((s) => [s, true, true]).concat([[0, false, true], [0, false, false]]);
  let p = null;
  for (const [step, hours, withTide] of tries) {
    const b = body(i, sentAt, step, hours, withTide);
    const json = JSON.stringify(b);
    p = { key, body: b, json };
    if (utf8(JSON.stringify(key)) + 1 + utf8(json) <= budget) return p;
  }
  return p;
}

function fingerprint(b) {
  const copy = Object.assign({}, b);
  delete copy.t;
  return hash(JSON.stringify(copy));
}

/** Hand-built so the watches keep their order (a key of digits would move first in a JS object). */
function request(payloads) {
  return '{"merge_variables":{"w":{' + payloads.map((p) => JSON.stringify(p.key) + ':' + p.json).join(',') + '}},"merge_strategy":"deep_merge"}';
}

async function records(kind, watch, today) {
  try {
    return await history(kind, { from: today, to: today, watch });
  } catch (e) {
    // Over the request limits: try again later. Any other failure leaves that part out, the rest still goes.
    if (/rate limit|waiting/.test(String(e && e.message))) throw e;
    return [];
  }
}

async function read(w, today) {
  const values = w.values || {};
  const i = { id: w.id, name: w.name, connected: w.connected, values, today, day: null };
  i.hours = await records('hours', w.id, today);
  i.hr = (await records('heart_rate', w.id, today))
    .filter((s) => typeof s.time === 'string' && s.time.slice(0, 10) === today && s.bpm > 0)
    .sort((a, b) => (a.time < b.time ? -1 : a.time > b.time ? 1 : 0));
  // The day record is only a fallback: read it when a value it stands in for is missing.
  const missing = ['health.steps_today', 'health.kcal_today', 'health.active_minutes', 'health.walk_seconds',
    'health.run_seconds', 'health.hr_rest'].some((k) => int(values[k]) === null) ||
    (!i.hr.length && (int(values['health.hr_min']) === null || int(values['health.hr_max']) === null));
  if (missing) i.day = (await records('days', w.id, today)).filter((d) => d.date === today).pop() || null;
  return i;
}

const num = (x) => (typeof x === 'number' ? x : 0);

/** Interval and backoff of one URL (by its id), kept in storage. */
function gate(id) {
  const g = storage.get('g.' + id);
  return g && typeof g === 'object' ? g : {};
}

function nextAllowed(g, interval) {
  const last = num(g.last);
  return Math.max(last > 0 ? last + interval : 0, num(g.until));
}

/** Records a failure; true when its kind differs from the one before (log it). */
function failed(id, g, now, kind, retryAfter, reached) {
  const fails = num(g.fails) + 1;
  const first = g.kind !== kind;
  const k = KINDS[kind];
  const n = Math.min(Math.max(fails - 1, 0), 20);
  const d = Math.min(k.cap, k.base * Math.pow(2, n));
  const server = retryAfter > 0 ? Math.min(retryAfter, 86400) * 1000 : 0;
  if (reached) g.last = now;
  g.fails = fails;
  g.kind = kind;
  g.until = now + Math.max(d, server);
  storage.set('g.' + id, g);
  return first;
}

/** The "message" field of TRMNL's error JSON, else nothing (an error page is not worth a log line). */
function message(text) {
  const m = /"message"\s*:\s*"([^"]{1,160})"/.exec(String(text).slice(0, 300));
  return m ? m[1] : null;
}

/** Each watch's URL by the mode: one for all (each watch under its own key) or one per watch. */
function urls(watches) {
  const perWatch = settings.mode === 'per_watch';
  const own = settings.watch_url && typeof settings.watch_url === 'object' ? settings.watch_url : {};
  const shared = String(settings.url || '').trim();
  return watches.map((w) => [w, perWatch ? String(own[w.id] ?? '').trim() : shared]);
}

/** Drops the keys of URLs no longer set (and of the plugin before 0.2.0); a settings change marks every watch due. */
function tidy(routes) {
  const ids = new Set(routes.filter((r) => r[1]).map((r) => hash(r[1])));
  const cfg = hash(JSON.stringify(routes.map((r) => [r[0].id, r[1]])));
  if (storage.get('cfg') !== cfg) { storage.set('cfg', cfg); allDirty = true; }
  for (const k of storage.keys()) {
    const m = /^(g|fp)\.(.+)$/.exec(k);
    if (OLD_KEYS.includes(k) || (m && !ids.has(m[2]))) storage.remove(k);
  }
}

/** Sends what is due. Returns the time (epoch ms) to check again, null when nothing waits. */
async function flush() {
  const watches = context().watches;
  const routes = urls(watches);
  tidy(routes);
  if (allDirty) { for (const w of watches) dirty.add(w.id); allDirty = false; }
  const waiting = new Set(dirty);
  const groups = new Map();
  const bad = [];
  for (const [w, url] of routes) {
    if (!url) continue;
    if (!validUrl(url)) { bad.push([w, url]); continue; }
    if (!groups.has(url)) groups.set(url, []);
    groups.get(url).push(w);
  }
  logBad(bad, settings.mode === 'per_watch');
  const routed = new Set([].concat(...groups.values()).map((w) => w.id));
  for (const id of [...dirty]) if (!routed.has(id)) dirty.delete(id);

  let next = null;
  for (const [url, ws] of groups) {
    const due = ws.filter((w) => waiting.has(w.id));
    if (!due.length) continue;
    const at = await sendOne(url, ws.length, due);
    if (at !== null) next = next === null ? at : Math.min(next, at);
  }
  if (dirty.size && next === null) next = Date.now() + COALESCE;
  storage.set('checked', Date.now());
  return next;
}

/** A line once for each URL that cannot be used (not https, or not on TRMNL's hosts); the URL itself never. */
function logBad(bad, perWatch) {
  const before = storage.get('bad');
  const seen = Array.isArray(before) ? before : [];
  const now = bad.map((b) => hash(b[1]));
  for (let i = 0; i < bad.length; i++) {
    if (seen.includes(now[i]) || now.indexOf(now[i]) < i) continue;
    const whose = perWatch ? ' of ' + (bad[i][0].name || shortId(bad[i][0].id)) : '';
    log('TRMNL: the webhook URL' + whose + ' is not an https URL on ' + HOSTS.join(' or '));
  }
  if (now.length) storage.set('bad', now); else storage.remove('bad');
}

/** Null when done (sent or nothing to send), else when to try again. */
async function sendOne(url, watchesOnUrl, due) {
  const id = hash(url);
  const g = gate(id);
  const now = Date.now();
  const interval = Math.min(Math.max(Number(settings.interval_min) || 10, 6), 240) * MIN;
  const allowed = nextAllowed(g, interval);
  if (now < allowed) return allowed;

  const today = dateOf(new Date(now));
  const budget = Math.floor((BUDGET - ENVELOPE) / Math.max(watchesOnUrl, 1));
  const before = storage.get('fp.' + id);
  const fp = before && typeof before === 'object' ? before : {};
  const changed = [];
  for (const w of due) {
    const p = build(await read(w, today), Math.floor(now / 1000), budget);
    const f = fingerprint(p.body);
    if (fp[w.id] !== f) changed.push([w.id, p, f]);
  }
  if (!changed.length) { for (const w of due) dirty.delete(w.id); return null; }
  let status = -1, retryAfter = null, why = null;
  try {
    const r = await fetch(url, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: request(changed.map((c) => c[1])) });
    status = r.status;
    retryAfter = int(r.headers['retry-after']);
    if (!r.ok) { try { why = message(await r.text()); } catch (e) { why = null; } }
  } catch (e) {
    // Refused by the app (a limit): no request went out, try later. Offline or no answer: a failure.
    if (!/^fetch: (offline|no answer)/.test(String(e && e.message))) throw e;
  }
  if (status >= 200 && status <= 299) {
    const fails = num(g.fails);
    storage.set('g.' + id, { last: now });
    if (fails > 0) log('TRMNL: sending again after ' + fails + ' failed requests');
    // Kept for a watch that is gone too, as Kotlin's store per watch: back, unchanged, it is not sent again.
    for (const [wid, , f] of changed) fp[wid] = f;
    storage.set('fp.' + id, fp);
    for (const w of due) dirty.delete(w.id);
    return null;
  }
  const kind = status === 429 ? 'RATE_LIMITED' : status >= 400 && status <= 499 ? 'REFUSED' : 'UNAVAILABLE';
  const until = () => nextAllowed(g, interval);
  if (failed(id, g, now, kind, retryAfter, status > 0)) {
    const code = status > 0 ? 'HTTP ' + status : 'no answer';
    log('TRMNL: ' + KINDS[kind].words + ' (' + code + (why ? ': ' + why : '') + '), next try in ' + Math.floor((until() - now) / MIN) + ' min');
  }
  return until();
}

/** Runs a check now unless one runs; afterwards the next is scheduled (as the Kotlin plugin's runFlush). */
async function check() {
  const now = Date.now();
  if (busySince && now - busySince < 2 * MIN) return;
  busySince = now;
  let next;
  try {
    next = await flush();
  } catch (e) {
    // Over a request limit of the app: try again in 5 minutes.
    log('TRMNL: send failed: ' + String(e && e.message));
    next = Date.now() + 5 * COALESCE;
  } finally {
    busySince = 0;
    wakeAt = 0;
  }
  const again = next !== null ? next : dirty.size || allDirty ? Date.now() + COALESCE : null;
  if (again !== null) schedule(again);
}

/** A check at `at`, unless one comes sooner; past after()'s reach the 15 minute timer takes it. */
function schedule(at, now = Date.now()) {
  if (wakeAt && wakeAt <= at && now < wakeAt + 2 * MIN) return;
  const ms = Math.round(Math.max(at - now, 1000));
  if (ms > AFTER_MAX) return;
  const gen = ++wakeGen;
  try {
    after(ms, () => { if (gen === wakeGen) return check(); });
    wakeAt = now + ms;
  } catch (e) {
    // Four delays waiting already: the next one or the timer checks.
  }
}

// A change marks its watch; the check runs 60 s after the first, so changes close together go out in one request.
for (const kind of ['WATCH_VALUES_CHANGED', 'WATCH_CONNECTION_CHANGED', 'WATCH_SETTING_CHANGED', 'WATCH_HEALTH_READ_DONE']) {
  on(kind, (event) => {
    if (event.watch) dirty.add(event.watch);
    const now = Date.now();
    schedule(now + COALESCE, now);
  });
}
// The background path, also with the app stopped: every watch is checked, only changed payloads go out.
every(15, () => { allDirty = true; return check(); });
