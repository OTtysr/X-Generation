"""
Exports the user-authored Black Bolt Blockbench models (.bbmodel) into:
  - assets/xgeneration/rig/black_bolt.json          (full 6-part SuitRig, wings folded)
  - assets/xgeneration/rig/black_bolt_flight.json   (full 6-part SuitRig, wings spread)
  - assets/xgeneration/rig/black_bolt_overlay.json  (3D tuning_fork + spread wings overlay for player)
  - assets/xgeneration/textures/armor/black_bolt.png (512x512 packed box-UV atlas)
  - assets/xgeneration/textures/item/black_bolt_icon.png (16x16 tuning-fork emblem icon)
"""
from __future__ import annotations

import json
import math
from pathlib import Path
from PIL import Image

ROOT = Path(__file__).resolve().parent.parent
ART_DIR = ROOT / "art" / "characters" / "black-bolt"
ASSETS = ROOT / "src" / "main" / "resources" / "assets" / "xgeneration"

GROUP_MAP = {
    "head": ("head", [0.0, 0.0, 0.0]),
    "body": ("body", [0.0, 0.0, 0.0]),
    "rightArm": ("right_arm", [-5.0, 2.0, 0.0]),
    "leftArm": ("left_arm", [5.0, 2.0, 0.0]),
    "rightLeg": ("right_leg", [-1.9, 12.0, 0.0]),
    "leftLeg": ("left_leg", [1.9, 12.0, 0.0]),
}


class BoxUvPacker:
    """Packs per-face UV cubes into standard Minecraft box-UV tiles on a 512x512 atlas."""

    def __init__(self, src: Image.Image) -> None:
        self.src = src.convert("RGBA")
        self.size = 512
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
            raise RuntimeError("Atlas 512x512 overflow while packing Black Bolt UVs")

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
            patch = self._crop_face(f["uv"], max(1, fw), max(1, fh))
            self.atlas.paste(patch, (px, py))

        self.cache[key] = (u, v)
        return u, v


def bb_to_mc_point(p: list[float]) -> list[float]:
    return [-float(p[0]), 24.0 - float(p[1]), float(p[2])]


def build_cube(elem: dict, origin_mc: list[float], packer: BoxUvPacker) -> list[float]:
    f = [float(v) for v in elem["from"]]
    t = [float(v) for v in elem["to"]]
    sx, sy, sz = t[0] - f[0], t[1] - f[1], t[2] - f[2]

    mc_x0 = -t[0] - origin_mc[0]
    mc_y0 = (24.0 - t[1]) - origin_mc[1]
    mc_z0 = f[2] - origin_mc[2]

    inf = float(elem.get("inflate") or 0.0)
    ix = max(1, int(round(sx)))
    iy = max(1, int(round(sy)))
    iz = max(1, int(round(sz)))
    u, v = packer.alloc(elem.get("faces", {}), ix, iy, iz)

    dx = (sx - ix) * 0.5 + inf
    dy = (sy - iy) * 0.5 + inf
    dz = (sz - iz) * 0.5 + inf
    bx = round(mc_x0 + (sx - ix) * 0.5, 4)
    by = round(mc_y0 + (sy - iy) * 0.5, 4)
    bz = round(mc_z0 + (sz - iz) * 0.5, 4)

    if abs(dx) < 1e-4 and abs(dy) < 1e-4 and abs(dz) < 1e-4:
        return [u, v, bx, by, bz, ix, iy, iz]
    return [u, v, bx, by, bz, ix, iy, iz, round(dx, 4), round(dy, 4), round(dz, 4)]


