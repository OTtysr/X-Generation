"""Record GO/NO-GO Sunspot flight evidence through the live Windows Minecraft window.

Requires Python 3, Pillow and imageio-ffmpeg. Run only with the dedicated preview
and its telemetry enabled. This driver never writes to Minecraft or its save.
"""
import argparse
import csv
import ctypes as C
import ctypes.wintypes as W
import json
from pathlib import Path
import subprocess
import threading
import time

from PIL import ImageGrab
import imageio_ffmpeg

user = C.WinDLL("user32", use_last_error=True)
user.GetForegroundWindow.restype = W.HWND
user.GetWindowThreadProcessId.argtypes = (W.HWND, C.POINTER(W.DWORD))
user.GetWindowTextW.argtypes = (W.HWND, W.LPWSTR, C.c_int)
user.GetClientRect.argtypes = (W.HWND, C.POINTER(W.RECT))
user.ClientToScreen.argtypes = (W.HWND, C.POINTER(W.POINT))
user.ShowWindow.argtypes = (W.HWND, C.c_int)
user.SetForegroundWindow.argtypes = (W.HWND,)
try:
    user.SetProcessDpiAwarenessContext(C.c_void_p(-4))
except AttributeError:
    user.SetProcessDPIAware()

U_PTR = C.c_size_t


class Mouse(C.Structure):
    _fields_ = [("dx", W.LONG), ("dy", W.LONG), ("data", W.DWORD), ("flags", W.DWORD),
                ("time", W.DWORD), ("extra", U_PTR)]


class Key(C.Structure):
    _fields_ = [("vk", W.WORD), ("scan", W.WORD), ("flags", W.DWORD), ("time", W.DWORD), ("extra", U_PTR)]


class InputUnion(C.Union):
    _fields_ = [("mouse", Mouse), ("key", Key)]


class Input(C.Structure):
    _fields_ = [("type", W.DWORD), ("data", InputUnion)]


user.SendInput.argtypes = (W.UINT, C.POINTER(Input), C.c_int)
user.SendInput.restype = W.UINT
KEYS = {"W": 0x11, "A": 0x1E, "S": 0x1F, "D": 0x20, "CTRL": 0x1D, "SPACE": 0x39,
        "SHIFT": 0x2A, "ALT": 0x38, "F5": 0x3F, "Z": 0x2C, "T": 0x14, "ENTER": 0x1C, "ESC": 0x01}


def window_for(pid):
    found = []

    @C.WINFUNCTYPE(W.BOOL, W.HWND, W.LPARAM)
    def get(hwnd, _):
        actual = W.DWORD()
        user.GetWindowThreadProcessId(hwnd, C.byref(actual))
        text = C.create_unicode_buffer(256)
        user.GetWindowTextW(hwnd, text, 256)
        if actual.value == pid and "Minecraft" in text.value and "1.20.1" in text.value:
            found.append(hwnd)
        return True

    user.EnumWindows(get, 0)
    if len(found) != 1:
        raise RuntimeError(f"Expected one Minecraft 1.20.1 game window for PID {pid}, found {len(found)}")
    return found[0]


def send(*events):
    values = (Input * len(events))(*events)
    if user.SendInput(len(values), values, C.sizeof(Input)) != len(values):
        raise OSError("Windows input was not delivered")


