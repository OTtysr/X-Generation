"""
Exports all Phoenix Cyclops v2 assets into src/main/resources/assets/xgeneration/:
  1. PhoenixForce.bbmodel -> rig/phoenix_force.json + textures/entity/phoenix_force.png
  2. PhoenixPixel.bbmodel ->
       - rig/phoenix_cyclops_overlay.json + textures/armor/phoenix_cyclops.png (3D flaming chest & shoulder mantle)
       - rig/phoenix_visor_mesh.json + textures/armor/phoenix_cyclops_skin.png (exact 54-quad Gold-Red V-Visor)
       - animations/phoenix_cyclops.json (ALL 18 exact Blockbench animations!)
  3. DarkPhoenixCyclops.bbmodel ->
       - rig/dark_phoenix_cyclops.json + textures/armor/dark_phoenix_cyclops.png (full glowing cyan-white Dark Phoenix form)
       - rig/dark_phoenix_visor_mesh.json + textures/armor/dark_phoenix_skin.png (exact 38-quad Ruby V visor)
  4. Crisp 16x16 item icons: phoenix_cyclops_icon.png, cosmic_energy_core.png
"""
from __future__ import annotations

import base64
import io
import json
import math
import shutil
from pathlib import Path
from PIL import Image

ROOT = Path(__file__).resolve().parent.parent
PF_DIR = ROOT / "art" / "effects" / "phoenix-force"
CY_DIR = ROOT / "art" / "characters" / "cyclops-y-harness"
PC_DIR = ROOT / "art" / "characters" / "phoenix-cyclops" / "skin"
DP_DIR = ROOT / "art" / "characters" / "dark-phoenix-cyclops"
ASSETS = ROOT / "src" / "main" / "resources" / "assets" / "xgeneration"


class BoxUvPacker:
    def __init__(self, src: Image.Image, size: int = 512) -> None:
        self.src = src.convert("RGBA")
        self.size = size
        self.atlas = Image.new("RGBA", (self.size, self.size), (0, 0, 0, 0))
        self.cur_x = 0
        self.cur_y = 0
        self.row_h = 0
        self.cache: dict[tuple, tuple[int, int]] = {}

    def _crop_face(self, uv: list[float], out_w: int, out_h: int) -> Image.Image:
        u1, v1, u2, v2 = [float(v) for v in uv]
        flip_x = u2 < u1
        flip_y = v2 < v1
        x0, x1 = min(u1, u2), max(u1, u2)
        y0, y1 = min(v1, v2), max(v1, v2)
        ix0 = max(0, min(self.src.width - 1, int(math.floor(x0))))
        iy0 = max(0, min(self.src.height - 1, int(math.floor(y0))))
        ix1 = max(ix0 + 1, min(self.src.width, int(math.ceil(x1))))
        iy1 = max(iy0 + 1, min(self.src.height, int(math.ceil(y1))))
        crop = self.src.crop((ix0, iy0, ix1, iy1))
        if flip_x:
            crop = crop.transpose(Image.Transpose.FLIP_LEFT_RIGHT)
        if flip_y:
            crop = crop.transpose(Image.Transpose.FLIP_TOP_BOTTOM)
        if crop.size != (out_w, out_h):
            resample = Image.Resampling.LANCZOS if (crop.width > out_w * 1.6 or crop.height > out_h * 1.6) else Image.Resampling.NEAREST
            crop = crop.resize((out_w, out_h), resample)
        return crop

    def alloc(self, faces: dict, dx: int, dy: int, dz: int) -> tuple[int, int]:
        key = (
            dx, dy, dz,
            tuple((k, tuple(round(float(x), 2) for x in faces[k]["uv"])) for k in sorted(faces.keys()) if "uv" in faces[k])
        )
        if key in self.cache:
            return self.cache[key]

        tile_w = 2 * dz + 2 * dx
        tile_h = dz + dy
        if self.cur_x + tile_w > self.size:
            self.cur_x = 0
            self.cur_y += self.row_h + 2
            self.row_h = 0
        if self.cur_y + tile_h > self.size:
            raise RuntimeError(f"Atlas {self.size}x{self.size} overflow while packing UVs")

        u, v = self.cur_x, self.cur_y
        self.cur_x += tile_w + 2
        self.row_h = max(self.row_h, tile_h)

        placements = [
            ("east", u, v + dz, dz, dy),
            ("north", u + dz, v + dz, dx, dy),
            ("west", u + dz + dx, v + dz, dz, dy),
            ("south", u + 2 * dz + dx, v + dz, dx, dy),
            ("up", u + dz, v, dx, dz),
            ("down", u + dz + dx, v, dx, dz),
        ]
        for face_name, px, py, fw, fh in placements:
            f = faces.get(face_name)
            if not f or "uv" not in f:
                continue
            crop = self._crop_face(f["uv"], max(1, fw), max(1, fh))
            self.atlas.paste(crop, (px, py))

        self.cache[key] = (u, v)
        return u, v


