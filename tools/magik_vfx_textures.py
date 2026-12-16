"""
Generates 3 crisp shader-safe procedural 3D VFX textures for Magik (秘客):
  1. assets/xgeneration/textures/vfx/magik_slash.png  (256x128 blazing curved anime sword slash crescent)
  2. assets/xgeneration/textures/vfx/magik_portal.png (256x256 rotating Limbo Stepping Disc portal vortex)
  3. assets/xgeneration/textures/vfx/magik_rune.png   (256x256 fiery Limbo demonic summoning sigil circle)
"""
from __future__ import annotations

import math
from pathlib import Path
from PIL import Image

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "src" / "main" / "resources" / "assets" / "xgeneration" / "textures" / "vfx"


def clamp01(v: float) -> float:
    return 0.0 if v < 0.0 else (1.0 if v > 1.0 else v)


def make_magik_slash() -> None:
    """256x128 white-tint alpha sword-slash crescent (U: arc start->tip, V: outer cutting edge -> inner fade)."""
    w, h = 256, 128
    img = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    px = img.load()
    for y in range(h):
        v = y / (h - 1)  # 0 = outer razor edge, 1 = inner trailing edge
        for x in range(w):
            u = x / (w - 1)  # 0 = tail, 1 = leading blade tip
            # Taper thickness smoothly at both ends, thickest near leading 72%
            env = math.sin(math.pi * (u ** 0.72))
            if env < 0.02:
                continue
            # Razor-bright outer blade edge around v = 0.08..0.22, fading smoothly into plasma tail
            edge_pos = 0.14
            razor = math.exp(-((v - edge_pos) ** 2) / (0.085 * 0.085))
            # Flowing energy streaks trailing behind the blade
            streak1 = 0.5 + 0.5 * math.sin(u * 18.0 - v * 9.0)
            streak2 = 0.5 + 0.5 * math.sin(u * 31.0 + v * 15.0)
            body = clamp01((1.0 - v) ** 1.35) * (0.45 + 0.35 * streak1 + 0.20 * streak2)
            # Outer edge anti-alias fade
            outer_fade = clamp01(v / 0.07)
            inner_fade = clamp01((1.0 - v) / 0.35)
            val = clamp01((razor * 1.15 + body * 0.78) * env * outer_fade * inner_fade)
            if val < 0.015:
                continue
            c = int(round(255 * clamp01(0.42 + 0.58 * val)))
            a = int(round(255 * val))
            px[x, y] = (c, c, c, a)
    img.save(OUT / "magik_slash.png")


def make_magik_portal() -> None:
    """256x256 Limbo Stepping Disc portal: golden-amber & violet-crimson dimensional vortex + runic border."""
    s = 256
    img = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    px = img.load()
    for y in range(s):
        for x in range(s):
            nx = (x + 0.5) / s * 2.0 - 1.0
            ny = (y + 0.5) / s * 2.0 - 1.0
            r = math.hypot(nx, ny)
            if r > 0.99:
                continue
            ang = math.atan2(ny, nx)
            # Outer blazing golden-amber stepped ring (r ~ 0.84) + inner ring (r ~ 0.68)
            ring_out = math.exp(-((r - 0.84) ** 2) / (0.055 * 0.055))
            ring_in = math.exp(-((r - 0.69) ** 2) / (0.040 * 0.040))
            # Arcane tick marks / stepping-disc rune notches between inner & outer rings
            rune_band = math.exp(-((r - 0.765) ** 2) / (0.055 * 0.055))
            glyph = (0.5 + 0.5 * math.cos(ang * 12.0)) ** 3.0
            # Swirling Limbo dimensional spiral inside the portal
            spiral = 0.5 + 0.5 * math.sin(ang * 5.0 - r * 14.0)
            spiral2 = 0.5 + 0.5 * math.sin(ang * 3.0 + r * 9.0)
            vortex = clamp01((0.35 + 0.45 * spiral + 0.20 * spiral2) * clamp01((0.72 - r) / 0.14))
            core_glow = math.exp(-(r * r) / (0.28 * 0.28)) * 0.45

            outer_fade = clamp01((0.99 - r) / 0.11)
            gold_energy = clamp01((ring_out * 1.15 + ring_in * 0.85 + rune_band * glyph * 0.95) * outer_fade)
            violet_energy = clamp01((vortex * 0.72 + core_glow) * outer_fade)
            alpha_f = clamp01(max(gold_energy, violet_energy * 0.88))
            if alpha_f < 0.02:
                continue

            # Blend blazing Limbo gold-orange ring + deep royal violet-magenta dimensional interior
            gr, gg, gb = 1.00, 0.78, 0.28
            vr, vg, vb = 0.76, 0.16, 0.92
            w_g = gold_energy / max(1e-4, gold_energy + violet_energy * 0.8)
            rr = clamp01(gr * w_g + vr * (1.0 - w_g) + ring_out * 0.22)
            gg_c = clamp01(gg * w_g + vg * (1.0 - w_g) + ring_out * 0.20)
            bb = clamp01(gb * w_g + vb * (1.0 - w_g) + core_glow * 0.35)
            px[x, y] = (int(rr * 255), int(gg_c * 255), int(bb * 255), int(alpha_f * 255))
    img.save(OUT / "magik_portal.png")


