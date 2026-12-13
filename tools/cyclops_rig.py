"""
Exports the approved user-authored Cyclops Y-Harness Blockbench model (.bbmodel) into:
  - assets/xgeneration/rig/cyclops.json        (full 6-part SuitRig for NPC & Gene Editor)
  - assets/xgeneration/rig/cyclops_visor.json  (head-attached 3D Ruby Quartz Visor for player)
  - assets/xgeneration/textures/armor/cyclops.png (256x256 packed box-UV atlas)
  - assets/xgeneration/textures/item/ruby_quartz_visor.png (16x16 item icon)
"""
from __future__ import annotations

import base64
import io
import json
import math
from pathlib import Path
from PIL import Image

ROOT = Path(__file__).resolve().parent.parent
SHARED_ROOT = ROOT.parent.parent if ROOT.parent.name == ".worktrees" else ROOT
BB_DEFAULT = SHARED_ROOT / ".worktrees" / "chatgpt" / "art" / "characters" / "cyclops-y-harness" / "Cyclops - Y Harness.bbmodel"
ASSETS = ROOT / "src" / "main" / "resources" / "assets" / "xgeneration"

GROUP_MAP = {
    "Head": ("head", [0.0, 0.0, 0.0]),
    "Body": ("body", [0.0, 0.0, 0.0]),
    "Right Arm": ("right_arm", [-5.0, 2.0, 0.0]),
    "Left Arm": ("left_arm", [5.0, 2.0, 0.0]),
    "Right Leg": ("right_leg", [-1.9, 12.0, 0.0]),
    "Left Leg": ("left_leg", [1.9, 12.0, 0.0]),
}

VISOR_NAMES = {
    "Ruby quartz visor",
    "left visor temple",
    "left temple hinge",
    "right visor temple",
    "right temple hinge",
}


class BoxUvPacker:
    """Packs per-face UV cubes into standard Minecraft box-UV tiles on a 256x256 atlas."""

    def __init__(self, src: Image.Image) -> None:
        self.src = src.convert("RGBA")
        self.atlas = Image.new("RGBA", (256, 256), (0, 0, 0, 0))
        self.atlas.paste(self.src, (0, 0))
        self.cur_x = 132
        self.cur_y = 0
        self.row_h = 0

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
            # Use Lanczos for downsampling high-res emblems (like the 16x16 Chest X), nearest otherwise.
            resample = Image.Resampling.LANCZOS if (crop.width > out_w * 1.5 or crop.height > out_h * 1.5) else Image.Resampling.NEAREST
            crop = crop.resize((out_w, out_h), resample)
        return crop

    def alloc(self, faces: dict, dx: int, dy: int, dz: int) -> tuple[int, int]:
        tile_w = 2 * dz + 2 * dx
        tile_h = dz + dy
        if self.cur_x + tile_w > 256:
            self.cur_x = 0
            self.cur_y += self.row_h + 2
            self.row_h = 0
            if self.cur_y < 130:
                self.cur_y = 132
        u, v = self.cur_x, self.cur_y
        self.cur_x += tile_w + 2
        self.row_h = max(self.row_h, tile_h)

        # Standard Minecraft CubeListBuilder box-UV mapping (matches GeckoLib east/north/west/south/up/down):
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
            patch = self._crop_face(f["uv"], max(1, fw), max(1, fh))
            self.atlas.paste(patch, (px, py))
        return u, v


def bb_to_mc_point(p: list[float]) -> list[float]:
    return [-float(p[0]), 24.0 - float(p[1]), float(p[2])]