def bb_to_mc(pt: list[float]) -> list[float]:
    return [-float(pt[0]), 24.0 - float(pt[1]), float(pt[2])]


def bb_rot_to_mc(rot: list[float] | None) -> list[float]:
    if not rot:
        return [0.0, 0.0, 0.0]
    return [-math.radians(float(rot[0])), -math.radians(float(rot[1])), math.radians(float(rot[2]))]


def load_embedded_texture(model: dict, fallback_path: Path | None = None) -> Image.Image:
    for t in model.get("textures", []):
        src = t.get("source", "")
        if src.startswith("data:image"):
            raw = base64.b64decode(src.split(",", 1)[1])
            return Image.open(io.BytesIO(raw)).convert("RGBA")
    if fallback_path and fallback_path.exists():
        return Image.open(fallback_path).convert("RGBA")
    raise FileNotFoundError("No texture found in bbmodel or fallback path")


def make_cube_entry(el: dict, parent_mc: list[float], packer: BoxUvPacker) -> dict:
    f = [float(x) for x in el["from"]]
    t = [float(x) for x in el["to"]]
    orig = [float(x) for x in el.get("origin", [0, 0, 0])]
    rot = el.get("rotation")

    mc_x0, mc_x1 = -t[0], -f[0]
    mc_y0, mc_y1 = 24.0 - t[1], 24.0 - f[1]
    mc_z0, mc_z1 = f[2], t[2]
    sx, sy, sz = mc_x1 - mc_x0, mc_y1 - mc_y0, mc_z1 - mc_z0
    dx = max(1, int(round(sx)))
    dy = max(1, int(round(sy)))
    dz = max(1, int(round(sz)))
    u, v = packer.alloc(el.get("faces", {}), dx, dy, dz)

    # SuitRig supports fractional sizes via integer box (dx,dy,dz) + per-axis CubeDeformation!
    inf_x = (sx - dx) * 0.5
    inf_y = (sy - dy) * 0.5
    inf_z = (sz - dz) * 0.5

    if rot and any(abs(float(a)) > 1e-4 for a in rot):
        pivot_mc = bb_to_mc(orig)
        ox = mc_x0 - pivot_mc[0] + inf_x
        oy = mc_y0 - pivot_mc[1] + inf_y
        oz = mc_z0 - pivot_mc[2] + inf_z
        return {
            "rotated": True,
            "pivot": [
                round(pivot_mc[0] - parent_mc[0], 4),
                round(pivot_mc[1] - parent_mc[1], 4),
                round(pivot_mc[2] - parent_mc[2], 4),
                *[round(r, 5) for r in bb_rot_to_mc(rot)],
            ],
            "cube": [u, v, round(ox, 4), round(oy, 4), round(oz, 4), dx, dy, dz,
                     round(inf_x, 4), round(inf_y, 4), round(inf_z, 4)],
        }
    ox = mc_x0 - parent_mc[0] + inf_x
    oy = mc_y0 - parent_mc[1] + inf_y
    oz = mc_z0 - parent_mc[2] + inf_z
    return {
        "rotated": False,
        "cube": [u, v, round(ox, 4), round(oy, 4), round(oz, 4), dx, dy, dz,
                 round(inf_x, 4), round(inf_y, 4), round(inf_z, 4)],
    }