def make_magik_rune() -> None:
    """256x256 fiery Limbo demonic summoning sigil (hexagram/star geometry + double rune rings)."""
    s = 256
    img = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    px = img.load()
    for y in range(s):
        for x in range(s):
            nx = (x + 0.5) / s * 2.0 - 1.0
            ny = (y + 0.5) / s * 2.0 - 1.0
            r = math.hypot(nx, ny)
            if r > 0.99:
                continue
            ang = math.atan2(ny, nx)
            # Double outer sigil rings
            r1 = math.exp(-((r - 0.88) ** 2) / (0.032 * 0.032))
            r2 = math.exp(-((r - 0.73) ** 2) / (0.026 * 0.026))
            r3 = math.exp(-((r - 0.34) ** 2) / (0.028 * 0.028))
            # Geometric 6-point Limbo star polygon
            a6 = ((ang % (math.pi / 3.0)) + math.pi / 3.0) % (math.pi / 3.0) - math.pi / 6.0
            star_r = 0.72 * math.cos(math.pi / 6.0) / max(0.35, math.cos(a6))
            star1 = math.exp(-((r - star_r) ** 2) / (0.024 * 0.024)) if r < 0.76 else 0.0
            a6b = (((ang + math.pi / 6.0) % (math.pi / 3.0)) + math.pi / 3.0) % (math.pi / 3.0) - math.pi / 6.0
            star_rb = 0.72 * math.cos(math.pi / 6.0) / max(0.35, math.cos(a6b))
            star2 = math.exp(-((r - star_rb) ** 2) / (0.024 * 0.024)) if r < 0.76 else 0.0
            # Rune notches around outer band
            notches = math.exp(-((r - 0.805) ** 2) / (0.042 * 0.042)) * ((0.5 + 0.5 * math.cos(ang * 18.0)) ** 4.0)
            # Soft glowing hellfire floor haze
            haze = math.exp(-(r * r) / (0.58 * 0.58)) * 0.22

            outer_fade = clamp01((0.99 - r) / 0.08)
            val = clamp01((max(r1, r2, r3, star1 * 0.9, star2 * 0.9, notches * 0.85) + haze) * outer_fade)
            if val < 0.02:
                continue
            c = int(round(255 * clamp01(0.45 + 0.55 * val)))
            a = int(round(255 * val))
            px[x, y] = (c, c, c, a)
    img.save(OUT / "magik_rune.png")


if __name__ == "__main__":
    OUT.mkdir(parents=True, exist_ok=True)
    make_magik_slash()
    make_magik_portal()
    make_magik_rune()
    print(f"[OK] Generated 3 Magik 3D VFX textures in {OUT}")