def build_cube(elem: dict, origin_mc: list[float], packer: BoxUvPacker) -> list[float]:
    f = [float(v) for v in elem["from"]]
    t = [float(v) for v in elem["to"]]
    sx, sy, sz = t[0] - f[0], t[1] - f[1], t[2] - f[2]

    # Convert BB box [f, t] to MC box relative to origin_mc:
    # mc_x = -bb_x in [-t0, -f0], mc_y = 24 - bb_y in [24 - t1, 24 - f1], mc_z = bb_z in [f2, t2]
    mc_x0 = -t[0] - origin_mc[0]
    mc_y0 = (24.0 - t[1]) - origin_mc[1]
    mc_z0 = f[2] - origin_mc[2]

    inf = float(elem.get("inflate") or 0.0)
    uv_off = elem.get("uv_offset")
    if uv_off is not None:
        u, v = int(uv_off[0]), int(uv_off[1])
        # Box-UV in MC uses integer floor of dimensions; compensate fractional size via per-axis CubeDeformation.
        ix = max(1, int(math.floor(sx + 1e-6)))
        iy = max(1, int(math.floor(sy + 1e-6)))
        iz = max(1, int(math.floor(sz + 1e-6)))
    elif elem.get("name") == "Head" and abs(sx - 8.0) < 1e-3 and abs(sy - 8.0) < 1e-3 and abs(sz - 8.0) < 1e-3:
        # Head already occupies standard Minecraft (0, 0) box-UV in the source atlas.
        u, v = 0, 0
        ix, iy, iz = 8, 8, 8
    else:
        ix = max(1, int(round(sx)))
        iy = max(1, int(round(sy)))
        iz = max(1, int(round(sz)))
        u, v = packer.alloc(elem.get("faces", {}), ix, iy, iz)

    # Adjust box origin & per-axis deformation so final rendered extents match [mc_x0..mc_x0+sx] exactly!
    dx = (sx - ix) * 0.5 + inf
    dy = (sy - iy) * 0.5 + inf
    dz = (sz - iz) * 0.5 + inf
    bx = round(mc_x0 + (sx - ix) * 0.5, 4)
    by = round(mc_y0 + (sy - iy) * 0.5, 4)
    bz = round(mc_z0 + (sz - iz) * 0.5, 4)

    if abs(dx) < 1e-4 and abs(dy) < 1e-4 and abs(dz) < 1e-4:
        return [u, v, bx, by, bz, ix, iy, iz]
    return [u, v, bx, by, bz, ix, iy, iz, round(dx, 4), round(dy, 4), round(dz, 4)]


def make_visor_icon(out_path: Path) -> None:
    img = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    P = {
        ".": (0, 0, 0, 0),
        "K": (32, 24, 28, 255),
        "G": (214, 166, 48, 255),
        "Y": (245, 206, 92, 255),
        "B": (148, 102, 26, 255),
        "R": (198, 26, 52, 255),
        "L": (248, 82, 104, 255),
        "H": (255, 190, 200, 255),
        "D": (122, 16, 36, 255),
    }
    art = [
        "................",
        "................",
        "................",
        "................",
        "..KKKKKKKKKKKK..",
        ".KYYYYYYYYYYYYK.",
        ".KGDRLHHLLRRDGK.",
        ".KBDRRLLHLRRDBK.",
        ".KBDDRRRRRRDDBK.",
        ".KBBBBBBBBBBBBK.",
        "..KKKKKKKKKKKK..",
        "................",
        "................",
        "................",
        "................",
        "................",
    ]
    for y, row in enumerate(art):
        for x, ch in enumerate(row):
            img.putpixel((x, y), P[ch])
    out_path.parent.mkdir(parents=True, exist_ok=True)
    img.save(out_path)