class Trial:
    def __init__(self, pid, run, trace, record):
        self.hwnd = window_for(pid)
        self.trace = trace
        self.held = set()
        self.mouse_held = set()
        self.stop = threading.Event()
        self.record = record
        self.run = run
        self.output = run / "flight-input-replay.mp4"
        self.err = None
        self.recording = False
        self.zero = None

    def focus(self):
        user.ShowWindow(self.hwnd, 9)  # restore only the confirmed game window
        user.SetForegroundWindow(self.hwnd)
        time.sleep(.40)
        self.safe()

    def safe(self):
        if user.GetForegroundWindow() != self.hwnd:
            raise RuntimeError("Minecraft lost foreground; stopped before issuing further input")
        if self.err:
            raise RuntimeError(self.err)

    def key(self, name, pressed, cleanup=False):
        if not cleanup:
            self.safe()
        send(Input(1, InputUnion(key=Key(0, KEYS[name], 0x08 | (0 if pressed else 0x02), 0, 0))))
        if pressed:
            self.held.add(name)
        else:
            self.held.discard(name)

    def tap(self, name, hold=.085):
        self.key(name, True)
        time.sleep(hold)
        self.key(name, False)

    def mouse(self, dx=0, dy=0, press=None, cleanup=False, button="left"):
        if not cleanup:
            self.safe()
        base = 2 if button == "left" else 8
        flags = 1 if press is None else base if press else base * 2
        send(Input(0, InputUnion(mouse=Mouse(dx, dy, 0, flags, 0, 0))))
        if press:
            self.mouse_held.add(button)
        elif press is False:
            self.mouse_held.discard(button)

    def row(self):
        with self.trace.open(encoding="utf-8") as f:
            rows = list(csv.DictReader(f))
        return rows[-1] if rows else {}

    def wait_for(self, predicate, label, seconds=4):
        stop = time.monotonic() + seconds
        while time.monotonic() < stop:
            self.safe()
            current = self.row()
            if predicate(current):
                return current
            time.sleep(.06)
        raise RuntimeError(f"Did not observe {label}; last telemetry = {self.row()}")

    def command(self, value):
        self.tap("T")
        self.wait_for(lambda row: row.get("menu") == "true", "Minecraft chat opening", 1.2)
        self.safe()
        events = []
        for char in value:
            events.extend([Input(1, InputUnion(key=Key(0, ord(char), 4, 0, 0))),
                           Input(1, InputUnion(key=Key(0, ord(char), 6, 0, 0)))])
        self.key("CTRL", True)
        self.tap("A")
        self.key("CTRL", False)
        send(*events)
        self.tap("ENTER")
        self.wait_for(lambda row: row.get("menu") == "false", "Minecraft chat closing", 1.2)
        time.sleep(.20)

    def rect(self):
        box = W.RECT()
        user.GetClientRect(self.hwnd, C.byref(box))
        origin = W.POINT(0, 0)
        user.ClientToScreen(self.hwnd, C.byref(origin))
        return origin.x, origin.y, origin.x + box.right, origin.y + box.bottom

    def capture(self):
        try:
            rect = self.rect()
            width, height = (rect[2] - rect[0]) & ~1, (rect[3] - rect[1]) & ~1
            if width < 640 or height < 360:
                raise RuntimeError("Minecraft client window is too small for evidence")
            rect = rect[0], rect[1], rect[0] + width, rect[1] + height
            cmd = [imageio_ffmpeg.get_ffmpeg_exe(), "-hide_banner", "-loglevel", "error", "-nostdin", "-n",
                   "-f", "rawvideo", "-pixel_format", "rgb24", "-video_size", f"{width}x{height}",
                   "-framerate", "24", "-i", "pipe:0", "-c:v", "libx264", "-preset", "ultrafast",
                   "-crf", "23", "-pix_fmt", "yuv420p", "-movflags", "faststart", str(self.output)]
            with subprocess.Popen(cmd, stdin=subprocess.PIPE, creationflags=subprocess.CREATE_NO_WINDOW) as proc:
                frame = 0
                self.zero = time.monotonic()
                self.recording = True
                while not self.stop.is_set():
                    if user.GetForegroundWindow() != self.hwnd:
                        raise RuntimeError("Recording stopped: game no longer foreground")
                    rgb = ImageGrab.grab(bbox=rect, all_screens=True).convert("RGB").tobytes()
                    now = time.monotonic()
                    valid_slot = int((now - self.zero) * 24)
                    repetitions = min(24, max(1, valid_slot - frame + 1))
                    for _ in range(repetitions):
                        proc.stdin.write(rgb)
                    frame += repetitions
                    self.stop.wait(max(0, self.zero + frame / 24 - time.monotonic()))
                proc.stdin.close()
                if proc.wait() != 0:
                    raise RuntimeError("ffmpeg did not finish cleanly")
        except (OSError, RuntimeError) as error:
            self.err = str(error)

    def mark(self, label):
        row = self.row()
        data = {"label": label, "elapsed": round(time.monotonic() - self.zero, 3),
                "gameTick": row.get("tick"), "ns": row.get("ns"), "camera": row.get("camera"),
                "form": row.get("form"), "flight": row.get("flying"), "energy": row.get("energy")}
        with (self.run / "actions.jsonl").open("a", encoding="utf-8") as f:
            f.write(json.dumps(data) + "\n")
        print(data, flush=True)

    def prepare(self):
        self.focus()
        initial = self.wait_for(lambda r: r.get("focused") == "true" and r.get("menu") == "false",
                                "live game with no screen")
        self.command("/superpower add xgeneration:sunspot @s")
        self.command("/gamemode survival")
        self.command("/time set noon")
        self.command("/weather clear")
        for slot, piece in (("chest", "jacket"), ("legs", "trousers"), ("feet", "shoes")):
            self.command(f"/item replace entity @s armor.{slot} with xgeneration:business_suit_{piece}")
        if self.row().get("form") != "true":
            self.tap("Z")
            self.wait_for(lambda r: r.get("form") == "true", "Sunspot transformation (Z)")
        # Elevate in the existing QA world, in survival. Only setup teleports.
        self.command("/tp @s 0 100 0 0 0")
        if self.row().get("flying") != "true":
            self.tap("SPACE", .07)
            time.sleep(.09)
            self.tap("SPACE", .07)
            self.wait_for(lambda r: r.get("flying") == "true", "real double-space start")
        for _ in range(3):
            if self.row().get("camera") == "THIRD_PERSON_BACK":
                break
            self.tap("F5")
            time.sleep(.2)
        self.wait_for(lambda r: r.get("camera") == "THIRD_PERSON_BACK", "F5 rear view")
        print("Prepared from:", initial, flush=True)

    def trial(self):
        self.focus()
        self.wait_for(lambda r: r.get("focused") == "true" and r.get("flying") == "true"
                      and r.get("camera") == "THIRD_PERSON_BACK", "ready rear-view Sunspot flight")
        thread = threading.Thread(target=self.capture, daemon=True) if self.record else None
        if thread:
            thread.start()
            for _ in range(90):
                if self.recording or self.err:
                    break
                time.sleep(.04)
            if not self.recording:
                raise RuntimeError(self.err or "Recorder did not start")
        else:
            self.zero = time.monotonic()
        try:
            self.mark("rear_hover")
            time.sleep(1)
            self.mark("ordinary_W")
            self.key("W", True)
            time.sleep(.8)
            self.mark("W_ctrl_boost")
            self.tap("CTRL")
            time.sleep(.85)
            self.mark("boost_switch_to_D")
            self.key("D", True)
            self.key("W", False)  # never release all direction keys during this transfer
            time.sleep(1.15)
            self.mark("boost_switch_to_A")
            self.key("A", True)
            self.key("D", False)
            time.sleep(1.15)
            self.mark("release_all")
            self.key("A", False)
            time.sleep(.9)
            self.mark("D_without_ctrl")
            self.key("D", True)
            time.sleep(.55)
            self.mark("D_new_ctrl")
            self.tap("CTRL")
            time.sleep(1.05)
            self.mark("W_boost_aim_mouse")
            self.key("W", True)
            self.key("D", False)
            for _ in range(12):
                self.mouse(13, -4)
                time.sleep(.055)
            self.mark("boost_fire_left")
            self.mouse(press=True)
            time.sleep(1.2)
            self.mouse(press=False)
            self.mark("stop_before_first_person")
            self.key("W", False)
            time.sleep(.55)
            self.tap("F5")  # back -> front
            time.sleep(.15)
            self.tap("F5")  # front -> first
            self.wait_for(lambda r: r.get("camera") == "FIRST_PERSON", "F5 first person")
            self.mark("first_person_hover")
            time.sleep(.5)
            self.key("W", True)
            self.mark("first_person_W_ctrl")
            self.tap("CTRL")
            for _ in range(8):
                self.mouse(-12, 3)
                time.sleep(.06)
            time.sleep(.65)
            self.mark("first_person_spray")
            self.mouse(press=True)
            time.sleep(.65)
            self.mouse(press=False)
            self.key("W", False)
            self.mark("first_person_release")
            time.sleep(.7)
            self.mark("stationary_fresh_ctrl")
            self.tap("CTRL")
            time.sleep(.55)
            self.mark("W_after_stationary_ctrl")
            self.key("W", True)
            time.sleep(.65)
            self.key("W", False)
            time.sleep(.5)
            self.tap("F5")
            time.sleep(.35)
            self.mark("return_to_rear_view")
        finally:
            self.stop.set()
            if thread:
                thread.join(timeout=15)
            self.safe()

    def fire(self):
        self.focus()
        self.wait_for(lambda r: r.get("focused") == "true" and r.get("flying") == "true"
                      and r.get("menu") == "false", "ready Sunspot flight")
        self.command("/item replace entity @s weapon.mainhand with minecraft:air")
        self.command("/item replace entity @s weapon.offhand with minecraft:air")
        for _ in range(3):
            if self.row().get("camera") == "FIRST_PERSON":
                break
            self.tap("F5")
            time.sleep(.20)
        self.wait_for(lambda r: r.get("camera") == "FIRST_PERSON", "F5 first person")
        tracked = self.run / "server.csv"
        with tracked.open(encoding="utf-8") as f:
            last_server = list(csv.DictReader(f))[-1]
        if last_server.get("tracking") == "false":
            self.key("SHIFT", True)
            time.sleep(.13)
            self.tap("Z")
            self.key("SHIFT", False)
            time.sleep(.28)
            with tracked.open(encoding="utf-8") as f:
                last_server = list(csv.DictReader(f))[-1]
        if last_server.get("tracking") != "true":
            raise RuntimeError("Could not confirm the live QA world is in tracking mode")
        self.output = self.run / "sunspot-targets-replay.mp4"
        self.stop.clear()
        thread = threading.Thread(target=self.capture, daemon=True) if self.record else None
        if thread:
            thread.start()
            for _ in range(90):
                if self.recording or self.err:
                    break
                time.sleep(.04)
            if not self.recording:
                raise RuntimeError(self.err or "Recorder did not start")
        else:
            self.zero = time.monotonic()

        def setup(points):
            self.command("/kill @e[tag=xg_modern_flight_qa]")
            self.command("/tp @s 0 100 0 0 0")
            for coords in points:
                x, z, *optional_y = coords
                y = optional_y[0] if optional_y else 100
                self.command('/summon minecraft:iron_golem '
                             f'{x} {y} {z} '
                             '{NoAI:1b,NoGravity:1b,Silent:1b,Tags:["xg_modern_flight_qa"]}')
            time.sleep(.28)

        def shot(label, left=True, right=True, duration=.85):
            self.mark(label)
            if left:
                self.mouse(press=True)
            if right:
                self.mouse(press=True, button="right")
            time.sleep(duration)
            if left:
                self.mouse(press=False)
            if right:
                self.mouse(press=False, button="right")
            self.mark(label + "_release")
            time.sleep(.58)

        try:
            setup([(1.8, 8.0)])
            shot("one_left_target_left_only", right=False)
            setup([(1.8, 8.0)])
            shot("one_left_target_both_buttons")
            setup([(-0.8, 8.0)])
            shot("one_right_target_both_buttons")
            setup([(-1.15, 8.0), (2.15, 8.0)])
            shot("two_visible_targets")
            setup([(0.5, 8.0), (0.5, 7.2, 106.8)])
            shot("one_on_screen_and_one_above_frame")
            setup([(0.5, 8.0), (3.0, 8.0)])
            self.command("/fill 1 99 4 3 104 4 minecraft:magenta_concrete replace minecraft:air")
            try:
                shot("visible_target_and_one_behind_wall")
            finally:
                if user.GetForegroundWindow() == self.hwnd:
                    self.command("/fill 1 99 4 3 104 4 minecraft:air replace minecraft:magenta_concrete")
            setup([(0.5, 12.5)])
            self.tap("F5")
            self.key("W", True)
            self.tap("CTRL")
            shot("flight_boost_both_buttons", duration=.60)
            self.key("W", False)
            self.mark("flight_boost_release")
            time.sleep(.4)
            self.command("/kill @e[tag=xg_modern_flight_qa]")
        finally:
            self.stop.set()
            if thread:
                thread.join(timeout=15)
            self.safe()

    def dash(self):
        # Nothing below runs unless this exact window is already at the front and idle.
        self.safe()
        before = list(csv.DictReader(self.trace.open(encoding="utf-8")))[-45:]
        if len(before) < 15 or len({(r["x"], r["y"], r["z"], r["yaw"], r["pitch"]) for r in before}) != 1:
            raise RuntimeError("Player is moving or turning; leaving the window to them")
        if any(r.get(k) == "true" for r in before for k in
               ("menu", "w", "a", "s", "d", "jump", "shift", "ctrl", "alt", "attack", "use")):
            raise RuntimeError("Player input/menu is active; leaving the window to them")
        self.command("/gamemode survival")
        self.command("/fill 88 186 88 112 186 112 minecraft:polished_diorite replace minecraft:air")
        self.command("/tp @s 100.5 187.01 100.5 0 0")
        self.wait_for(lambda r: r.get("ground") == "true", "player landed on the isolated QA platform")
        if self.row()["form"] != "true":
            self.tap("Z")
            self.wait_for(lambda r: r.get("form") == "true", "real Z activation")
        while self.row().get("camera") != "THIRD_PERSON_BACK":
            self.tap("F5")
            time.sleep(.25)
        self.output = self.run / "sunspot-short-dash-replay.mp4"
        self.stop.clear()
        thread = threading.Thread(target=self.capture, daemon=True) if self.record else None
        if thread:
            thread.start()
            for _ in range(90):
                if self.recording or self.err:
                    break
                time.sleep(.04)
            if not self.recording:
                raise RuntimeError(self.err or "Recorder did not start")
        else:
            self.zero = time.monotonic()

        def dash_keys(label, direction, hold=.18, direction_first=False):
            self.mark(label)
            key1, key2 = (direction, "ALT") if direction_first else ("ALT", direction)
            self.key(key1, True)
            time.sleep(.09)
            self.key(key2, True)
            time.sleep(hold)
            self.key(key2, False)
            self.key(key1, False)
            self.mark(label + "_released")
            time.sleep(.85)

        try:
            self.mark("ground_ordinary_A")
            self.tap("A", .20)
            time.sleep(.75)
            dash_keys("ground_left_alt_A", "A")
            dash_keys("ground_right_D_alt", "D", hold=1.58, direction_first=True)
            dash_keys("ground_forward_alt_W", "W")
            dash_keys("ground_back_S_alt", "S", direction_first=True)
            self.mark("ordinary_airborne_jump")
            self.tap("SPACE", .09)
            time.sleep(.08)
            # No double-space above: this should use normal airborne, not flying, movement.
            dash_keys("ordinary_air_alt_D", "D")
            self.command("/tp @s 100.5 190 100.5 0 0")
            if self.row().get("flying") != "true":
                self.tap("SPACE", .070)
                time.sleep(.10)
                self.tap("SPACE", .070)
            self.wait_for(lambda r: r.get("flying") == "true", "vanilla double-space flight")
            dash_keys("flight_alt_A", "A")
            self.mark("ordinary_flight_D")
            self.tap("D", .45)
            time.sleep(.75)
            self.mark("ctrl_boost_is_separate")
            self.key("W", True)
            self.tap("CTRL")
            time.sleep(.66)
            self.key("W", False)
            time.sleep(.75)
            self.command("/tp @s 100.5 187.01 100.5 0 0")
            self.command("/fill 88 187 102 112 191 102 minecraft:yellow_concrete replace minecraft:air")
            try:
                dash_keys("wall_alt_W", "W")
            finally:
                if user.GetForegroundWindow() == self.hwnd:
                    self.command("/fill 88 187 102 112 191 102 minecraft:air replace minecraft:yellow_concrete")
            self.command("/tp @s 100.5 187.01 100.5 0 0")
            self.command("/xgeneration_sunspot_qa_energy 11")
            dash_keys("insufficient_11_alt_D", "D")
            self.command("/xgeneration_sunspot_qa_energy 12")
            dash_keys("exactly_12_alt_A", "A")
            self.command("/xgeneration_sunspot_qa_energy 0")
            dash_keys("empty_energy_alt_W", "W")
            self.mark("alt_wheel_without_direction")
            self.key("ALT", True)
            time.sleep(.10)
            self.safe()
            send(Input(0, InputUnion(mouse=Mouse(0, 0, 120, 0x800, 0, 0))))
            time.sleep(.14)
            self.key("ALT", False)
            time.sleep(.45)
            self.mark("done_leave_saved_qa_platform")
        finally:
            self.stop.set()
            if thread:
                thread.join(timeout=15)
            self.safe()

    def cleanup(self):
        for key in tuple(self.held):
            self.key(key, False, cleanup=True)
        for button in tuple(self.mouse_held):
            self.mouse(press=False, cleanup=True, button=button)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--pid", type=int, required=True)
    parser.add_argument("--run", type=Path, required=True)
    parser.add_argument("mode", choices=("prepare", "trial", "fire", "dash"))
    parser.add_argument("--no-video", action="store_true")
    args = parser.parse_args()
    qa = Trial(args.pid, args.run, args.run / "client.csv", not args.no_video)
    try:
        getattr(qa, args.mode)()
    finally:
        qa.cleanup()


if __name__ == "__main__":
    main()
