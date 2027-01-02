#!/usr/bin/env python3
"""Exact UE4.27 uncooked UAnimSequence (.uasset) -> XG ModEngine 0.26.0 R6 16-track clip converter.

Reads UE4_Mannequin_Skeleton.uasset reference pose + any uncooked UE4.27 UAnimSequence
BulkSerialize RawAnimationData (PosKeys, RotKeys, ScaleKeys), computes exact world joint
positions at 20 Hz via SLERP/lerp, maps UE4 (L-handed: +X left, +Y forward, +Z up) into
XG R6 (R-handed: +X left, +Y down, +Z back), and builds clean anatomical SO(3) 16-bone
local quaternions + root vertical bob (ROOT X/Z exact zero).
"""
from __future__ import annotations

import argparse
import json
import math
import struct
from pathlib import Path
import numpy as np

ALL_BONES = [
    "root", "pelvis", "torso", "head",
    "right_upper_arm", "right_lower_arm", "right_hand",
    "left_upper_arm", "left_lower_arm", "left_hand",
    "right_upper_leg", "right_lower_leg", "right_foot",
    "left_upper_leg", "left_lower_leg", "left_foot",
]

R6_PARENT = {
    "root": None,
    "pelvis": "root",
    "torso": "pelvis",
    "head": "torso",
    "right_upper_arm": "torso",
    "right_lower_arm": "right_upper_arm",
    "right_hand": "right_lower_arm",
    "left_upper_arm": "torso",
    "left_lower_arm": "left_upper_arm",
    "left_hand": "left_lower_arm",
    "right_upper_leg": "pelvis",
    "right_lower_leg": "right_upper_leg",
    "right_foot": "right_lower_leg",
    "left_upper_leg": "pelvis",
    "left_lower_leg": "left_upper_leg",
    "left_foot": "left_lower_leg",
}


def _read_names(data: bytes) -> tuple[list[str], int]:
    off = 20
    cv_count, = struct.unpack_from("<i", data, off)
    off += 4 + cv_count * 20
    total_hdr, = struct.unpack_from("<i", data, off)
    off += 4
    flen, = struct.unpack_from("<i", data, off)
    off += 4 + (flen if flen > 0 else (-flen) * 2)
    _pkg_flags, name_count, name_off = struct.unpack_from("<Iii", data, off)
    p = name_off
    names: list[str] = []
    for _ in range(name_count):
        nlen, = struct.unpack_from("<i", data, p)
        p += 4
        if nlen > 0:
            s = data[p : p + nlen - 1].decode("latin1", errors="replace")
            p += nlen
        elif nlen < 0:
            s = data[p : p + (-nlen - 1) * 2].decode("utf-16le", errors="replace")
            p += (-nlen) * 2
        else:
            s = ""
        p += 4  # 2x uint16 hashes
        names.append(s)
    return names, total_hdr


def load_ue4_skeleton(skel_path: Path) -> tuple[list[str], list[int], list[tuple[np.ndarray, np.ndarray]]]:
    data = skel_path.read_bytes()
    names, total_hdr = _read_names(data)
    root_idx = names.index("root")
    pos = -1
    for off in range(total_hdr, len(data) - 40):
        cnt, = struct.unpack_from("<i", data, off)
        if 40 <= cnt <= 120:
            idx0, num0, par0 = struct.unpack_from("<iii", data, off + 4)
            if idx0 == root_idx and num0 == 0 and par0 == -1:
                pos = off
                break
    if pos < 0:
        raise ValueError(f"Could not locate FReferenceSkeleton in {skel_path}")
    cnt, = struct.unpack_from("<i", data, pos)
    pos += 4
    bone_names: list[str] = []
    parents: list[int] = []
    for _ in range(cnt):
        nidx, _nnum, parent = struct.unpack_from("<iii", data, pos)
        pos += 12
        slen, = struct.unpack_from("<i", data, pos)
        pos += 4 + (slen if slen > 0 else (-slen) * 2)
        bone_names.append(names[nidx])
        parents.append(parent)
    pose_cnt, = struct.unpack_from("<i", data, pos)
    pos += 4
    assert pose_cnt == cnt, f"pose_cnt {pose_cnt} != bone_cnt {cnt}"
    rest: list[tuple[np.ndarray, np.ndarray]] = []
    for _ in range(pose_cnt):
        qx, qy, qz, qw, tx, ty, tz, _sx, _sy, _sz = struct.unpack_from("<10f", data, pos)
        pos += 40
        q = np.array([qx, qy, qz, qw], dtype=np.float64)
        q /= max(1e-12, np.linalg.norm(q))
        rest.append((np.array([tx, ty, tz], dtype=np.float64), q))
    return bone_names, parents, rest


