"""
Exports the user-authored Scarlet Witch Blockbench models (.bbmodel) into:
  - assets/xgeneration/rig/scarlet_witch.json          (full 6-part SuitRig, Normal form)
  - assets/xgeneration/rig/scarlet_witch_chaos.json    (full 6-part SuitRig, Chaos form w/ billowing cape & hand orbs)
  - assets/xgeneration/rig/scarlet_witch_overlay.json  (3D crown + left/right orbiting chaos orbs for player)
  - assets/xgeneration/textures/armor/scarlet_witch.png       (512x512 packed box-UV atlas, Normal)
  - assets/xgeneration/textures/armor/scarlet_witch_chaos.png (512x512 packed box-UV atlas, Chaos + Overlay)
  - assets/xgeneration/textures/item/scarlet_witch_icon.png   (16x16 Scarlet Witch crimson crown emblem)
"""
from __future__ import annotations

import json
import math
from pathlib import Path
from PIL import Image

ROOT = Path(__file__).resolve().parent.parent
ART_DIR = ROOT / "art" / "characters" / "scarlet-witch"
ASSETS = ROOT / "src" / "main" / "resources" / "assets" / "xgeneration"

ROOT_GROUPS = {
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
            raise RuntimeError("Atlas 512x512 overflow while packing Scarlet Witch UVs")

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


def bb_to_mc_rot(rot: list[float] | None) -> list[float]:
    if not rot:
        return [0.0, 0.0, 0.0]
    return [
        round(-math.radians(float(rot[0])), 5),
        round(-math.radians(float(rot[1])), 5),
        round(math.radians(float(rot[2])), 5),
    ]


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


def parse_bbmodel(bb_path: Path, packer: BoxUvPacker, bake_arm_rot: bool = False):
    bb = json.loads(bb_path.read_text(encoding="utf-8"))
    elems_by_uuid = {e["uuid"]: e for e in bb["elements"]}
    groups_by_uuid = {g["uuid"]: g for g in bb.get("groups", [])}

    part_nodes: dict[str, dict] = {
        part_name: {"name": part_name, "pivot": [p[0], p[1], p[2], 0.0, 0.0, 0.0], "cubes": [], "children": []}
        for _, (part_name, p) in ROOT_GROUPS.items()
    }
    overlay_capture: dict[str, tuple[list[dict], list[dict]]] = {}
    counter = 0

    def emit_elem(elem: dict, parent_mc: list[float], cubes_out: list, children_out: list) -> None:
        nonlocal counter
        rot = elem.get("rotation")
        has_rot = rot is not None and any(abs(float(r)) > 1e-4 for r in rot)
        if has_rot:
            counter += 1
            eo_mc = bb_to_mc_point(elem.get("origin") or [0, 0, 0])
            rr = bb_to_mc_rot(rot)
            rel_pivot = [
                round(eo_mc[0] - parent_mc[0], 4),
                round(eo_mc[1] - parent_mc[1], 4),
                round(eo_mc[2] - parent_mc[2], 4),
                rr[0], rr[1], rr[2],
            ]
            cube = build_cube(elem, eo_mc, packer)
            children_out.append({"name": f"rot_{counter}", "pivot": rel_pivot, "cubes": [cube], "children": []})
        else:
            cubes_out.append(build_cube(elem, parent_mc, packer))

    def build_subgroup(node: dict, g: dict, parent_mc: list[float]) -> dict:
        nonlocal counter
        counter += 1
        g_mc = bb_to_mc_point(g.get("origin") or [0, 0, 0])
        rr = bb_to_mc_rot(g.get("rotation"))
        rel_pivot = [
            round(g_mc[0] - parent_mc[0], 4),
            round(g_mc[1] - parent_mc[1], 4),
            round(g_mc[2] - parent_mc[2], 4),
            rr[0], rr[1], rr[2],
        ]
        cubes, children = [], []
        for ch in node.get("children", []):
            if isinstance(ch, dict):
                cg = groups_by_uuid.get(ch["uuid"], {})
                children.append(build_subgroup(ch, cg, g_mc))
            elif isinstance(ch, str) and ch in elems_by_uuid:
                emit_elem(elems_by_uuid[ch], g_mc, cubes, children)
        safe = "".join(c if c.isalnum() or c == "_" else "_" for c in (g.get("name") or f"sub_{counter}"))
        return {"name": f"{safe}_{counter}", "pivot": rel_pivot, "cubes": cubes, "children": children}

    def walk(nodes: list, current_part: str | None) -> None:
        for node in nodes:
            if isinstance(node, dict):
                g = groups_by_uuid.get(node["uuid"], {})
                gname = g.get("name", "")

                if gname in ROOT_GROUPS:
                    part_name, mc_pivot = ROOT_GROUPS[gname]
                    if bake_arm_rot and part_name in ("right_arm", "left_arm") and g.get("rotation"):
                        rr = bb_to_mc_rot(g["rotation"])
                        part_nodes[part_name]["pivot"] = [mc_pivot[0], mc_pivot[1], mc_pivot[2], rr[0], rr[1], rr[2]]
                    walk(node.get("children", []), part_name)
                    continue

                # Subgroups (diadem, hair, cape, rightSkirt, leftSkirt, rightMagic, leftMagic)
                target_part = current_part or "body"
                parent_mc = part_nodes[target_part]["pivot"][:3]
                sub = build_subgroup(node, g, parent_mc)
                part_nodes[target_part]["children"].append(sub)

                # Capture standalone overlay parts directly at their parent bone's MC pivot!
                if gname in ("diadem", "rightMagic", "leftMagic"):
                    ov_cubes, ov_children = [], []
                    # Re-emit directly into parent bone's local space (or subgroup space if rotated)
                    ov_sub = build_subgroup(node, g, parent_mc)
                    ov_children.append(ov_sub)
                    overlay_capture[gname] = (ov_cubes, ov_children)
            elif isinstance(node, str) and node in elems_by_uuid:
                target_part = current_part or "body"
                parent_mc = part_nodes[target_part]["pivot"][:3]
                emit_elem(elems_by_uuid[node], parent_mc, part_nodes[target_part]["cubes"], part_nodes[target_part]["children"])

    walk(bb["outliner"], None)

    parts_out = [part_nodes[name] for _, (name, _) in ROOT_GROUPS.items()]
    parts_out.append({"name": "hat", "pivot": [0, 0, 0, 0, 0, 0], "cubes": [], "children": []})
    return parts_out, overlay_capture


def make_crown_icon(out_path: Path) -> None:
    img = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    P = {
        ".": (0, 0, 0, 0),
        "K": (48, 8, 18, 255),
        "D": (122, 16, 36, 255),
        "R": (204, 24, 58, 255),
        "B": (255, 58, 96, 255),
        "G": (255, 168, 192, 255),
        "W": (255, 232, 240, 255),
    }
    art = [
        "................",
        "..K..........K..",
        "..KR........RK..",
        "..KBR......RBK..",
        "..KDR......RDK..",
        "..KDRK....KRDK..",
        "..KDRRK..KRRDK..",
        "..KDRBRKKRBRDK..",
        "...KDRBGGBRDK...",
        "...KDRBWWBRDK...",
        "...KDRRGGRRDK...",
        "....KKDRRDKK....",
        "......KDDK......",
        ".......KK.......",
        "................",
        "................",
    ]
    for y, row in enumerate(art):
        for x, ch in enumerate(row):
            img.putpixel((x, y), P[ch])
    out_path.parent.mkdir(parents=True, exist_ok=True)
    img.save(out_path)


def export() -> None:
    rig_dir = ASSETS / "rig"
    tex_dir = ASSETS / "textures" / "armor"
    rig_dir.mkdir(parents=True, exist_ok=True)
    tex_dir.mkdir(parents=True, exist_ok=True)

    # 1. Normal form
    norm_packer = BoxUvPacker(Image.open(ART_DIR / "ScarletWitch.png"))
    parts_normal, _ = parse_bbmodel(ART_DIR / "ScarletWitch.bbmodel", norm_packer, bake_arm_rot=False)
    (rig_dir / "scarlet_witch.json").write_text(
        json.dumps({"texture_size": norm_packer.size, "parts": parts_normal}, indent=2) + "\n",
        encoding="utf-8",
        newline="\n",
    )
    norm_packer.atlas.save(tex_dir / "scarlet_witch.png")

    # 2. Chaos form + Player Overlay (crown + left/right chaos magic orbs)
    chaos_packer = BoxUvPacker(Image.open(ART_DIR / "ScarletWitchChaos.png"))
    parts_chaos, overlay = parse_bbmodel(ART_DIR / "ScarletWitchChaos.bbmodel", chaos_packer, bake_arm_rot=True)
    (rig_dir / "scarlet_witch_chaos.json").write_text(
        json.dumps({"texture_size": chaos_packer.size, "parts": parts_chaos}, indent=2) + "\n",
        encoding="utf-8",
        newline="\n",
    )

    crown_c, crown_ch = overlay.get("diadem", ([], []))
    right_c, right_ch = overlay.get("rightMagic", ([], []))
    left_c, left_ch = overlay.get("leftMagic", ([], []))
    (rig_dir / "scarlet_witch_overlay.json").write_text(
        json.dumps({
            "texture_size": chaos_packer.size,
            "parts": [
                {"name": "crown", "pivot": [0, 0, 0, 0, 0, 0], "cubes": crown_c, "children": crown_ch},
                {"name": "right_orbs", "pivot": [0, 0, 0, 0, 0, 0], "cubes": right_c, "children": right_ch},
                {"name": "left_orbs", "pivot": [0, 0, 0, 0, 0, 0], "cubes": left_c, "children": left_ch},
            ],
        }, indent=2) + "\n",
        encoding="utf-8",
        newline="\n",
    )
    chaos_packer.atlas.save(tex_dir / "scarlet_witch_chaos.png")
    make_crown_icon(ASSETS / "textures" / "item" / "scarlet_witch_icon.png")

    print(
        f"Exported Scarlet Witch rigs: normal ({len(norm_packer.cache)} tiles), "
        f"chaos+overlay ({len(chaos_packer.cache)} tiles), "
        f"overlay parts={list(overlay.keys())}"
    )


if __name__ == "__main__":
    export()
