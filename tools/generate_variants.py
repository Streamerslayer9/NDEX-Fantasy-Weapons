#!/usr/bin/env python3
"""
NDEX Fantasy Weapons - variant generator.

Reads the original 3D voxel models in tools/source/ and writes four versions of
every weapon into src/main/resources/assets/fantasy_weapons/:

    <weapon>_3d            the 3D model, no outline
    <weapon>_3d_outline    the 3D model with a 1-voxel black outline ring
    <weapon>_2d            flat 2D sprite (front view of the model), no outline
    <weapon>_2d_outline    flat 2D sprite with a 1-pixel black outline

It also makes every version longer when held in hand (HAND_LENGTH_SCALE) while
keeping the grip in the same spot in the hand.

Usage (from the repo root):   python3 tools/generate_variants.py
Needs:                        python3, numpy, pillow
"""
import json
import os
import numpy as np
from PIL import Image

# ----------------------------------------------------------------- settings
HAND_LENGTH_SCALE = 1.35   # how much bigger/longer weapons are in hand (1.0 = old size)
OUTLINE_PX = 1             # outline thickness in sprite pixels (1 px = 0.25 model units)
GRIP = (3.5, 3.5)          # model-space point (x, y) that is held in the hand
WEAPONS = ["violet_blade", "spiked_mace", "golden_trident",
           "silver_battle_axe", "shadow_battle_axe", "vine_bow"]
LABELS = {
    "violet_blade": "Violet Blade", "spiked_mace": "Spiked Mace",
    "golden_trident": "Golden Trident", "silver_battle_axe": "Silver Battle Axe",
    "shadow_battle_axe": "Shadow Battle Axe", "vine_bow": "Vine Bow",
}
VARIANTS = [("3d", "3D"), ("3d_outline", "3D Outline"),
            ("2d", "2D"), ("2d_outline", "2D Outline")]

# canvas: model units -0.25 .. 16.25 at 64 px per 16 units -> 66 x 66 px.
# The extra 1 px margin on every side leaves room for the outline ring.
PX = 0.25
LO = -PX
N = 66

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, "tools", "source")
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


# ------------------------------------------------------------ hand display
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

    A vertex is placed at  T + R * S * (v - centre).  Growing S from s0 to s1 would
    slide the grip away from the hand, so T is moved by -(s1-s0) * R * (grip - centre).
    The left-hand entries are mirrored by the game (rotation Y/Z and translation X flip),
    so the X part of the correction is negated for them.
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


# --------------------------------------------------------------- ray casting
def _rotmat_axis(r):
    a = np.radians(r["angle"]); c, s = np.cos(a), np.sin(a)
    if r["axis"] == "x":
        return np.array([[1, 0, 0], [0, c, -s], [0, s, c]])
    if r["axis"] == "y":
        return np.array([[c, 0, s], [0, 1, 0], [-s, 0, c]])
    return np.array([[c, -s, 0], [s, c, 0], [0, 0, 1]])


