// node --test test/*.test.mjs  (runs github_notifications/index.js in a vm with stubs of the app's plugin API)
// Made-up notifications only: repos acme/widgets and the like, a fake token.
import { test } from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import vm from "node:vm";

const dir = new URL("../github_notifications/", import.meta.url);
const code = fs.readFileSync(new URL("index.js", dir), "utf8");
const MANIFEST = fs.readFileSync(new URL("manifest.yaml", dir), "utf8");

// The strings of one language in manifest.yaml (the "  en:" block, "    key: value" lines).
function strings(tag) {
  const out = {};
  let inside = false;
  for (const line of MANIFEST.split("\n")) {
    if (line === "  " + tag + ":") { inside = true; continue; }
    if (inside && !/^    \S/.test(line)) break;
    if (inside) { const m = /^    ([\w.]+): (.*)$/.exec(line); if (m) out[m[1]] = m[2].replace(/^"(.*)"$/, "$1"); }
  }
  return out;
}
const EN = strings("en");
const NL = strings("nl");
const DEFAULTS = { token: "test-token", participating: true, skip_repos: "" };
const TRIGGER_IDS = ["reviews", "updates", "ci"];
const VALUE_IDS = ["title", "text", "repo", "kind", "subject"];

function plugin(settings = {}, store = {}) {
  const h = { timers: [], handlers: {}, fired: [], logs: [], requests: [], responses: [], store };
  const ctx = {
    settings: { ...DEFAULTS, ...settings },
    storage: { get: (k) => (k in store ? JSON.parse(JSON.stringify(store[k])) : undefined), set: (k, v) => { store[k] = JSON.parse(JSON.stringify(v)); }, remove: (k) => { delete store[k]; }, keys: () => Object.keys(store) },
    t: (k, args) => {
      if (!(k in EN)) throw new Error("missing string " + k);
      return String(EN[k]).replace(/\{(\w+)\}/g, (_, a) => { if (args?.[a] === undefined) throw new Error("missing {" + a + "} for " + k); return String(args[a]); });
    },
    log: (s) => h.logs.push(s),
    // As JsRoutines: a fire of an undeclared trigger or value is refused.
    triggers: {
      fire: (id, f) => {
        if (h.fireThrows) throw new Error(h.fireThrows);
        if (!TRIGGER_IDS.includes(id)) throw new Error("not a trigger: " + id);
        for (const k of Object.keys(f.values || {})) if (!VALUE_IDS.includes(k)) throw new Error("not declared: " + k);
        assert.ok(f.key && f.key.length <= 200, "key of at most 200");
        h.fired.push({ id, ...JSON.parse(JSON.stringify(f)) });
      },
    },
    every: (m, fn) => h.timers.push({ m, fn }),
    on: (k, fn) => { h.handlers[k] = fn; },
    fetch: async (url, init) => {
      h.requests.push({ url, init });
      const r = h.responses.shift();
      if (!r) throw new Error("no response queued");
      return { status: r.status, ok: r.status >= 200 && r.status < 300, headers: r.headers || {}, json: async () => r.body, text: async () => JSON.stringify(r.body) };
    },
    Date: { now: () => h.now },
  };
  h.now = 1_000_000_000_000;
  vm.createContext(ctx);
  vm.runInContext(code, ctx);
  h.poll = async () => { await h.timers[0].fn(); await new Promise((r) => setImmediate(r)); };
  h.reply = (status, body, headers) => h.responses.push({ status, body, headers });
  h.later = (s) => { h.now += s * 1000; };
  return h;
}

function n(id, updated, extra = {}) {
  return { id: String(id), reason: "mention", updated_at: updated, subject: { title: "Fix the thing " + id, url: "https://api.github.com/repos/acme/widgets/pulls/" + id, type: "PullRequest" }, repository: { name: "widgets", full_name: "acme/widgets" }, ...extra };
}

