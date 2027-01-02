#!/usr/bin/env python3
"""Fast 3D multi-angle contact-sheet renderer for R6 16-track clips (6 Minecraft cuboids + dual katanas).

Renders actual 3D orthographic/perspective shaded cuboids for head, torso, right/left arms,
right/left legs, PLUS red/silver katana blades anchored to right_hand & left_hand so we can
visually audit hand separation, blade clearance, limb posing, and motion flow BEFORE shipping!
"""
from __future__ import annotations

import argparse
import json
import math
from pathlib import Path
from PIL import Image, ImageDraw

# Canonical R6 bone rest offsets (Minecraft model pixels, +Y down, -Z forward, -X right)
BONE_PARENTS = {
    "root": (None, (0.0, 0.0, 0.0)),
    "pelvis": ("root", (0.0, 12.0, 0.0)),
    "torso": ("pelvis", (0.0, -12.0, 0.0)),
    "head": ("torso", (0.0, 0.0, 0.0)),
    "right_upper_arm": ("torso", (-5.0, 2.0, 0.0)),
    "right_lower_arm": ("right_upper_arm", (0.0, 6.0, 0.0)),
    "right_hand": ("right_lower_arm", (0.0, 6.0, 0.0)),
    "left_upper_arm": ("torso", (5.0, 2.0, 0.0)),
    "left_lower_arm": ("left_upper_arm", (0.0, 6.0, 0.0)),
    "left_hand": ("left_lower_arm", (0.0, 6.0, 0.0)),
    "right_upper_leg": ("pelvis", (-1.9, 0.0, 0.0)),
    "right_lower_leg": ("right_upper_leg", (0.0, 6.0, 0.0)),
    "right_foot": ("right_lower_leg", (0.0, 6.0, 0.0)),
    "left_upper_leg": ("pelvis", (1.9, 0.0, 0.0)),
    "left_lower_leg": ("left_upper_leg", (0.0, 6.0, 0.0)),
    "left_foot": ("left_lower_leg", (0.0, 6.0, 0.0)),
}

# Six native Minecraft cuboids: (bone, min_xyz, max_xyz, rgb)
CUBOIDS = [
    ("head", (-4, -8, -4), (4, 0, 4), (185, 36, 42)),
    ("torso", (-4, 0, -2), (4, 12, 2), (168, 28, 34)),
    ("right_upper_arm", (-3, -2, -2), (1, 10, 2), (210, 52, 56)),
    ("left_upper_arm", (-1, -2, -2), (3, 10, 2), (72, 130, 215)),   # Blue tint on left arm to distinguish L vs R immediately!
    ("right_upper_leg", (-2, 0, -2), (2, 12, 2), (70, 34, 40)),
    ("left_upper_leg", (-2, 0, -2), (2, 12, 2), (46, 56, 86)),
]


def q_mul(a, b):
    ax, ay, az, aw = a
    bx, by, bz, bw = b
    return (
        aw * bx + ax * bw + ay * bz - az * by,
        aw * by - ax * bz + ay * bw + az * bx,
        aw * bz + ax * by - ay * bx + az * bw,
        aw * bw - ax * bx - ay * by - az * bz,
    )


def q_rot(q, v):
    qx, qy, qz, qw = q
    vx, vy, vz = v
    ax = 2.0 * (qy * vz - qz * vy)
    ay = 2.0 * (qz * vx - qx * vz)
    az = 2.0 * (qx * vy - qy * vx)
    return (
        vx + qw * ax + qy * az - qz * ay,
        vy + qw * ay + qz * ax - qx * az,
        vz + qw * az + qx * ay - qy * ax,
    )


def t_compose(a, b):
    at, aq = a
    bt, bq = b
    rt = q_rot(aq, bt)
    return ((at[0] + rt[0], at[1] + rt[1], at[2] + rt[2]), q_mul(aq, bq))


def q_slerp(q1, q2, u):
    dot = sum(a * b for a, b in zip(q1, q2))
    if dot < 0.0:
        q2 = tuple(-x for x in q2)
        dot = -dot
    if dot > 0.9995:
        res = tuple(a + (b - a) * u for a, b in zip(q1, q2))
    else:
        th = math.acos(min(1.0, dot))
        s = math.sin(th)
        w1 = math.sin((1.0 - u) * th) / s
        w2 = math.sin(u * th) / s
        res = tuple(w1 * a + w2 * b for a, b in zip(q1, q2))
    n = math.sqrt(sum(x * x for x in res))
    return tuple(x / n for x in res)


def sample_track(keys, t):
    if not keys:
        return ((0.0, 0.0, 0.0), (0.0, 0.0, 0.0, 1.0))
    if t <= keys[0]["time"]:
        k = keys[0]
        return (tuple(k.get("translation", (0.0, 0.0, 0.0))), tuple(k["rotation"]))
    for i in range(len(keys) - 1):
        k0, k1 = keys[i], keys[i + 1]
        if t <= k1["time"]:
            u = (t - k0["time"]) / max(1e-6, k1["time"] - k0["time"])
            t0 = k0.get("translation", (0.0, 0.0, 0.0))
            t1 = k1.get("translation", (0.0, 0.0, 0.0))
            tr = tuple(t0[j] + (t1[j] - t0[j]) * u for j in range(3))
            rot = q_slerp(tuple(k0["rotation"]), tuple(k1["rotation"]), u)
            return (tr, rot)
    k = keys[-1]
    return (tuple(k.get("translation", (0.0, 0.0, 0.0))), tuple(k["rotation"]))


