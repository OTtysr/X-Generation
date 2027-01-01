"""Regenerate only Captain's rigid actions with XG ModEngine 0.10 Action Studio.

    python -B tools/captain_r6.py --sdk <extracted SDK directory> [--check]

The original R15 authoring file owns shared combat timing and view beats. The
six-piece body has its own poses. Run captain_actions.py first after edits to
shared gameplay cues. Staging is disposable and contains only authored JSON.
"""
import argparse
from contextlib import redirect_stdout
import io
import json
from pathlib import Path
import sys
import tempfile
from captain_actions import ACTIONS, BEATS, DATA, LOOPS, RES, SIDE, FLAT, lower_view, posture
from captain_actions import local, quat, rounded, spline

PROJECT = RES.parents[2]
PREFIX = "xgeneration:captain_r6/"
# Each row is (torso, shield arm, free arm, shield normal, leg pitch R/L + splay).
# The whole arm turns at the shoulder. Positive pitch pulls the fist behind the
# back. The hand channel orients only the item. All angles are model-space.
READY = ((0, 7, 0), (-22, 7, 7), (-9, -4, -4), SIDE, (-5, 6, 4))
AIM = ((0, 38, 0), (32, 0, 90), (-71, -6, -7), FLAT, (16, -16, 6))
RELEASE = ((0, -47, 0), (-69, 0, 90), (26, -10, -10), FLAT, (-17, 18, 7))
GUARD = ((9, -14, 1), (-67, -23, -1), (-62, 16, -3), (-5, -4, -8), (-14, 15, 6))
BACKHAND = ((12, -30, -6), (-65, -57, -1), (23, -7, -11), (35, -30, -23), (-17, 18, 7))
STANCES = {
    "ready": [READY, ((3, 8, -.6), (-23, 7, 7), (-10, -4, -4), SIDE, READY[4]), READY],
    # Load the rear foot, draw the shield along the ribs, lead with the free hand.
    "windup": [
        READY,
        ((0, 18, 0), (0, 0, 52), (-31, -6, -5), (-8, 80, 0), (3, -4, 5)),
        ((0, 28, 0), (16, 0, 88), (-53, -6, -6), (-44, 57, 0), (10, -12, 6)),
        ((0, 36, 0), (30, 0, 90), (-69, -6, -7), FLAT, (15, -16, 6)),
        AIM],
    "aim": [AIM, ((0, 39, 0), (33, 0, 90), (-72, -6, -7), FLAT, AIM[4]), AIM],
    "cast": [
        AIM,
        ((0, 13, 0), (7, 0, 90), (-55, -8, -9), FLAT, (11, -12, 7)),
        ((0, -29, 0), (-36, 0, 90), (-19, -9, -11), FLAT, (-6, 7, 6)),
        RELEASE],
    "flight": [
        RELEASE,
        ((15, -36, -7), (-78, -61, -2), (46, -12, -10), (67, -36, 6), (-20, 21, 8)),
        ((11, -21, -4), (-52, -34, 3), (21, -13, -9), (37, -12, -6), (-12, 14, 6)),
        ((6, -7, 1), (-36, 5, 6), (-17, -7, -5), (0, 28, 5), (-8, 9, 5))],
    "catch": [
        ((8, -9, 2), (-78, -12, 3), (-28, -4, -5), (21, 12, -5), (-11, 12, 6)),
        ((1, 12, 3), (-54, 11, 9), (-44, 9, -6), (-8, 41, 12), (4, -6, 6)),
        ((5, 9, 1), (-38, 8, 7), (-18, -3, -5), (1, 58, 4), (-6, 8, 5)),
        READY],
    "cut": [
        READY,
        ((6, 20, 4), (-72, 38, 6), (-37, 4, -8), (25, 54, -14), (6, -7, 6)),
        ((8, 9, 1), (-92, 12, 2), (-21, -3, -9), (30, 21, -19), (-4, 6, 6)),
        ((12, -16, -5), (-80, -27, -1), (14, -8, -10), (26, -9, -25), (-13, 14, 7)),
        ((14, -34, -8), (-62, -63, -1), (32, -8, -12), (24, -37, -31), (-19, 20, 7)),
        BACKHAND,
        ((8, -9, -2), (-46, -15, -4), (-11, 2, -6), (10, -8, -11), (-9, 10, 6)),
        READY],
    "reverse": [
        BACKHAND,
        ((13, -34, -4), (-64, -65, -3), (28, -12, -9), (31, -12, 18), (-19, 20, 7)),
        ((8, -5, 4), (-83, -26, 0), (-12, -11, -8), (24, 10, 21), (-5, 8, 7)),
        ((5, 21, 6), (-95, 32, 2), (-48, 11, -6), (24, 37, 25), (12, -15, 7)),
        ((4, 28, 3), (-82, 48, 3), (-49, 9, -5), (35, 50, 29), (14, -15, 7)),
        ((5, 16, 1), (-50, 26, 6), (-28, 4, -5), (9, 64, 12), (6, -8, 6)),
        READY],
    "bash": [
        ((5, 23, 3), (-68, 34, 4), (-41, 5, -6), (24, 46, 16), (11, -13, 7)),
        ((-4, 13, 0), (-49, -12, 0), (-48, 18, 0), (-10, 14, -10), (18, -19, 7)),
        ((7, -1, 0), (-65, -21, 0), (-62, 17, -1), (0, 2, -3), (-4, 7, 7)),
        ((19, -19, -3), (-82, -26, 0), (-78, 17, -2), (0, -2, -6), (-22, 23, 8)),
        ((17, -18, -2), (-78, -24, 0), (-73, 16, -3), (3, -2, -4), (-21, 22, 8)),
        ((11, -13, 1), (-62, -20, 0), (-56, 10, -5), (-10, 6, 3), (-15, 16, 6)),
        ((6, 4, 1), (-37, 4, 7), (-18, -4, -6), (-12, 43, 9), (-9, 9, 5)),
        READY],
    "guard": [GUARD, ((8, -13, 1), (-68, -23, -1), (-63, 16, -3), (-4, -4, -9), GUARD[4]), GUARD],
    "brace": [
        GUARD,
        ((1, -7, 3), (-56, -17, 0), (-52, 17, -3), (-14, 5, 2), (-12, 13, 7)),
        ((11, -18, 1), (-72, -22, -2), (-66, 18, 0), (1, -6, -11), GUARD[4]),
        GUARD],

}