test("manifest: interface 0.5.0, three event triggers in messages with values, one suggestion; no watch.notify", () => {
  assert.match(MANIFEST, /^version: 0\.3\.0$/m);
  assert.match(MANIFEST, /^spi: 0\.5\.0$/m);
  assert.doesNotMatch(MANIFEST, /watch\.notify|sources:|kind: message/);
  for (const id of TRIGGER_IDS) {
    assert.match(MANIFEST, new RegExp("- id: " + id + "\\n      group: messages\\n      shape: event\\n      name: t_" + id + "\\n      sentence: t_" + id + "_s\\n      values: \\[" + VALUE_IDS.map((v) => "\\{id: " + v + ", type: text, label: v_" + v + "\\}").join(", ") + "\\]"));
  }
  assert.match(MANIFEST, /suggestions:\n    - id: reviews_on_watch\n      group: messages\n[^]*?trigger: \{key: reviews, args: \{\}\}\n        conditions: \[\{key: "app:sleep\/asleep", not: true\}\]\n        steps: \[\{key: "app:watch\/message", args: \{title: sg_msg_title, text: sg_msg_text\}\}\]/);
  assert.equal(EN.sg_msg_title, "{title}");
  assert.equal(EN.sg_msg_text, "{text}");
  const keys = ["t_reviews", "t_reviews_s", "t_updates", "t_updates_s", "t_ci", "t_ci_s", ...VALUE_IDS.map((v) => "v_" + v), "sg_reviews", "sg_reviews_about", "sg_msg_title", "sg_msg_text"];
  for (const k of keys) assert.ok(EN[k] && NL[k], k);
});

test("texts: en and nl have the same keys and placeholders; no em-dash or words the app avoids", () => {
  assert.deepEqual(Object.keys(EN).filter((k) => !k.startsWith("plugin.")).sort(), Object.keys(NL).filter((k) => !k.startsWith("plugin.")).sort());
  for (const k of Object.keys(EN)) assert.deepEqual((EN[k].match(/\{\w+\}/g) || []).sort(), (NL[k].match(/\{\w+\}/g) || []).sort(), k);
  const dashes = [0x2014, 0x2013].map((c) => String.fromCharCode(c));
  assert.ok(dashes.every((d) => !(MANIFEST + code).includes(d)));
  const desc = /^description: (.*)$/m.exec(MANIFEST)[1];
  for (const [k, v] of [...Object.entries(EN), ...Object.entries(NL), ["description", desc]]) {
    assert.ok(!/\b(providers?|sources?|facts?|automations?|bron|bronnen|feit|feiten)\b/i.test(v.replace(/\{[^}]*\}/g, "")), k + ": " + v);
  }
});

test("registers a 15 minute timer and the connection event", () => {
  const h = plugin();
  assert.equal(h.timers.length, 1);
  assert.equal(h.timers[0].m, 15);
  assert.ok(h.handlers.WATCH_CONNECTION_CHANGED);
});

test("first run records and fires nothing", async () => {
  const h = plugin();
  h.reply(200, [n(1, "2026-12-01T10:00:00Z"), n(2, "2026-12-01T11:00:00Z")], { "last-modified": "Tue, 01 Dec 2026 11:00:00 GMT", "x-poll-interval": "60" });
  await h.poll();
  assert.equal(h.fired.length, 0);
  assert.deepEqual(Object.keys(h.store.seen).sort(), ["1", "2"]);
  assert.equal(h.store.mode, "participating");
  assert.equal(h.requests[0].init.headers["If-Modified-Since"], undefined);
  assert.match(h.requests[0].url, /participating=true/);
  assert.equal(h.requests[0].init.method, undefined); // GET only: nothing is marked read
  assert.deepEqual(h.logs, ["first check: 2 recorded, nothing sent"]);
});

test("values: title is the repo short name with number, text the reason word with subject, repo, kind and subject whole", async () => {
  const h = plugin();
  h.reply(200, []);
  await h.poll();
  h.later(120);
  const long = "Add a very long title that needs to be cut somewhere sensible for the watch";
  h.reply(200, [n(42, "2026-12-01T12:00:00Z", { reason: "review_requested", subject: { title: long, url: "https://api.github.com/repos/acme/a-really-long-repository-name/pulls/42" }, repository: { name: "a-really-long-repository-name", full_name: "acme/a-really-long-repository-name" } })]);
  await h.poll();
  assert.equal(h.fired.length, 1);
  const f = h.fired[0];
  assert.equal(f.id, "reviews");
  assert.ok(f.values.title.endsWith(" #42"), f.values.title);
  assert.ok(f.values.title.length <= 20, f.values.title);
  assert.ok(f.values.text.startsWith("Review: Add a very long"), f.values.text);
  assert.ok(f.values.text.length <= 60, f.values.text);
  assert.equal(f.values.repo, "acme/a-really-long-repository-name");
  assert.equal(f.values.kind, "Review");
  assert.equal(f.values.subject, long);
  assert.equal(f.attrs, undefined);
});