def export_phoenix_force() -> None:
    model = json.loads((PF_DIR / "PhoenixForce.bbmodel").read_text(encoding="utf-8"))
    tex = load_embedded_texture(model, PF_DIR / "PhoenixForce.png")
    packer = BoxUvPacker(tex, size=1024)

    elem_by_uuid = {e["uuid"]: e for e in model.get("elements", [])}
    group_by_uuid = {g["uuid"]: g for g in model.get("groups", [])}

    def build_group(node: dict, parent_mc: list[float], idx_counter: list[int]) -> dict:
        gmeta = group_by_uuid.get(node.get("uuid"), node)
        gname = gmeta.get("name", f"g{idx_counter[0]}").lower().replace(" ", "_")
        orig_bb = gmeta.get("origin", [0, 0, 0])
        orig_mc = bb_to_mc(orig_bb)
        rot_mc = bb_rot_to_mc(gmeta.get("rotation"))

        part = {
            "name": gname,
            "pivot": [
                round(orig_mc[0] - parent_mc[0], 4),
                round(orig_mc[1] - parent_mc[1], 4),
                round(orig_mc[2] - parent_mc[2], 4),
                *[round(r, 5) for r in rot_mc],
            ],
            "cubes": [],
            "children": [],
        }

        for ch in node.get("children", []):
            if isinstance(ch, str):
                el = elem_by_uuid.get(ch)
                if not el or el.get("type", "cube") != "cube" or not el.get("visibility", True):
                    continue
                ce = make_cube_entry(el, orig_mc, packer)
                if ce["rotated"]:
                    idx_counter[0] += 1
                    part["children"].append({
                        "name": f"c_{idx_counter[0]}",
                        "pivot": ce["pivot"],
                        "cubes": [ce["cube"]],
                        "children": [],
                    })
                else:
                    part["cubes"].append(ce["cube"])
            elif isinstance(ch, dict):
                part["children"].append(build_group(ch, orig_mc, idx_counter))
        return part

    counter = [0]
    root_children = [build_group(node, [0.0, 0.0, 0.0], counter) for node in model.get("outliner", []) if isinstance(node, dict)]
    rig_data = {"texture_size": packer.size, "parts": root_children}

    rig_out = ASSETS / "rig" / "phoenix_force.json"
    tex_out = ASSETS / "textures" / "entity" / "phoenix_force.png"
    rig_out.parent.mkdir(parents=True, exist_ok=True)
    tex_out.parent.mkdir(parents=True, exist_ok=True)
    rig_out.write_text(json.dumps(rig_data, separators=(",", ":")), encoding="utf-8")
    packer.atlas.save(tex_out)
    print(f"[OK] PhoenixForce: {len(elem_by_uuid)} cubes -> {rig_out.name} & {tex_out.name}")


def export_visor_mesh(model: dict, mesh_name: str, out_json: Path, out_skin: Path, tex: Image.Image) -> None:
    tex_w, tex_h = tex.size
    out_skin.parent.mkdir(parents=True, exist_ok=True)
    tex.save(out_skin)

    mesh = next(e for e in model["elements"] if e.get("type") == "mesh" and e.get("name") == mesh_name)
    m_orig = [float(x) for x in mesh.get("origin", [0, 27, 0])]
    verts = mesh["vertices"]
    quads = []
    for fdata in mesh["faces"].values():
        vids = fdata["vertices"]
        uv_map = fdata["uv"]
        pts = []
        for vid in vids:
            v = verts[vid]
            bx = m_orig[0] + float(v[0])
            by = m_orig[1] + float(v[1])
            bz = m_orig[2] + float(v[2])
            mx = -bx / 16.0
            my = (24.0 - by) / 16.0
            mz = bz / 16.0
            u, vv = uv_map[vid]
            pts.append([round(mx, 5), round(my, 5), round(mz, 5), round(float(u) / tex_w, 5), round(float(vv) / tex_h, 5)])
        if len(pts) == 3:
            pts.append(pts[2])
        if len(pts) == 4:
            quads.append(pts)

    out_json.parent.mkdir(parents=True, exist_ok=True)
    out_json.write_text(json.dumps({"quads": quads}, separators=(",", ":")), encoding="utf-8")
    print(f"[OK] Visor mesh '{mesh_name}': {len(quads)} quads -> {out_json.name}")


def collect_group_elements(model: dict) -> dict[str, list[dict]]:
    elem_by_uuid = {e["uuid"]: e for e in model.get("elements", [])}
    group_by_uuid = {g["uuid"]: g for g in model.get("groups", [])}
    out: dict[str, list[dict]] = {}

    def walk(node: dict, top_limb: str | None = None) -> None:
        gmeta = group_by_uuid.get(node.get("uuid"), node)
        gname = gmeta.get("name", "")
        cur_limb = top_limb
        if gname in ("Head", "Body", "Right Arm", "Left Arm", "Right Leg", "Left Leg"):
            cur_limb = gname
        for ch in node.get("children", []):
            if isinstance(ch, str):
                el = elem_by_uuid.get(ch)
                if el and cur_limb:
                    out.setdefault(cur_limb, []).append(el)
            elif isinstance(ch, dict):
                walk(ch, cur_limb)

    for node in model.get("outliner", []):
        if isinstance(node, dict):
            walk(node, None)
    return out


