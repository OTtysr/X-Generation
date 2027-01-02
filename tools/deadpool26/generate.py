#!/usr/bin/env python3
"""Deterministic XG ModEngine 0.26.0 asset generator for Deadpool (deadpool26).

Produces:
  - 21 16-track R6 V7.1 adaptive motions (data/engine_motion <-> assets/r6 byte-exact)
  - 7 Motion Matching trajectories + Steve & Alex pose search databases (data <-> assets byte-exact)
  - 13 unified action timelines (data/engine_action <-> assets/engine_action byte-exact)
  - 6 GAS-style abilities, schedules, ability-action bindings, and 3 Ability Flow v2 (cutAt) graphs
  - 5 reusable EngineFxGraph specs + 7 EngineSoundSpec spatial sound specs
  - 1 vanilla-style Morphe EngineUiDocument HUD (data/engine_ui <-> assets/engine_ui byte-exact)

Usage:
  python -B tools/deadpool26/generate.py
  python -B tools/deadpool26/generate.py --check
"""
from __future__ import annotations

import argparse
import hashlib
import json
import math
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
RES = ROOT / "src" / "main" / "resources"
NS = "xgeneration"
KIT = "deadpool26"

ALL_BONES = [
    "root", "pelvis", "torso", "head",
    "right_upper_arm", "right_lower_arm", "right_hand",
    "left_upper_arm", "left_lower_arm", "left_hand",
    "right_upper_leg", "right_lower_leg", "right_foot",
    "left_upper_leg", "left_lower_leg", "left_foot",
]

UPPER_BONES = [
    "torso", "head",
    "right_upper_arm", "right_lower_arm", "right_hand",
    "left_upper_arm", "left_lower_arm", "left_hand",
]


def q_from_zyx_deg(rx_deg: float, ry_deg: float, rz_deg: float) -> list[float]:
    """Build unit XYZW quaternion matching R6Transform.eulerZYX (Rz * Ry * Rx)."""
    hx = math.radians(rx_deg) * 0.5
    hy = math.radians(ry_deg) * 0.5
    hz = math.radians(rz_deg) * 0.5
    cx, sx = math.cos(hx), math.sin(hx)
    cy, sy = math.cos(hy), math.sin(hy)
    cz, sz = math.cos(hz), math.sin(hz)
    # Rz * Ry * Rx
    qx = cz * cy * sx - sz * sy * cx
    qy = cz * sy * cx + sz * cy * sx
    qz = sz * cy * cx - cz * sy * sx
    qw = cz * cy * cx + sz * sy * sx
    n = math.sqrt(qx * qx + qy * qy + qz * qz + qw * qw)
    if n < 1e-12:
        return [0.0, 0.0, 0.0, 1.0]
    if qw < 0.0:
        n = -n
    return [round(qx / n, 6), round(qy / n, 6), round(qz / n, 6), round(qw / n, 6)]


def mirror_bone(bone: str) -> str:
    if bone.startswith("right_"):
        return "left_" + bone[6:]
    if bone.startswith("left_"):
        return "right_" + bone[5:]
    return bone


def mirror_key(key: dict) -> dict:
    out = {"time": key["time"]}
    if "translation" in key:
        tx, ty, tz = key["translation"]
        out["translation"] = [round(-tx, 5), round(ty, 5), round(tz, 5)]
    qx, qy, qz, qw = key["rotation"]
    out["rotation"] = [round(qx, 6), round(-qy, 6), round(-qz, 6), round(qw, 6)]
    return out


def mirror_clip(clip: dict, new_id: str) -> dict:
    tracks = {}
    for bone in ALL_BONES:
        src_bone = mirror_bone(bone)
        tracks[bone] = [mirror_key(k) for k in clip["tracks"][src_bone]]
    return {
        "format": 1,
        "id": new_id,
        "length": clip["length"],
        "loop": clip["loop"],
        "tracks": tracks,
        "notifies": clip.get("notifies", []),
    }


def make_clip(name: str, ticks: int, loop: bool, sampler) -> dict:
    """Sample all 16 R6 bones at exact 20 Hz ticks (0..ticks inclusive)."""
    length = round(ticks / 20.0, 4)
    tracks: dict[str, list[dict]] = {b: [] for b in ALL_BONES}
    for i in range(ticks + 1):
        u = 0.0 if ticks == 0 else (i / ticks)
        t = round(i / 20.0, 4)
        frame = sampler(u, i, ticks)
        for bone in ALL_BONES:
            val = frame.get(bone)
            if val is None:
                key = {"time": t, "rotation": [0.0, 0.0, 0.0, 1.0]}
            elif len(val) == 3:
                rx, ry, rz = val
                key = {"time": t, "rotation": q_from_zyx_deg(rx, ry, rz)}
            else:
                rx, ry, rz, tx, ty, tz = val
                key = {
                    "time": t,
                    "translation": [round(tx, 5), round(ty, 5), round(tz, 5)],
                    "rotation": q_from_zyx_deg(rx, ry, rz),
                }
            tracks[bone].append(key)
    return {
        "format": 1,
        "id": f"{NS}:{KIT}/{name}",
        "length": length,
        "loop": loop,
        "tracks": tracks,
        "notifies": [],
    }


def smooth(u: float) -> float:
    u = max(0.0, min(1.0, u))
    return u * u * (3.0 - 2.0 * u)


def bell(u: float, peak: float = 0.45) -> float:
    u = max(0.0, min(1.0, u))
    if u <= peak:
        return smooth(u / max(1e-6, peak))
    return smooth((1.0 - u) / max(1e-6, 1.0 - peak))


def lerp(a: float, b: float, t: float) -> float:
    return a + (b - a) * t


def piecewise(u: float, pts: list[tuple[float, float]]) -> float:
    if u <= pts[0][0]:
        return pts[0][1]
    for idx in range(len(pts) - 1):
        u0, v0 = pts[idx]
        u1, v1 = pts[idx + 1]
        if u <= u1:
            t = (u - u0) / max(1e-6, u1 - u0)
            return lerp(v0, v1, smooth(t))
    return pts[-1][1]


# ---------- 1. LOCOMOTION CLIPS (20 Hz in-place, all 16 tracks) ----------

def sample_idle(u: float, i: int, n: int) -> dict:
    a = 2.0 * math.pi * u
    b = math.sin(a)
    c = math.cos(a)
    return {
        "pelvis": (0.0, -3.0 + 1.0 * c, 0.0, 0.0, 0.18 * b, 0.0),
        "torso": (0.5 + 0.9 * b, 3.0 - 0.8 * c, 0.0),
        "head": (-0.5 - 0.6 * b, 0.0, 0.8 * c),
        "right_upper_arm": (-12.0 + 2.2 * b, 6.0, 7.0 + 1.0 * c),
        "right_lower_arm": (-14.0 + 1.8 * b, 0.0, -3.0),
        "right_hand": (2.0, 0.0, 0.0),
        "left_upper_arm": (-12.0 - 2.0 * b, -6.0, -7.0 - 1.0 * c),
        "left_lower_arm": (-14.0 - 1.6 * b, 0.0, 3.0),
        "left_hand": (2.0, 0.0, 0.0),
        "right_upper_leg": (-2.5 - 0.8 * b, 2.5, 1.5),
        "right_lower_leg": (4.0 + 1.0 * b, 0.0, 0.0),
        "right_foot": (-1.5, 0.0, 0.0),
        "left_upper_leg": (2.5 + 0.8 * b, -2.5, -1.5),
        "left_lower_leg": (3.0 + 0.8 * b, 0.0, 0.0),
        "left_foot": (-2.0, 0.0, 0.0),
    }