test("no number without an issue or pull url", async () => {
  const h = plugin();
  h.reply(200, []);
  await h.poll();
  h.later(120);
  h.reply(200, [n(7, "2026-12-01T12:00:00Z", { reason: "state_change", subject: { title: "v1.2.0", url: "https://api.github.com/repos/acme/widgets/releases/99" } })]);
  await h.poll();
  assert.equal(h.fired[0].values.title, "widgets");
  assert.equal(h.fired[0].values.text, "State: v1.2.0");
  assert.equal(h.fired[0].values.kind, "State");
});

test("dedupes by thread id and updated_at; a new update of a thread fires again", async () => {
  const h = plugin();
  h.reply(200, [n(1, "2026-12-01T10:00:00Z")]);
  await h.poll();
  h.later(120);
  h.reply(200, [n(1, "2026-12-01T10:00:00Z"), n(2, "2026-12-01T11:00:00Z")]);
  await h.poll();
  assert.equal(h.fired.length, 1);
  assert.equal(h.fired[0].values.title, "widgets #2");
  h.later(120);
  h.reply(200, [n(1, "2026-12-01T10:00:00Z"), n(2, "2026-12-01T11:00:00Z")]);
  await h.poll();
  assert.equal(h.fired.length, 1);
  h.later(120);
  h.reply(200, [n(1, "2026-12-01T13:00:00Z"), n(2, "2026-12-01T11:00:00Z")]);
  await h.poll();
  assert.equal(h.fired.length, 2);
  assert.equal(h.fired[1].values.title, "widgets #1");
});

test("caps at 3 per check, the newest, with a +N more fire", async () => {
  const h = plugin();
  h.reply(200, []);
  await h.poll();
  h.later(120);
  h.reply(200, [1, 2, 3, 4, 5, 6].map((i) => n(i, "2026-12-01T1" + i + ":00:00Z")));
  await h.poll();
  assert.equal(h.fired.length, 4);
  assert.deepEqual(h.fired.slice(0, 3).map((f) => f.values.title), ["widgets #4", "widgets #5", "widgets #6"]);
  assert.deepEqual(h.fired[3].values, { title: "GitHub", text: "+3 more", kind: "GitHub", subject: "+3 more" });
  assert.equal(h.fired[3].key, "more:reviews@6@2026-12-01T16:00:00Z");
  assert.ok(h.logs.includes("checked (timer): 6 unread, 6 updated, 6 to send"));
});

test("304 sends If-Modified-Since, changes nothing and fires nothing", async () => {
  const h = plugin();
  h.reply(200, [n(1, "2026-12-01T10:00:00Z")], { "last-modified": "Tue, 01 Dec 2026 10:00:00 GMT" });
  await h.poll();
  const before = JSON.stringify(h.store.seen);
  h.later(120);
  h.reply(304, null, { "x-poll-interval": "60" });
  await h.poll();
  assert.equal(h.requests[1].init.headers["If-Modified-Since"], "Tue, 01 Dec 2026 10:00:00 GMT");
  assert.equal(h.fired.length, 0);
  assert.equal(JSON.stringify(h.store.seen), before);
  assert.equal(h.logs[h.logs.length - 1], "checked (timer): nothing new");
});

test("respects X-Poll-Interval: no request before it passed", async () => {
  const h = plugin();
  h.reply(200, [], { "x-poll-interval": "300" });
  await h.poll();
  h.later(120);
  await h.handlers.WATCH_CONNECTION_CHANGED({ fields: { connected: true } });
  assert.equal(h.requests.length, 1);
  h.later(200);
  h.reply(304, null);
  await h.handlers.WATCH_CONNECTION_CHANGED({ fields: { connected: true } });
  assert.equal(h.requests.length, 2);
  await new Promise((r) => setImmediate(r));
  assert.equal(h.logs[h.logs.length - 1], "checked (watch connected): nothing new");
});

test("over the rate limit: waits for its reset", async () => {
  const h = plugin();
  const reset = Math.floor(h.now / 1000) + 3600;
  h.reply(403, { message: "rate limited" }, { "x-ratelimit-remaining": "0", "x-ratelimit-reset": String(reset) });
  await h.poll();
  assert.equal(h.store.next, reset * 1000);
  assert.equal(h.logs[0], "check failed: http 403");
});

