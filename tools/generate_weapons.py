#!/usr/bin/env python3
"""
NDEX Fantasy Weapons - weapon model generator.

Takes the original 3D voxel models in tools/source/models/ and writes the item models, item
definitions and English names into src/main/resources/assets/fantasy_weapons/, with every weapon
made longer when held in hand (HAND_LENGTH_SCALE) while the grip stays in the same spot.
The Vine Bow also uses Minecraft's own bow hold, and while it is drawn it switches between three "pulling" models
(vine_bow_pulling_0..2) that show the string pulled back and a green energy arrow nocked on it, getting brighter the
longer you hold (see bow_draw_elements).

Usage (from the repo root):   python3 tools/generate_weapons.py
Needs:                        python3, numpy
"""
import json
import os
import numpy as np

# ----------------------------------------------------------------- settings
HAND_LENGTH_SCALE = 1.35   # how much bigger/longer weapons are in hand (1.0 = old size)
GRIP = (3.5, 3.5)          # model-space point (x, y) that is held in the hand
WEAPONS = {
    "violet_blade": "Violet Blade",
    "spiked_mace": "Spiked Mace",
    "golden_trident": "Golden Trident",
    "shadow_battle_axe": "Shadow Battle Axe",
    "vine_bow": "Vine Bow",
}

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, "tools", "source", "models")
RES = os.path.join(ROOT, "src", "main", "resources", "assets", "fantasy_weapons")

# vanilla item/handheld hand transforms (what the models used before)
HAND_BASE = {
    "thirdperson_righthand": dict(rotation=[0, -90, 55], translation=[0, 4, 0.5], scale=0.85),
    "thirdperson_lefthand":  dict(rotation=[0, 90, -55], translation=[0, 4, 0.5], scale=0.85),
    "firstperson_righthand": dict(rotation=[0, -90, 25], translation=[1.13, 3.2, 1.13], scale=0.68),
    "firstperson_lefthand":  dict(rotation=[0, 90, -25], translation=[1.13, 3.2, 1.13], scale=0.68),
}
# vanilla item/bow hand transforms: the bow is held like a bow (arm raised, bow facing forward)
BOW_BASE = {
    "thirdperson_righthand": dict(rotation=[-80, 260, -40], translation=[-1, -2, 2.5], scale=0.9),
    "thirdperson_lefthand":  dict(rotation=[-80, -280, 40], translation=[-1, -2, 2.5], scale=0.9),
    "firstperson_righthand": dict(rotation=[0, -90, 25], translation=[1.13, 3.2, 1.13], scale=0.68),
    "firstperson_lefthand":  dict(rotation=[0, 90, -25], translation=[1.13, 3.2, 1.13], scale=0.68),
}
BOW_GRIP = (8.0, 8.0)      # a bow is held at its middle, so it just grows around its centre


def _rot(rot_deg):
    """Minecraft/JOML rotationXYZ: matrix = Rx * Ry * Rz (Z is applied first)."""
    rx, ry, rz = np.radians(rot_deg)
    cx, sx, cy, sy, cz, sz = np.cos(rx), np.sin(rx), np.cos(ry), np.sin(ry), np.cos(rz), np.sin(rz)
    Rx = np.array([[1, 0, 0], [0, cx, -sx], [0, sx, cx]])
    Ry = np.array([[cy, 0, sy], [0, 1, 0], [-sy, 0, cy]])
    Rz = np.array([[cz, -sz, 0], [sz, cz, 0], [0, 0, 1]])
    return Rx @ Ry @ Rz


def hand_display(length=HAND_LENGTH_SCALE, base=HAND_BASE, grip=GRIP):
    """Bigger scale for the hand views, with translation corrected so the grip stays put.

    A vertex is placed at  T + R * S * (v - centre).  Growing S from s0 to s1 would slide the
    grip away from the hand, so T is moved by -(s1-s0) * R * (grip - centre). The left-hand
    entries are mirrored by the game (translation X flips), so the X part is negated for them.
    """
    g = np.array([grip[0] - 8.0, grip[1] - 8.0, 0.0])
    out = {}
    for key, b in base.items():
        s0 = b["scale"]
        s1 = round(s0 * length, 3)
        right = base[key.replace("lefthand", "righthand")]
        delta = -(s1 - s0) * (_rot(right["rotation"]) @ g)
        if "lefthand" in key:
            delta[0] = -delta[0]
        t = [round(b["translation"][i] + float(delta[i]), 3) + 0.0 for i in range(3)]
        out[key] = {"rotation": b["rotation"], "translation": t, "scale": [s1, s1, s1]}
    return out