def sample_crouch_idle(u: float, i: int, n: int) -> dict:
    a = 2.0 * math.pi * u
    b = math.sin(a)
    return {
        "pelvis": (14.0 + 1.5 * b, -10.0, 0.0, 0.0, 2.2 + 0.3 * b, 0.6),
        "torso": (12.0 + 1.0 * b, 10.0, 0.0),
        "head": (-18.0 - 1.0 * b, 0.0, 0.0),
        "right_upper_arm": (-32.0 + 3.0 * b, 14.0, 14.0),
        "right_lower_arm": (-38.0 + 2.0 * b, 0.0, -8.0),
        "left_upper_arm": (-36.0 - 3.0 * b, -16.0, -14.0),
        "left_lower_arm": (-42.0 - 2.0 * b, 0.0, 8.0),
        "right_upper_leg": (-34.0 - 2.0 * b, 6.0, 6.0),
        "right_lower_leg": (56.0 + 2.0 * b, 0.0, 0.0),
        "right_foot": (-20.0, 0.0, 0.0),
        "left_upper_leg": (18.0 + 2.0 * b, -8.0, -6.0),
        "left_lower_leg": (42.0 + 2.0 * b, 0.0, 0.0),
        "left_foot": (-24.0, 0.0, 0.0),
    }


def sample_walk(u: float, i: int, n: int) -> dict:
    a = 2.0 * math.pi * u
    s = math.sin(a)
    c = math.cos(a)
    bob = -0.35 * abs(math.sin(a))
    return {
        "pelvis": (2.0, 4.0 * s, 1.2 * s, 0.0, bob, 0.0),
        "torso": (2.0, -5.0 * s, -1.0 * s),
        "head": (-3.0, 1.0 * s, 0.0),
        "right_upper_arm": (-6.0 + 22.0 * s, 3.0, 5.0),
        "right_lower_arm": (-12.0 - 8.0 * max(0.0, -s), 0.0, -2.0),
        "left_upper_arm": (-6.0 - 22.0 * s, -3.0, -5.0),
        "left_lower_arm": (-12.0 - 8.0 * max(0.0, s), 0.0, 2.0),
        "right_upper_leg": (-28.0 * s, 0.0, 1.0),
        "right_lower_leg": (8.0 + 20.0 * max(0.0, c), 0.0, 0.0),
        "right_foot": (-6.0 * s, 0.0, 0.0),
        "left_upper_leg": (28.0 * s, 0.0, -1.0),
        "left_lower_leg": (8.0 + 20.0 * max(0.0, -c), 0.0, 0.0),
        "left_foot": (6.0 * s, 0.0, 0.0),
    }


def sample_run(u: float, i: int, n: int) -> dict:
    a = 2.0 * math.pi * u
    s = math.sin(a)
    c = math.cos(a)
    bob = -0.75 * abs(math.sin(a)) + 0.25
    return {
        "pelvis": (5.5, 6.5 * s, 2.0 * s, 0.0, bob, -0.15),
        "torso": (5.5, -8.0 * s, -1.8 * s),
        "head": (-9.5, 1.5 * s, 0.0),
        "right_upper_arm": (-10.0 + 38.0 * s, 5.0, 7.0),
        "right_lower_arm": (-28.0 - 14.0 * max(0.0, -s), 0.0, -3.0),
        "left_upper_arm": (-10.0 - 38.0 * s, -5.0, -7.0),
        "left_lower_arm": (-28.0 - 14.0 * max(0.0, s), 0.0, 3.0),
        "right_upper_leg": (-44.0 * s, 0.0, 1.5),
        "right_lower_leg": (12.0 + 36.0 * max(0.0, c), 0.0, 0.0),
        "right_foot": (-10.0 * s, 0.0, 0.0),
        "left_upper_leg": (44.0 * s, 0.0, -1.5),
        "left_lower_leg": (12.0 + 36.0 * max(0.0, -c), 0.0, 0.0),
        "left_foot": (10.0 * s, 0.0, 0.0),
    }


def sample_backward(u: float, i: int, n: int) -> dict:
    a = 2.0 * math.pi * u
    s = math.sin(a)
    c = math.cos(a)
    bob = -0.35 * abs(math.sin(a))
    return {
        "pelvis": (-2.0, -4.0 * s, 1.2 * s, 0.0, bob, 0.1),
        "torso": (-1.5, 4.5 * s, -1.0 * s),
        "head": (2.5, -1.0 * s, 0.0),
        "right_upper_arm": (-10.0 - 16.0 * s, 5.0, 6.0),
        "right_lower_arm": (-16.0, 0.0, -3.0),
        "left_upper_arm": (-10.0 + 16.0 * s, -5.0, -6.0),
        "left_lower_arm": (-16.0, 0.0, 3.0),
        "right_upper_leg": (22.0 * s, 0.0, 1.5),
        "right_lower_leg": (10.0 + 18.0 * max(0.0, -c), 0.0, 0.0),
        "left_upper_leg": (-22.0 * s, 0.0, -1.5),
        "left_lower_leg": (10.0 + 18.0 * max(0.0, c), 0.0, 0.0),
    }


def sample_strafe_left(u: float, i: int, n: int) -> dict:
    a = 2.0 * math.pi * u
    s = math.sin(a)
    c = math.cos(a)
    bob = -0.35 * abs(math.sin(a))
    return {
        "pelvis": (2.0, -6.0, -3.0 + 1.5 * s, 0.0, bob, 0.0),
        "torso": (2.0, 6.0, 2.0 - 1.0 * s),
        "head": (-3.0, 0.0, 1.0),
        "right_upper_arm": (-10.0 + 8.0 * s, 6.0, 7.0),
        "right_lower_arm": (-16.0, 0.0, -3.0),
        "left_upper_arm": (-10.0 - 8.0 * s, -6.0, -7.0),
        "left_lower_arm": (-16.0, 0.0, 3.0),
        "right_upper_leg": (-6.0 * c, 0.0, 6.0 + 16.0 * s),
        "right_lower_leg": (10.0 + 14.0 * max(0.0, -s), 0.0, 0.0),
        "left_upper_leg": (6.0 * c, 0.0, -6.0 + 16.0 * s),
        "left_lower_leg": (10.0 + 14.0 * max(0.0, s), 0.0, 0.0),
    }


# ---------- 2. UTILITY CLIPS (Guns, Holster, Heal, Prone) ----------
# Dual-katana combo, deflect, riposte, back-rack draw, and 8-way combat rolls are loaded directly
# from visually audited UE4 TwinSword Animset Expansion R6 sources in tools/deadpool26/sources/.


def sample_dual_pistol_fire(u: float, i: int, n: int) -> dict:
    """Upper-body akimbo Desert Eagle recoil kick + quick recover."""
    kick = bell(u, 0.25)
    return {
        "torso": (-5.0 * kick, 4.0 * kick, 0.0),
        "head": (-3.0 * kick, 0.0, 0.0),
        "right_upper_arm": (-86.0 - 20.0 * kick, 4.0, 6.0),
        "right_lower_arm": (-12.0 - 10.0 * kick, 0.0, 0.0),
        "right_hand": (-14.0 * kick, 0.0, 0.0),
        "left_upper_arm": (-86.0 - 14.0 * kick, -4.0, -6.0),
        "left_lower_arm": (-12.0 - 8.0 * kick, 0.0, 0.0),
        "left_hand": (-10.0 * kick, 0.0, 0.0),
    }


