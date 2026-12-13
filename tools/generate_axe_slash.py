#!/usr/bin/env python3
"""
Cuts the red slash sprite sheet (tools/source/textures/red_slash_sheet_v2.png) into single sprites for the
segmented axe slash (see SegmentedSlash.java).

  * The sheet has its checkerboard painted INTO the picture (it has no real transparency), so the red sprites are
    found by colour (red clearly stronger than green/blue) and everything else becomes transparent.
  * Every sprite is cut out on its own and sorted by size:  large (the big crescents), medium (shards),
    small (fragments), tiny (the little dots).
  * Each sprite is shrunk to a crisp low-resolution pixel picture (hard edges, a few colours, on/off transparency)
    and written as its own texture + 3D model + item definition. The model is NOT a flat card: every pixel becomes a
    small block (see extrude), thicker in the middle of the shape and in the bright pixels, thin at the edges - the
    same idea as the other effects (tools/generate_effects.py):
        textures/item/axe_slash/<name>.png   models/item/<name>.json   items/<name>.json
  * SlashSprites.java is written with the model names, real-world sizes and the angle each sprite has to be
    turned so that its long side follows the swing.

Usage (repo root):   python3 tools/generate_axe_slash.py          Needs: python3, numpy, scipy, pillow
To change the picture, replace tools/source/textures/red_slash_sheet_v2.png and run it again.
"""
import json
import math
import os
import numpy as np
from PIL import Image
from scipy import ndimage as ndi

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
RES = os.path.join(ROOT, "src", "main", "resources", "assets", "fantasy_weapons")
JAVA = os.path.join(ROOT, "src", "main", "java", "com", "example", "fantasyweapons", "SlashSprites.java")
SHEET = os.path.join(ROOT, "tools", "source", "textures", "red_slash_sheet_v2.png")

# tier: (how many sprites to keep, shrink factor, palette colours, "pixel scale" - 1.0 = one texture pixel is 1/16 block,
#        thin/thick = how deep the 3D blocks are at the edge / in the middle, counted in texture pixels)
TIERS = {
    "large":  dict(keep=4,  shrink=8, colors=14, scale=1.0, align=False, thin=1.5, thick=7.0),
    "medium": dict(keep=14, shrink=6, colors=10, scale=1.0, align=True,  thin=1.5, thick=5.5),
    "small":  dict(keep=14, shrink=4, colors=8,  scale=1.0, align=True,  thin=1.5, thick=4.0),
    "tiny":   dict(keep=8,  shrink=3, colors=5,  scale=1.6, align=False, thin=1.5, thick=3.0),
}


def find_sprites():
    a = np.array(Image.open(SHEET).convert("RGB")).astype(int)
    red = (a[..., 0] - np.maximum(a[..., 1], a[..., 2])) > 34
    red = ndi.binary_opening(red, structure=np.ones((2, 2)))   # single speckles of the checkerboard noise
    red = ndi.binary_fill_holes(ndi.binary_closing(red, iterations=1))
    lab, _ = ndi.label(ndi.binary_dilation(red, iterations=2))  # pieces that nearly touch stay one sprite
    found = []
    for i, sl in enumerate(ndi.find_objects(lab)):
        m = (lab[sl] == i + 1) & red[sl]
        if m.sum() < 12:
            continue
        d = max(m.shape)
        if sl[0].start < 120 and m.sum() >= 11000:
            tier = "large"
        elif d >= 48:
            tier = "medium"
        elif d >= 20:
            tier = "small"
        else:
            tier = "tiny"
        found.append(dict(tier=tier, mask=m, rgb=a[sl].astype(np.uint8), x=sl[1].start, y=sl[0].start, area=int(m.sum())))
    return found


def pick(items, n):
    """n sprites spread evenly over the list (sorted by size), so every kind of shape is kept."""
    items = sorted(items, key=lambda s: -s["area"])
    if len(items) <= n:
        return items
    return [items[int(round(i * (len(items) - 1) / max(1, n - 1)))] for i in range(n)]


