#!/usr/bin/env python3
"""
Turns the effect pictures in tools/source/textures/ into slightly 3D models: every pixel becomes
a small block, and brighter pixels are a little thicker than dark ones.

    void_slash.png      -> sword slash       (models/item/void_slash.json)
    mace_shockwave.png  -> mace shockwave    (models/item/mace_shockwave.json)

Usage (repo root):  python3 tools/generate_effects.py        Needs: python3, numpy, pillow
To change a picture, replace its file in tools/source/textures/ and run the script again.
"""
import json
import os
import numpy as np
from PIL import Image, ImageOps

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
RES = os.path.join(ROOT, "src", "main", "resources", "assets", "fantasy_weapons")

EFFECTS = [
    # name, grid (w, h), colours, how to find the picture's shape, block thickness dark/bright (16 = 1 block)
    # the sword slash is a wide arch built from your crescent picture: the crescent turned upside down
    # plus its mirror image, meeting in the middle (see make_arch)
    dict(name="void_slash", grid=(192, 67), colors=14, mode="alpha", thin=1.5, thick=3.0,
         source="void_slash_crescent", arch=True),
    # alpha = see-through amount (255 = solid); hidden faces between touching blocks are left out so the
    # see-through blocks do not show their insides
    dict(name="mace_shockwave", grid=(96, 96), colors=10, mode="luma", thin=1.5, thick=3.0, alpha=190),
]


ARCH_OVERLAP = 400  # pixels the two halves overlap in the middle (closes the gap)


def make_arch(crescent):
    """Left half = the crescent flipped upside down, right half = its mirror image."""
    half = ImageOps.flip(crescent)
    w, h = half.size
    out = Image.new("RGBA", (2 * w - ARCH_OVERLAP, h), (0, 0, 0, 0))
    out.alpha_composite(half, (0, 0))
    out.alpha_composite(ImageOps.mirror(half), (w - ARCH_OVERLAP, 0))
    return out


def build(cfg):
    name = cfg["name"]
    gw, gh = cfg["grid"]
    src = Image.open(os.path.join(ROOT, "tools", "source", "textures", cfg.get("source", name) + ".png")).convert("RGBA")
    if cfg.get("arch"):
        src = make_arch(src)
    if cfg["mode"] == "luma":
        # black background: pad to a square, then the brightness decides what is solid
        side = max(src.size)
        sq = Image.new("RGBA", (side, side), (0, 0, 0, 255))
        sq.paste(src, ((side - src.width) // 2, (side - src.height) // 2))
        src = sq
    small = src.resize((gw, gh), Image.BOX)
    arr = np.array(small)
    if cfg["mode"] == "luma":
        opaque = arr[..., :3].astype(float).mean(axis=2) >= 45
    else:
        opaque = arr[..., 3] >= 110

    rgb = Image.fromarray(np.where(opaque[..., None], arr[..., :3], 0).astype(np.uint8), "RGB")
    q = rgb.quantize(colors=cfg["colors"], method=Image.Quantize.MEDIANCUT)
    idx = np.array(q)
    pal = np.array(q.getpalette()[: cfg["colors"] * 3]).reshape(-1, 3)
    used = sorted({int(i) for i in idx[opaque]})
    remap = {old: new for new, old in enumerate(used)}
    colors = [tuple(int(v) for v in pal[i]) for i in used]

    pal_img = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    for n, c in enumerate(colors):
        pal_img.putpixel((n % 16, n // 16), c + (cfg.get("alpha", 255),))
    pal_img.save(os.path.join(RES, "textures", "item", name + "_palette.png"))

    lum = [0.3 * c[0] + 0.59 * c[1] + 0.11 * c[2] for c in colors]
    lo, hi = min(lum), max(lum)
    thick = [round((cfg["thin"] + (cfg["thick"] - cfg["thin"]) * ((l - lo) / (hi - lo + 1e-6))) * 4) / 4 for l in lum]

    # thickness of every cell (0 = empty), used to leave out faces hidden between touching blocks
    cell_thick = np.zeros((gh, gw))
    for r in range(gh):
        for c in range(gw):
            if opaque[r, c]:
                cell_thick[r, c] = thick[remap[int(idx[r, c])]]
    cull = "alpha" in cfg

    elements = []
    for r in range(gh):
        c = 0
        while c < gw:
            if not opaque[r, c]:
                c += 1
                continue
            n = remap[int(idx[r, c])]
            j = c
            while j + 1 < gw and opaque[r, j + 1] and remap[int(idx[r, j + 1])] == n:
                j += 1
            half = thick[n] / 2.0
            u, v = n % 16, n // 16
            face = {"uv": [u, v, u + 1, v + 1], "texture": "#0"}
            t = thick[n]
            sides = ["up", "down"]
            if not (cull and r > 0 and (cell_thick[r - 1, c:j + 1] >= t).all()):
                sides.append("north")
            if not (cull and r + 1 < gh and (cell_thick[r + 1, c:j + 1] >= t).all()):
                sides.append("south")
            if not (cull and c > 0 and cell_thick[r, c - 1] >= t):
                sides.append("west")
            if not (cull and j + 1 < gw and cell_thick[r, j + 1] >= t):
                sides.append("east")
            elements.append({
                "from": [round(c * 16.0 / gw, 4), round(8 - half, 4), round(r * 16.0 / gh, 4)],
                "to": [round((j + 1) * 16.0 / gw, 4), round(8 + half, 4), round((r + 1) * 16.0 / gh, 4)],
                "faces": {k: dict(face) for k in sides},
            })
            c = j + 1

    model = {"textures": {"0": f"fantasy_weapons:item/{name}_palette",
                          "particle": f"fantasy_weapons:item/{name}_palette"},
             "elements": elements}
    path = os.path.join(RES, "models", "item", name + ".json")
    with open(path, "w") as fh:
        json.dump(model, fh, separators=(",", ":"))
        fh.write("\n")
    with open(os.path.join(RES, "items", name + ".json"), "w") as fh:
        json.dump({"model": {"type": "minecraft:model", "model": f"fantasy_weapons:item/{name}"}}, fh,
                  separators=(",", ":"))
        fh.write("\n")
    print(f"{name}: {len(elements)} blocks, {len(colors)} colours, {os.path.getsize(path) // 1024} KB")


if __name__ == "__main__":
    for cfg in EFFECTS:
        build(cfg)