def sample_dual_pistol_reload(u: float, i: int, n: int) -> dict:
    """Stylish Deadpool akimbo mag-drop, waist slap, and twin slide rack."""
    drop = piecewise(u, [(0.0, 0.0), (0.25, 1.0), (0.55, 0.8), (0.8, 0.3), (1.0, 0.0)])
    rack = bell(u, 0.72)
    return {
        "torso": (6.0 * drop, -8.0 * drop + 10.0 * rack, 0.0),
        "head": (12.0 * drop - 6.0 * rack, 0.0, 4.0 * drop),
        "right_upper_arm": (-72.0 + 38.0 * drop - 18.0 * rack, 22.0 * drop, 16.0 * drop),
        "right_lower_arm": (-24.0 - 38.0 * drop - 14.0 * rack, 0.0, -10.0),
        "right_hand": (24.0 * drop - 18.0 * rack, 0.0, 0.0),
        "left_upper_arm": (-72.0 + 38.0 * drop - 18.0 * rack, -22.0 * drop, -16.0 * drop),
        "left_lower_arm": (-24.0 - 38.0 * drop - 14.0 * rack, 0.0, 10.0),
        "left_hand": (24.0 * drop - 18.0 * rack, 0.0, 0.0),
    }


def sample_rack_reach_back(u: float, i: int, n: int) -> dict:
    """Over-shoulder cross-reach to draw/stow back katanas or shotgun."""
    w = bell(u, 0.44)
    return {
        "torso": (-8.0 * w, 24.0 * w, -5.0 * w),
        "head": (-6.0 * w, -18.0 * w, 4.0 * w),
        "right_upper_arm": (-152.0 * w - 20.0 * (1.0 - w), 22.0 * w, -28.0 * w),
        "right_lower_arm": (-68.0 * w - 20.0 * (1.0 - w), 0.0, -12.0 * w),
        "left_upper_arm": (-32.0 * w - 20.0 * (1.0 - w), -14.0, -14.0),
        "left_lower_arm": (-28.0, 0.0, 6.0),
    }


def sample_rack_reach_holster(u: float, i: int, n: int) -> dict:
    """Crisp hip/calf tactical draw/stow."""
    w = bell(u, 0.42)
    return {
        "torso": (14.0 * w, -16.0 * w, 5.0 * w),
        "head": (12.0 * w, 12.0 * w, 0.0),
        "right_upper_arm": (24.0 * w - 18.0 * (1.0 - w), 14.0 * w, 16.0 * w),
        "right_lower_arm": (-48.0 * w - 18.0 * (1.0 - w), 0.0, -8.0 * w),
        "left_upper_arm": (-28.0, -12.0, -12.0),
        "left_lower_arm": (-30.0, 0.0, 6.0),
    }


def sample_fast_heal_focus(u: float, i: int, n: int) -> dict:
    """One-handed neck/arm crack & rapid cellular regen pulse."""
    w = bell(u, 0.45)
    shake = math.sin(u * math.pi * 4.0) * 12.0 * w
    return {
        "torso": (-6.0 * w, 8.0 * w, 4.0 * w),
        "head": (-10.0 * w, 16.0 * w, shake),
        "right_upper_arm": (-54.0 * w - 18.0 * (1.0 - w), 26.0 * w, -14.0 * w),
        "right_lower_arm": (-74.0 * w - 20.0 * (1.0 - w), 0.0, -12.0 * w),
        "left_upper_arm": (-26.0, -14.0, -16.0 - 8.0 * w),
        "left_lower_arm": (-32.0, 0.0, 8.0),
    }


def sample_downed_prone(u: float, i: int, n: int) -> dict:
    """Prone downed recovery loop with labored breathing."""
    b = math.sin(2.0 * math.pi * u)
    return {
        "pelvis": (86.0, 0.0, 4.0 * b, 0.0, 9.6, 0.0),
        "torso": (-8.0 + 3.0 * b, 4.0 * b, 0.0),
        "head": (-58.0 + 4.0 * b, 10.0 * b, 0.0),
        "right_upper_arm": (-96.0 + 5.0 * b, 18.0, 26.0),
        "right_lower_arm": (-48.0, 0.0, -14.0),
        "left_upper_arm": (-88.0 - 5.0 * b, -22.0, -28.0),
        "left_lower_arm": (-54.0, 0.0, 14.0),
        "right_upper_leg": (8.0 + 3.0 * b, 0.0, 10.0),
        "right_lower_leg": (22.0 - 4.0 * b, 0.0, 0.0),
        "left_upper_leg": (12.0 - 3.0 * b, 0.0, -12.0),
        "left_lower_leg": (18.0 + 4.0 * b, 0.0, 0.0),
    }


def make_trajectory(name: str, clip_name: str, ticks: int, vx: float, vz: float) -> dict:
    """Build 20 Hz trajectory matching EngineMotionTrajectory (units: blocks; -Z is forward)."""
    points = []
    for i in range(ticks + 1):
        t = round(i / 20.0, 4)
        points.append({
            "time": t,
            "position": [round(vx * t, 5), round(vz * t, 5)],
            "facingDegrees": 0,
        })
    return {
        "format": 1,
        "id": f"{NS}:{KIT}/{name}",
        "clip": f"{NS}:{KIT}/{clip_name}",
        "length": round(ticks / 20.0, 4),
        "points": points,
    }


def make_pose_search(profile: str) -> dict:
    clips = [
        ("idle", "idle_path", [f"{NS}:ground", f"{NS}:idle"]),
        ("walk", "walk_path", [f"{NS}:ground", f"{NS}:walk", f"{NS}:gait"]),
        ("run", "run_path", [f"{NS}:ground", f"{NS}:run", f"{NS}:gait"]),
        ("backward", "backward_path", [f"{NS}:ground", f"{NS}:backward", f"{NS}:gait"]),
        ("strafe_left", "strafe_left_path", [f"{NS}:ground", f"{NS}:strafe_left", f"{NS}:gait"]),
        ("strafe_right", "strafe_right_path", [f"{NS}:ground", f"{NS}:strafe_right", f"{NS}:gait"]),
        ("crouch_idle", "crouch_idle_path", [f"{NS}:ground", f"{NS}:crouch"]),
    ]
    return {
        "format": 1,
        "id": f"{NS}:{KIT}/{profile}",
        "poseMode": "adaptive",
        "profile": profile,
        "sampleRateHz": 20,
        "horizonsTicks": [3, 6, 10],
        "weights": {
            "position": 1.0,
            "velocity": 0.35,
            "trajectoryPosition": 32.0,
            "trajectoryFacing": 2.0,
        },
        "normalization": {
            "mode": "zscore",
            "minStdDev": 0.02,
        },
        "clips": [
            {
                "clip": f"{NS}:{KIT}/{c}",
                "trajectory": f"{NS}:{KIT}/{p}",
                "tags": tags,
            }
            for c, p, tags in clips
        ],
    }


def make_action(
    name: str,
    ticks: int,
    clip_name: str,
    mask,
    tags: list[str],
    events: list[dict],
    colliders: list[dict],
    blend_in: int = 1,
    blend_out: int = 1,
    clip_start: float = 0.0,
    clip_end: float | None = None,
) -> dict:
    resolved_end = round(ticks / 20.0, 4) if clip_end is None else round(clip_end, 4)
    return {
        "format": 1,
        "id": f"{NS}:{KIT}/{name}",
        "durationTicks": ticks,
        "poseMode": "adaptive",
        "tags": tags,
        "tracks": [
            {
                "id": "main",
                "clip": f"{NS}:{KIT}/{clip_name}",
                "startTick": 0,
                "endTick": ticks,
                "clipStart": round(clip_start, 4),
                "clipEnd": resolved_end,
                "blendInTicks": blend_in,
                "blendOutTicks": blend_out,
                "mask": mask,
                "weight": 1,
            }
        ],
        "events": events,
        "colliders": colliders,
    }


def collider(cid: str, bone: str, role: str, start: int, end: int, center: list[float], half: list[float]) -> dict:
    return {
        "id": cid,
        "bone": bone,
        "role": role,
        "startTick": start,
        "endTick": end,
        "shape": "box",
        "center": center,
        "halfExtents": half,
        "rotation": [0, 0, 0, 1],
    }