def load_ue4_anim(anim_path: Path) -> tuple[float, int, list[str], list[tuple[np.ndarray, np.ndarray]]]:
    data = anim_path.read_bytes()
    names, total_hdr = _read_names(data)
    seq_idx = names.index("SequenceLength")
    nf_idx = names.index("NumFrames")
    atn_idx = names.index("AnimationTrackNames")

    seq_len = None
    num_frames = None
    track_names: list[str] = []

    scan_end = min(len(data), total_hdr + 16000)
    for pos in range(total_hdr, scan_end - 36):
        v0, v1 = struct.unpack_from("<ii", data, pos)
        if v1 != 0:
            continue
        if v0 == seq_idx and seq_len is None:
            tidx = struct.unpack_from("<i", data, pos + 8)[0]
            if 0 <= tidx < len(names) and names[tidx] == "FloatProperty":
                seq_len, = struct.unpack_from("<f", data, pos + 25)
        elif v0 == nf_idx and num_frames is None:
            tidx = struct.unpack_from("<i", data, pos + 8)[0]
            if 0 <= tidx < len(names) and names[tidx] == "IntProperty":
                num_frames, = struct.unpack_from("<i", data, pos + 25)
        elif v0 == atn_idx and not track_names:
            tidx = struct.unpack_from("<i", data, pos + 8)[0]
            if 0 <= tidx < len(names) and names[tidx] == "ArrayProperty":
                arr_cnt, = struct.unpack_from("<i", data, pos + 33)
                if 10 <= arr_cnt <= 200:
                    track_names = [
                        names[struct.unpack_from("<i", data, pos + 37 + i * 8)[0]]
                        for i in range(arr_cnt)
                    ]

    if seq_len is None or num_frames is None or not track_names:
        raise ValueError(f"Failed to read metadata from {anim_path}")

    # Locate BulkSerialize RawAnimationData matching len(track_names)
    expected_tracks = len(track_names)
    raw_pos = -1
    for pos in range(total_hdr, len(data) - 100):
        tcnt, = struct.unpack_from("<i", data, pos)
        if tcnt != expected_tracks:
            continue
        q = pos + 4
        ok = True
        for _ in range(min(4, expected_tracks)):
            if q + 8 > len(data):
                ok = False
                break
            es, pc = struct.unpack_from("<ii", data, q)
            q += 8
            if es != 12 or not (0 <= pc <= num_frames + 4):
                ok = False
                break
            q += pc * 12
            if q + 8 > len(data):
                ok = False
                break
            es, rc = struct.unpack_from("<ii", data, q)
            q += 8
            if es != 16 or not (0 <= rc <= num_frames + 4):
                ok = False
                break
            q += rc * 16
            if q + 8 > len(data):
                ok = False
                break
            es, sc = struct.unpack_from("<ii", data, q)
            q += 8
            if es != 12 or not (0 <= sc <= num_frames + 4):
                ok = False
                break
            q += sc * 12
        if ok:
            raw_pos = pos
            break

    if raw_pos < 0:
        raise ValueError(f"Failed to locate BulkSerialize RawAnimationData in {anim_path}")

    tracks: list[tuple[np.ndarray, np.ndarray]] = []
    q = raw_pos + 4
    for _ in range(expected_tracks):
        es, pc = struct.unpack_from("<ii", data, q)
        assert es == 12
        q += 8
        pos_keys = np.frombuffer(data, dtype="<f4", count=pc * 3, offset=q).reshape(pc, 3).astype(np.float64)
        q += pc * 12
        es, rc = struct.unpack_from("<ii", data, q)
        assert es == 16
        q += 8
        rot_keys = np.frombuffer(data, dtype="<f4", count=rc * 4, offset=q).reshape(rc, 4).astype(np.float64)
        q += rc * 16
        es, sc = struct.unpack_from("<ii", data, q)
        assert es == 12
        q += 8
        q += sc * 12
        tracks.append((pos_keys, rot_keys))

    return float(seq_len), int(num_frames), track_names, tracks


