// Calories: eaten against burned. What is eaten is the app's (food.add, history("food")); this plugin keeps only its
// caches in storage: settings, recent foods, your own foods, looked-up products and the product waiting to be added.

const DEFAULTS = { mode: 'fixed', goal: 2000, minus: 500, reminder: false };
const DAY_MS = 24 * 3600 * 1000;
const MAX_RECENT = 12;

function prefs() { return Object.assign({}, DEFAULTS, storage.get('settings') || {}); }
function setSetting(k, v) { const s = prefs(); s[k] = v; storage.set('settings', s); }
function pad(n) { return (n < 10 ? '0' : '') + n; }
function dayOf(ms) { const d = new Date(ms); return d.getFullYear() + '-' + pad(d.getMonth() + 1) + '-' + pad(d.getDate()); }
function midnight(ms) { const d = new Date(ms); d.setHours(0, 0, 0, 0); return d.getTime(); }
function kcal(v) { return format.energy(Math.round(v)); }

// Burned is the watch's energy as it is: that is already the day's total (resting included), nothing is added.
function watchOf() { const ws = context().watches; return ws.find(function (w) { return w.connected; }) || ws[0]; }
function burnedToday() {
  const w = watchOf();
  return (w && w.values['health.kcal_today']) || 0;
}
function goalToday(burnedFullDay) {
  const s = prefs();
  return s.mode === 'minus' ? Math.max(0, Math.round(burnedFullDay - s.minus)) : s.goal;
}

// Recent and own foods: name, kcal per portion, the last portion (amount and unit), how often added.
function recent() { return storage.get('recent') || []; }
function remember(item) {
  const list = recent().filter(function (r) { return r.name !== item.name; });
  const old = recent().find(function (r) { return r.name === item.name; });
  const n = storage.get('next') || 1;
  list.unshift(Object.assign({ id: old ? old.id : 'r' + n, count: (old ? old.count : 0) + 1 }, item));
  if (!old) storage.set('next', n + 1);
  storage.set('recent', list.slice(0, MAX_RECENT));
}

async function eat(item) {
  const id = await food.add({ time: Date.now(), kcal: Math.round(item.kcal), name: item.name, amount: item.amount, unit: item.unit });
  if (item.name) remember({ name: item.name, kcal: item.kcal, amount: item.amount, unit: item.unit, own: item.own });
  log('added ' + id);
}