def axis_angle(mask):
    """Angle (radians) to turn the sprite so that its pointed end faces the swing direction (image 'down')."""
    ys, xs = np.nonzero(mask)
    pts = np.stack([xs - xs.mean(), ys - ys.mean()], 1).astype(float)
    w, v = np.linalg.eigh(np.cov(pts.T))
    major = v[:, 1]
    t = pts @ major
    lo, hi = t.min(), t.max()
    span = hi - lo + 1e-6
    head = (t >= hi - 0.25 * span).sum()
    tail = (t <= lo + 0.25 * span).sum()
    if head > tail:                      # the thinner end is the tip; it should face forward
        major = -major
    return math.atan2(major[0], major[1])


def shrink(s, cfg):
    m, rgb = s["mask"], s["rgb"]
    f = cfg["shrink"]
    h, w = m.shape
    oh, ow = max(1, round(h / f)), max(1, round(w / f))
    ys = np.minimum((np.arange(h) * oh) // h, oh - 1)
    xs = np.minimum((np.arange(w) * ow) // w, ow - 1)
    cov = np.zeros((oh, ow))
    col = np.zeros((oh, ow, 3))
    cnt = np.zeros((oh, ow))
    for y in range(h):
        np.add.at(cov[ys[y]], xs, m[y].astype(float))
        np.add.at(cnt[ys[y]], xs, 1.0)
        np.add.at(col[ys[y]], xs, rgb[y] * m[y][:, None])
    alpha = cov / cnt >= 0.4
    if not alpha.any():
        alpha[np.unravel_index(np.argmax(cov), cov.shape)] = True
    col = col / np.maximum(cov, 1)[..., None]
    col[~alpha] = col[alpha].mean(axis=0)
    q = Image.fromarray(col.astype(np.uint8), "RGB").quantize(colors=cfg["colors"], method=Image.Quantize.MEDIANCUT)
    out = np.array(q.convert("RGB"))
    side = max(oh, ow)
    img = np.zeros((side, side, 4), np.uint8)
    oy, ox = (side - oh) // 2, (side - ow) // 2
    img[oy:oy + oh, ox:ox + ow, :3] = out
    img[oy:oy + oh, ox:ox + ow, 3] = np.where(alpha, 255, 0)
    # axis angle is measured on the sprite as placed on its square canvas (same centre as the original shape)
    return Image.fromarray(img, "RGBA"), side


def extrude(img, thin, thick):
    """3D model elements for a sprite: one block per pixel (neighbours of the same colour and depth are joined).

    The block grid is the sprite's own pixel grid laid flat in the X/Z plane (like the old flat card), and every block
    is pushed out up AND down from the middle plane (Y = 8). Depth of a pixel = how far it is from the shape's edge
    (so a crescent gets a rounded, chunky middle and thin sharp edges) mixed with how bright its colour is.
    The depth is counted in texture pixels, so the display must scale Y by the same factor as X and Z (SegmentedSlash does).
    """
    a = np.array(img)
    h, w = a.shape[:2]
    opaque = a[..., 3] > 0
    dist = ndi.distance_transform_edt(np.pad(opaque, 1))[1:-1, 1:-1]
    edge = np.clip((dist - 0.5) / max(1.0, min(dist.max(), 3.5)), 0.0, 1.0)
    lum = 0.3 * a[..., 0] + 0.59 * a[..., 1] + 0.11 * a[..., 2]
    lo, hi = lum[opaque].min(), lum[opaque].max()
    bright = (lum - lo) / (hi - lo + 1e-6)
    depth = thin + (thick - thin) * (0.7 * edge + 0.3 * bright)
    depth = np.where(opaque, np.round(depth * 2.0) / 2.0, 0.0)          # steps of half a pixel
    colour = (a[..., 0].astype(int) << 16) | (a[..., 1].astype(int) << 8) | a[..., 2].astype(int)

    p = 16.0 / w                                                        # one pixel in model units
    elements = []
    for r in range(h):
        c = 0
        while c < w:
            if not opaque[r, c]:
                c += 1
                continue
            j = c
            while j + 1 < w and opaque[r, j + 1] and colour[r, j + 1] == colour[r, c] and depth[r, j + 1] == depth[r, c]:
                j += 1
            d = depth[r, c]
            half = d * p / 2.0
            sides = ["up", "down"]
            if not (r > 0 and (depth[r - 1, c:j + 1] >= d).all()):
                sides.append("north")
            if not (r + 1 < h and (depth[r + 1, c:j + 1] >= d).all()):
                sides.append("south")
            if not (c > 0 and depth[r, c - 1] >= d):
                sides.append("west")
            if not (j + 1 < w and depth[r, j + 1] >= d):
                sides.append("east")
            eps = 0.04 * p                                              # keep the sample inside its own pixel
            uv = [round(c * p + eps, 4), round(r * p + eps, 4), round((c + 1) * p - eps, 4), round((r + 1) * p - eps, 4)]
            elements.append({
                "from": [round(c * p, 4), round(8.0 - half, 4), round(r * p, 4)],
                "to": [round((j + 1) * p, 4), round(8.0 + half, 4), round((r + 1) * p, 4)],
                "faces": {k: {"uv": list(uv), "texture": "#0"} for k in sides},
            })
            c = j + 1
    return elements


def write_model(name, img, cfg):
    model = {"textures": {"0": f"fantasy_weapons:item/axe_slash/{name}", "particle": f"fantasy_weapons:item/axe_slash/{name}"},
             "elements": extrude(img, cfg["thin"], cfg["thick"])}
    with open(os.path.join(RES, "models", "item", name + ".json"), "w") as fh:
        json.dump(model, fh, separators=(",", ":"))
        fh.write("\n")
    with open(os.path.join(RES, "items", name + ".json"), "w") as fh:
        json.dump({"model": {"type": "minecraft:model", "model": f"fantasy_weapons:item/{name}"}}, fh, separators=(",", ":"))
        fh.write("\n")
    return len(model["elements"])


def main():
    os.makedirs(os.path.join(RES, "textures", "item", "axe_slash"), exist_ok=True)
    sprites = find_sprites()
    table = {}
    for tier, cfg in TIERS.items():
        chosen = pick([s for s in sprites if s["tier"] == tier], cfg["keep"])
        if tier == "large":
            chosen.sort(key=lambda s: s["x"])        # frame 0 (whole) ... frame 3 (breaking up)
        rows = []
        for i, s in enumerate(chosen):
            name = f"slash_{tier}_{i}"
            img, side = shrink(s, cfg)
            img.save(os.path.join(RES, "textures", "item", "axe_slash", name + ".png"))
            n_el = write_model(name, img, cfg)
            axis = axis_angle(s["mask"]) if cfg["align"] else 0.0
            rows.append((name, side / 16.0 * cfg["scale"], axis))
        table[tier] = rows
        print(tier, len(rows), "sprites")
    with open(JAVA, "w") as fh:
        fh.write("package com.example.fantasyweapons;\n\n")
        fh.write("/** GENERATED by tools/generate_axe_slash.py - do not edit by hand. */\n")
        fh.write("final class SlashSprites {\n")
        fh.write("    /** model = item model name, size = blocks across at scale 1, axis = turn (radians) so the pointed end faces the swing. */\n")
        fh.write("    record Sprite(String model, double size, double axis) {\n    }\n\n")
        for tier, rows in table.items():
            fh.write(f"    static final Sprite[] {tier.upper()} = {{\n")
            for name, size, axis in rows:
                fh.write(f"            new Sprite(\"{name}\", {size:.3f}, {axis:.4f}),\n")
            fh.write("    };\n\n")
        fh.write("    private SlashSprites() {\n    }\n}\n")


if __name__ == "__main__":
    main()
