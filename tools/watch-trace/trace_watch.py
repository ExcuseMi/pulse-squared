#!/usr/bin/env python3
"""Traces a straight-on front photo of a square watch into the shapes WatchDrawing renders.

  python3 trace_watch.py PHOTO LANDMARKS.json --kotlin OUT.kt [--overlay OVERLAY.png]

Found in the photo: the outer silhouette (case, guards, band stubs), the face ring (by colour) and the screen window
(the bright area inside the face). From LANDMARKS (pixel points read off the same photo, left half only): the bezel
outline, its inner edge, the two plates above and below the face, the guard rows and the button heights. Every shape is
made left/right symmetric about the watch's axis, simplified, and normalised to a 100-unit square (the case 96 units
wide, centred). Run it in a venv (requirements.txt); the photo is never committed.
"""
import argparse
import json

import cv2
import numpy as np

EPS_PX = 1.2  # Douglas-Peucker tolerance on the photo


def largest_filled(mask):
    cs, _ = cv2.findContours(mask, cv2.RETR_EXTERNAL, cv2.CHAIN_APPROX_NONE)
    out = np.zeros_like(mask)
    if cs:
        cv2.drawContours(out, [max(cs, key=cv2.contourArea)], -1, 255, -1)
    return out


def rdp(pts, eps):
    if len(pts) < 3:
        return pts
    a, b = np.array(pts[0], float), np.array(pts[-1], float)
    d = b - a
    n = np.hypot(*d) or 1.0
    dist = [abs(d[0] * (a[1] - p[1]) - d[1] * (a[0] - p[0])) / n for p in pts[1:-1]]
    i = int(np.argmax(dist)) + 1
    if dist[i - 1] <= eps:
        return [pts[0], pts[-1]]
    return rdp(pts[:i + 1], eps)[:-1] + rdp(pts[i:], eps)


def symmetric(mask, cx, y0=0, y1=None):
    """A closed polygon (photo px) from the mask's row extents, each row's half width the mean of both sides."""
    y1 = mask.shape[0] - 1 if y1 is None else y1
    ys, hws = [], []
    for y in range(max(0, y0), min(mask.shape[0] - 1, y1) + 1):
        xs = np.flatnonzero(mask[y])
        if len(xs):
            ys.append(float(y))
            hws.append(((cx - xs.min()) + (xs.max() + 1 - cx)) / 2)
    # Photo noise: a running median, then a short mean, over the rows (ends padded with their own value).
    hw = np.array(hws)
    if len(hw) > 9:
        pad = np.pad(hw, 2, mode="edge")
        hw = np.array([np.median(pad[i:i + 5]) for i in range(len(hw))])
        hw = np.convolve(np.pad(hw, 2, mode="edge"), np.ones(5) / 5, mode="valid")
    left = [(cx - h, y) for h, y in zip(hw, ys)]
    if not left:
        raise SystemExit("empty shape")
    left[0] = (left[0][0], left[0][1] - 0.5)
    left[-1] = (left[-1][0], left[-1][1] + 0.5)
    left = rdp(left, EPS_PX)
    return left + [(2 * cx - x, y) for x, y in reversed(left)]


def mirrored(half, cx):
    """A closed polygon from left-half landmark points (top of the axis to its bottom)."""
    half = [(float(x), float(y)) for x, y in half]
    half[0] = (cx, half[0][1])
    half[-1] = (cx, half[-1][1])
    return half + [(2 * cx - x, y) for x, y in reversed(half[1:-1])]


def fill(shape, poly):
    m = np.zeros(shape, np.uint8)
    cv2.fillPoly(m, [np.round(np.array(poly)).astype(np.int32)], 255)
    return m