def export(bb_path: Path = BB_DEFAULT) -> None:
    bb = json.loads(bb_path.read_text(encoding="utf-8"))
    tex_src = bb["textures"][0]["source"]
    png_bytes = base64.b64decode(tex_src.split(",", 1)[1])
    src_img = Image.open(io.BytesIO(png_bytes)).convert("RGBA")
    packer = BoxUvPacker(src_img)

    elems_by_uuid = {e["uuid"]: e for e in bb["elements"]}
    groups_by_uuid = {g["uuid"]: g for g in bb["groups"]}

    part_buckets: dict[str, list[dict]] = {name: [] for name, _ in GROUP_MAP.values()}
    assigned: set[str] = set()

    def walk(nodes: list, current_part: str | None) -> None:
        for node in nodes:
            if isinstance(node, dict):
                g = groups_by_uuid.get(node["uuid"], {})
                gname = g.get("name", "")
                next_part = GROUP_MAP[gname][0] if gname in GROUP_MAP else current_part
                walk(node.get("children", []), next_part)
            elif isinstance(node, str) and node in elems_by_uuid:
                e = elems_by_uuid[node]
                target = current_part
                if target is None:
                    # Root-level boot soles: assign by BB X coordinate (+X -> right_leg, -X -> left_leg)
                    cx = (e["from"][0] + e["to"][0]) * 0.5
                    target = "right_leg" if cx >= 0 else "left_leg"
                part_buckets[target].append(e)
                assigned.add(node)

    walk(bb["outliner"], None)

    parts_out = []
    visor_head_cubes = []
    visor_head_children = []
    child_counter = 0

    for gname, (part_name, mc_pivot) in GROUP_MAP.items():
        cubes = []
        children = []
        for elem in part_buckets[part_name]:
            rot = elem.get("rotation")
            has_rot = rot is not None and any(abs(float(r)) > 1e-4 for r in rot)
            if has_rot:
                child_counter += 1
                eo_mc = bb_to_mc_point(elem.get("origin") or [0, 0, 0])
                rel_pivot = [
                    round(eo_mc[0] - mc_pivot[0], 4),
                    round(eo_mc[1] - mc_pivot[1], 4),
                    round(eo_mc[2] - mc_pivot[2], 4),
                    round(-math.radians(float(rot[0])), 5),
                    round(-math.radians(float(rot[1])), 5),
                    round(math.radians(float(rot[2])), 5),
                ]
                cube = build_cube(elem, eo_mc, packer)
                child_node = {"name": f"rot_{child_counter}", "pivot": rel_pivot, "cubes": [cube], "children": []}
                children.append(child_node)
                if part_name == "head" and elem.get("name") in VISOR_NAMES:
                    visor_head_children.append(child_node)
            else:
                cube = build_cube(elem, mc_pivot, packer)
                cubes.append(cube)
                if part_name == "head" and elem.get("name") in VISOR_NAMES:
                    visor_head_cubes.append(cube)

        parts_out.append({
            "name": part_name,
            "pivot": [mc_pivot[0], mc_pivot[1], mc_pivot[2], 0, 0, 0],
            "cubes": cubes,
            "children": children,
        })

    parts_out.append({"name": "hat", "pivot": [0, 0, 0, 0, 0, 0], "cubes": [], "children": []})

    rig_dir = ASSETS / "rig"
    tex_dir = ASSETS / "textures" / "armor"
    rig_dir.mkdir(parents=True, exist_ok=True)
    tex_dir.mkdir(parents=True, exist_ok=True)

    (rig_dir / "cyclops.json").write_text(
        json.dumps({"texture_size": 256, "parts": parts_out}, indent=2), encoding="utf-8"
    )
    (rig_dir / "cyclops_visor.json").write_text(
        json.dumps({
            "texture_size": 256,
            "parts": [{"name": "visor", "pivot": [0, 0, 0, 0, 0, 0], "cubes": visor_head_cubes, "children": visor_head_children}]
        }, indent=2),
        encoding="utf-8",
    )
    packer.atlas.save(tex_dir / "cyclops.png")
    make_visor_icon(ASSETS / "textures" / "item" / "ruby_quartz_visor.png")
    print(f"Exported {len(assigned)} cubes to cyclops.json ({len(visor_head_cubes)} visor cubes), cyclops.png (256x256), ruby_quartz_visor.png")


if __name__ == "__main__":
    export()