def parse_bbmodel(bb_path: Path, packer: BoxUvPacker, bake_group_arm_rot: bool = False):
    bb = json.loads(bb_path.read_text(encoding="utf-8"))
    elems_by_uuid = {e["uuid"]: e for e in bb["elements"]}
    groups_by_uuid = {g["uuid"]: g for g in bb.get("groups", [])}

    part_buckets: dict[str, list[dict]] = {name: [] for name, _ in GROUP_MAP.values()}
    group_rot_by_part: dict[str, list[float]] = {}
    fork_elems: list[dict] = []
    wing_elems: list[dict] = []

    def walk(nodes: list, current_part: str | None, in_fork: bool, in_wing: bool) -> None:
        for node in nodes:
            if isinstance(node, dict):
                g = groups_by_uuid.get(node["uuid"], {})
                gname = g.get("name", "")
                next_part = GROUP_MAP[gname][0] if gname in GROUP_MAP else current_part
                if gname in GROUP_MAP and g.get("rotation"):
                    group_rot_by_part[next_part] = [float(x) for x in g["rotation"]]
                walk(
                    node.get("children", []),
                    next_part,
                    in_fork or gname == "tuning_fork",
                    in_wing or gname in ("rightWing", "leftWing"),
                )
            elif isinstance(node, str) and node in elems_by_uuid:
                e = elems_by_uuid[node]
                target = current_part or "body"
                part_buckets[target].append(e)
                if in_fork:
                    fork_elems.append(e)
                if in_wing:
                    wing_elems.append(e)

    walk(bb["outliner"], None, False, False)

    parts_out = []
    child_counter = 0

    def emit_list(elems: list[dict], mc_pivot: list[float]):
        nonlocal child_counter
        cubes, children = [], []
        for elem in elems:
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
                children.append({"name": f"rot_{child_counter}", "pivot": rel_pivot, "cubes": [cube], "children": []})
            else:
                cubes.append(build_cube(elem, mc_pivot, packer))
        return cubes, children

    for gname, (part_name, mc_pivot) in GROUP_MAP.items():
        cubes, children = emit_list(part_buckets[part_name], mc_pivot)
        rx = ry = rz = 0.0
        if bake_group_arm_rot and part_name in group_rot_by_part and part_name in ("right_arm", "left_arm"):
            gr = group_rot_by_part[part_name]
            rx = round(-math.radians(gr[0]), 5)
            ry = round(-math.radians(gr[1]), 5)
            rz = round(math.radians(gr[2]), 5)
        parts_out.append({
            "name": part_name,
            "pivot": [mc_pivot[0], mc_pivot[1], mc_pivot[2], rx, ry, rz],
            "cubes": cubes,
            "children": children,
        })
    parts_out.append({"name": "hat", "pivot": [0, 0, 0, 0, 0, 0], "cubes": [], "children": []})

    fork_c, fork_ch = emit_list(fork_elems, [0.0, 0.0, 0.0])
    wing_c, wing_ch = emit_list(wing_elems, [0.0, 0.0, 0.0])
    return parts_out, (fork_c, fork_ch), (wing_c, wing_ch)


def make_fork_icon(out_path: Path) -> None:
    img = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    P = {
        ".": (0, 0, 0, 0),
        "K": (16, 20, 32, 255),
        "B": (28, 38, 62, 255),
        "S": (146, 178, 206, 255),
        "L": (210, 232, 248, 255),
        "C": (110, 212, 255, 255),
        "W": (244, 252, 255, 255),
    }
    art = [
        "................",
        "....KK....KK....",
        "....KL....LK....",
        "....KWC..CWK....",
        "....KLC..CLK....",
        "....KS....SK....",
        "....KS....SK....",
        "....KSSSSSSK....",
        ".....KLLLLK.....",
        "......KSSK......",
        "......KLLK......",
        "......KCCK......",
        "......KSSK......",
        "......KBBK......",
        ".......KK.......",
        "................",
    ]
    for y, row in enumerate(art):
        for x, ch in enumerate(row):
            img.putpixel((x, y), P[ch])
    out_path.parent.mkdir(parents=True, exist_ok=True)
    img.save(out_path)


def export() -> None:
    src_img = Image.open(ART_DIR / "BlackBolt.png").convert("RGBA")
    packer = BoxUvPacker(src_img)

    parts_folded, (fork_c, fork_ch), _ = parse_bbmodel(ART_DIR / "BlackBolt.bbmodel", packer, bake_group_arm_rot=False)
    parts_flight, _, (wing_c, wing_ch) = parse_bbmodel(ART_DIR / "Flight.bbmodel", packer, bake_group_arm_rot=True)

    rig_dir = ASSETS / "rig"
    tex_dir = ASSETS / "textures" / "armor"
    rig_dir.mkdir(parents=True, exist_ok=True)
    tex_dir.mkdir(parents=True, exist_ok=True)

    (rig_dir / "black_bolt.json").write_text(
        json.dumps({"texture_size": packer.size, "parts": parts_folded}, indent=2) + "\n", encoding="utf-8", newline="\n"
    )
    (rig_dir / "black_bolt_flight.json").write_text(
        json.dumps({"texture_size": packer.size, "parts": parts_flight}, indent=2) + "\n", encoding="utf-8", newline="\n"
    )
    (rig_dir / "black_bolt_overlay.json").write_text(
        json.dumps({
            "texture_size": packer.size,
            "parts": [
                {"name": "tuning_fork", "pivot": [0, 0, 0, 0, 0, 0], "cubes": fork_c, "children": fork_ch},
                {"name": "wings_spread", "pivot": [0, 0, 0, 0, 0, 0], "cubes": wing_c, "children": wing_ch},
            ]
        }, indent=2) + "\n",
        encoding="utf-8",
        newline="\n",
    )
    packer.atlas.save(tex_dir / "black_bolt.png")
    make_fork_icon(ASSETS / "textures" / "item" / "black_bolt_icon.png")
    print(f"Exported Black Bolt rigs ({len(packer.cache)} unique packed tiles) -> black_bolt.png ({packer.size}x{packer.size})")


if __name__ == "__main__":
    export()