def trace(photo, lm):
    im = cv2.imread(photo)
    if im is None:
        raise SystemExit(f"cannot read {photo}")
    hsv = cv2.cvtColor(im, cv2.COLOR_BGR2HSV)
    v, s = hsv[..., 2], hsv[..., 1]
    k = lambda n: np.ones((n, n), np.uint8)

    sil = (v < lm["silhouette_max_v"]).astype(np.uint8) * 255
    sil = largest_filled(cv2.morphologyEx(sil, cv2.MORPH_CLOSE, k(7)))
    top, bot = lm["case_top"], lm["case_bottom"]
    centres = [(xs.min() + xs.max() + 1) / 2 for xs in (np.flatnonzero(sil[y]) for y in range(top, bot)) if len(xs)]
    cx = float(np.median(centres))

    inner = fill(sil.shape, mirrored(lm["bezel_inner"], cx))
    ring = np.zeros_like(sil)
    for lo, hi in lm["ring_hsv"]:
        ring |= cv2.inRange(hsv, np.array(lo), np.array(hi))
    ring = largest_filled(cv2.morphologyEx(ring & inner, cv2.MORPH_CLOSE, k(5)))
    screen = (((v >= lm["screen_min_v"]) & (s <= lm["screen_max_s"])) * 255).astype(np.uint8) & ring
    screen = largest_filled(cv2.morphologyEx(cv2.morphologyEx(screen, cv2.MORPH_OPEN, k(3)), cv2.MORPH_CLOSE, k(25)))
    # The window is a rectangle: rows much narrower than the widest are glare or print next to it.
    widths = np.array([np.count_nonzero(r) for r in screen])
    screen[widths < 0.85 * widths.max()] = 0
    screen = largest_filled(screen)

    bezel = fill(sil.shape, mirrored(lm["bezel_outer"], cx))
    g0, g1 = lm["guards_y"]
    rows = np.zeros_like(sil)
    rows[g0:g1 + 1] = 255
    case = largest_filled(sil & (bezel | rows))

    halfmax = max(max(cx - xs.min(), xs.max() + 1 - cx) for xs in (np.flatnonzero(case[y]) for y in range(top, bot)) if len(xs))
    scale = 96.0 / (2 * halfmax)
    cy = (top + bot) / 2
    box0, box1 = int(np.floor(cy - 50 / scale)), int(np.ceil(cy + 50 / scale))

    px = {
        "silhouette": symmetric(sil, cx, box0, box1),
        "case": symmetric(case, cx),
        "bezel": mirrored(lm["bezel_outer"], cx),
        "bezel_inner": symmetric(inner, cx),
        "ring": symmetric(ring, cx),
        "screen": symmetric(screen, cx),
        "plate_top": mirrored(lm["plate_top"], cx),
        "plate_bottom": mirrored(lm["plate_bottom"], cx),
    }

    def unit(p):
        return [(round(min(100, max(0, 50 + (x - cx) * scale)), 1), round(min(100, max(0, 50 + (y - cy) * scale)), 1)) for x, y in p]

    units = {name: unit(p) for name, p in px.items()}

    def edge(y):
        xs = np.flatnonzero(case[int(y)])
        return round(50 - ((cx - xs.min()) + (xs.max() + 1 - cx)) / 2 * scale, 1)

    buttons = [(edge(y), round(50 + (y - cy) * scale, 1)) for y in lm["buttons_y"]]
    units["screws"] = unit([(x, y) for x, y in lm.get("screws", [])] + [(2 * cx - x, y) for x, y in lm.get("screws", [])])
    return im, px, units, buttons, (cx, cy, scale)


def kotlin(units, buttons, source):
    def arr(name, pts):
        flat = [f"{c:.1f}f" for p in pts for c in p]
        lines, line = [], "        "
        for f in flat:
            if len(line) + len(f) + 2 > 118:
                lines.append(line.rstrip())
                line = "        "
            line += f + ", "
        lines.append(line.rstrip().rstrip(","))
        return f"    val {name} = floatArrayOf(\n" + "\n".join(lines) + "\n    )\n"

    body = "".join(arr(n.upper(), p) for n, p in units.items())
    (ux, uy), (lx, ly) = buttons
    return f"""// GENERATED by tools/watch-trace/trace_watch.py from a traced photo; do not edit by hand.
// Source photo (never committed):
// {source}
package io.github.excusemi.pulsesquared.ui.devices

/**
 * The traced shapes of a square 5600, front view, on a 100-unit square: closed polygons as x, y pairs, each symmetric
 * about x = 50. [SILHOUETTE] is the whole outline (case, guards, band stubs); [CASE] the case with its side guards;
 * [BEZEL] the bezel alone; [BEZEL_INNER] the edge of the face recess; [RING] the face plate inside its coloured ring;
 * [SCREEN] the LCD window; [PLATE_TOP] and [PLATE_BOTTOM] the raised bars above and below the face; [SCREWS] the
 * centres of the round marks on the band ends (points, not a polygon).
 */
internal object WatchShapes {{
{body}
    /** Where the side buttons sit: the case edge x (left side) and the heights of the upper and lower pair. */
    const val BUTTON_EDGE_X = {min(ux, lx):.1f}f
    const val UPPER_BUTTON_Y = {uy:.1f}f
    const val LOWER_BUTTON_Y = {ly:.1f}f
}}
"""


def overlay(im, px, out):
    o = im.copy()
    colours = {"silhouette": (0, 0, 255), "case": (0, 200, 255), "bezel": (0, 128, 255), "bezel_inner": (0, 255, 0), "ring": (255, 0, 255),
               "screen": (255, 255, 0), "plate_top": (255, 128, 0), "plate_bottom": (255, 128, 0)}
    for name, p in px.items():
        cv2.polylines(o, [np.round(np.array(p)).astype(np.int32)], True, colours[name], 2, cv2.LINE_AA)
    cv2.imwrite(out, o)


def main():
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument("photo")
    ap.add_argument("landmarks")
    ap.add_argument("--kotlin", required=True)
    ap.add_argument("--overlay")
    a = ap.parse_args()
    with open(a.landmarks) as f:
        lm = json.load(f)
    im, px, units, buttons, (cx, cy, scale) = trace(a.photo, lm)
    with open(a.kotlin, "w") as f:
        f.write(kotlin(units, buttons, lm["source"]))
    if a.overlay:
        overlay(im, px, a.overlay)
    print(f"axis x={cx:.1f} centre y={cy:.1f} scale={scale:.4f} units/px; points:",
          {n: len(p) for n, p in units.items()}, "buttons", buttons)


if __name__ == "__main__":
    main()
