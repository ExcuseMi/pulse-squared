#!/usr/bin/env python3
"""Converts the TICON-4 CSV (SEANOE, https://doi.org/10.17882/109129, CC BY 4.0) into the app's station asset.

Run in a venv with timezonefinder (pip install timezonefinder):
  python make_stations.py TICON-4.csv ../../gshockapi/api/src/main/java/org/avmedia/gshockapi/io ../../app/src/main/assets/tide/stations.bin.gz

Kept: coastal and river gauges (lakes dropped), one per 1 km (the bundled one, else the best flagged and longest
record), the constituents the watch record knows, amplitude (cm) and Greenwich phase (deg). The eight stations bundled in
TideStations.kt keep 3 decimals, so they read back with the same values (and the same port hash); the rest are rounded
to 0.01 and drop constituents under 0.05 cm to keep the asset small. The eight bundled names are kept; others come from the gauge name. Time zone: the standard UTC offset at the gauge, in quarter hours.

Format (gzip, big-endian, Java DataInput): "TIC4", u8 version 1, u8 n, n x UTF constituent name, u16 count, then per
station: UTF name, i32 lat*1e5, i32 lon*1e5, i8 zone quarter hours, u8 decimals d, u8 k, k x (u8 constituent, u24 amp*10^d, i24 phase*10^d).
"""
import csv, datetime as dt, gzip, io, math, re, struct, sys
from collections import defaultdict
from zoneinfo import ZoneInfo
from timezonefinder import TimezoneFinder

csv_path, io_dir, out_path = sys.argv[1:4]
order_src = open(f"{io_dir}/TideStation.kt").read()
order = re.findall(r'"([^"]+)"', order_src[order_src.index("val ORDER"):order_src.index(")", order_src.index("val ORDER"))])
canon = {n.lower(): n for n in order}
canon["sgm"] = "sigma1"
bundled_src = open(f"{io_dir}/TideStations.kt").read()
bundled = dict(re.findall(r'// (\S+), [^\n]*\n\s*TideStation\("([^"]+)"', bundled_src))

gauges = {}
for r in csv.DictReader(open(csv_path, newline="")):
    g = gauges.setdefault(r["tide_gauge_name"], {"row": r, "c": {}})
    c = canon.get(r["con"].lower())
    if c: g["c"][c] = (float(r["amp"]), float(r["pha"]))

def score(name, g):
    r = g["row"]
    return (name in bundled, r["record_quality"] == "No obvious issues", r["type"] == "Coastal", float(r["years_of_obs"]))

def km(a, b):
    p1, p2 = math.radians(a[0]), math.radians(b[0]); dl = math.radians(b[1] - a[1])
    h = math.sin((p2 - p1) / 2) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(dl / 2) ** 2
    return 2 * 6371 * math.asin(math.sqrt(min(1, h)))

cands = sorted(((n, g) for n, g in gauges.items() if g["row"]["type"] != "Lake" and g["c"].get("M2", (0,))[0] >= 0.05),
               key=lambda x: score(*x), reverse=True)
cell = defaultdict(list)
kept = []
for n, g in cands:
    p = (float(g["row"]["lat"]), float(g["row"]["lon"]))
    key = (round(p[0] * 10), round(p[1] * 10))
    near = [q for i in (-1, 0, 1) for j in (-1, 0, 1) for q in cell[(key[0] + i, key[1] + j)]]
    if any(km(p, q) < 1.0 for q in near): continue
    cell[key].append(p); kept.append((n, g, p))

def nice(gauge):
    base = gauge.split("-")[0]
    base = re.sub(r"_?\d+minute$", "", base)
    if gauge.endswith("-cmems") and base.endswith("tg"): base = base[:-2]
    return " ".join(w[:1].upper() + w[1:] for w in base.replace("_", " ").split()) or gauge

tf = TimezoneFinder()
def zone(p):
    name = tf.timezone_at(lng=p[1], lat=p[0]) or "UTC"
    z = ZoneInfo(name)
    offs = []
    for m in (1, 7):
        t = dt.datetime(2026, m, 15, 12, tzinfo=z)
        offs.append(t.utcoffset() - t.dst())
    return round(min(offs).total_seconds() / 900)

rows = [(bundled.get(n) or nice(n), n, g, p) for n, g, p in kept]
# One name in several countries gets the country; the same name twice in one country a number.
countries = defaultdict(set)
for name, n, g, p in rows: countries[name].add(g["row"]["country"])
named = []
seen = set(bundled.values())
for name, n, g, p in sorted(rows, key=lambda r: not (r[1] in bundled)):
    if n in bundled: named.append((name, n, g, p)); continue
    if len(countries[name]) > 1: name = f"{name} ({g['row']['country']})"
    base, i = name, 2
    while name in seen: name, i = f"{base} {i}", i + 1
    seen.add(name); named.append((name, n, g, p))
named.sort(key=lambda x: (x[3][0], x[3][1]))

out = io.BytesIO()
def utf(s):
    b = s.encode("utf-8"); out.write(struct.pack(">H", len(b))); out.write(b)
out.write(b"TIC4"); out.write(struct.pack(">BB", 1, len(order)))
for c in order: utf(c)
out.write(struct.pack(">H", len(named)))
for name, n, g, p in named:
    utf(name)
    # Rounded as the decimal text TideStations.kt holds, not the binary value times 1e5.
    out.write(struct.pack(">iib", int(f"{p[0]:.5f}".replace(".", "")), int(f"{p[1]:.5f}".replace(".", "")), zone(p)))
    # Bundled stations keep 3 decimals (same values, same port hash); the rest 2 (0.01 cm, 0.01 deg), far below what TICON resolves.
    dec = 3 if n in bundled else 2
    cs = [(order.index(c), int(f"{a:.{dec}f}".replace(".", "")), int(f"{ph:.{dec}f}".replace(".", ""))) for c, (a, ph) in g["c"].items()]
    # Below 0.05 cm a constituent moves nothing the page or the watch shows.
    cs = [c for c in cs if c[1] > 0 and (dec == 3 or c[1] >= 5)]
    out.write(struct.pack(">BB", dec, len(cs)))
    for i, a, ph in sorted(cs): out.write(struct.pack(">B", i) + a.to_bytes(3, "big") + ph.to_bytes(3, "big", signed=True))
with open(out_path, "wb") as f: f.write(gzip.compress(out.getvalue(), 9, mtime=0))
print(f"{len(named)} stations from {len(gauges)} gauges, {len(out.getvalue())} bytes raw")