def cast_front(model, palette):
    """Look at the model from +Z. Returns colour (N,N,4), front depth, back depth.
    Row 0 is the lowest Y; flip with [::-1] to get image orientation."""
    col = np.zeros((N, N, 4), np.uint8)
    zf = np.full((N, N), -1e9)
    zb = np.full((N, N), 1e9)
    xs = LO + (np.arange(N) + 0.5) * PX
    for e in model["elements"]:
        f = np.array(e["from"], float); t = np.array(e["to"], float)
        R = o = None
        if "rotation" in e:
            R = _rotmat_axis(e["rotation"]); o = np.array(e["rotation"]["origin"], float)
        uv = e["faces"]["south"]["uv"]
        colour = palette.getpixel((int(uv[0]), int(uv[1])))
        corners = np.array([[x, y, z] for x in (f[0], t[0]) for y in (f[1], t[1]) for z in (f[2], t[2])])
        if R is not None:
            corners = (corners - o) @ R.T + o
        mn, mx = corners.min(0), corners.max(0)
        ix0 = max(0, int(np.floor((mn[0] - LO) / PX)) - 1); ix1 = min(N, int(np.ceil((mx[0] - LO) / PX)) + 1)
        iy0 = max(0, int(np.floor((mn[1] - LO) / PX)) - 1); iy1 = min(N, int(np.ceil((mx[1] - LO) / PX)) + 1)
        if ix0 >= ix1 or iy0 >= iy1:
            continue
        gx, gy = np.meshgrid(xs[ix0:ix1], xs[iy0:iy1])
        P = np.stack([gx, gy, np.zeros_like(gx)], -1)
        if R is not None:
            Pl = (P - o) @ R + o
            dl = np.array([0, 0, 1.0]) @ R
        else:
            Pl = P; dl = np.array([0, 0, 1.0])
        smin = np.full(gx.shape, -1e9); smax = np.full(gx.shape, 1e9); ok = np.ones(gx.shape, bool)
        for k in range(3):
            if abs(dl[k]) < 1e-9:
                ok &= (Pl[..., k] >= f[k]) & (Pl[..., k] <= t[k])
            else:
                s1 = (f[k] - Pl[..., k]) / dl[k]; s2 = (t[k] - Pl[..., k]) / dl[k]
                smin = np.maximum(smin, np.minimum(s1, s2)); smax = np.minimum(smax, np.maximum(s1, s2))
        ok &= smin <= smax
        sub_zf = zf[iy0:iy1, ix0:ix1]; sub_zb = zb[iy0:iy1, ix0:ix1]; sub_c = col[iy0:iy1, ix0:ix1]
        upd = ok & (smax > sub_zf)
        sub_c[upd] = colour
        sub_zf[:] = np.where(ok, np.maximum(sub_zf, smax), sub_zf)
        sub_zb[:] = np.where(ok, np.minimum(sub_zb, smin), sub_zb)
    return col, zf, zb


def ring(mask, thickness):
    """Cells that are empty but within `thickness` 4-neighbour steps of a filled cell."""
    cur = mask.copy()
    for _ in range(thickness):
        p = np.pad(cur, 1)
        cur = cur | p[:-2, 1:-1] | p[2:, 1:-1] | p[1:-1, :-2] | p[1:-1, 2:]
    return cur & ~mask


# ------------------------------------------------------------------ builders
def model_3d_outline_elements(mask, zf, zb, thickness):
    """Black voxels for the ring, each one as deep as the nearest weapon voxels."""
    rg = ring(mask, thickness)
    # depth range of the ring cell = union of depth ranges of the filled cells near it
    big_zf = np.where(mask, zf, -1e9); big_zb = np.where(mask, zb, 1e9)
    zf_r = big_zf.copy(); zb_r = big_zb.copy()
    for _ in range(thickness):
        p_f = np.pad(zf_r, 1, constant_values=-1e9); p_b = np.pad(zb_r, 1, constant_values=1e9)
        zf_r = np.maximum.reduce([zf_r, p_f[:-2, 1:-1], p_f[2:, 1:-1], p_f[1:-1, :-2], p_f[1:-1, 2:]])
        zb_r = np.minimum.reduce([zb_r, p_b[:-2, 1:-1], p_b[2:, 1:-1], p_b[1:-1, :-2], p_b[1:-1, 2:]])
    inset = 0.02  # keeps the black faces from z-fighting where the mace's rotated cubes overlap a ring cell
    elements = []
    for iy in range(N):
        ix = 0
        while ix < N:
            if not rg[iy, ix]:
                ix += 1; continue
            lo_z = round(float(zb_r[iy, ix]) + inset, 3); hi_z = round(float(zf_r[iy, ix]) - inset, 3)
            jx = ix
            while (jx + 1 < N and rg[iy, jx + 1]
                   and round(float(zb_r[iy, jx + 1]) + inset, 3) == lo_z
                   and round(float(zf_r[iy, jx + 1]) - inset, 3) == hi_z):
                jx += 1
            x0 = LO + ix * PX; x1 = LO + (jx + 1) * PX
            y0 = LO + iy * PX; y1 = y0 + PX
            face = {"uv": [0, 0, 16, 16], "texture": "#1"}
            elements.append({
                "from": [round(x0, 3), round(y0, 3), lo_z],
                "to": [round(x1, 3), round(y1, 3), hi_z],
                "faces": {k: dict(face) for k in ("north", "east", "south", "west", "up", "down")},
            })
            ix = jx + 1
    return elements


