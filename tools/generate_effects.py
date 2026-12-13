#!/usr/bin/env python3
"""
Turns the effect pictures in tools/source/textures/ into slightly 3D models: every pixel becomes
a small block, and brighter pixels are a little thicker than dark ones.

    void_slash.png      -> sword slash       (models/item/void_slash.json)
    mace_shockwave.png  -> mace shockwave    (models/item/mace_shockwave.json)
    an effect with  slices=N  is cut into N horizontal sections, name_0 ... name_N-1, bottom section first

Usage (repo root):  python3 tools/generate_effects.py            (all effects)
                    python3 tools/generate_effects.py blue_      (only effects whose name starts with "blue_")
Needs: python3, numpy, pillow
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

    # ---- Vine Bow effects, cut out of the green VFX sheet (crop = x0, y0, x1, y1 on the sheet) ----
    # shape: flat = lies in the floor plane, card = stands up (used with billboard), cross = both at once
    dict(name="green_ring_a", source="green_vfx_sheet", crop=(40, 25, 560, 435), square=True, grid=(48, 48),
         colors=10, mode="alpha", thin=1.0, thick=2.0, shape="flat"),
    dict(name="green_ring_b", source="green_vfx_sheet", crop=(35, 650, 410, 965), square=True, grid=(32, 32),
         colors=10, mode="alpha", thin=1.0, thick=2.0, shape="flat"),
    dict(name="green_swirl", source="green_vfx_sheet", crop=(575, 45, 975, 415), square=True, grid=(36, 36),
         colors=10, mode="alpha", thin=1.0, thick=2.0, shape="flat"),
    dict(name="green_burst", source="green_vfx_sheet", crop=(990, 30, 1515, 420), square=True, grid=(44, 44),
         colors=10, mode="alpha", thin=1.5, thick=2.5, shape="card"),
    dict(name="green_arrow", source="green_vfx_sheet", crop=(255, 450, 1325, 645), grid=(96, 18),
         colors=10, mode="alpha", thin=1.5, thick=3.0, shape="cross"),
    dict(name="green_leaf", source="green_vfx_sheet", crop=(550, 695, 640, 800), square=True, grid=(9, 9),
         colors=6, mode="alpha", thin=1.5, thick=2.5, shape="card"),
    dict(name="green_sparkle", source="green_vfx_sheet", crop=(1185, 725, 1250, 795), square=True, grid=(6, 6),
         colors=5, mode="alpha", thin=1.5, thick=2.5, shape="card"),

    # ---- Shadow Battle Axe effects, cut out of the red VFX sheet (the text labels are left out) ----
    dict(name="red_glow", source="red_vfx_sheet", crop=(45, 75, 365, 430), square=True, grid=(28, 28),
         colors=10, mode="alpha", thin=2.0, thick=4.0, shape="card"),
    # the axe slash is cut into horizontal sections (red_slash_0 ... red_slash_7). Section 0 is the bottom of the
    # picture (the tail, where the swing starts), the last one is the top (the head, where the swing ends).
    # CrimsonCleave shows them one after another so the slash is drawn in while the axe swings.
    # Keep `slices` the same as SLASH_SECTIONS in CrimsonCleave.java.
    dict(name="red_slash", source="red_vfx_sheet", crop=(415, 15, 1470, 505), grid=(96, 45),
         colors=10, mode="alpha", thin=2.0, thick=4.0, shape="flat", slices=8),
    dict(name="red_afterimage", source="red_vfx_sheet", crop=(955, 685, 1530, 925), grid=(64, 27),
         colors=8, mode="alpha", thin=1.5, thick=3.0, shape="flat"),
    dict(name="red_particles", source="red_vfx_sheet", crop=(495, 690, 920, 915), grid=(32, 17),
         colors=8, mode="alpha", thin=3.0, thick=5.0, shape="card"),
    dict(name="red_impact", source="red_vfx_sheet", crop=(10, 565, 405, 935), square=True, grid=(32, 32),
         colors=10, mode="alpha", thin=2.0, thick=4.0, shape="card"),

    # ---- Golden Trident (Tidal Thrust) effects, cut out of the blue VFX sheet ----
    # gathering: the ring and the swirl spin around the trident while it is pulled back
    dict(name="blue_ring", source="blue_vfx_sheet", crop=(30, 0, 525, 411), square=True, grid=(48, 48),
         colors=10, mode="alpha", thin=1.0, thick=2.0, shape="flat"),
    dict(name="blue_swirl", source="blue_vfx_sheet", crop=(587, 0, 1041, 388), square=True, grid=(44, 44),
         colors=10, mode="alpha", thin=1.0, thick=2.0, shape="flat"),
    # thrust: the streak of water that shoots out of the trident tip (points along +X)
    dict(name="blue_thrust", source="blue_vfx_sheet", crop=(1095, 55, 1652, 333), grid=(56, 28),
         colors=10, mode="alpha", thin=0.8, thick=1.8, shape="cross"),
    # the wave itself (a standing picture; CrimsonCleave-style: one copy faces you, one is the side view)
    dict(name="blue_wave", source="blue_vfx_sheet", crop=(1042, 340, 1672, 706), grid=(63, 37),
         colors=12, mode="alpha", thin=1.5, thick=3.5, shape="card"),
    # water left hanging behind the wave (points along +X)
    dict(name="blue_ribbon", source="blue_vfx_sheet", crop=(15, 415, 1035, 670), grid=(80, 20),
         colors=10, mode="alpha", thin=1.0, thick=2.0, shape="cross"),
    # splash burst on a hit / where the wave ends, and loose droplets (always face the camera)
    dict(name="blue_splash", source="blue_vfx_sheet", crop=(332, 683, 681, 935), grid=(35, 25),
         colors=10, mode="alpha", thin=1.5, thick=3.0, shape="card"),
    dict(name="blue_drops", source="blue_vfx_sheet", crop=(0, 716, 335, 940), grid=(34, 22),
         colors=10, mode="alpha", thin=1.5, thick=3.0, shape="card"),
    dict(name="blue_droplet", source="blue_vfx_sheet", crop=(1420, 714, 1512, 815), grid=(9, 10),
         colors=6, mode="alpha", thin=1.5, thick=3.0, shape="card"),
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
    if "crop" in cfg:
        src = src.crop(cfg["crop"])
    if cfg.get("square"):
        side = max(src.size)
        sq = Image.new("RGBA", (side, side), (0, 0, 0, 0))
        sq.paste(src, ((side - src.width) // 2, (side - src.height) // 2))
        src = sq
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
        opaque = arr[..., 3] >= (110 if "crop" not in cfg else 100)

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

    def build_elements(row_lo, row_hi):
        """Blocks of the rows row_lo..row_hi-1 only, still placed where they sit in the whole picture.
        Faces are only left out against neighbours inside the same range, so a section is closed on its own."""
        ct = np.zeros_like(cell_thick)
        ct[row_lo:row_hi] = cell_thick[row_lo:row_hi]
        elements = []
        for r in range(row_lo, row_hi):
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
                if not (cull and r > 0 and (ct[r - 1, c:j + 1] >= t).all()):
                    sides.append("north")
                if not (cull and r + 1 < gh and (ct[r + 1, c:j + 1] >= t).all()):
                    sides.append("south")
                if not (cull and c > 0 and ct[r, c - 1] >= t):
                    sides.append("west")
                if not (cull and j + 1 < gw and ct[r, j + 1] >= t):
                    sides.append("east")
                x0, x1 = c * 16.0 / gw, (j + 1) * 16.0 / gw
                shape = cfg.get("shape", "flat")
                if shape in ("flat", "cross"):
                    elements.append({
                        "from": [round(x0, 4), round(8 - half, 4), round(r * 16.0 / gh, 4)],
                        "to": [round(x1, 4), round(8 + half, 4), round((r + 1) * 16.0 / gh, 4)],
                        "faces": {k: dict(face) for k in sides},
                    })
                if shape in ("card", "cross"):
                    # standing version: the picture's top is up (+Y), thickness along Z
                    elements.append({
                        "from": [round(x0, 4), round(16 - (r + 1) * 16.0 / gh, 4), round(8 - half, 4)],
                        "to": [round(x1, 4), round(16 - r * 16.0 / gh, 4), round(8 + half, 4)],
                        "faces": {k: dict(face) for k in ("north", "east", "south", "west", "up", "down")},
                    })
                c = j + 1
        return elements

    def write(model_name, elements):
        model = {"textures": {"0": f"fantasy_weapons:item/{name}_palette",
                              "particle": f"fantasy_weapons:item/{name}_palette"},
                 "elements": elements}
        path = os.path.join(RES, "models", "item", model_name + ".json")
        with open(path, "w") as fh:
            json.dump(model, fh, separators=(",", ":"))
            fh.write("\n")
        with open(os.path.join(RES, "items", model_name + ".json"), "w") as fh:
            json.dump({"model": {"type": "minecraft:model", "model": f"fantasy_weapons:item/{model_name}"}}, fh,
                      separators=(",", ":"))
            fh.write("\n")
        print(f"{model_name}: {len(elements)} blocks, {len(colors)} colours, {os.path.getsize(path) // 1024} KB")

    slices = cfg.get("slices", 0)
    if slices:
        # bottom rows first: section 0 = the bottom of the picture
        bands = [b for b in np.array_split(np.arange(gh), slices)][::-1]
        for i, band in enumerate(bands):
            write(f"{name}_{i}", build_elements(int(band[0]), int(band[-1]) + 1))
    else:
        write(name, build_elements(0, gh))


if __name__ == "__main__":
    import sys
    only = sys.argv[1:]
    for cfg in EFFECTS:
        if not only or any(cfg["name"].startswith(o) for o in only):
            build(cfg)
