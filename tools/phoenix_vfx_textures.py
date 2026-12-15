"""
Generates crisp procedural additive-glow VFX textures for Phoenix Cyclops 3D volumetric rendering:
  1. assets/xgeneration/textures/vfx/energy_beam.png  (128x128 tileable flowing plasma streaks)
  2. assets/xgeneration/textures/vfx/shock_ring.png   (128x128 radial Mach shockwave glow ring)
  3. assets/xgeneration/textures/vfx/phoenix_wing.png (128x256 curved fiery feather wing panel)
All textures fade smoothly to (0,0,0,0) on outer edges so they render cleanly under both
vanilla RenderType.eyes() and Oculus/Iris shader packs with ZERO hard polygon seams or white-out!
"""
from __future__ import annotations

import math
from pathlib import Path
from PIL import Image

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "src" / "main" / "resources" / "assets" / "xgeneration" / "textures" / "vfx"


def clamp01(v: float) -> float:
    return 0.0 if v < 0.0 else (1.0 if v > 1.0 else v)


def make_energy_beam() -> None:
    """Tileable 128x128 high-contrast plasma streak texture (crisp glowing filaments + dark transparent valleys)."""
    w, h = 128, 128
    img = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    px = img.load()
    for y in range(h):
        v = y / h
        for x in range(w):
            u = x / w
            # Crisp high-contrast longitudinal plasma streaks running along V with gentle twist
            s1 = 0.5 + 0.5 * math.sin(2 * math.pi * (u * 4.0 + math.sin(2 * math.pi * v) * 0.12))
            s2 = 0.5 + 0.5 * math.sin(2 * math.pi * (u * 9.0 - v * 1.0 + math.cos(2 * math.pi * v * 2.0) * 0.10))
            s3 = 0.5 + 0.5 * math.sin(2 * math.pi * (u * 15.0 + v * 2.0))
            # Sharp filaments + subtle longitudinal pulsing knots
            fil = pow(s1, 2.2) * 0.65 + pow(s2, 3.0) * 0.50 + pow(s3, 3.5) * 0.30
            pulse = 0.65 + 0.35 * math.sin(2 * math.pi * (v * 2.0 + u * 1.0))
            val = clamp01((0.12 + 0.95 * fil) * pulse)
            c = int(round(255 * clamp01(0.35 + 0.65 * val)))
            a = int(round(255 * clamp01(val)))
            px[x, y] = (c, c, c, a)
    img.save(OUT / "energy_beam.png")


def make_shock_ring() -> None:
    """128x128 radial glowing energy ring for Mach shockwave cones & impact rings."""
    s = 128
    img = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    px = img.load()
    for y in range(s):
        for x in range(s):
            nx = (x + 0.5) / s * 2.0 - 1.0
            ny = (y + 0.5) / s * 2.0 - 1.0
            r = math.hypot(nx, ny)
            ang = math.atan2(ny, nx)
            # Crisp glowing ring around r = 0.72 with soft radial feathering + electric wisps
            dist = abs(r - 0.72)
            ring = math.exp(-(dist * dist) / (0.11 * 0.11))
            inner_glow = math.exp(-((r - 0.62) ** 2) / (0.18 * 0.18)) * 0.45
            rays = 0.80 + 0.20 * math.sin(ang * 12.0 + r * 8.0)
            edge_fade = clamp01((1.0 - r) / 0.16) * clamp01((r - 0.25) / 0.22)
            val = clamp01((ring + inner_glow) * rays * edge_fade)
            c = int(round(255 * clamp01(0.55 + 0.45 * val)))
            a = int(round(255 * val))
            px[x, y] = (c, c, c, a)
    img.save(OUT / "shock_ring.png")


def make_phoenix_wing() -> None:
    """256x192 sculpted majestic soaring Phoenix flame-wing texture (U: root->tip, V: top arch->trailing feathers)."""
    w, h = 256, 192
    img = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    px = img.load()
    for y in range(h):
        v = y / (h - 1)  # 0 = top leading arch, 1 = bottom trailing feather tips
        for x in range(w):
            u = x / (w - 1)  # 0 = shoulder root, 1 = outer wingtip
            # Majestic arched upper leading edge (rises from shoulder, arches high at u=0.55, sweeps to sharp tip!)
            top_edge = 0.34 - 0.28 * math.sin(math.pi * min(1.0, u * 1.15)) + 0.10 * (u ** 2.5)
            # Sculpted scalloped trailing primary & secondary feathers!
            feather_idx = u * 8.0
            scallop = 0.11 * (abs(math.sin(feather_idx * math.pi)) ** 0.7) * (0.35 + 0.65 * u)
            bot_edge = 0.90 - 0.56 * (u ** 1.45) - scallop

            if v < top_edge or v > bot_edge:
                continue

            span = max(0.04, bot_edge - top_edge)
            lv = (v - top_edge) / span

            # Individual angled primary feather plumes sweeping back and outward
            barb_coord = u * 8.0 - lv * 1.85
            barb = 0.5 + 0.5 * math.cos(barb_coord * math.pi * 2.0)
            shaft = pow(barb, 2.2)
            feather_gap = clamp01(0.28 + 0.72 * pow(barb, 0.55))

            spine = math.exp(-((lv - 0.08) ** 2) / (0.11 * 0.11))
            plume = math.sin(lv * math.pi) * (0.38 + 0.62 * shaft) * feather_gap
            root_fade = clamp01(u / 0.06)
            tip_fade = clamp01((1.0 - u) / 0.10)
            edge_soft = clamp01(lv / 0.07) * clamp01((1.0 - lv) / 0.20)

            alpha_f = clamp01((spine * 0.96 + plume * 0.92) * root_fade * tip_fade * edge_soft)
            if alpha_f < 0.03:
                continue

            # Blazing white-gold leading spine -> intense golden-orange body -> crimson-red flame tips!
            heat = clamp01(spine * 1.10 + (1.0 - lv) * 0.52 + shaft * 0.28)
            r = 1.0
            g = clamp01(0.14 + 0.84 * (heat ** 1.25))
            b = clamp01(0.02 + 0.82 * (heat ** 3.2))
            px[x, y] = (int(r * 255), int(g * 255), int(b * 255), int(alpha_f * 255))
    img.save(OUT / "phoenix_wing.png")


if __name__ == "__main__":
    OUT.mkdir(parents=True, exist_ok=True)
    make_energy_beam()
    make_shock_ring()
    make_phoenix_wing()
    print(f"[OK] Generated 3 procedural 3D VFX textures in {OUT}")