def export_split_suit_rig(model: dict, tex: Image.Image, atlas_size: int, rig_name: str, tex_name: str) -> None:
    """Exports full 6-limb SuitRig with legs split cleanly at y=4 into leggings (y>=4) and boots (y<4)."""
    packer = BoxUvPacker(tex, size=atlas_size)
    by_limb = collect_group_elements(model)

    part_defs: dict[str, tuple[list[float], list, list]] = {
        "head": ([0.0, 0.0, 0.0], [], []),
        "body": ([0.0, 0.0, 0.0], [], []),
        "right_arm": ([-5.0, 2.0, 0.0], [], []),
        "left_arm": ([5.0, 2.0, 0.0], [], []),
        "right_leg": ([-2.0, 12.0, 0.0], [], []),
        "left_leg": ([2.0, 12.0, 0.0], [], []),
        "right_boot": ([-2.0, 12.0, 0.0], [], []),
        "left_boot": ([2.0, 12.0, 0.0], [], []),
    }

    def add_el(target_key: str, el: dict, cidx: list[int]) -> None:
        pivot_mc, cubes, children = part_defs[target_key]
        ce = make_cube_entry(el, pivot_mc, packer)
        if ce["rotated"]:
            cidx[0] += 1
            children.append({"name": f"c_{cidx[0]}", "pivot": ce["pivot"], "cubes": [ce["cube"]], "children": []})
        else:
            cubes.append(ce["cube"])

    def split_leg_cube(el: dict, split_y: float = 4.0) -> tuple[dict | None, dict | None]:
        """Splits a vertical leg cube cleanly at split_y into (lower_boot, upper_leg) with exact proportional UVs."""
        y0, y1 = float(el["from"][1]), float(el["to"][1])
        if y1 <= split_y + 1e-4:
            return el, None
        if y0 >= split_y - 1e-4:
            return None, el
        frac = (split_y - y0) / (y1 - y0)
        low = json.loads(json.dumps(el))
        high = json.loads(json.dumps(el))
        low["to"][1] = split_y
        high["from"][1] = split_y
        for side in ("north", "south", "east", "west"):
            f = el.get("faces", {}).get(side)
            if not f or "uv" not in f:
                continue
            u1, v1, u2, v2 = [float(x) for x in f["uv"]]
            # Top of cube is v1, bottom is v2; split_y is (1 - frac) down from top
            vmid = v1 + (v2 - v1) * (1.0 - frac)
            high["faces"][side]["uv"] = [u1, v1, u2, vmid]
            low["faces"][side]["uv"] = [u1, vmid, u2, v2]
        return low, high

    limb_map = {
        "Head": "head",
        "Body": "body",
        "Right Arm": "right_arm",
        "Left Arm": "left_arm",
    }
    cidx = [0]
    total = 0
    for limb, elems in by_limb.items():
        for el in elems:
            if el.get("type", "cube") != "cube" or not el.get("visibility", True):
                continue
            if limb in limb_map:
                add_el(limb_map[limb], el, cidx)
                total += 1
            elif limb in ("Right Leg", "Left Leg"):
                boot_key = "right_boot" if limb == "Right Leg" else "left_boot"
                leg_key = "right_leg" if limb == "Right Leg" else "left_leg"
                low, high = split_leg_cube(el, 4.0)
                if low is not None:
                    add_el(boot_key, low, cidx)
                    total += 1
                if high is not None:
                    add_el(leg_key, high, cidx)
                    total += 1

    parts = [
        {"name": pname, "pivot": [0.0, 0.0, 0.0, 0.0, 0.0, 0.0], "cubes": cubes, "children": children}
        for pname, (_, cubes, children) in part_defs.items()
    ]
    rig_out = ASSETS / "rig" / f"{rig_name}.json"
    tex_out = ASSETS / "textures" / "armor" / f"{tex_name}.png"
    rig_out.parent.mkdir(parents=True, exist_ok=True)
    tex_out.parent.mkdir(parents=True, exist_ok=True)
    rig_out.write_text(json.dumps({"texture_size": packer.size, "parts": parts}, separators=(",", ":")), encoding="utf-8")
    packer.atlas.save(tex_out)
    print(f"[OK] Full split suit '{rig_name}': {total} cubes -> {rig_out.name} & {tex_out.name}")