def q_mul(a: np.ndarray, b: np.ndarray) -> np.ndarray:
    ax, ay, az, aw = a
    bx, by, bz, bw = b
    return np.array([
        aw * bx + ax * bw + ay * bz - az * by,
        aw * by - ax * bz + ay * bw + az * bx,
        aw * bz + ax * by - ay * bx + az * bw,
        aw * bw - ax * bx - ay * by - az * bz,
    ], dtype=np.float64)


def q_rot(q: np.ndarray, v: np.ndarray) -> np.ndarray:
    qv = q[:3]
    t = 2.0 * np.cross(qv, v)
    return v + q[3] * t + np.cross(qv, t)


def q_slerp(q0: np.ndarray, q1: np.ndarray, u: float) -> np.ndarray:
    dot = float(np.dot(q0, q1))
    if dot < 0.0:
        q1 = -q1
        dot = -dot
    if dot > 0.9995:
        out = q0 + (q1 - q0) * u
    else:
        th = math.acos(min(1.0, dot))
        s = math.sin(th)
        out = (math.sin((1.0 - u) * th) * q0 + math.sin(u * th) * q1) / s
    return out / max(1e-12, float(np.linalg.norm(out)))


def sample_arr_vec(arr: np.ndarray, idx_f: float, fallback: np.ndarray) -> np.ndarray:
    n = len(arr)
    if n == 0:
        return fallback
    if n == 1:
        return arr[0]
    i0 = min(n - 1, max(0, int(math.floor(idx_f))))
    i1 = min(n - 1, i0 + 1)
    u = idx_f - i0
    return arr[i0] * (1.0 - u) + arr[i1] * u


def sample_arr_quat(arr: np.ndarray, idx_f: float, fallback: np.ndarray) -> np.ndarray:
    n = len(arr)
    if n == 0:
        return fallback
    if n == 1:
        q = arr[0]
        return q / max(1e-12, float(np.linalg.norm(q)))
    i0 = min(n - 1, max(0, int(math.floor(idx_f))))
    i1 = min(n - 1, i0 + 1)
    u = idx_f - i0
    return q_slerp(arr[i0], arr[i1], u)


def norm(v: np.ndarray, fallback: np.ndarray) -> np.ndarray:
    n = float(np.linalg.norm(v))
    return fallback.copy() if n < 1e-6 else (v / n)


def basis_from_down_and_left(down: np.ndarray, left_hint: np.ndarray) -> np.ndarray:
    """Right-handed 3x3 basis [X=left, Y=down, Z=back] matching XG R6."""
    y = norm(down, np.array([0.0, 1.0, 0.0]))
    x = left_hint - np.dot(left_hint, y) * y
    if float(np.linalg.norm(x)) < 1e-4:
        alt = np.array([1.0, 0.0, 0.0]) if abs(y[0]) < 0.8 else np.array([0.0, 0.0, 1.0])
        x = alt - np.dot(alt, y) * y
    x = norm(x, np.array([1.0, 0.0, 0.0]))
    z = norm(np.cross(x, y), np.array([0.0, 0.0, 1.0]))
    x = np.cross(y, z)
    return np.column_stack([x, y, z])