def solve(name):
    rows = ACTIONS[name]
    ticks = BEATS.get(name, [row[0] for row in rows])
    keys = [(tick, *stance, row[6], row[7] if len(row) > 7 else (0, 0, 0))
            for tick, stance, row in zip(ticks, STANCES[name], rows, strict=True)]
    body, view = {}, {}
    for t, values in spline(keys):
        torso, right, left, disc, legs, loc, angles, offset = [values[i:i+3] for i in range(0, 24, 3)]
        time = round(t / 20, 7)

        def put(bone, rot=None, pos=None, tracks=body):
            k = {"time": time}
            if rot is not None:
                k["rotation"] = rounded(rot)
            if pos is not None:
                k["translation"] = rounded(pos)
            tracks.setdefault(bone, []).append(k)

        torso = posture(name, torso)
        pelvis = (0, torso[1] * .44, 0)
        put("pelvis", quat(pelvis))
        # SDK torso pivot is at the neck. Keep the base on the hips even
        # during a shield bash, without dragging either leg with it.
        rel = local(pelvis, torso)
        x, y, z, w = rel
        put("torso", rel, (-24*(x*y-w*z), 24*(x*x+z*z), -24*(y*z+w*x)))
        put("head", local(torso, (torso[0]*.10, torso[1]*.05, torso[2]*.12)))
        put("right_upper_arm", local(torso, right))
        put("left_upper_arm", local(torso, left))
        put("right_hand", local(right, disc))
        support = []
        for side, sign, pitch in (("right", 1, legs[0]), ("left", -1, legs[1])):
            leg = local(pelvis, (pitch, sign * 4, sign * legs[2]))
            put(side + "_upper_leg", leg)
            x, y, z, w = leg
            # Lowest of the four corners of the 4 x 12 x 4 vanilla leg.
            support.append(12*(1-2*(x*x+z*z)) + 4*(abs(x*y+w*z)+abs(y*z-w*x)))
        offset[1] += 12 - max(support)
        put("root", pos=offset)
        pitch, yaw, roll = angles
        put("right_hand", quat((pitch, -yaw, -roll)), lower_view(loc), view)
    return ticks[-1], body, view