def export_phoenix_pixel_and_animations() -> None:
    model = json.loads((PC_DIR / "PhoenixPixel.bbmodel").read_text(encoding="utf-8"))
    tex = load_embedded_texture(model, PC_DIR / "PhoenixCyclops-64.png")

    # 1. Full PhoenixPixel suit rig (for Phoenix Cyclops cosmetic armor!)
    export_split_suit_rig(model, tex, 512, "phoenix_cyclops_full", "phoenix_cyclops_full")

    # 2. Exact 54-quad Gold-Red V-Visor mesh
    export_visor_mesh(
        model,
        "Continuous V visor",
        ASSETS / "rig" / "phoenix_visor_mesh.json",
        ASSETS / "textures" / "armor" / "phoenix_cyclops_skin.png",
        tex,
    )

    # 3. Export ALL 18 exact Blockbench animations!
    anim_out_map = {}
    for anim in model.get("animations", []):
        aname = anim["name"]
        bones_out = {}
        for _, ba in anim.get("animators", {}).items():
            bname = ba.get("name")
            if not bname:
                continue
            channels: dict[str, list[dict]] = {}
            for kf in ba.get("keyframes", []):
                ch = kf.get("channel")
                if ch not in ("rotation", "position"):
                    continue
                dp = kf.get("data_points", [{}])[0]
                channels.setdefault(ch, []).append({
                    "t": round(float(kf.get("time", 0.0)), 4),
                    "i": kf.get("interpolation", "linear"),
                    "v": [
                        round(float(dp.get("x", 0.0)), 3),
                        round(float(dp.get("y", 0.0)), 3),
                        round(float(dp.get("z", 0.0)), 3),
                    ],
                })
            for ch, arr in channels.items():
                arr.sort(key=lambda item: item["t"])
            if channels:
                bones_out[bname] = channels
        anim_out_map[aname] = {
            "length": round(float(anim.get("length", 1.0)), 4),
            "loop": anim.get("loop", "once"),
            "bones": bones_out,
        }

    anim_file = ASSETS / "animations" / "phoenix_cyclops.json"
    anim_file.parent.mkdir(parents=True, exist_ok=True)
    anim_file.write_text(json.dumps(anim_out_map, separators=(",", ":")), encoding="utf-8")
    print(f"[OK] Exported {len(anim_out_map)} exact Blockbench animations -> {anim_file.name}")


def export_dark_phoenix() -> None:
    model = json.loads((DP_DIR / "DarkPhoenixCyclops.bbmodel").read_text(encoding="utf-8"))
    tex = load_embedded_texture(model)

    # Full DarkPhoenixCyclops suit rig (with legs/boots cleanly split!)
    export_split_suit_rig(model, tex, 1024, "dark_phoenix_cyclops", "dark_phoenix_cyclops")

    # Exact 38-quad Crimson-Gold Ruby V Visor mesh
    export_visor_mesh(
        model,
        "Ruby V",
        ASSETS / "rig" / "dark_phoenix_visor_mesh.json",
        ASSETS / "textures" / "armor" / "dark_phoenix_skin.png",
        tex,
    )