def mat_to_quat_xyzw(m: np.ndarray) -> list[float]:
    tr = m[0, 0] + m[1, 1] + m[2, 2]
    if tr > 0.0:
        s = math.sqrt(tr + 1.0) * 2.0
        qw = 0.25 * s
        qx = (m[2, 1] - m[1, 2]) / s
        qy = (m[0, 2] - m[2, 0]) / s
        qz = (m[1, 0] - m[0, 1]) / s
    elif m[0, 0] > m[1, 1] and m[0, 0] > m[2, 2]:
        s = math.sqrt(1.0 + m[0, 0] - m[1, 1] - m[2, 2]) * 2.0
        qw = (m[2, 1] - m[1, 2]) / s
        qx = 0.25 * s
        qy = (m[0, 1] + m[1, 0]) / s
        qz = (m[0, 2] + m[2, 0]) / s
    elif m[1, 1] > m[2, 2]:
        s = math.sqrt(1.0 + m[1, 1] - m[0, 0] - m[2, 2]) * 2.0
        qw = (m[0, 2] - m[2, 0]) / s
        qx = (m[0, 1] + m[1, 0]) / s
        qy = 0.25 * s
        qz = (m[1, 2] + m[2, 1]) / s
    else:
        s = math.sqrt(1.0 + m[2, 2] - m[0, 0] - m[1, 1]) * 2.0
        qw = (m[1, 0] - m[0, 1]) / s
        qx = (m[0, 2] + m[2, 0]) / s
        qy = (m[1, 2] + m[2, 1]) / s
        qz = 0.25 * s
    q = np.array([qx, qy, qz, qw], dtype=np.float64)
    q /= max(1e-12, float(np.linalg.norm(q)))
    if q[3] < 0.0:
        q = -q
    return [round(float(x), 6) for x in q]


def quat_to_mat(q: np.ndarray) -> np.ndarray:
    x, y, z, w = q
    return np.array([
        [1.0 - 2.0 * (y * y + z * z), 2.0 * (x * y - z * w), 2.0 * (x * z + y * w)],
        [2.0 * (x * y + z * w), 1.0 - 2.0 * (x * x + z * z), 2.0 * (y * z - x * w)],
        [2.0 * (x * z - y * w), 2.0 * (y * z + x * w), 1.0 - 2.0 * (x * x + y * y)],
    ], dtype=np.float64)


# Maps UE4 (X=left, Y=forward, Z=up) -> XG R6 (X=left, Y=down, Z=back)
UE4_TO_XG_MAT = np.array([
    [1.0, 0.0, 0.0],
    [0.0, 0.0, -1.0],
    [0.0, -1.0, 0.0],
], dtype=np.float64)


def ue4_pt_to_xg(p: np.ndarray) -> np.ndarray:
    """UE4 (L-handed: +X left, +Y forward, +Z up) -> XG R6 (R-handed: +X left, +Y down, +Z back)."""
    return np.array([p[0], -p[2], -p[1]], dtype=np.float64)


