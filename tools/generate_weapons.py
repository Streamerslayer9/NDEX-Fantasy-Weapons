#!/usr/bin/env python3
"""
NDEX Fantasy Weapons - weapon model generator.

Takes the original 3D voxel models in tools/source/models/ and writes the item models, item
definitions and English names into src/main/resources/assets/fantasy_weapons/, with every weapon
made longer when held in hand (HAND_LENGTH_SCALE) while the grip stays in the same spot.
The Vine Bow also uses Minecraft's own bow hold.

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
        write_json(os.path.join(RES, "items", weapon + ".json"),
                   {"model": {"type": "minecraft:model", "model": f"fantasy_weapons:item/{weapon}"}})
        lang[f"item.fantasy_weapons.{weapon}"] = label
        print(f"{weapon}: {len(model['elements'])} blocks")
    with open(os.path.join(RES, "lang", "en_us.json"), "w") as fh:
        json.dump(lang, fh, indent=2)
        fh.write("\n")


if __name__ == "__main__":
    main()
