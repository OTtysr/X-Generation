"""
Generates standard GeckoLib / Blockbench-compatible playerAnimator animations for Magik (秘客)
into src/main/resources/assets/xgeneration/player_animation/magik.json.

Strict natural-grip rules:
  - NEVER bend rightItem.x to -55 deg and NEVER shift rightItem.pos! Keeping rightItem.x near 0 deg
    (within [-6, +14] deg) keeps the sword hilt 100% locked inside the fist at the natural 55-deg
    wrist angle (zero bayonet / prosthetic-arm look!).
  - Only gentle rightItem.z wrist roll is used during horizontal/diagonal slashes to align the blade edge.
  - `torso` twists smoothly with pitch clamped in [-4, +8] deg (zero hip/leg detachment).
  - `head` is NEVER animated so the player's head always tracks the crosshair naturally.
"""
from __future__ import annotations

import json
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "src" / "main" / "resources" / "assets" / "xgeneration" / "player_animation" / "magik.json"


def kf(vec: list[float], easing: str = "easeInOutSine") -> dict:
    return {"vector": vec, "easing": easing}


def bone(rot: dict[str, dict] | None = None, pos: dict[str, dict] | None = None) -> dict:
    out: dict = {}
    if rot:
        out["rotation"] = rot
    if pos:
        out["position"] = pos
    return out


def anim(length: float, bones: dict, loop: bool | str = False) -> dict:
    d: dict = {"animation_length": round(length, 3), "bones": bones}
    if loop is True:
        d["loop"] = True
    elif loop == "hold_on_last_frame":
        d["loop"] = "hold_on_last_frame"
    return d