def fk(clip, t):
    world = {}
    tracks = clip["tracks"]
    for bone, (parent, rest) in BONE_PARENTS.items():
        tr, rot = sample_track(tracks.get(bone, []), t)
        local = ((rest[0] + tr[0], rest[1] + tr[1], rest[2] + tr[2]), rot)
        world[bone] = local if parent is None else t_compose(world[parent], local)
    return world


def q_from_vecs(a, b):
    """Shortest-arc quaternion rotating unit vector a to unit vector b."""
    ax, ay, az = a
    bx, by, bz = b
    dot = ax * bx + ay * by + az * bz
    if dot > 0.999999:
        return (0.0, 0.0, 0.0, 1.0)
    if dot < -0.999999:
        return (1.0, 0.0, 0.0, 0.0)
    cx = ay * bz - az * by
    cy = az * bx - ax * bz
    cz = ax * by - ay * bx
    w = 1.0 + dot
    n = math.sqrt(cx * cx + cy * cy + cz * cz + w * w)
    return (cx / n, cy / n, cz / n, w / n)


def adaptive_limb(world, upper, end):
    """Approximate V7.1 adaptive 6-piece projection: align rigid limb axis toward shoulder->hand vector."""
    up_pos, up_rot = world[upper]
    end_pos, _ = world[end]
    dx, dy, dz = end_pos[0] - up_pos[0], end_pos[1] - up_pos[1], end_pos[2] - up_pos[2]
    dlen = math.sqrt(dx * dx + dy * dy + dz * dz)
    if dlen < 1e-4:
        return (up_pos, up_rot)
    target_dir = (dx / dlen, dy / dlen, dz / dlen)
    cur_dir = q_rot(up_rot, (0.0, 1.0, 0.0))
    dq = q_from_vecs(cur_dir, target_dir)
    return (up_pos, q_mul(dq, up_rot))


def project_pt(p, yaw_deg, pitch_deg, cx, cy, scale):
    # Convert model space (+Y down, -Z forward, -X right) to view space
    x, y, z = p[0], p[1] - 12.0, p[2]
    ry = math.radians(yaw_deg)
    rx = math.radians(pitch_deg)
    # Yaw around Y
    x1 = x * math.cos(ry) + z * math.sin(ry)
    z1 = -x * math.sin(ry) + z * math.cos(ry)
    # Pitch around X
    y2 = y * math.cos(rx) - z1 * math.sin(rx)
    z2 = y * math.sin(rx) + z1 * math.cos(rx)
    return (cx + x1 * scale, cy + y2 * scale, z2)