# ----------------------------------------------------------------- Vine Bow: drawn-bow models
# Cells of vine_bow_palette.png used for the nocked energy arrow (u, v) - colours live in the picture itself
PAL = {"deep": (14, 0), "mid": (15, 0), "lime": (0, 1), "pale": (1, 1), "white": (2, 1), "string": (3, 1), "dark": (4, 1)}
BOW_TIP_A = (14.75, 13.75)     # string end, upper limb tip
BOW_TIP_B = (1.25, 1.25)       # string end, lower limb tip
BOW_MID = (8.0, 7.5)           # middle of the resting string; the arrow flies toward the upper left from here
FWD = (-0.70711, 0.70711)      # the way the arrow points
BACK = (0.70711, -0.70711)     # the way the string is pulled
SIDE = (0.70711, 0.70711)      # along the string
ARROW_LENGTH = 10.5
CELL = 0.5
OFFSET = 0.125                 # keeps the new blocks off the 0.25 grid of the bow so no faces share a plane
# stage: how far the string is pulled, shaft colour, core colour, head colour, number of energy wisps
DRAW_STAGES = [
    dict(pull=1.8, shaft="deep", core=None,    head="mid",  wisps=3),
    dict(pull=3.8, shaft="mid",  core="lime",  head="lime", wisps=8),
    dict(pull=5.8, shaft="lime", core="white", head="pale", wisps=14),
]


def _cell(x, y):
    return (int(np.floor((x - OFFSET) / CELL)), int(np.floor((y - OFFSET) / CELL)))


def _line(a, b, step=0.1):
    n = max(1, int(np.hypot(b[0] - a[0], b[1] - a[1]) / step))
    return {_cell(a[0] + (b[0] - a[0]) * i / n, a[1] + (b[1] - a[1]) * i / n) for i in range(n + 1)}