def build_all_files() -> dict[Path, bytes]:
    files: dict[Path, bytes] = {}

    def put_json(rel: str, obj: dict) -> None:
        raw = (json.dumps(obj, indent=2, ensure_ascii=False) + "\n").encode("utf-8")
        files[RES / rel] = raw

    def put_mirrored_json(data_rel: str, asset_rel: str, obj: dict) -> None:
        raw = (json.dumps(obj, indent=2, ensure_ascii=False) + "\n").encode("utf-8")
        files[RES / data_rel] = raw
        files[RES / asset_rel] = raw

    # --- 1. Motions (16 visually-audited UE4 TwinSword mocap clips + locomotion + utility clips) ---
    src_dir = ROOT / "tools" / "deadpool26" / "sources"
    ue4_names = [
        "katana_slash_1", "katana_slash_2", "katana_slash_3", "katana_finisher", "katana_recover",
        "katana_deflect", "katana_riposte", "rack_reach_back",
        "combat_roll", "combat_roll_fr", "combat_roll_r", "combat_roll_br",
        "combat_roll_b", "combat_roll_bl", "combat_roll_l", "combat_roll_fl",
    ]
    ue4_clips = [
        json.loads((src_dir / f"twinsword_{name}.json").read_text(encoding="utf-8"))
        for name in ue4_names
    ]

    strafe_l = make_clip("strafe_left", 16, True, sample_strafe_left)
    strafe_r = mirror_clip(strafe_l, f"{NS}:{KIT}/strafe_right")

    clips = [
        *ue4_clips,
        make_clip("idle", 24, True, sample_idle),
        make_clip("walk", 16, True, sample_walk),
        make_clip("run", 12, True, sample_run),
        make_clip("backward", 16, True, sample_backward),
        strafe_l,
        strafe_r,
        make_clip("crouch_idle", 24, True, sample_crouch_idle),
        make_clip("dual_pistol_fire", 6, False, sample_dual_pistol_fire),
        make_clip("dual_pistol_reload", 20, False, sample_dual_pistol_reload),
        make_clip("rack_reach_holster", 8, False, sample_rack_reach_holster),
        make_clip("fast_heal_focus", 10, False, sample_fast_heal_focus),
        make_clip("downed_prone", 16, True, sample_downed_prone),
    ]
    for clip in clips:
        short = clip["id"].split("/")[-1]
        put_mirrored_json(
            f"data/{NS}/engine_motion/{KIT}/{short}.json",
            f"assets/{NS}/r6/{KIT}/{short}.json",
            clip,
        )

    # --- 2. Motion Matching Trajectories + Steve/Alex PoseSearch DB ---
    trajectories = [
        make_trajectory("idle_path", "idle", 24, 0.0, 0.0),
        make_trajectory("walk_path", "walk", 16, 0.0, -3.6),
        make_trajectory("run_path", "run", 12, 0.0, -6.0),
        make_trajectory("backward_path", "backward", 16, 0.0, 3.4),
        make_trajectory("strafe_left_path", "strafe_left", 16, 3.8, 0.0),
        make_trajectory("strafe_right_path", "strafe_right", 16, -3.8, 0.0),
        make_trajectory("crouch_idle_path", "crouch_idle", 24, 0.0, 0.0),
    ]
    for traj in trajectories:
        short = traj["id"].split("/")[-1]
        put_mirrored_json(
            f"data/{NS}/engine_motion_trajectory/{KIT}/{short}.json",
            f"assets/{NS}/engine_motion_trajectory/{KIT}/{short}.json",
            traj,
        )

    for profile in ("steve", "alex"):
        put_mirrored_json(
            f"data/{NS}/engine_pose_search/{KIT}/{profile}.json",
            f"assets/{NS}/engine_pose_search/{KIT}/{profile}.json",
            make_pose_search(profile),
        )

    # --- 3. Unified Action Timelines (13 actions, data <-> assets byte-exact) ---
    # Katana combo, deflect, riposte, back-rack draw, and 8-way combat roll use visually-audited
    # 60 Hz UE4 TwinSword mocap clips with blend_in/out=0 (DeadpoolMotion monotonic smoothstep
    # handles all transitions so clips never dip through neutral IDENTITY T-pose!).
    # Combo slash particle events are intentionally omitted for a clean, uncluttered blade silhouette.
    actions = [
        make_action(
            "katana_slash_1", 10, "katana_slash_1", "all",
            [f"{NS}:deadpool", f"{NS}:katana_combo", f"{NS}:melee"],
            [
                {"tick": 0, "kind": "marker", "id": f"{NS}:deadpool_slash_1_start"},
                {"tick": 2, "kind": "sound", "id": "minecraft:entity.player.attack.sweep", "socket": "right_hand", "volume": 0.72, "pitch": 1.32},
                {"tick": 10, "kind": "marker", "id": f"{NS}:deadpool_slash_1_end"},
            ],
            [
                collider("slash_1_arc", "root", "hit", 2, 6, [0.0, 10.0, -20.0], [16.0, 13.0, 16.0]),
                collider("right_blade_arc", "right_hand", "hit", 2, 6, [0.0, 6.0, -12.0], [9.5, 9.5, 14.0]),
            ],
            blend_in=0, blend_out=0,
        ),
        make_action(
            "katana_slash_2", 10, "katana_slash_2", "all",
            [f"{NS}:deadpool", f"{NS}:katana_combo", f"{NS}:melee"],
            [
                {"tick": 0, "kind": "marker", "id": f"{NS}:deadpool_slash_2_start"},
                {"tick": 3, "kind": "sound", "id": "minecraft:entity.player.attack.sweep", "socket": "left_hand", "volume": 0.75, "pitch": 1.22},
                {"tick": 10, "kind": "marker", "id": f"{NS}:deadpool_slash_2_end"},
            ],
            [
                collider("slash_2_arc", "root", "hit", 3, 7, [0.0, 10.0, -20.0], [16.5, 13.0, 16.0]),
                collider("left_blade_arc", "left_hand", "hit", 3, 7, [0.0, 6.0, -12.0], [9.5, 9.5, 14.0]),
            ],
            blend_in=0, blend_out=0,
        ),
        make_action(
            "katana_slash_3", 12, "katana_slash_3", "all",
            [f"{NS}:deadpool", f"{NS}:katana_combo", f"{NS}:melee"],
            [
                {"tick": 0, "kind": "marker", "id": f"{NS}:deadpool_slash_3_start"},
                {"tick": 3, "kind": "sound", "id": "minecraft:entity.player.attack.crit", "socket": "right_hand", "volume": 0.85, "pitch": 1.12},
                {"tick": 12, "kind": "marker", "id": f"{NS}:deadpool_slash_3_end"},
            ],
            [
                collider("slash_3_arc", "root", "hit", 2, 8, [0.0, 10.0, -21.0], [18.0, 13.0, 17.0]),
                collider("cross_right_blade", "right_hand", "hit", 2, 8, [0.0, 6.0, -12.0], [10.0, 9.5, 15.0]),
                collider("cross_left_blade", "left_hand", "hit", 2, 8, [0.0, 6.0, -12.0], [10.0, 9.5, 15.0]),
            ],
            blend_in=0, blend_out=0,
        ),
        make_action(
            "katana_finisher", 18, "katana_finisher", "all",
            [f"{NS}:deadpool", f"{NS}:katana_combo", f"{NS}:finisher"],
            [
                {"tick": 0, "kind": "marker", "id": f"{NS}:deadpool_finisher_start"},
                {"tick": 3, "kind": "sound", "id": "minecraft:item.trident.riptide_1", "socket": "torso", "volume": 0.78, "pitch": 1.38},
                {"tick": 18, "kind": "marker", "id": f"{NS}:deadpool_finisher_end"},
            ],
            [
                collider("finisher_arc", "root", "hit", 3, 10, [0.0, 10.0, -22.0], [20.0, 13.5, 18.0]),
                collider("spin_right_blade", "right_hand", "hit", 3, 10, [0.0, 6.0, -12.0], [11.0, 10.0, 16.0]),
                collider("spin_left_blade", "left_hand", "hit", 3, 10, [0.0, 6.0, -12.0], [11.0, 10.0, 16.0]),
            ],
            blend_in=0, blend_out=0,
        ),
        make_action(
            "katana_recover", 7, "katana_recover", "all",
            [f"{NS}:deadpool", f"{NS}:recover"],
            [{"tick": 7, "kind": "marker", "id": f"{NS}:deadpool_recover_end"}],
            [],
            blend_in=0, blend_out=0,
        ),
        make_action(
            "katana_deflect", 10, "katana_deflect", "upper",
            [f"{NS}:deadpool", f"{NS}:deflect", f"{NS}:guard"],
            [
                {"tick": 0, "kind": "marker", "id": f"{NS}:deadpool_deflect_start"},
                {"tick": 2, "kind": "fx", "id": f"{NS}:{KIT}/deflect_spark_burst", "socket": "right_hand"},
                {"tick": 1, "kind": "sound", "id": "minecraft:item.shield.block", "socket": "right_hand", "volume": 0.65, "pitch": 1.75},
                {"tick": 10, "kind": "marker", "id": f"{NS}:deadpool_deflect_end"},
            ],
            [
                collider("deflect_guard_front", "root", "guard", 1, 9, [0.0, 10.0, -14.0], [14.0, 14.0, 10.0]),
                collider("deflect_guard_r", "right_hand", "guard", 1, 9, [0.0, 2.0, -10.0], [11.0, 13.0, 10.0]),
                collider("deflect_guard_l", "left_hand", "guard", 1, 9, [0.0, 2.0, -10.0], [11.0, 13.0, 10.0]),
            ],
            blend_in=0, blend_out=0,
        ),
        make_action(
            "katana_riposte", 11, "katana_riposte", "all",
            [f"{NS}:deadpool", f"{NS}:deflect", f"{NS}:riposte"],
            [
                {"tick": 0, "kind": "marker", "id": f"{NS}:deadpool_riposte_start"},
                {"tick": 2, "kind": "sound", "id": "minecraft:entity.player.attack.crit", "socket": "right_hand", "volume": 0.92, "pitch": 1.30},
                {"tick": 11, "kind": "marker", "id": f"{NS}:deadpool_riposte_end"},
            ],
            [
                collider("riposte_arc", "root", "hit", 2, 7, [0.0, 10.0, -22.0], [18.0, 13.0, 18.0]),
                collider("riposte_right", "right_hand", "hit", 2, 7, [0.0, 6.0, -12.0], [10.0, 10.0, 16.0]),
                collider("riposte_left", "left_hand", "hit", 2, 7, [0.0, 6.0, -12.0], [10.0, 10.0, 16.0]),
            ],
            blend_in=0, blend_out=0,
        ),
        make_action(
            "combat_roll", 15, "combat_roll", "all",
            [f"{NS}:deadpool", f"{NS}:evade", f"{NS}:iframe"],
            [
                {"tick": 0, "kind": "marker", "id": f"{NS}:deadpool_roll_start"},
                {"tick": 1, "kind": "fx", "id": f"{NS}:{KIT}/roll_dust_trail", "socket": "pelvis"},
                {"tick": 1, "kind": "sound", "id": "minecraft:entity.player.attack.sweep", "socket": "pelvis", "volume": 0.55, "pitch": 0.85},
                {"tick": 15, "kind": "marker", "id": f"{NS}:deadpool_roll_end"},
            ],
            [collider("roll_evade_zone", "pelvis", "trigger", 1, 10, [0.0, 0.0, 0.0], [8.0, 8.0, 8.0])],
            blend_in=0, blend_out=0,
        ),
        make_action(
            "dual_pistol_fire", 6, "dual_pistol_fire", "upper",
            [f"{NS}:deadpool", f"{NS}:gunfire"],
            [{"tick": 0, "kind": "marker", "id": f"{NS}:deadpool_gun_fire"}],
            [],
            blend_in=0, blend_out=1,
        ),
        make_action(
            "dual_pistol_reload", 20, "dual_pistol_reload", "upper",
            [f"{NS}:deadpool", f"{NS}:reload"],
            [
                {"tick": 0, "kind": "marker", "id": f"{NS}:deadpool_reload_start"},
                {"tick": 14, "kind": "sound", "id": "minecraft:block.iron_trapdoor.close", "socket": "right_hand", "volume": 0.55, "pitch": 1.65},
                {"tick": 20, "kind": "marker", "id": f"{NS}:deadpool_reload_end"},
            ],
            [],
            blend_in=2, blend_out=2,
        ),
        make_action(
            "rack_reach_back", 8, "rack_reach_back", "upper",
            [f"{NS}:deadpool", f"{NS}:rack"],
            [
                {"tick": 0, "kind": "marker", "id": f"{NS}:deadpool_rack_back_start"},
                {"tick": 3, "kind": "sound", "id": "minecraft:item.bundle.remove_one", "socket": "right_hand", "volume": 0.7, "pitch": 1.25},
                {"tick": 8, "kind": "marker", "id": f"{NS}:deadpool_rack_back_end"},
            ],
            [],
            blend_in=1, blend_out=2,
        ),
        make_action(
            "rack_reach_holster", 8, "rack_reach_holster", "upper",
            [f"{NS}:deadpool", f"{NS}:rack"],
            [
                {"tick": 0, "kind": "marker", "id": f"{NS}:deadpool_rack_holster_start"},
                {"tick": 3, "kind": "sound", "id": "minecraft:item.bundle.remove_one", "socket": "right_hand", "volume": 0.7, "pitch": 1.38},
                {"tick": 8, "kind": "marker", "id": f"{NS}:deadpool_rack_holster_end"},
            ],
            [],
            blend_in=1, blend_out=2,
        ),
        make_action(
            "fast_heal_focus", 10, "fast_heal_focus", "upper",
            [f"{NS}:deadpool", f"{NS}:regen"],
            [
                {"tick": 0, "kind": "marker", "id": f"{NS}:deadpool_heal_start"},
                {"tick": 1, "kind": "fx", "id": f"{NS}:{KIT}/regen_mist_aura", "socket": "torso"},
                {"tick": 1, "kind": "sound", "id": "minecraft:block.beacon.activate", "socket": "torso", "volume": 0.45, "pitch": 1.55},
                {"tick": 10, "kind": "marker", "id": f"{NS}:deadpool_heal_end"},
            ],
            [],
            blend_in=1, blend_out=2,
        ),
    ]
    for act in actions:
        short = act["id"].split("/")[-1]
        put_mirrored_json(
            f"data/{NS}/engine_action/{KIT}/{short}.json",
            f"assets/{NS}/engine_action/{KIT}/{short}.json",
            act,
        )

    # --- 4. Abilities + Schedules + Action Bindings + Ability Flow v2 (cutAt) ---
    abilities = [
        {
            "format": 1,
            "id": f"{NS}:{KIT}/katana_combo",
            "charge": {"mode": "instant", "minTicks": 0, "maxTicks": 0, "holdTimeoutTicks": 0},
            "phases": [
                {"id": "slash_1", "ticks": 10, "cancelable": true_val()},
                {"id": "slash_2", "ticks": 10, "cancelable": true_val()},
                {"id": "slash_3", "ticks": 12, "cancelable": true_val()},
                {"id": "finisher", "ticks": 18, "cancelable": true_val()},
                {"id": "recover", "ticks": 7, "cancelable": true_val()},
            ],
            "costs": [],
            "cooldown": {"ticks": 0, "anchor": "exit", "preCommitCancelTicks": 0},
        },
        {
            "format": 1,
            "id": f"{NS}:{KIT}/katana_deflect",
            "charge": {"mode": "instant", "minTicks": 0, "maxTicks": 0, "holdTimeoutTicks": 0},
            "phases": [
                {"id": "guard", "ticks": 10, "cancelable": true_val()},
                {"id": "riposte", "ticks": 11, "cancelable": false_val()},
            ],
            "costs": [],
            "cooldown": {"ticks": 14, "anchor": "exit", "preCommitCancelTicks": 0},
        },
        {
            "format": 1,
            "id": f"{NS}:{KIT}/combat_roll",
            "charge": {"mode": "instant", "minTicks": 0, "maxTicks": 0, "holdTimeoutTicks": 0},
            "phases": [
                {"id": "roll", "ticks": 15, "cancelable": false_val()},
            ],
            "costs": [],
            "cooldown": {"ticks": 24, "anchor": "commit", "preCommitCancelTicks": 0},
        },
        {
            "format": 1,
            "id": f"{NS}:{KIT}/dual_gun_burst",
            "charge": {"mode": "instant", "minTicks": 0, "maxTicks": 0, "holdTimeoutTicks": 0},
            "phases": [
                {"id": "fire", "ticks": 6, "cancelable": true_val()},
                {"id": "reload", "ticks": 20, "cancelable": true_val()},
            ],
            "costs": [],
            "cooldown": {"ticks": 1, "anchor": "exit", "preCommitCancelTicks": 0},
        },
        {
            "format": 1,
            "id": f"{NS}:{KIT}/rack_draw",
            "charge": {"mode": "instant", "minTicks": 0, "maxTicks": 0, "holdTimeoutTicks": 0},
            "phases": [
                {"id": "reach_back", "ticks": 8, "cancelable": true_val()},
                {"id": "reach_holster", "ticks": 8, "cancelable": true_val()},
            ],
            "costs": [],
            "cooldown": {"ticks": 2, "anchor": "exit", "preCommitCancelTicks": 0},
        },
        {
            "format": 1,
            "id": f"{NS}:{KIT}/fast_heal",
            "charge": {"mode": "instant", "minTicks": 0, "maxTicks": 0, "holdTimeoutTicks": 0},
            "phases": [
                {"id": "focus", "ticks": 10, "cancelable": true_val()},
            ],
            "costs": [],
            "cooldown": {"ticks": 10, "anchor": "exit", "preCommitCancelTicks": 0},
        },
    ]
    for ab in abilities:
        short = ab["id"].split("/")[-1]
        put_json(f"data/{NS}/engine_ability/{KIT}/{short}.json", ab)

    schedules = [
        ("katana_combo", 20, False, True, [f"{NS}:deadpool_melee_active"]),
        ("katana_deflect", 35, True, True, [f"{NS}:deadpool_deflect_active"]),
        ("combat_roll", 45, True, False, [f"{NS}:deadpool_roll_active", f"{NS}:deadpool_iframe"]),
        ("dual_gun_burst", 15, False, True, [f"{NS}:deadpool_gun_active"]),
        ("rack_draw", 25, True, True, [f"{NS}:deadpool_rack_active"]),
        ("fast_heal", 30, True, True, [f"{NS}:deadpool_heal_active"]),
    ]
    for short, prio, preempt, interruptible, active_tags in schedules:
        put_json(
            f"data/{NS}/engine_ability_schedule/{KIT}/{short}.json",
            {
                "format": 1,
                "id": f"{NS}:{KIT}/{short}",
                "ability": f"{NS}:{KIT}/{short}",
                "priority": prio,
                "canPreempt": preempt,
                "interruptible": interruptible,
                "requiredTags": [],
                "blockedTags": [f"{NS}:deadpool_downed"],
                "activeTags": active_tags,
            },
        )

    bindings = [
        ("katana_combo", [
            ("slash_1", "katana_slash_1"),
            ("slash_2", "katana_slash_2"),
            ("slash_3", "katana_slash_3"),
            ("finisher", "katana_finisher"),
            ("recover", "katana_recover"),
        ]),
        ("katana_deflect", [
            ("guard", "katana_deflect"),
            ("riposte", "katana_riposte"),
        ]),
        ("combat_roll", [
            ("roll", "combat_roll"),
        ]),
        ("dual_gun_burst", [
            ("fire", "dual_pistol_fire"),
            ("reload", "dual_pistol_reload"),
        ]),
        ("rack_draw", [
            ("reach_back", "rack_reach_back"),
            ("reach_holster", "rack_reach_holster"),
        ]),
        ("fast_heal", [
            ("focus", "fast_heal_focus"),
        ]),
    ]
    for short, phase_map in bindings:
        put_json(
            f"data/{NS}/engine_ability_action/{KIT}/{short}.json",
            {
                "format": 1,
                "id": f"{NS}:{KIT}/{short}",
                "ability": f"{NS}:{KIT}/{short}",
                "phases": [{"phase": p, "action": f"{NS}:{KIT}/{a}"} for p, a in phase_map],
            },
        )

    # Ability Flow v2 with real authoritative cutAt early checkpoints & pressWindow buffering
    flows = [
        {
            "format": 2,
            "id": f"{NS}:{KIT}/katana_combo",
            "ability": f"{NS}:{KIT}/katana_combo",
            "phases": [
                {
                    "phase": "slash_1",
                    "defaultNext": "recover",
                    "rules": [
                        {
                            "next": "slash_2",
                            "cutAt": 6,
                            "pressWindow": {"from": 1, "to": 5},
                        },
                        {
                            "next": "slash_2",
                            "pressWindow": {"from": 6, "to": 9},
                        },
                    ],
                },
                {
                    "phase": "slash_2",
                    "defaultNext": "recover",
                    "rules": [
                        {
                            "next": "slash_3",
                            "cutAt": 6,
                            "pressWindow": {"from": 1, "to": 5},
                        },
                        {
                            "next": "slash_3",
                            "pressWindow": {"from": 6, "to": 9},
                        },
                    ],
                },
                {
                    "phase": "slash_3",
                    "defaultNext": "recover",
                    "rules": [
                        {
                            "next": "finisher",
                            "cutAt": 8,
                            "requiredTags": [f"{NS}:deadpool_dual_katana"],
                            "pressWindow": {"from": 2, "to": 7},
                        },
                        {
                            "next": "finisher",
                            "requiredTags": [f"{NS}:deadpool_dual_katana"],
                            "pressWindow": {"from": 8, "to": 11},
                        },
                    ],
                },
                {
                    "phase": "finisher",
                    "defaultNext": None,
                    "rules": [],
                },
                {
                    "phase": "recover",
                    "defaultNext": None,
                    "rules": [],
                },
            ],
        },
        {
            "format": 2,
            "id": f"{NS}:{KIT}/katana_deflect",
            "ability": f"{NS}:{KIT}/katana_deflect",
            "phases": [
                {
                    "phase": "guard",
                    "defaultNext": None,
                    "rules": [
                        {
                            "next": "riposte",
                            "cutAt": 5,
                            "requiredTags": [f"{NS}:deadpool_deflect_parried"],
                        },
                        {
                            "next": "riposte",
                            "requiredTags": [f"{NS}:deadpool_deflect_parried"],
                        },
                    ],
                },
                {
                    "phase": "riposte",
                    "defaultNext": None,
                    "rules": [],
                },
            ],
        },
        {
            "format": 2,
            "id": f"{NS}:{KIT}/dual_gun_burst",
            "ability": f"{NS}:{KIT}/dual_gun_burst",
            "phases": [
                {
                    "phase": "fire",
                    "defaultNext": None,
                    "rules": [
                        {
                            "next": "reload",
                            "cutAt": 2,
                            "requiredTags": [f"{NS}:deadpool_request_reload"],
                        },
                        {
                            "next": "reload",
                            "requiredTags": [f"{NS}:deadpool_request_reload"],
                        },
                    ],
                },
                {
                    "phase": "reload",
                    "defaultNext": None,
                    "rules": [],
                },
            ],
        },
        {
            "format": 2,
            "id": f"{NS}:{KIT}/rack_draw",
            "ability": f"{NS}:{KIT}/rack_draw",
            "phases": [
                {
                    "phase": "reach_back",
                    "defaultNext": None,
                    "rules": [
                        {
                            "next": "reach_holster",
                            "cutAt": 1,
                            "requiredTags": [f"{NS}:deadpool_rack_holster"],
                        },
                    ],
                },
                {
                    "phase": "reach_holster",
                    "defaultNext": None,
                    "rules": [],
                },
            ],
        },
    ]
    for fl in flows:
        short = fl["id"].split("/")[-1]
        put_json(f"data/{NS}/engine_ability_flow/{KIT}/{short}.json", fl)

    # --- 5. Reusable FX Graphs (EngineFxGraph format 1) ---
    fx_graphs = [
        {
            "format": 1,
            "id": f"{NS}:{KIT}/katana_slash_arc",
            "durationTicks": 6,
            "roots": [{"node": "slash_group", "offsetTicks": 0}],
            "nodes": [
                {"id": "slash_group", "kind": "group", "children": [
                    {"node": "steel_sparks", "offsetTicks": 0},
                    {"node": "crimson_edge", "offsetTicks": 1},
                ]},
                {
                    "id": "steel_sparks", "kind": "emit",
                    "backend": "minecraft:particles", "resource": "minecraft:crit",
                    "anchor": {"space": "socket", "socket": "right_hand"},
                    "durationTicks": 4, "intervalTicks": 1, "particleLifeTicks": 6,
                    "distribution": {"shape": "ring", "radius": 0.45},
                    "offset": [0, 0, -0.4], "velocity": [0, 0.04, 0], "speed": 0.14,
                    "count": [{"tick": 0, "value": 6}, {"tick": 3, "value": 2}],
                    "size": [{"tick": 0, "value": 0.9}],
                    "opacity": [{"tick": 0, "value": 1.0}, {"tick": 3, "value": 0.2}],
                    "color": [{"tick": 0, "value": [0.96, 0.97, 1.0]}],
                },
                {
                    "id": "crimson_edge", "kind": "emit",
                    "backend": "minecraft:particles", "resource": "minecraft:sweep_attack",
                    "anchor": {"space": "socket", "socket": "right_hand"},
                    "durationTicks": 2, "intervalTicks": 0, "particleLifeTicks": 5,
                    "distribution": {"shape": "point"},
                    "offset": [0, 0, -0.55], "velocity": [0, 0, 0], "speed": 0.02,
                    "count": [{"tick": 0, "value": 2}],
                    "size": [{"tick": 0, "value": 1.1}],
                    "opacity": [{"tick": 0, "value": 0.9}],
                    "color": [{"tick": 0, "value": [0.85, 0.10, 0.14]}],
                },
            ],
        },
        {
            "format": 1,
            "id": f"{NS}:{KIT}/katana_cross_cleave",
            "durationTicks": 8,
            "roots": [{"node": "cleave_ring", "offsetTicks": 0}],
            "nodes": [
                {
                    "id": "cleave_ring", "kind": "emit",
                    "backend": "minecraft:particles", "resource": "minecraft:crit",
                    "anchor": {"space": "model"},
                    "durationTicks": 6, "intervalTicks": 1, "particleLifeTicks": 8,
                    "distribution": {"shape": "ring", "radius": 0.95},
                    "offset": [0, 1.0, -0.3], "velocity": [0, 0.06, 0], "speed": 0.22,
                    "count": [{"tick": 0, "value": 12}, {"tick": 5, "value": 4}],
                    "size": [{"tick": 0, "value": 1.2}],
                    "opacity": [{"tick": 0, "value": 1.0}, {"tick": 5, "value": 0.15}],
                    "color": [{"tick": 0, "value": [0.95, 0.16, 0.20]}, {"tick": 5, "value": [1.0, 0.95, 0.96]}],
                },
            ],
        },
        {
            "format": 1,
            "id": f"{NS}:{KIT}/deflect_spark_burst",
            "durationTicks": 6,
            "roots": [{"node": "sparks", "offsetTicks": 0}],
            "nodes": [
                {
                    "id": "sparks", "kind": "emit",
                    "backend": "minecraft:particles", "resource": "minecraft:electric_spark",
                    "anchor": {"space": "socket", "socket": "right_hand"},
                    "durationTicks": 4, "intervalTicks": 1, "particleLifeTicks": 8,
                    "distribution": {"shape": "cone", "length": 0.5, "angleDegrees": 42},
                    "offset": [0, 0.1, -0.4], "velocity": [0, 0.08, -0.1], "speed": 0.25,
                    "count": [{"tick": 0, "value": 10}, {"tick": 3, "value": 3}],
                    "size": [{"tick": 0, "value": 0.85}],
                    "opacity": [{"tick": 0, "value": 1.0}],
                    "color": [{"tick": 0, "value": [1.0, 0.88, 0.42]}],
                },
            ],
        },
        {
            "format": 1,
            "id": f"{NS}:{KIT}/roll_dust_trail",
            "durationTicks": 8,
            "roots": [{"node": "dust", "offsetTicks": 0}],
            "nodes": [
                {
                    "id": "dust", "kind": "emit",
                    "backend": "minecraft:particles", "resource": "minecraft:cloud",
                    "anchor": {"space": "model"},
                    "durationTicks": 7, "intervalTicks": 2, "particleLifeTicks": 10,
                    "distribution": {"shape": "box", "halfExtents": [0.35, 0.15, 0.35]},
                    "offset": [0, 0.2, 0], "velocity": [0, 0.03, 0.04], "speed": 0.05,
                    "count": [{"tick": 0, "value": 5}],
                    "size": [{"tick": 0, "value": 0.75}],
                    "opacity": [{"tick": 0, "value": 0.75}, {"tick": 6, "value": 0.15}],
                    "color": [{"tick": 0, "value": [0.82, 0.82, 0.84]}],
                },
            ],
        },
        {
            "format": 1,
            "id": f"{NS}:{KIT}/regen_mist_aura",
            "durationTicks": 10,
            "roots": [{"node": "mist", "offsetTicks": 0}],
            "nodes": [
                {
                    "id": "mist", "kind": "emit",
                    "backend": "minecraft:particles", "resource": "minecraft:heart",
                    "anchor": {"space": "model"},
                    "durationTicks": 9, "intervalTicks": 2, "particleLifeTicks": 12,
                    "distribution": {"shape": "ring", "radius": 0.55},
                    "offset": [0, 0.9, 0], "velocity": [0, 0.06, 0], "speed": 0.04,
                    "count": [{"tick": 0, "value": 4}],
                    "size": [{"tick": 0, "value": 0.8}],
                    "opacity": [{"tick": 0, "value": 0.9}],
                    "color": [{"tick": 0, "value": [0.96, 0.34, 0.42]}],
                },
            ],
        },
    ]
    for fx in fx_graphs:
        short = fx["id"].split("/")[-1]
        put_json(f"data/{NS}/engine_fx_graph/{KIT}/{short}.json", fx)

    # --- 6. Spatial Sound Specs (EngineSoundSpec format 1) ---
    sounds = [
        ("katana_slash_1_sfx", "katana_slash_1", "minecraft:entity.player.attack.sweep", "one_shot", "socket", "right_hand", f"{NS}:deadpool_slash_1_start", None, 8, 0, 2, 0.78, 0.35, 1.32, 1.18, 20),
        ("katana_slash_2_sfx", "katana_slash_2", "minecraft:entity.player.attack.sweep", "one_shot", "socket", "left_hand", f"{NS}:deadpool_slash_2_start", None, 8, 0, 2, 0.80, 0.38, 1.22, 1.10, 20),
        ("katana_slash_3_sfx", "katana_slash_3", "minecraft:entity.player.attack.crit", "one_shot", "socket", "right_hand", f"{NS}:deadpool_slash_3_start", None, 10, 0, 3, 0.88, 0.40, 1.15, 0.98, 25),
        ("katana_finisher_sfx", "katana_finisher", "minecraft:item.trident.riptide_1", "one_shot", "actor", None, f"{NS}:deadpool_finisher_start", None, 12, 1, 3, 0.85, 0.30, 1.38, 1.05, 30),
        ("katana_deflect_sfx", "katana_deflect", "minecraft:item.shield.block", "one_shot", "socket", "right_hand", f"{NS}:deadpool_deflect_start", None, 10, 0, 3, 0.72, 0.30, 1.72, 1.50, 35),
        ("combat_roll_sfx", "combat_roll", "minecraft:entity.player.attack.sweep", "one_shot", "actor", None, f"{NS}:deadpool_roll_start", None, 10, 0, 3, 0.62, 0.20, 0.85, 0.68, 40),
        ("fast_heal_sfx", "fast_heal_focus", "minecraft:block.beacon.activate", "one_shot", "actor", None, f"{NS}:deadpool_heal_start", None, 10, 1, 4, 0.48, 0.20, 1.55, 1.75, 25),
    ]
    for short, action, snd, mode, akind, sock, sm, em, dur, fi, fo, v0, v1, p0, p1, prio in sounds:
        put_json(
            f"data/{NS}/engine_sound/{KIT}/{short}.json",
            {
                "format": 1,
                "id": f"{NS}:{KIT}/{short}",
                "action": f"{NS}:{KIT}/{action}",
                "sound": snd,
                "mode": mode,
                "anchor": {"kind": akind, "socket": sock},
                "startMarker": sm,
                "stopMarker": em,
                "durationTicks": dur,
                "fadeInTicks": fi,
                "fadeOutTicks": fo,
                "volumeStart": v0,
                "volumeEnd": v1,
                "pitchStart": p0,
                "pitchEnd": p1,
                "priority": prio,
            },
        )

    # --- 7. Vanilla-Style Morphe HUD Document (data <-> assets byte-exact) ---
    # Strictly fill/pip only (AGENTS.md: no numeric percentages/ratios on bars!).
    # Compactly seated right above the hotbar (offset [0, -25]) so it never overlaps 3rd-person legs.
    hud_doc = {
        "format": 1,
        "id": f"{NS}:{KIT}/combat_hud",
        "mode": "hud",
        "elements": [
            {
                "id": "frame",
                "type": "panel",
                "parent": None,
                "layout": {"anchor": [0.5, 1.0], "pivot": [0.5, 1.0], "offset": [0, -25], "size": [74, 12], "sizeRatio": [0, 0]},
                "z": 0,
                "visibleWhen": f"{NS}:deadpool_hud_visible",
                "color": [18, 18, 22, 210],
            },
            {
                "id": "rim_top",
                "type": "panel",
                "parent": "frame",
                "layout": {"anchor": [0, 0], "pivot": [0, 0], "offset": [1, 1], "size": [72, 1], "sizeRatio": [0, 0]},
                "z": 1,
                "visibleWhen": None,
                "color": [148, 148, 154, 235],
            },
            {
                "id": "rim_bottom",
                "type": "panel",
                "parent": "frame",
                "layout": {"anchor": [0, 0], "pivot": [0, 0], "offset": [1, 10], "size": [72, 1], "sizeRatio": [0, 0]},
                "z": 1,
                "visibleWhen": None,
                "color": [52, 52, 58, 235],
            },
            {
                "id": "combo_1",
                "type": "panel",
                "parent": "frame",
                "layout": {"anchor": [0, 0], "pivot": [0, 0], "offset": [4, 3], "size": [10, 3], "sizeRatio": [0, 0]},
                "z": 2,
                "visibleWhen": f"{NS}:deadpool_combo_1",
                "color": [224, 42, 48, 255],
            },
            {
                "id": "combo_2",
                "type": "panel",
                "parent": "frame",
                "layout": {"anchor": [0, 0], "pivot": [0, 0], "offset": [16, 3], "size": [10, 3], "sizeRatio": [0, 0]},
                "z": 2,
                "visibleWhen": f"{NS}:deadpool_combo_2",
                "color": [238, 62, 54, 255],
            },
            {
                "id": "combo_3",
                "type": "panel",
                "parent": "frame",
                "layout": {"anchor": [0, 0], "pivot": [0, 0], "offset": [28, 3], "size": [10, 3], "sizeRatio": [0, 0]},
                "z": 2,
                "visibleWhen": f"{NS}:deadpool_combo_3",
                "color": [248, 96, 62, 255],
            },
            {
                "id": "combo_4",
                "type": "panel",
                "parent": "frame",
                "layout": {"anchor": [0, 0], "pivot": [0, 0], "offset": [40, 3], "size": [14, 3], "sizeRatio": [0, 0]},
                "z": 2,
                "visibleWhen": f"{NS}:deadpool_combo_4",
                "color": [255, 212, 86, 255],
            },
            {
                "id": "deflect_lamp",
                "type": "panel",
                "parent": "frame",
                "layout": {"anchor": [0, 0], "pivot": [0, 0], "offset": [58, 3], "size": [12, 3], "sizeRatio": [0, 0]},
                "z": 2,
                "visibleWhen": f"{NS}:deadpool_deflect_ready",
                "color": [242, 246, 255, 255],
            },
            {
                "id": "roll_bar",
                "type": "bar",
                "parent": "frame",
                "layout": {"anchor": [0, 0], "pivot": [0, 0], "offset": [4, 7], "size": [66, 2], "sizeRatio": [0, 0]},
                "z": 2,
                "visibleWhen": None,
                "color": [186, 28, 36, 255],
                "background": [36, 36, 42, 235],
                "ratioKey": f"{NS}:deadpool_roll_ready",
            },
        ],
    }
    put_mirrored_json(
        f"data/{NS}/engine_ui/{KIT}/combat_hud.json",
        f"assets/{NS}/engine_ui/{KIT}/combat_hud.json",
        hud_doc,
    )

    return files


def true_val() -> bool:
    return True


def false_val() -> bool:
    return False


def main() -> int:
    parser = argparse.ArgumentParser(description="Generate or verify deadpool26 XG ModEngine 0.26.0 assets.")
    parser.add_argument("--check", action="store_true", help="Verify generated bytes match disk without writing.")
    args = parser.parse_args()

    generated = build_all_files()
    mismatches: list[str] = []
    for path, content in sorted(generated.items()):
        if args.check:
            if not path.is_file() or path.read_bytes() != content:
                mismatches.append(str(path.relative_to(ROOT)))
        else:
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(content)

    if args.check:
        if mismatches:
            print(f"DRIFT DETECTED ({len(mismatches)} files):", file=sys.stderr)
            for m in mismatches[:20]:
                print(f"  - {m}", file=sys.stderr)
            return 1
        print(f"deadpool26 asset check PASS ({len(generated)} files byte-exact).")
        return 0

    digest = hashlib.sha256(b"".join(generated[k] for k in sorted(generated))).hexdigest()[:16]
    print(f"Generated {len(generated)} deadpool26 engine assets (bundle sha256={digest}...).")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