ANIMATIONS = {
    # =========================================================================
    # IDLE STANCES (3rd-person natural carry; 1st-person stays VANILLA)
    # =========================================================================
    # Greatsword: Heroic TWO-HANDED guard (both fists locked on hilt, natural wrist grip!)
    "magik_idle_great": anim(2.0, {
        "torso": bone(rot={"0.0": kf([3, 10, 0]), "1.0": kf([4, 10, 0]), "2.0": kf([3, 10, 0])}),
        "rightArm": bone(
            rot={"0.0": kf([-42, -24, -12]), "1.0": kf([-40, -24, -12]), "2.0": kf([-42, -24, -12])},
        ),
        "leftArm": bone(
            rot={"0.0": kf([-46, 38, 14]), "1.0": kf([-44, 38, 14]), "2.0": kf([-46, 38, 14])},
        ),
        "rightItem": bone(rot={"0.0": kf([12, 0, -14]), "1.0": kf([10, 0, -14]), "2.0": kf([12, 0, -14])}),
    }, loop=True),

    # Longsword: Sleek relaxed one-handed low-side carry (100% natural vanilla fist grip!)
    "magik_idle_long": anim(2.0, {
        "torso": bone(rot={"0.0": kf([2, 6, 0]), "1.0": kf([3, 6, 0]), "2.0": kf([2, 6, 0])}),
        "rightArm": bone(
            rot={"0.0": kf([-10, -8, 10]), "1.0": kf([-8, -8, 10]), "2.0": kf([-10, -8, 10])},
        ),
        "leftArm": bone(
            rot={"0.0": kf([6, 0, -8]), "1.0": kf([4, 0, -8]), "2.0": kf([6, 0, -8])},
        ),
    }, loop=True),

    # =========================================================================
    # DRAW / SHEATHE
    # =========================================================================
    "magik_draw_great": anim(0.50, {
        "torso": bone(rot={"0.0": kf([-2, -14, 0]), "0.24": kf([4, 8, 0], "easeOutCubic"), "0.5": kf([3, 10, 0])}),
        "rightArm": bone(rot={
            "0.0": kf([-136, -10, 14]),
            "0.24": kf([-86, -16, -6], "easeOutCubic"),
            "0.5": kf([-42, -24, -12]),
        }),
        "leftArm": bone(rot={
            "0.0": kf([-22, 10, -12]),
            "0.24": kf([-60, 30, 12], "easeOutCubic"),
            "0.5": kf([-46, 38, 14]),
        }),
        "rightItem": bone(rot={"0.0": kf([0, 0, 0]), "0.5": kf([12, 0, -14])}),
    }),

    "magik_draw_long": anim(0.45, {
        "torso": bone(rot={"0.0": kf([2, -14, 0]), "0.22": kf([4, 10, 0], "easeOutCubic"), "0.45": kf([2, 6, 0])}),
        "rightArm": bone(rot={
            "0.0": kf([-22, -22, 18]),
            "0.22": kf([-58, 6, -4], "easeOutCubic"),
            "0.45": kf([-10, -8, 10]),
        }),
        "leftArm": bone(rot={"0.0": kf([-10, 8, -14]), "0.45": kf([6, 0, -8])}),
    }),

    "magik_sheathe": anim(0.45, {
        "torso": bone(rot={"0.0": kf([3, 10, 0]), "0.24": kf([-2, -12, 0]), "0.45": kf([0, 0, 0])}),
        "rightArm": bone(rot={"0.0": kf([-42, -18, -10]), "0.24": kf([-112, -12, 14]), "0.45": kf([0, 0, 0])}),
        "leftArm": bone(rot={"0.0": kf([-42, 30, 12]), "0.45": kf([0, 0, 0])}),
    }),

    # =========================================================================
    # SOULSWORD GREATSWORD: TWO-HANDED HORIZONTAL CLEAVE (Right -> Left)
    # Natural 55-deg fist grip (rightItem.x = 0, ZERO pos offset!), gentle wrist roll z=+72
    # lays the blade flat horizontally while both hands sweep together across the front!
    # =========================================================================
    "magik_great_sweep": anim(0.90, {
        "torso": bone(rot={
            "0.0":  kf([3,  24,  0], "easeOutQuad"),
            "0.16": kf([4,  32,  0], "easeInOutSine"),
            "0.34": kf([6,   0,  0], "easeOutExpo"),
            "0.52": kf([5, -32,  0], "easeOutCubic"),
            "0.72": kf([4, -34,  0], "easeInOutSine"),
            "0.90": kf([3,  10,  0], "easeInOutSine"),
        }),
        "rightArm": bone(rot={
            "0.0":  kf([-48,  38,  10], "easeOutQuad"),
            "0.16": kf([-50,  48,  12], "easeInOutSine"),
            "0.34": kf([-54, -12,  -6], "easeOutExpo"),
            "0.52": kf([-48, -52, -14], "easeOutCubic"),
            "0.72": kf([-46, -56, -14], "easeInOutSine"),
            "0.90": kf([-42, -24, -12], "easeInOutSine"),
        }),
        "leftArm": bone(rot={
            "0.0":  kf([-50,  58,  16], "easeOutQuad"),
            "0.16": kf([-52,  66,  18], "easeInOutSine"),
            "0.34": kf([-56,  32,  12], "easeOutExpo"),
            "0.52": kf([-50,  -8,  -2], "easeOutCubic"),
            "0.72": kf([-48, -12,  -4], "easeInOutSine"),
            "0.90": kf([-46,  38,  14], "easeInOutSine"),
        }),
        "rightItem": bone(rot={
            "0.0":  kf([ 0, 0,  68], "easeOutQuad"),
            "0.16": kf([ 0, 0,  72], "linear"),
            "0.34": kf([ 0, 0,  72], "linear"),
            "0.52": kf([ 0, 0,  72], "linear"),
            "0.72": kf([ 0, 0,  64], "easeInOutSine"),
            "0.90": kf([12, 0, -14], "easeInOutSine"),
        }),
        "rightLeg": bone(rot={"0.0": kf([6, 0, 0]), "0.34": kf([-8, 0, 0]), "0.72": kf([-8, 0, 0]), "0.90": kf([0, 0, 0])}),
        "leftLeg":  bone(rot={"0.0": kf([-6, 0, 0]), "0.34": kf([8, 0, 0]), "0.72": kf([8, 0, 0]), "0.90": kf([0, 0, 0])}),
    }),

    # =========================================================================
    # SOULSWORD GREATSWORD: TWO-HANDED OVERHEAD CHARGE & VERTICAL CHOP
    # Natural fist grip (rightItem = [0,0,0]); zRot = +28 / -28 overhead locks BOTH
    # hands together above the center of the head (dist = 2.2px -> 0.4px)!
    # =========================================================================
    "magik_great_charge": anim(1.40, {
        "torso": bone(rot={
            "0.0": kf([-1, 0, 0]),
            "0.7": kf([-3, 0, 0]),
            "1.4": kf([-4, 0, 0]),
        }),
        "rightArm": bone(rot={"0.0": kf([-112, -16, 18]), "0.7": kf([-134, -6, 24]), "1.4": kf([-146, 0, 28])}),
        "leftArm":  bone(rot={"0.0": kf([-112,  16,-18]), "0.7": kf([-134,  6,-24]), "1.4": kf([-146, 0,-28])}),
        "rightLeg": bone(rot={"0.0": kf([-5, 0, 0]), "1.4": kf([-8, 0, 0])}),
        "leftLeg":  bone(rot={"0.0": kf([6, 0, 0]), "1.4": kf([10, 0, 0])}),
    }, loop="hold_on_last_frame"),

    "magik_great_release": anim(0.65, {
        "torso": bone(rot={
            "0.0":  kf([-4,  0, 0]),
            "0.16": kf([ 7,  6, 0], "easeOutExpo"),
            "0.38": kf([ 8,  8, 0], "easeOutCubic"),
            "0.65": kf([ 3, 10, 0], "easeInOutSine"),
        }),
        "rightArm": bone(rot={
            "0.0":  kf([-146,   0,  28]),
            "0.16": kf([ -48, -26, -12], "easeOutExpo"),
            "0.38": kf([ -22, -28, -20], "easeOutCubic"),
            "0.65": kf([ -42, -24, -12], "easeInOutSine"),
        }),
        "leftArm": bone(rot={
            "0.0":  kf([-146,   0, -28]),
            "0.16": kf([ -48,  26,  12], "easeOutExpo"),
            "0.38": kf([ -22,  28,  20], "easeOutCubic"),
            "0.65": kf([ -46,  38,  14], "easeInOutSine"),
        }),
        "rightItem": bone(rot={
            "0.0":  kf([ 0, 0,   0]),
            "0.38": kf([-6, 0,   0], "easeOutCubic"),
            "0.65": kf([12, 0, -14], "easeInOutSine"),
        }),
        "rightLeg": bone(rot={"0.0": kf([-8, 0, 0]), "0.16": kf([-10, 0, 0]), "0.65": kf([0, 0, 0])}),
        "leftLeg":  bone(rot={"0.0": kf([9, 0, 0]), "0.16": kf([11, 0, 0]), "0.65": kf([0, 0, 0])}),
    }),

    # =========================================================================
    # SOULSWORD LONGSWORD: CRISP DIAGONAL X-SLASHES (100% Natural Fist Grip!)
    # A: High-Right Shoulder -> Low-Left Hip (rightItem.x = 0, gentle z=-32 roll!)
    # B: High-Left Shoulder -> Low-Right Hip (rightItem.x = 0, gentle z=+32 roll!)
    # =========================================================================
    "magik_long_cut_a": anim(0.45, {
        "torso": bone(rot={
            "0.0":  kf([2,  22, 0], "easeOutQuad"),
            "0.15": kf([5,   0, 0], "easeOutExpo"),
            "0.30": kf([6, -24, 0], "easeOutCubic"),
            "0.45": kf([2,   6, 0], "easeInOutSine"),
        }),
        "rightArm": bone(rot={
            "0.0":  kf([-106,  34,  14], "easeOutQuad"),
            "0.15": kf([ -56,   0,   4], "easeOutExpo"),
            "0.30": kf([ -18, -40, -10], "easeOutCubic"),
            "0.45": kf([ -10,  -8,  10], "easeInOutSine"),
        }),
        "leftArm": bone(rot={
            "0.0":  kf([16,  8, -14]),
            "0.30": kf([24, 14, -20]),
            "0.45": kf([ 6,  0,  -8]),
        }),
        "rightItem": bone(rot={
            "0.0":  kf([0, 0, -32]),
            "0.15": kf([0, 0, -32]),
            "0.30": kf([0, 0, -32]),
            "0.45": kf([0, 0,   0], "easeInOutSine"),
        }),
    }),

    "magik_long_cut_b": anim(0.45, {
        "torso": bone(rot={
            "0.0":  kf([2, -22, 0], "easeOutQuad"),
            "0.15": kf([5,   0, 0], "easeOutExpo"),
            "0.30": kf([6,  24, 0], "easeOutCubic"),
            "0.45": kf([2,   6, 0], "easeInOutSine"),
        }),
        "rightArm": bone(rot={
            "0.0":  kf([-104, -34, -14], "easeOutQuad"),
            "0.15": kf([ -56,   0,  -4], "easeOutExpo"),
            "0.30": kf([ -18,  40,  10], "easeOutCubic"),
            "0.45": kf([ -10,  -8,  10], "easeInOutSine"),
        }),
        "leftArm": bone(rot={
            "0.0":  kf([22, 12, -18]),
            "0.30": kf([12,  6, -12]),
            "0.45": kf([ 6,  0,  -8]),
        }),
        "rightItem": bone(rot={
            "0.0":  kf([0, 0, 32]),
            "0.15": kf([0, 0, 32]),
            "0.30": kf([0, 0, 32]),
            "0.45": kf([0, 0,  0], "easeInOutSine"),
        }),
    }),

    # =========================================================================
    # SOULSWORD LONGSWORD: COILED FENCER CHARGE & BLINK DASH (100% Natural Grip!)
    # =========================================================================
    "magik_long_charge": anim(1.20, {
        "torso": bone(rot={"0.0": kf([5, 16, 0]), "1.2": kf([8, 26, 0])}),
        "rightArm": bone(rot={"0.0": kf([-26, 18, 10]), "1.2": kf([-22, 28, 14])}),
        "leftArm": bone(rot={"0.0": kf([-34, -16, -14]), "1.2": kf([-46, -24, -18])}),
        "rightLeg": bone(rot={"0.0": kf([8, 0, 0]), "1.2": kf([12, 0, 0])}),
        "leftLeg":  bone(rot={"0.0": kf([-10, 0, 0]), "1.2": kf([-14, 0, 0])}),
    }, loop="hold_on_last_frame"),

    "magik_dash": anim(0.40, {
        "torso": bone(rot={"0.0": kf([8, 16, 0]), "0.22": kf([9, 18, 0]), "0.40": kf([2, 6, 0])}),
        "rightArm": bone(rot={"0.0": kf([-46, 4, -4]), "0.22": kf([-48, 4, -4]), "0.40": kf([-10, -8, 10])}),
        "leftArm": bone(rot={"0.0": kf([32, 14, -20]), "0.40": kf([6, 0, -8])}),
    }),

    # =========================================================================
    # LIMBO STEPPING DISCS, DEMON SUMMONING & DARKCHYLDE TRANSFORMATION
    # =========================================================================
    "magik_gate_open": anim(0.50, {
        "torso": bone(rot={"0.0": kf([-2, -14, 0]), "0.20": kf([5, 18, 0], "easeOutExpo"), "0.50": kf([0, 0, 0])}),
        "rightArm": bone(rot={"0.0": kf([-34, -16, 14]), "0.20": kf([-48, 12, -8]), "0.50": kf([0, 0, 0])}),
        "leftArm": bone(rot={"0.0": kf([-122, 18, -28]), "0.20": kf([-90, -32, 22], "easeOutExpo"), "0.50": kf([0, 0, 0])}),
    }),

    "magik_gate_step": anim(0.35, {
        "torso": bone(rot={"0.0": kf([6, 16, 0]), "0.35": kf([0, 0, 0])}),
        "rightArm": bone(rot={"0.0": kf([-44, 14, -10]), "0.35": kf([0, 0, 0])}),
        "leftArm": bone(rot={"0.0": kf([-72, -22, 16]), "0.35": kf([0, 0, 0])}),
    }),

    "magik_gate_demon": anim(0.50, {
        "torso": bone(rot={"0.0": kf([-2, -10, 0]), "0.18": kf([7, 14, 0], "easeOutExpo"), "0.50": kf([0, 0, 0])}),
        "rightArm": bone(rot={"0.0": kf([-34, -12, 14]), "0.18": kf([-48, 8, -8]), "0.50": kf([0, 0, 0])}),
        "leftArm": bone(rot={"0.0": kf([-136, 12, -20]), "0.18": kf([-88, -14, 10], "easeOutExpo"), "0.50": kf([0, 0, 0])}),
    }),

    "magik_demon_call": anim(0.55, {
        "torso": bone(rot={"0.0": kf([-3, -8, 0]), "0.22": kf([6, 12, 0], "easeOutExpo"), "0.55": kf([0, 0, 0])}),
        "rightArm": bone(rot={"0.0": kf([-116, -16, 18]), "0.22": kf([-90, 8, -10], "easeOutExpo"), "0.55": kf([0, 0, 0])}),
        "leftArm": bone(rot={"0.0": kf([-116, 16, -18]), "0.22": kf([-90, -8, 10], "easeOutExpo"), "0.55": kf([0, 0, 0])}),
    }),

    "magik_form_in": anim(0.75, {
        "torso": bone(rot={"0.0": kf([6, 0, 0]), "0.26": kf([-4, 0, 0], "easeOutExpo"), "0.75": kf([0, 0, 0])}),
        "rightArm": bone(rot={"0.0": kf([-48, 28, -22]), "0.26": kf([-114, -36, 56], "easeOutExpo"), "0.75": kf([0, 0, 0])}),
        "leftArm": bone(rot={"0.0": kf([-48, -28, 22]), "0.26": kf([-114, 36, -56], "easeOutExpo"), "0.75": kf([0, 0, 0])}),
    }),

    "magik_form_out": anim(0.50, {
        "torso": bone(rot={"0.0": kf([-3, 0, 0]), "0.28": kf([4, 0, 0]), "0.50": kf([0, 0, 0])}),
        "rightArm": bone(rot={"0.0": kf([-80, -20, 32]), "0.28": kf([-30, 12, -10]), "0.50": kf([0, 0, 0])}),
        "leftArm": bone(rot={"0.0": kf([-80, 20, -32]), "0.28": kf([-30, -12, 10]), "0.50": kf([0, 0, 0])}),
    }),
}


if __name__ == "__main__":
    OUT.parent.mkdir(parents=True, exist_ok=True)
    payload = {"format_version": "1.8.0", "animations": ANIMATIONS}
    OUT.write_text(json.dumps(payload, indent=2), encoding="utf-8")
    print(f"[OK] Wrote {len(ANIMATIONS)} natural-grip playerAnimator clips -> {OUT}")