def bow_draw_elements(stage):
    """Extra blocks for one drawn-bow stage: string pulled to the nock and the green energy arrow sitting on it.
    Every block is one 0.5 cell and no two overlap, so nothing can flicker."""
    cfg = DRAW_STAGES[stage]
    nock = (BOW_MID[0] + BACK[0] * cfg["pull"], BOW_MID[1] + BACK[1] * cfg["pull"])
    tip = (nock[0] + FWD[0] * ARROW_LENGTH, nock[1] + FWD[1] * ARROW_LENGTH)
    cells = {}                                                   # cell -> (palette colour, z from, z to)

    def put(cs, colour, z0, z1):
        for c in cs:
            cells[c] = (colour, z0, z1)

    def around(c, r):
        return {(c[0] + i, c[1] + j) for i in range(-r, r + 1) for j in range(-r, r + 1)}

    # the energy wisps floating beside the shaft (more of them the longer you draw), drawn first so the arrow covers them
    for k in range(cfg["wisps"]):
        t = 0.12 + 0.82 * ((k * 0.381966) % 1.0)
        side = (-1 if k % 2 else 1) * (1.05 + 0.35 * ((k * 7) % 3))
        along = t * ARROW_LENGTH
        x = nock[0] + FWD[0] * along + SIDE[0] * side
        y = nock[1] + FWD[1] * along + SIDE[1] * side
        put({_cell(x, y)}, "lime" if k % 3 else "pale", 7.8, 8.2)
    # string: limb tip -> nock -> limb tip
    put(_line(BOW_TIP_A, nock) | _line(nock, BOW_TIP_B), "string", 7.88, 8.12)
    # shaft (two blocks wide), core line, fletching at the nock, head at the tip
    shaft = set()
    for c in _line(nock, tip):
        shaft |= {c, (c[0] + 1, c[1])}
    put(shaft, cfg["shaft"], 7.68, 8.32)
    if cfg["core"]:
        put(_line((nock[0] + FWD[0] * 1.5, nock[1] + FWD[1] * 1.5), (tip[0] - FWD[0] * 1.2, tip[1] - FWD[1] * 1.2)),
            cfg["core"], 7.6, 8.4)
    for off in (1.0, 2.0):
        for sgn in (-1, 1):
            f = (nock[0] + FWD[0] * (0.9 + off) + SIDE[0] * 0.9 * sgn, nock[1] + FWD[1] * (0.9 + off) + SIDE[1] * 0.9 * sgn)
            put({_cell(*f)}, "dark" if stage == 0 else "mid", 7.68, 8.32)
    # arrowhead: a pointed triangle, wide at the back and ending in the tip
    head = set()
    for i in range(0, 26):
        a = i * 0.1
        for j in range(-12, 13):
            b = j * 0.1
            if abs(b) <= 1.25 * (a / 2.5):
                head.add(_cell(tip[0] - FWD[0] * a + SIDE[0] * b, tip[1] - FWD[1] * a + SIDE[1] * b))
    put(head, cfg["head"], 7.45, 8.55)
    if stage == 2:                                                # fully charged: a bigger glow round the tip
        ring = around(_cell(*tip), 2) - around(_cell(*tip), 1)
        put({c for n, c in enumerate(sorted(ring)) if n % 3 == 0}, "lime", 7.7, 8.3)

    elements = []
    for (ci, cj), (colour, z0, z1) in sorted(cells.items()):
        u, v = PAL[colour]
        uv = [u + 0.1, v + 0.1, u + 0.9, v + 0.9]
        x0, y0 = ci * CELL + OFFSET, cj * CELL + OFFSET
        elements.append({"from": [x0, y0, z0], "to": [x0 + CELL, y0 + CELL, z1],
                         "faces": {k: {"uv": list(uv), "texture": "#0"}
                                   for k in ("north", "east", "south", "west", "up", "down")}})
    return elements


def bow_item_definition():
    """Same layout as Minecraft's own bow: plain model, and while drawing one of three pulling models by how long it was held."""
    def model(name):
        return {"type": "minecraft:model", "model": f"fantasy_weapons:item/{name}"}
    return {"model": {
        "type": "minecraft:condition", "property": "minecraft:using_item",
        "on_false": model("vine_bow"),
        "on_true": {
            "type": "minecraft:range_dispatch", "property": "minecraft:use_duration", "scale": 0.05,   # 20 ticks = 1.0
            "entries": [{"threshold": 0.35, "model": model("vine_bow_pulling_1")},
                        {"threshold": 0.7, "model": model("vine_bow_pulling_2")}],
            "fallback": model("vine_bow_pulling_0")}}}


def write_json(path, data):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w") as fh:
        json.dump(data, fh, separators=(",", ":"))
        fh.write("\n")


def main():
    hands_default = hand_display()
    hands_bow = hand_display(base=BOW_BASE, grip=BOW_GRIP)
    lang = {}
    for weapon, label in WEAPONS.items():
        with open(os.path.join(SRC, weapon + ".json")) as fh:
            model = json.load(fh)
        model["display"].update(hands_bow if weapon == "vine_bow" else hands_default)
        write_json(os.path.join(RES, "models", "item", weapon + ".json"), model)
        if weapon == "vine_bow":
            write_json(os.path.join(RES, "items", weapon + ".json"), bow_item_definition())
            for stage in range(len(DRAW_STAGES)):
                drawn = dict(model)
                drawn["elements"] = model["elements"] + bow_draw_elements(stage)
                write_json(os.path.join(RES, "models", "item", f"vine_bow_pulling_{stage}.json"), drawn)
        else:
            write_json(os.path.join(RES, "items", weapon + ".json"),
                       {"model": {"type": "minecraft:model", "model": f"fantasy_weapons:item/{weapon}"}})
        lang[f"item.fantasy_weapons.{weapon}"] = label
        print(f"{weapon}: {len(model['elements'])} blocks")
    with open(os.path.join(RES, "lang", "en_us.json"), "w") as fh:
        json.dump(lang, fh, indent=2)
        fh.write("\n")


if __name__ == "__main__":
    main()
