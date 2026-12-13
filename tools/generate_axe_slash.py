#!/usr/bin/env python3
"""
Cuts the red slash sprite sheet (tools/source/textures/red_slash_sheet_v2.png) into single sprites for the
segmented axe slash (see SegmentedSlash.java).

  * The sheet has its checkerboard painted INTO the picture (it has no real transparency), so the red sprites are
    found by colour (red clearly stronger than green/blue) and everything else becomes transparent.
  * Every sprite is cut out on its own and sorted by size:  large (the big crescents), medium (shards),
    small (fragments), tiny (the little dots).
  * Each sprite is shrunk to a crisp low-resolution pixel picture (hard edges, a few colours, on/off transparency)
    and written as its own texture + flat model + item definition:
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

# tier: (how many sprites to keep, shrink factor, palette colours, "pixel scale" - 1.0 = one texture pixel is 1/16 block)
TIERS = {
    "large":  dict(keep=4,  shrink=8, colors=14, scale=1.0, align=False),
    "medium": dict(keep=14, shrink=6, colors=10, scale=1.0, align=True),
    "small":  dict(keep=14, shrink=4, colors=8,  scale=1.0, align=True),
    "tiny":   dict(keep=8,  shrink=3, colors=5,  scale=1.6, align=False),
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


def write_model(name):
    face = {"uv": [0, 0, 16, 16], "texture": "#0"}
    back = {"uv": [0, 16, 16, 0], "texture": "#0"}   # same pixel on both sides (a flat card seen from either side)
    model = {"textures": {"0": f"fantasy_weapons:item/axe_slash/{name}", "particle": f"fantasy_weapons:item/axe_slash/{name}"},
             "elements": [{"from": [0, 8, 0], "to": [16, 8, 16], "shade": False,
                           "faces": {"up": face, "down": back}}]}
    with open(os.path.join(RES, "models", "item", name + ".json"), "w") as fh:
        json.dump(model, fh, separators=(",", ":"))
        fh.write("\n")
    with open(os.path.join(RES, "items", name + ".json"), "w") as fh:
        json.dump({"model": {"type": "minecraft:model", "model": f"fantasy_weapons:item/{name}"}}, fh, separators=(",", ":"))
        fh.write("\n")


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
            write_model(name)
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