async function render() {
  const now = Date.now();
  const from = dayOf(now - 29 * DAY_MS);
  // No watch known yet (none paired): the chart has only what was eaten.
  let days = [];
  try { days = await history('days', { from: from, to: dayOf(now) }); } catch (e) { log('days: ' + e.message); }
  const entries = await history('food', { from: dayOf(now), to: dayOf(now) });
  const byDate = {};
  days.forEach(function (d) { byDate[d.date] = d; });
  const eaten = [];
  const burned = [];
  for (let i = 29; i >= 0; i--) {
    const t = midnight(now - i * DAY_MS);
    const d = byDate[dayOf(t)];
    eaten.push({ t: t, y: d && d.eatenKcal !== undefined ? d.eatenKcal : (i === 0 ? 0 : null) });
    const b = i === 0 ? burnedToday() : (d && d.kcal !== undefined ? d.kcal : null);
    burned.push({ t: t, y: b === null ? null : Math.round(b) });
  }
  const eatenToday = entries.reduce(function (s, e) { return s + e.kcal; }, 0);
  const burnedNow = burnedToday();
  const goal = goalToday(burnedNow);
  const left = goal - eatenToday;
  const week = eaten.slice(-7).filter(function (p) { return p.y !== null; });
  const avg = week.length ? week.reduce(function (s, p) { return s + p.y; }, 0) / week.length : 0;
  const s = prefs();
  const pending = storage.get('pending');
  const own = recent().filter(function (r) { return r.own; });
  const often = recent().filter(function (r) { return r.count > 1; }).sort(function (a, b) { return b.count - a.count; }).slice(0, 5);
  const row = function (r) {
    return { id: r.id, title: r.name, sub: t('entry_line', { amount: r.amount ? r.amount + ' ' + (r.unit || '') : '1', kcal: kcal(r.kcal) }), trailing: kcal(r.kcal),
      actions: [{ id: 'forget', label: t('forget') }] };
  };

  const blocks = [
    { type: 'value', label: left >= 0 ? t('left') : t('over'), value: format.number(Math.abs(Math.round(left))), unit: locale.units.energy,
      sub: t('eaten_burned', { eaten: kcal(eatenToday), burned: kcal(burnedNow) }), tone: left >= 0 ? 'normal' : 'warn' },
    { type: 'meter', label: t('eaten_of', { goal: kcal(goal) }), value: Math.round(Math.min(eatenToday, goal * 2)), max: Math.max(1, goal) },
    { type: 'chart', label: t('chart'), kind: 'bar', yUnit: locale.units.energy,
      series: [{ label: t('eaten'), points: eaten }, { label: t('burned'), points: burned }],
      goal: { y: goal, label: t('goal') }, ranges: ['week', 'month'], range: 'week' },
    { type: 'note', text: t('week_avg', { kcal: kcal(avg) }) },
    { type: 'input', id: 'quick', label: t('quick'), kind: 'number', unit: locale.units.energy, min: 1, max: 5000, step: 1, button: t('add') },
    { type: 'scan', id: 'barcode', label: t('scan'), formats: ['ean13', 'ean8', 'upca', 'upce', 'qr'] },
  ];
  if (pending) {
    blocks.push({ type: 'text', text: t('product', { name: pending.name, kcal: kcal(pending.kcal100) }) });
    const options = [{ id: 'g100', label: t('per_100') }];
    if (pending.serving) options.unshift({ id: 'portion', label: t('portion', { grams: pending.serving }) });
    blocks.push({ type: 'choice', id: 'portion', label: t('add'), options: options });
    blocks.push({ type: 'input', id: 'grams', label: t('grams'), kind: 'number', unit: 'g', min: 1, max: 2000, step: 1, button: t('add') });
  }
  if (entries.length) blocks.push({ type: 'list', id: 'today', label: t('today'), items: entries.slice(-10).reverse().map(function (e) {
    return { id: e.id, title: e.name || kcal(e.kcal), sub: format.time(e.time), trailing: kcal(e.kcal), actions: [{ id: 'remove', label: t('remove') }] };
  }) });
  if (often.length) blocks.push({ type: 'list', id: 'often', label: t('frequent'), items: often.map(row) });
  const rec = recent().filter(function (r) { return !r.own; }).slice(0, 6);
  if (rec.length) blocks.push({ type: 'list', id: 'recent', label: t('recent'), items: rec.map(row) });
  if (own.length) blocks.push({ type: 'list', id: 'own', label: t('save_own'), items: own.map(row) });
  blocks.push(
    { type: 'input', id: 'own_name', label: t('own_name'), kind: 'text', value: storage.get('own_name') || '', button: t('save_own') },
    { type: 'input', id: 'own_kcal', label: t('own_kcal'), kind: 'number', unit: locale.units.energy, min: 1, max: 5000, step: 1, button: t('save_own') },
    { type: 'choice', id: 'mode', label: t('goal_mode'), options: [{ id: 'fixed', label: t('goal_fixed') }, { id: 'minus', label: t('goal_minus') }], value: s.mode },
    s.mode === 'minus'
      ? { type: 'input', id: 'minus', label: t('minus_kcal'), kind: 'number', unit: locale.units.energy, value: s.minus, min: 0, max: 2000, step: 50 }
      : { type: 'input', id: 'goal', label: t('goal_kcal'), kind: 'number', unit: locale.units.energy, value: s.goal, min: 800, max: 6000, step: 50 },
    { type: 'toggle', id: 'reminder', label: t('reminder'), value: !!s.reminder },
  );
  ui.show(blocks, { today: true });
}