def make_icons() -> None:
    item_dir = ASSETS / "textures" / "item"
    item_dir.mkdir(parents=True, exist_ok=True)

    # 1. Phoenix Cyclops Emblem Icon (16x16 fiery gold-crimson phoenix bird)
    icon = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    px = icon.load()
    rows = [
        "................",
        ".OO..........OO.",
        ".OYY..RR..YYO...",
        "..OYYRYYRYYO....",
        "..ORRYWWYRRO....",
        "...ORWWWWRO.....",
        "....RRWWRR......",
        ".....RRRR.......",
        "....RRYYRR......",
        "...RRYYYYRR.....",
        "....OORROO......",
        ".....OOOO.......",
        "......YY........",
        ".....Y..Y.......",
        "................",
        "................",
    ]
    pal = {"R": (220, 42, 24, 255), "O": (255, 118, 22, 255), "Y": (255, 212, 54, 255), "W": (255, 252, 224, 255)}
    for y, row in enumerate(rows):
        for x, ch in enumerate(row):
            if ch in pal:
                px[x, y] = pal[ch]
    icon.save(item_dir / "phoenix_cyclops_icon.png")

    # 2. Cosmic Energy Core Icon (16x16 radiant star core)
    core = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    cpx = core.load()
    for y in range(16):
        for x in range(16):
            dx, dy = abs(x - 7.5), abs(y - 7.5)
            d = math.hypot(dx, dy)
            star = (dx < 1.3 and dy < 6.8) or (dy < 1.3 and dx < 6.8)
            if d < 2.2:
                cpx[x, y] = (255, 255, 242, 255)
            elif star or d < 3.6:
                cpx[x, y] = (255, 215, 72, 255)
            elif d < 5.3:
                cpx[x, y] = (255, 96, 26, 255)
            elif d < 6.6 and (dx + dy) < 8.4:
                cpx[x, y] = (146, 22, 54, 235)
    core.save(item_dir / "cosmic_energy_core.png")

    def draw_sprite(fname: str, rows: list[str], pal: dict[str, tuple[int, int, int, int]]) -> None:
        img = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
        p = img.load()
        for y, row in enumerate(rows):
            for x, ch in enumerate(row):
                if ch in pal:
                    p[x, y] = pal[ch]
        img.save(item_dir / fname)

    # 3. Cyclops Classic Suit Icons (Blue / Navy / Gold / Ruby)
    cyc_pal = {
        "D": (22, 34, 68, 255),
        "B": (38, 66, 134, 255),
        "L": (68, 106, 186, 255),
        "Y": (244, 200, 44, 255),
        "G": (188, 138, 22, 255),
        "R": (236, 36, 44, 255),
        "W": (255, 164, 150, 255),
    }
    # 4. Phoenix Cyclops Suit Icons (Obsidian / Crimson / Flame Orange / Gold)
    phx_pal = {
        "D": (22, 18, 30, 255),
        "B": (38, 32, 52, 255),
        "L": (208, 42, 28, 255),
        "Y": (255, 204, 48, 255),
        "G": (246, 110, 24, 255),
        "R": (238, 38, 26, 255),
        "W": (255, 244, 186, 255),
    }

    helmet_rows = [
        "................",
        "....DDDDDDDD....",
        "...DBBBBBBBBD...",
        "..DBLLLLLLLLBD..",
        "..DBBBBBBBBBBD..",
        "..DYYYYYYYYYYD..",
        "..DYRRWWWWRRYD..",
        "..DGGGGGGGGGGD..",
        "..DBB......BBD..",
        "..DBB......BBD..",
        "...DD......DD...",
        "................",
        "................",
        "................",
        "................",
        "................",
    ]
    chest_rows = [
        "................",
        "..DDD......DDD..",
        ".DBBBD....DBBBD.",
        ".DBLBBDDDDDBBLD.",
        ".DBBBYYYYYYBBBD.",
        ".DBBBLYGGYLBBBD.",
        ".DBB.DYYYYD.BBD.",
        "..DD.DBGYBD.DD..",
        ".....DBYYBD.....",
        ".....DBLLBD.....",
        ".....DBBBBD.....",
        ".....DYYYYD.....",
        ".....DGGGGD.....",
        "......DDDD......",
        "................",
        "................",
    ]
    legs_rows = [
        "................",
        "...DDDDDDDDDD...",
        "...DYYYYYYYYD...",
        "...DGGGGGGGGD...",
        "...DBBBBBBBBD...",
        "...DBLLBBLLBD...",
        "...DBBBDDDBBD...",
        "...DBBD..DBBD...",
        "...DBBD..DBBD...",
        "...DBBD..DBBD...",
        "...DYYD..DYYD...",
        "...DBBD..DBBD...",
        "...DBBD..DBBD...",
        "....DD....DD....",
        "................",
        "................",
    ]
    boots_rows = [
        "................",
        "................",
        "................",
        "................",
        "................",
        "...DDD....DDD...",
        "...DYD....DYD...",
        "...DGD....DGD...",
        "...DBD....DBD...",
        "..DBBD....DBBD..",
        ".DYYBD....DBYYD.",
        ".DLLBD....DBLLD.",
        ".DDDDD....DDDDD.",
        "................",
        "................",
        "................",
    ]
    for prefix, pal in [("cyclops", cyc_pal), ("phoenix_cyclops", phx_pal)]:
        draw_sprite(f"{prefix}_helmet.png", helmet_rows, pal)
        draw_sprite(f"{prefix}_chestplate.png", chest_rows, pal)
        draw_sprite(f"{prefix}_leggings.png", legs_rows, pal)
        draw_sprite(f"{prefix}_boots.png", boots_rows, pal)
    print("[OK] Generated 16x16 icons for Cosmic Core + Cyclops & Phoenix Cyclops 4-piece suits")