def convert_ue4_to_r6(
    skel_path: Path,
    anim_path: Path,
    clip_id: str,
    loop: bool = False,
    speed: float = 1.0,
    max_ticks: int | None = None,
    yaw_offset_deg: float = 0.0,
    trim_start: float = 0.0,
    trim_end: float | None = None,
    target_ticks: int | None = None,
    yaw_bell_deg: float = 0.0,
    sample_hz: int = 60,
) -> dict:
    bone_names, parents, rest = load_ue4_skeleton(skel_path)
    seq_len, num_frames, track_names, raw_tracks = load_ue4_anim(anim_path)

    # UE4 FName is case-insensitive! Match lowercased bone names.
    bone_names_l = [n.lower() for n in bone_names]
    name_to_skel = {n: i for i, n in enumerate(bone_names_l)}
    skel_to_track = {}
    for ti, tn in enumerate(track_names):
        tl = tn.lower()
        if tl in name_to_skel:
            skel_to_track[name_to_skel[tl]] = ti

    def eval_fk(idx_f: float) -> tuple[dict[str, np.ndarray], dict[str, np.ndarray]]:
        world_p = [None] * len(bone_names)
        world_q = [None] * len(bone_names)
        for bi in range(len(bone_names)):
            rt, rq = rest[bi]
            if bi in skel_to_track:
                pk, rk = raw_tracks[skel_to_track[bi]]
                t = sample_arr_vec(pk, idx_f, rt)
                q = sample_arr_quat(rk, idx_f, rq)
            else:
                t, q = rt, rq
            par = parents[bi]
            if par < 0:
                world_p[bi] = t
                world_q[bi] = q
            else:
                world_p[bi] = world_p[par] + q_rot(world_q[par], t)
                world_q[bi] = q_mul(world_q[par], q)
        return (
            {bone_names_l[i]: ue4_pt_to_xg(world_p[i]) for i in range(len(bone_names))},
            {bone_names_l[i]: quat_to_mat(world_q[i]) for i in range(len(bone_names))},
        )

    # Rest FK for leg length, pelvis height & exact head rotation delta
    rest_p = [None] * len(bone_names)
    rest_q = [None] * len(bone_names)
    for bi in range(len(bone_names)):
        t, q = rest[bi]
        par = parents[bi]
        if par < 0:
            rest_p[bi], rest_q[bi] = t, q
        else:
            rest_p[bi] = rest_p[par] + q_rot(rest_q[par], t)
            rest_q[bi] = q_mul(rest_q[par], q)
    rest_xg = {bone_names_l[i]: ue4_pt_to_xg(rest_p[i]) for i in range(len(bone_names))}
    rest_rmat = {bone_names_l[i]: quat_to_mat(rest_q[i]) for i in range(len(bone_names))}
    leg_len = float(np.linalg.norm(rest_xg["thigh_l"] - rest_xg["foot_l"]))
    px_per_cm = 12.0 / max(1.0, leg_len)
    rest_pelvis_y = float(rest_xg["pelvis"][1])

    # Build constant rest-pose R6 anatomical frames (once!) from UE4 rest skeleton.
    # Then at every frame, rotate each rest frame by the exact continuous SO(3) UE4 bone
    # rotation delta (M @ R_world @ R_rest^T @ M^T) -> ZERO cross-product singularities and
    # ZERO 180-degree roll flips on arms, legs, torso, pelvis, or head!
    rest_frame: dict[str, np.ndarray] = {}
    rest_hip_left = rest_xg["thigh_l"] - rest_xg["thigh_r"]
    rest_pelvis_down = 0.5 * (rest_xg["thigh_l"] + rest_xg["thigh_r"]) - rest_xg["spine_01"]
    rest_frame["pelvis"] = basis_from_down_and_left(rest_pelvis_down, rest_hip_left)

    rest_sh_left = rest_xg["upperarm_l"] - rest_xg["upperarm_r"]
    rest_torso_down = rest_xg["pelvis"] - rest_xg["spine_03"]
    rest_frame["torso"] = basis_from_down_and_left(rest_torso_down, rest_sh_left)
    rest_frame["head"] = np.eye(3, dtype=np.float64)

    for side, sfx in (("right", "r"), ("left", "l")):
        u_arm = norm(rest_xg[f"lowerarm_{sfx}"] - rest_xg[f"upperarm_{sfx}"], np.array([0.0, 1.0, 0.0]))
        l_arm = norm(rest_xg[f"hand_{sfx}"] - rest_xg[f"lowerarm_{sfx}"], u_arm)
        rest_frame[f"{side}_upper_arm"] = basis_from_down_and_left(u_arm, rest_frame["torso"][:, 0])
        rest_frame[f"{side}_lower_arm"] = basis_from_down_and_left(l_arm, rest_frame[f"{side}_upper_arm"][:, 0])
        rest_frame[f"{side}_hand"] = rest_frame[f"{side}_lower_arm"]

        u_leg = norm(rest_xg[f"calf_{sfx}"] - rest_xg[f"thigh_{sfx}"], np.array([0.0, 1.0, 0.0]))
        l_leg = norm(rest_xg[f"foot_{sfx}"] - rest_xg[f"calf_{sfx}"], u_leg)
        rest_frame[f"{side}_upper_leg"] = basis_from_down_and_left(u_leg, rest_frame["pelvis"][:, 0])
        rest_frame[f"{side}_lower_leg"] = basis_from_down_and_left(l_leg, rest_frame[f"{side}_upper_leg"][:, 0])
        rest_frame[f"{side}_foot"] = rest_frame[f"{side}_lower_leg"]

    R6_TO_UE4_BONE = {
        "pelvis": "pelvis",
        "torso": "spine_02",
        "head": "head",
        "right_upper_arm": "upperarm_r",
        "right_lower_arm": "lowerarm_r",
        "right_hand": "hand_r",
        "left_upper_arm": "upperarm_l",
        "left_lower_arm": "lowerarm_l",
        "left_hand": "hand_l",
        "right_upper_leg": "thigh_r",
        "right_lower_leg": "calf_r",
        "right_foot": "foot_r",
        "left_upper_leg": "thigh_l",
        "left_lower_leg": "calf_l",
        "left_foot": "foot_l",
    }

    t0_src = max(0.0, min(seq_len, trim_start))
    t1_src = seq_len if trim_end is None else max(t0_src + 0.05, min(seq_len, trim_end))
    span_src = max(0.05, t1_src - t0_src)

    if target_ticks is not None:
        ticks = max(1, int(target_ticks))
    else:
        out_duration = max(0.05, span_src / max(0.1, speed))
        ticks = max(1, int(round(out_duration * 20.0)))
        if max_ticks is not None:
            ticks = min(ticks, max_ticks)
    final_len = round(ticks / 20.0, 4)
    sub_steps = max(1, int(round(max(20, sample_hz) / 20.0)))
    total_steps = ticks * sub_steps

    tracks_out: dict[str, list[dict]] = {b: [] for b in ALL_BONES}
    prev_quats: dict[str, np.ndarray] = {}

    for step in range(total_steps + 1):
        u = step / total_steps
        t_sec = round(final_len * u, 4)
        src_time = t0_src + u * span_src
        src_idx = (src_time / max(1e-6, seq_len)) * max(0, num_frames - 1)
        pts, rmats = eval_fk(src_idx)

        # Optional constant + smooth bell yaw rotation around vertical Y (for diagonal rolls)
        bell_w = math.sin(math.pi * u) ** 1.3
        cur_yaw = yaw_offset_deg + yaw_bell_deg * bell_w
        if abs(cur_yaw) > 1e-6:
            cy = math.cos(math.radians(cur_yaw))
            sy = math.sin(math.radians(cur_yaw))
            rot_y = np.array([[cy, 0.0, sy], [0.0, 1.0, 0.0], [-sy, 0.0, cy]], dtype=np.float64)
            pts = {k: rot_y @ v for k, v in pts.items()}
        else:
            rot_y = None

        R: dict[str, np.ndarray] = {}
        R["root"] = np.eye(3, dtype=np.float64)
        for r6_b, ue_b in R6_TO_UE4_BONE.items():
            r_delta_ue4 = rmats[ue_b] @ rest_rmat[ue_b].T
            r_xg = (UE4_TO_XG_MAT @ r_delta_ue4 @ UE4_TO_XG_MAT.T) @ rest_frame[r6_b]
            if rot_y is not None:
                r_xg = rot_y @ r_xg
            R[r6_b] = r_xg

        # Vertical pelvis bob in model pixels (clamped safely; ROOT X/Z exact zero!)
        bob_px = float(np.clip((pts["pelvis"][1] - rest_pelvis_y) * px_per_cm, -6.0, 9.0))

        for bone in ALL_BONES:
            par = R6_PARENT[bone]
            R_loc = R[bone] if par is None else (R[par].T @ R[bone])
            q = np.array(mat_to_quat_xyzw(R_loc), dtype=np.float64)
            if bone in prev_quats and float(np.dot(prev_quats[bone], q)) < 0.0:
                q = -q
            prev_quats[bone] = q
            key: dict = {"time": t_sec, "rotation": [round(float(x), 6) for x in q]}
            if bone == "pelvis":
                key["translation"] = [0.0, round(bob_px, 4), 0.0]
            tracks_out[bone].append(key)

    return {
        "format": 1,
        "id": clip_id,
        "length": final_len,
        "loop": loop,
        "tracks": tracks_out,
        "notifies": [],
    }


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--skeleton", type=Path, required=True)
    ap.add_argument("--anim", type=Path, required=True)
    ap.add_argument("--id", required=True)
    ap.add_argument("--out", type=Path, required=True)
    ap.add_argument("--loop", action="store_true")
    ap.add_argument("--speed", type=float, default=1.0)
    ap.add_argument("--max-ticks", type=int, default=None)
    ap.add_argument("--yaw-offset", type=float, default=0.0)
    args = ap.parse_args()
    clip = convert_ue4_to_r6(args.skeleton, args.anim, args.id, args.loop, args.speed, args.max_ticks, args.yaw_offset)
    args.out.parent.mkdir(parents=True, exist_ok=True)
    args.out.write_text(json.dumps(clip, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    print(f"Converted {args.anim.name} -> {args.out} ({clip['length']}s)")


if __name__ == "__main__":
    main()