def sprite_image(col, mask, with_outline, thickness):
    img = col.copy()
    if with_outline:
        rg = ring(mask, thickness)
        img[rg] = (0, 0, 0, 255)
    return Image.fromarray(img[::-1])  # row 0 = top


def write_json(path, data):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w") as fh:
        json.dump(data, fh, indent=None, separators=(",", ":"))
        fh.write("\n")


def main():
    hands_default = hand_display()
    hands_bow = hand_display(base=BOW_BASE, grip=BOW_GRIP)
    lang = {}
    for weapon in WEAPONS:
        with open(os.path.join(SRC, "models", weapon + ".json")) as fh:
            src_model = json.load(fh)
        palette = Image.open(os.path.join(SRC, "textures", weapon + "_palette.png")).convert("RGBA")
        col, zf, zb = cast_front(src_model, palette)
        mask = col[..., 3] > 0

        hands = hands_bow if weapon == "vine_bow" else hands_default

        # --- 3D (no outline): the original model, longer in hand
        m3d = json.loads(json.dumps(src_model))
        m3d["display"].update({k: {kk: vv for kk, vv in v.items()} for k, v in hands.items()})
        write_json(os.path.join(RES, "models", "item", f"{weapon}_3d.json"), m3d)

        # --- 3D (outline): original voxels + black ring voxels
        m3o = json.loads(json.dumps(m3d))
        m3o["credit"] = m3d.get("credit", "") + " (with black outline)"
        m3o["textures"]["1"] = "fantasy_weapons:item/outline_black"
        m3o["elements"] = m3d["elements"] + model_3d_outline_elements(mask, zf, zb, OUTLINE_PX)
        write_json(os.path.join(RES, "models", "item", f"{weapon}_3d_outline.json"), m3o)

        # --- 2D sprites + flat models
        for variant, outline in (("2d", False), ("2d_outline", True)):
            ident = f"{weapon}_{variant}"
            sprite_image(col, mask, outline, OUTLINE_PX).save(
                os.path.join(RES, "textures", "item", ident + ".png"))
            write_json(os.path.join(RES, "models", "item", ident + ".json"), {
                "parent": "minecraft:item/handheld",
                "textures": {"layer0": f"fantasy_weapons:item/{ident}"},
                "display": hands,
            })

        for variant, label in VARIANTS:
            ident = f"{weapon}_{variant}"
            write_json(os.path.join(RES, "items", ident + ".json"),
                       {"model": {"type": "minecraft:model", "model": f"fantasy_weapons:item/{ident}"}})
            lang[f"item.fantasy_weapons.{ident}"] = f"{LABELS[weapon]} ({label})"

        print(f"{weapon}: {len(src_model['elements'])} voxels, "
              f"+{len(m3o['elements']) - len(m3d['elements'])} outline boxes, "
              f"sprite bounds ok={mask[0].sum() == 0 and mask[-1].sum() == 0 and mask[:, 0].sum() == 0 and mask[:, -1].sum() == 0}")

    # shared solid-black texture for the 3D outline
    Image.new("RGBA", (16, 16), (0, 0, 0, 255)).save(os.path.join(RES, "textures", "item", "outline_black.png"))
    with open(os.path.join(RES, "lang", "en_us.json"), "w") as fh:
        json.dump(lang, fh, indent=2)
        fh.write("\n")
    # the generated item list for the Java side
    print("hand display:", json.dumps(hands_default))
    print("bow hand display:", json.dumps(hands_bow))


if __name__ == "__main__":
    main()