// A product of Open Food Facts by its barcode: kcal per 100 g and the serving size, cached in storage.
async function lookup(code) {
  const cached = storage.get('off:' + code);
  if (cached) return cached;
  const res = await fetch('https://world.openfoodfacts.org/api/v2/product/' + code + '.json?fields=product_name,nutriments,serving_quantity',
    { headers: { 'User-Agent': 'PulseSquared-calories/0.1.0 (example plugin)' } });
  if (!res.ok) return null;
  const body = await res.json();
  const p = body && body.status === 1 ? body.product : null;
  const k = p && p.nutriments && p.nutriments['energy-kcal_100g'];
  if (!p || typeof k !== 'number') return null;
  const product = { code: code, name: p.product_name || code, kcal100: k, serving: typeof p.serving_quantity === 'number' ? p.serving_quantity : null };
  storage.set('off:' + code, product);
  return product;
}

on('ui:scan', async function (e) {
  const v = String(e.value).trim();
  // A QR code with an energy ("250", "kcal:250") adds it; one with an Open Food Facts link looks the product up.
  const plain = /^(?:kcal[:=]\s*)?(\d{1,4})$/i.exec(v);
  if (e.format === 'qr' && plain) { await eat({ kcal: Number(plain[1]) }); return render(); }
  const link = /openfoodfacts\.org\/product\/(\d{8,14})/.exec(v);
  const code = link ? link[1] : (/^\d{8,14}$/.test(v) ? v : null);
  if (!code) return render();
  let product = null;
  try { product = await lookup(code); } catch (err) { storage.set('pending', null); log('lookup failed'); }
  if (!product) { storage.remove('pending'); return render(); }
  storage.set('pending', product);
  return render();
});

on('ui:choice', async function (e) {
  if (e.id === 'portion') {
    const p = storage.get('pending');
    if (p) {
      const grams = e.value === 'portion' && p.serving ? p.serving : 100;
      await eat({ name: p.name, kcal: p.kcal100 * grams / 100, amount: grams, unit: 'g' });
      storage.remove('pending');
    }
  } else if (e.id === 'mode') setSetting('mode', e.value);
  return render();
});

on('ui:input', async function (e) {
  if (e.id === 'quick') await eat({ kcal: e.value });
  else if (e.id === 'grams') {
    const p = storage.get('pending');
    if (p) { await eat({ name: p.name, kcal: p.kcal100 * e.value / 100, amount: e.value, unit: 'g' }); storage.remove('pending'); }
  } else if (e.id === 'goal' || e.id === 'minus') setSetting(e.id, e.value);
  else if (e.id === 'own_name') storage.set('own_name', e.value);
  else if (e.id === 'own_kcal') {
    const name = storage.get('own_name');
    if (name) { remember({ name: name, kcal: e.value, own: true }); storage.remove('own_name'); }
  }
  return render();
});

on('ui:toggle', function (e) { if (e.id === 'reminder') setSetting('reminder', e.value); return render(); });

on('ui:item', async function (e) {
  if (e.list === 'today') { if (e.action === 'remove') await food.remove(e.id); }
  else {
    const r = recent().find(function (x) { return x.id === e.id; });
    if (r && e.action === 'forget') storage.set('recent', recent().filter(function (x) { return x.id !== e.id; }));
    else if (r) await eat({ name: r.name, kcal: r.kcal, amount: r.amount, unit: r.unit, own: r.own });
  }
  return render();
});

on('WATCH_VALUES_CHANGED', function () { return render(); });

every(30, function () { return render(); });

at('20:00', async function () {
  if (!prefs().reminder) return;
  const today = await history('food', { from: dayOf(Date.now()), to: dayOf(Date.now()) });
  if (!today.length) phone.notify(t('reminder_title'), t('reminder_text'));
});