def draw_frame(img, box, world, yaw_deg, pitch_deg, label, show_katanas=True):
    draw = ImageDraw.Draw(img)
    x0, y0, w, h = box
    draw.rectangle([x0, y0, x0 + w - 1, y0 + h - 1], fill=(28, 32, 40), outline=(72, 78, 92))
    cx, cy = x0 + w * 0.5, y0 + h * 0.56
    scale = min(w, h) / 48.0

    # Ground grid line at y = 24
    g1 = project_pt((-14, 24, 0), yaw_deg, pitch_deg, cx, cy, scale)
    g2 = project_pt((14, 24, 0), yaw_deg, pitch_deg, cx, cy, scale)
    draw.line([(g1[0], g1[1]), (g2[0], g2[1])], fill=(64, 72, 84), width=1)

    # Adaptive projected 6 pieces
    proj = {
        "head": world["head"],
        "torso": world["torso"],
        "right_upper_arm": adaptive_limb(world, "right_upper_arm", "right_hand"),
        "left_upper_arm": adaptive_limb(world, "left_upper_arm", "left_hand"),
        "right_upper_leg": adaptive_limb(world, "right_upper_leg", "right_foot"),
        "left_upper_leg": adaptive_limb(world, "left_upper_leg", "left_foot"),
    }

    faces = []
    # 6 cuboids
    for bone, mn, mx, rgb in CUBOIDS:
        pos, rot = proj[bone]
        corners = []
        for ix in (mn[0], mx[0]):
            for iy in (mn[1], mx[1]):
                for iz in (mn[2], mx[2]):
                    rv = q_rot(rot, (ix, iy, iz))
                    corners.append((pos[0] + rv[0], pos[1] + rv[1], pos[2] + rv[2]))
        # 6 quads by corner index
        quads = [
            ((0, 1, 3, 2), 0.78), ((4, 6, 7, 5), 0.92),
            ((0, 4, 5, 1), 1.05), ((2, 3, 7, 6), 0.68),
            ((0, 2, 6, 4), 1.00), ((1, 5, 7, 3), 0.85),
        ]
        for idxs, shade in quads:
            pts = [project_pt(corners[k], yaw_deg, pitch_deg, cx, cy, scale) for k in idxs]
            depth = sum(p[2] for p in pts) / 4.0
            col = tuple(min(255, max(0, int(c * shade))) for c in rgb)
            faces.append((depth, [(p[0], p[1]) for p in pts], col, (20, 20, 26)))

    # Add Deadpool black/white eyes on the -Z FRONT face of the head so facing direction is 100% unmistakable!
    hpos, hrot = proj["head"]
    for ex0, ex1 in ((-3.2, -0.8), (0.8, 3.2)):
        eye_corners = [
            (ex0, -5.2, -4.12), (ex1, -5.2, -4.12), (ex1, -2.6, -4.12), (ex0, -2.6, -4.12)
        ]
        epts = []
        for c in eye_corners:
            rv = q_rot(hrot, c)
            epts.append(project_pt((hpos[0] + rv[0], hpos[1] + rv[1], hpos[2] + rv[2]), yaw_deg, pitch_deg, cx, cy, scale))
        edepth = sum(p[2] for p in epts) / 4.0 - 0.15
        faces.append((edepth, [(p[0], p[1]) for p in epts], (24, 24, 28), None))
        w_corners = [
            (ex0 + 0.5, -4.5, -4.2), (ex1 - 0.5, -4.5, -4.2), (ex1 - 0.5, -3.4, -4.2), (ex0 + 0.5, -3.4, -4.2)
        ]
        wpts = []
        for c in w_corners:
            rv = q_rot(hrot, c)
            wpts.append(project_pt((hpos[0] + rv[0], hpos[1] + rv[1], hpos[2] + rv[2]), yaw_deg, pitch_deg, cx, cy, scale))
        wdepth = sum(p[2] for p in wpts) / 4.0 - 0.25
        faces.append((wdepth, [(p[0], p[1]) for p in wpts], (248, 248, 252), None))

    # Add katana blades on right & left hand (pointing forward -Z in hand local space, length 18 px)
    if show_katanas:
        for bone, blade_col in (("right_upper_arm", (245, 248, 255)), ("left_upper_arm", (180, 225, 255))):
            pos, rot = proj[bone]
            h0 = q_rot(rot, (0, 10, 2))
            h1 = q_rot(rot, (0, 10, -18))
            p0 = project_pt((pos[0] + h0[0], pos[1] + h0[1], pos[2] + h0[2]), yaw_deg, pitch_deg, cx, cy, scale)
            p1 = project_pt((pos[0] + h1[0], pos[1] + h1[1], pos[2] + h1[2]), yaw_deg, pitch_deg, cx, cy, scale)
            depth = (p0[2] + p1[2]) * 0.5 - 0.5
            faces.append((depth, [(p0[0], p0[1]), (p1[0], p1[1])], blade_col, None))

    # Painter's algorithm (far to near: larger z2 is further back when yaw=0 looking from -Z toward +Z? wait: check sign!)
    # With yaw=0 looking from -Z toward +Z, smaller z is CLOSER, so sort descending by depth!
    faces.sort(key=lambda f: f[0], reverse=True)
    for depth, pts, col, outline in faces:
        if len(pts) == 2:
            draw.line(pts, fill=col, width=3)
        else:
            draw.polygon(pts, fill=col, outline=outline)

    # Hand distance metric
    rh = world["right_hand"][0]
    lh = world["left_hand"][0]
    hdist = math.sqrt(sum((rh[i] - lh[i]) ** 2 for i in range(3)))
    draw.text((x0 + 6, y0 + 5), f"{label}  Hsep={hdist:.1f}px", fill=(235, 240, 248))


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("clip", type=Path)
    ap.add_argument("--out", type=Path, required=True)
    ap.add_argument("--frames", type=int, default=8)
    ap.add_argument("--start", type=float, default=0.0)
    ap.add_argument("--end", type=float, default=-1.0)
    ap.add_argument("--no-katanas", action="store_true")
    args = ap.parse_args()

    clip = json.loads(args.clip.read_text(encoding="utf-8"))
    t0 = args.start
    t1 = clip["length"] if args.end < 0 else min(clip["length"], args.end)
    cols = args.frames
    cell = 200
    img = Image.new("RGB", (cols * cell, 2 * cell), (18, 20, 26))

    for i in range(cols):
        u = 0.0 if cols == 1 else i / (cols - 1)
        t = t0 + (t1 - t0) * u
        w = fk(clip, t)
        # Row 0: True Front 3/4 view (yaw=+25° looks at the -Z front face of the character!)
        draw_frame(img, (i * cell, 0, cell, cell), w, 25.0, -10.0, f"t={t:.2f}s F3/4", not args.no_katanas)
        # Row 1: Front-Right Side view (yaw=+78°)
        draw_frame(img, (i * cell, cell, cell, cell), w, 78.0, -14.0, f"t={t:.2f}s Side", not args.no_katanas)

    args.out.parent.mkdir(parents=True, exist_ok=True)
    img.save(args.out)
    print("Rendered preview:", args.out)


if __name__ == "__main__":
    main()