def motion(ident, tracks, ticks, loop):
    clip = dict(format=1, id=ident, length=ticks/20, loop=loop, tracks=tracks)
    return (json.dumps(clip, separators=(",", ":")).replace('},{"time"', '},\n{"time"')+"\n").encode()


def generate(cli, stage):
    resources = stage/"src/main/resources"
    resources.mkdir(parents=True)
    (stage/"engine-project.json").write_bytes((PROJECT/"engine-project.json").read_bytes())

    def action(command, ident, *args):
        out = io.StringIO()
        with redirect_stdout(out):
            status = cli.main(["action", command, "--project", str(stage), "--id", ident, "--json", *args])
        if status or not json.loads(out.getvalue())["ok"]:
            raise RuntimeError(f"Action Studio failed for {command} {ident}: {out.getvalue()}")

    if STANCES.keys() != ACTIONS.keys():
        raise ValueError("Missing rigid stance")
    for name in STANCES:
        ident = PREFIX+name
        ticks, body, view = solve(name)
        source = stage/(name+".json")
        source.write_bytes(motion(ident, body, ticks, name in LOOPS))
        action("motion-publish", ident, "--source", str(source))
        original = json.loads((DATA/"engine_action/captain"/(name+".json")).read_bytes())
        if original["durationTicks"] != ticks:
            raise ValueError(f"Gameplay duration mismatch for {ident}")
        # The SDK only edits to a new ID. Keep its unedited base in staging.
        draft = "xgeneration:captain_base/"+name
        action("new", draft, "--pose-mode", "rigid", "--tag", "xgeneration:captain",
               "--clip", ident, "--match-clip-duration")
        cues = {k: original[k] for k in ("events", "colliders")}
        action("edit", draft, "--output-id", ident, "--payload-json", json.dumps(cues))
        action("visual-publish", ident)
        camera = resources/"assets/xgeneration/r6/captain_r6/view"/(name+".json")
        camera.parent.mkdir(exist_ok=True)
        camera.write_bytes(motion(PREFIX+"view/"+name, view, ticks, name in LOOPS))
    if cli.main(["r6", "--project", str(stage), "--warnings-as-errors"]):
        raise RuntimeError("Invalid staged assets")
    return {p.relative_to(resources): p.read_bytes() for p in resources.rglob("*.json")
            if "captain_r6" in p.parts}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--sdk", type=Path, required=True)
    parser.add_argument("--check", action="store_true")
    args = parser.parse_args()
    sys.path.insert(0, str(args.sdk.resolve()/"cli"))
    import engine
    (PROJECT/"build").mkdir(exist_ok=True)
    with tempfile.TemporaryDirectory(dir=PROJECT/"build", prefix="captain-r6-") as stage:
        files = generate(engine, Path(stage))
    if len(files) != 5 * len(STANCES):
        raise ValueError("Incomplete Action Studio output")
    changed = [path for path, raw in files.items() if not (RES/path).is_file() or (RES/path).read_bytes() != raw]
    if args.check and changed:
        raise SystemExit(f"Generated resources differ: {changed}")
    for path in changed:
        (RES/path).parent.mkdir(parents=True, exist_ok=True)
        (RES/path).write_bytes(files[path])
    print(f"Captain R6: {len(STANCES)} actions, {len(files)} assets, {len(changed)} updated")


if __name__ == "__main__":
    main()