test("skips listed repos (owner/name or name) and logs a count per trigger, no titles or repos", async () => {
  const h = plugin({ skip_repos: "acme/widgets, Gadgets" });
  h.reply(200, []);
  await h.poll();
  h.later(120);
  h.reply(200, [
    n(1, "2026-12-01T10:00:00Z"),
    n(2, "2026-12-01T10:00:00Z", { repository: { name: "gadgets", full_name: "other/gadgets" } }),
    n(3, "2026-12-01T10:00:00Z", { repository: { name: "tools", full_name: "acme/tools" } }),
    n(4, "2026-12-01T10:00:00Z", { reason: "ci_activity" }),
  ]);
  await h.poll();
  assert.deepEqual(h.fired.map((f) => f.values.title), ["tools #3"]);
  assert.ok(h.logs.includes("reviews: 2 in skipped repos"));
  assert.ok(h.logs.includes("ci: 1 in skipped repos"));
  assert.ok(h.logs.every((l) => !/Fix the thing|widgets|gadgets/.test(l)));
});

test("each reason lands in its trigger", async () => {
  const h = plugin();
  h.reply(200, []);
  await h.poll();
  h.later(120);
  const want = {
    review_requested: "reviews", mention: "reviews", team_mention: "reviews", assign: "reviews",
    comment: "updates", author: "updates", state_change: "updates", subscribed: "updates", security_alert: "updates", manual: "updates",
    ci_activity: "ci",
  };
  let i = 0;
  for (const [reason, trigger] of Object.entries(want)) {
    i++;
    h.later(120);
    h.reply(200, [n(i, "2026-12-01T10:00:00Z", { reason })]);
    await h.poll();
    assert.equal(h.fired.length, i, reason);
    assert.equal(h.fired[i - 1].id, trigger, reason);
  }
});

test("a stable key per thread update; caps and +N more per trigger", async () => {
  const h = plugin();
  h.reply(200, []);
  await h.poll();
  h.later(120);
  h.reply(200, [
    ...[1, 2, 3, 4].map((i) => n(i, "2026-12-01T1" + i + ":00:00Z")),
    ...[5, 6, 7, 8, 9].map((i) => n(i, "2026-12-01T1" + i + ":00:00Z", { reason: "comment" })),
  ]);
  await h.poll();
  const reviews = h.fired.filter((f) => f.id === "reviews");
  const updates = h.fired.filter((f) => f.id === "updates");
  assert.deepEqual(reviews.map((f) => f.values.title), ["widgets #2", "widgets #3", "widgets #4", "GitHub"]);
  assert.equal(reviews[3].values.text, "+1 more");
  assert.deepEqual(updates.map((f) => f.values.title), ["widgets #7", "widgets #8", "widgets #9", "GitHub"]);
  assert.equal(updates[3].values.text, "+2 more");
  assert.equal(reviews[0].key, "2@2026-12-01T12:00:00Z");
  assert.ok(h.fired.every((f) => typeof f.key === "string" && f.key));
  assert.equal(new Set(h.fired.map((f) => f.key)).size, h.fired.length);
});

test("a refused fire is logged and the check goes on", async () => {
  const h = plugin();
  h.reply(200, []);
  await h.poll();
  h.later(120);
  h.fireThrows = "plugin is off";
  h.reply(200, [n(1, "2026-12-01T10:00:00Z"), n(2, "2026-12-01T11:00:00Z", { reason: "comment" })]);
  await h.poll();
  assert.equal(h.logs.filter((l) => l.endsWith("fire refused: plugin is off")).length, 2);
  assert.deepEqual(Object.keys(h.store.seen).sort(), ["1", "2"]);
});

test("no token: no request; the token is never logged", async () => {
  const h = plugin({ token: "" });
  await h.poll();
  assert.equal(h.requests.length, 0);
  assert.deepEqual(h.logs, ["no token set"]);
  const h2 = plugin({ token: "fake-token-123" });
  h2.reply(401, { message: "Bad credentials" });
  await h2.poll();
  assert.ok(h2.logs.every((l) => !l.includes("fake-token-123")));
  assert.equal(h2.logs[0], "check failed: http 401 (token refused)");
  assert.equal(h2.requests[0].init.headers.Authorization, "Bearer fake-token-123");
});

test("switching participating records again without firing", async () => {
  const store = {};
  const h = plugin({}, store);
  h.reply(200, [n(1, "2026-12-01T10:00:00Z")]);
  await h.poll();
  const h2 = plugin({ participating: false }, store);
  h2.now = h.now + 120_000;
  h2.reply(200, [n(1, "2026-12-01T10:00:00Z"), n(9, "2026-12-01T11:00:00Z")]);
  await h2.poll();
  assert.equal(h2.fired.length, 0);
  assert.doesNotMatch(h2.requests[0].url, /participating/);
  assert.equal(store.mode, "all");
});