def export_cyclops_suit() -> None:
    """Exports the edited Cyclops - Y Harness.bbmodel into a dedicated cosmetic suit rig/texture
    (cyclops_suit.json + cyclops_suit.png) with transparent face/hair cutout & clean leg/boot split at y=5,
    while keeping the NPC rig/cyclops.json + cyclops.png intact with Scott's full face!"""
    model = json.loads((CY_DIR / "Cyclops - Y Harness.bbmodel").read_text(encoding="utf-8"))
    tex = load_embedded_texture(model)

    # Start from a 256x256 atlas with the 128x128 base texture pasted at (0,0) so native box_uv cubes stay 100% lossless!
    packer = BoxUvPacker(tex, size=256)
    packer.atlas.paste(tex, (0, 0))
    packer.cur_x = 132
    packer.cur_y = 0
    packer.row_h = 0

    orig_alloc = packer.alloc

    def alloc_outside_base(faces: dict, dx: int, dy: int, dz: int) -> tuple[int, int]:
        tile_w = 2 * dz + 2 * dx
        if packer.cur_x + tile_w > packer.size:
            packer.cur_x = 0
            packer.cur_y += packer.row_h + 2
            packer.row_h = 0
            if packer.cur_y < 130:
                packer.cur_y = 132
        return orig_alloc(faces, dx, dy, dz)

    packer.alloc = alloc_outside_base  # type: ignore[method-assign]

    elem_by_uuid = {e["uuid"]: e for e in model.get("elements", [])}
    group_by_uuid = {g["uuid"]: g for g in model.get("groups", [])}

    part_defs: dict[str, tuple[list[float], list, list]] = {
        "head": ([0.0, 0.0, 0.0], [], []),
        "body": ([0.0, 0.0, 0.0], [], []),
        "right_arm": ([-5.0, 2.0, 0.0], [], []),
        "left_arm": ([5.0, 2.0, 0.0], [], []),
        "right_leg": ([-1.9, 12.0, 0.0], [], []),
        "left_leg": ([1.9, 12.0, 0.0], [], []),
        "right_boot": ([-1.9, 12.0, 0.0], [], []),
        "left_boot": ([1.9, 12.0, 0.0], [], []),
    }

    limb_map = {
        "Head": "head",
        "Body": "body",
        "Right Arm": "right_arm",
        "Left Arm": "left_arm",
        "Right Leg": "right_leg",
        "Left Leg": "left_leg",
    }

    buckets: dict[str, list[dict]] = {k: [] for k in limb_map.values()}

    def walk(nodes: list, cur_part: str | None) -> None:
        for node in nodes:
            if isinstance(node, dict):
                gmeta = group_by_uuid.get(node.get("uuid"), node)
                gname = gmeta.get("name", "")
                nxt = limb_map.get(gname, cur_part)
                walk(node.get("children", []), nxt)
            elif isinstance(node, str) and node in elem_by_uuid:
                el = elem_by_uuid[node]
                if el.get("type", "cube") != "cube" or not el.get("visibility", True):
                    continue
                target = cur_part
                if target is None:
                    cx = (float(el["from"][0]) + float(el["to"][0])) * 0.5
                    target = "right_leg" if cx >= 0.0 else "left_leg"
                buckets[target].append(el)

    walk(model.get("outliner", []), None)

    def make_cyclops_cube(el: dict, parent_mc: list[float], force_pack: bool = False) -> dict:
        f = [float(x) for x in el["from"]]
        t = [float(x) for x in el["to"]]
        orig = [float(x) for x in el.get("origin", [0, 0, 0])]
        rot = el.get("rotation")
        has_rot = rot is not None and any(abs(float(a)) > 1e-4 for a in rot)

        mc_x0, mc_x1 = -t[0], -f[0]
        mc_y0, mc_y1 = 24.0 - t[1], 24.0 - f[1]
        mc_z0, mc_z1 = f[2], t[2]
        sx, sy, sz = mc_x1 - mc_x0, mc_y1 - mc_y0, mc_z1 - mc_z0
        inf = float(el.get("inflate") or 0.0)

        uv_off = None if force_pack else el.get("uv_offset")
        if uv_off is not None:
            u, v = int(uv_off[0]), int(uv_off[1])
            dx = max(1, int(math.floor(sx + 1e-6)))
            dy = max(1, int(math.floor(sy + 1e-6)))
            dz = max(1, int(math.floor(sz + 1e-6)))
        elif not force_pack and el.get("name") == "Head" and abs(sx - 8.0) < 1e-3 and abs(sy - 8.0) < 1e-3 and abs(sz - 8.0) < 1e-3:
            u, v = 0, 0
            dx, dy, dz = 8, 8, 8
        else:
            dx = max(1, int(round(sx)))
            dy = max(1, int(round(sy)))
            dz = max(1, int(round(sz)))
            u, v = packer.alloc(el.get("faces", {}), dx, dy, dz)

        inf_x = (sx - dx) * 0.5 + inf
        inf_y = (sy - dy) * 0.5 + inf
        inf_z = (sz - dz) * 0.5 + inf

        if has_rot:
            pivot_mc = bb_to_mc(orig)
            ox = mc_x0 - pivot_mc[0] + (sx - dx) * 0.5
            oy = mc_y0 - pivot_mc[1] + (sy - dy) * 0.5
            oz = mc_z0 - pivot_mc[2] + (sz - dz) * 0.5
            return {
                "rotated": True,
                "pivot": [
                    round(pivot_mc[0] - parent_mc[0], 4),
                    round(pivot_mc[1] - parent_mc[1], 4),
                    round(pivot_mc[2] - parent_mc[2], 4),
                    *[round(r, 5) for r in bb_rot_to_mc(rot)],
                ],
                "cube": [u, v, round(ox, 4), round(oy, 4), round(oz, 4), dx, dy, dz,
                         round(inf_x, 4), round(inf_y, 4), round(inf_z, 4)],
            }
        ox = mc_x0 - parent_mc[0] + (sx - dx) * 0.5
        oy = mc_y0 - parent_mc[1] + (sy - dy) * 0.5
        oz = mc_z0 - parent_mc[2] + (sz - dz) * 0.5
        return {
            "rotated": False,
            "cube": [u, v, round(ox, 4), round(oy, 4), round(oz, 4), dx, dy, dz,
                     round(inf_x, 4), round(inf_y, 4), round(inf_z, 4)],
        }

    def split_leg_cube(el: dict, split_y: float = 5.0) -> tuple[dict | None, dict | None, bool]:
        y0, y1 = float(el["from"][1]), float(el["to"][1])
        if y1 <= split_y + 1e-4:
            return el, None, False
        if y0 >= split_y - 1e-4:
            return None, el, False
        frac = (split_y - y0) / (y1 - y0)
        low = json.loads(json.dumps(el))
        high = json.loads(json.dumps(el))
        low["to"][1] = split_y
        high["from"][1] = split_y
        for side in ("north", "south", "east", "west"):
            f = el.get("faces", {}).get(side)
            if not f or "uv" not in f:
                continue
            u1, v1, u2, v2 = [float(x) for x in f["uv"]]
            vmid = v1 + (v2 - v1) * (1.0 - frac)
            high["faces"][side]["uv"] = [u1, v1, u2, vmid]
            low["faces"][side]["uv"] = [u1, vmid, u2, v2]
        return low, high, True

    cidx = [0]
    total = 0

    def add_el(target_key: str, el: dict, force_pack: bool = False) -> None:
        nonlocal total
        pivot_mc, cubes, children = part_defs[target_key]
        ce = make_cyclops_cube(el, pivot_mc, force_pack=force_pack)
        if ce["rotated"]:
            cidx[0] += 1
            children.append({"name": f"c_{cidx[0]}", "pivot": ce["pivot"], "cubes": [ce["cube"]], "children": []})
        else:
            cubes.append(ce["cube"])
        total += 1

    for part_key, elems in buckets.items():
        if part_key in ("right_leg", "left_leg"):
            boot_key = "right_boot" if part_key == "right_leg" else "left_boot"
            for el in elems:
                low, high, was_split = split_leg_cube(el, 5.0)
                if low is not None:
                    add_el(boot_key, low, force_pack=was_split)
                if high is not None:
                    add_el(part_key, high, force_pack=was_split)
        else:
            for el in elems:
                add_el(part_key, el, force_pack=False)

    parts = [
        {"name": pname, "pivot": [0.0, 0.0, 0.0, 0.0, 0.0, 0.0], "cubes": cubes, "children": children}
        for pname, (_, cubes, children) in part_defs.items()
    ]
    rig_out = ASSETS / "rig" / "cyclops_suit.json"
    tex_out = ASSETS / "textures" / "armor" / "cyclops_suit.png"
    rig_out.parent.mkdir(parents=True, exist_ok=True)
    tex_out.parent.mkdir(parents=True, exist_ok=True)
    rig_out.write_text(json.dumps({"texture_size": packer.size, "parts": parts}, separators=(",", ":")), encoding="utf-8")
    packer.atlas.save(tex_out)
    print(f"[OK] Cyclops cosmetic suit: {total} cubes -> {rig_out.name} & {tex_out.name}")


if __name__ == "__main__":
    export_phoenix_force()
    export_cyclops_suit()
    export_phoenix_pixel_and_animations()
    export_dark_phoenix()
    make_icons()
