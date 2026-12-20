"""Translate a fixed set of Relay actions to the local VODKA key bindings."""
import ctypes as C
import re
import os
import subprocess
import time
from pathlib import Path

BASE = Path(__file__).resolve().parent
BINDINGS = Path(os.environ.get("RELAY_BINDINGS", BASE.parent / "xbox-fun-game/bindings.ini"))
SCHEMA = [line.split() for line in (BASE/"android/assets/controls.txt").read_text().splitlines()
          if line and not line.startswith("#")]
assert len(SCHEMA) <= 63


def game_window():
    tree = subprocess.check_output(["xwininfo", "-root", "-tree"], text=True, errors="replace")
    target = os.environ.get("RELAY_GAME_EXE", "vodka.exe")
    title = r'.*\| VODKA[^"]*' if target.lower()=="vodka.exe" else '.*'
    name = re.escape(target)
    match = re.search(rf'^\s*(0x\w+) "{title}": \("{name}" "[^"]*"\)\s+(\d+)x(\d+)', tree, re.M|re.I)
    if not match:
        raise RuntimeError(f"Waiting for the {target} game window")
    parent = int(match[1], 16)
    children = subprocess.check_output(["xwininfo", "-id", match[1], "-children"], text=True, errors="replace")
    windows = [(int(w)*int(h), int(xid, 16), int(w), int(h)) for xid,w,h in
               re.findall(r'^\s*(0x\w+) .*?\s+(\d+)x(\d+)[+-]', children, re.M) if int(w) >= 640 and int(h) >= 360]
    if windows:
        _, capture, width, height = max(windows)
    else:
        capture, width, height = parent, int(match[2]), int(match[3])
    if width < 640 or height < 360:
        raise RuntimeError("Restore the game window on the PC")
    return parent, capture, width, height


def mapping():
    options = {}
    for line in (BINDINGS.read_text(encoding="utf-8-sig").splitlines() if BINDINGS.is_file() else []):
        if "=" in line and not line.startswith("#"):
            key, value = line.split("=", 1)
            options[key.strip()] = [s.strip() for s in value.split(",")]
    if options.get("Enabled") == ["0"]:
        raise RuntimeError("Enable keyboard controls in VODKA")
    keys = []
    for name, action, default in SCHEMA:
        choices = options.get(action, [default])
        if name == "sprint" and choices == ["none"]:
            choices = options.get("A", ["Shift"])
        if default in choices:
            keys.append(default)
        else:
            keys.append(choices[0])
    return keys


class Keyboard:
    def __init__(self, window):
        self.window = window
        self.x = C.CDLL("libX11.so.6")
        self.xt = C.CDLL("libXtst.so.6")
        self.x.XOpenDisplay.restype = C.c_void_p
        self.d = C.c_void_p(self.x.XOpenDisplay(None))
        if not self.d:
            raise RuntimeError("Cannot open X display")
        self.held = {}
        self.keys = [self.code(k) for k in mapping()]
        self.alt = self.code("Alt")
        self.motion = set(self.keys[:8])
        self.allow = False

    def code(self, key):
        mouse = {"Mouse1":1, "Mouse2":3, "Mouse3":2, "Mouse4":8, "Mouse5":9,
                 "WheelUp":4, "WheelDown":5}
        if key in mouse:
            return -mouse[key]
        alias = {"Shift":"Shift_L", "Ctrl":"Control_L", "Alt":"Alt_L", "Space":"space",
                 "Enter":"Return", "Esc":"Escape", "Backspace":"BackSpace", "CapsLock":"Caps_Lock"}
        sym = self.x.XStringToKeysym(alias.get(key, key).encode())
        return self.x.XKeysymToKeycode(self.d, sym) if sym else 0

    def focused(self):
        wid, revert = C.c_ulong(), C.c_int()
        self.x.XGetInputFocus(self.d, C.byref(wid), C.byref(revert))
        return wid.value in self.window[:2]

    def emit(self, key, down):
        if key < 0:
            self.xt.XTestFakeButtonEvent(self.d, -key, down, 0)
        else:
            self.xt.XTestFakeKeyEvent(self.d, key, down, 0)

    def update(self, mask, dx=0, dy=0, *, force=False):
        active = not force and self.focused()
        # A held finger must be lifted after losing focus before it can act again.
        if not active:
            self.allow = False
        elif not mask:
            self.allow = True
        want = {key for i,key in enumerate(self.keys) if key and mask & (1 << i)} if self.allow else set()
        # Alt is for partial triggers. Never synthesize desktop shortcut chords.
        if self.alt in want:
            want.intersection_update({self.alt, *[self.code(k) for k in "UO7890"]})
        now = time.monotonic()
        for k in list(self.held):
            if k not in want and (not active or now >= self.held[k] or self.alt in (want | self.held.keys())):
                self.emit(k, False)
                del self.held[k]
        for k in want - self.held.keys():
            self.emit(k, True)
            # Protect very short taps between two game input polls.
            self.held[k] = now + (0 if k in self.motion else 0.032)
        if self.allow and (dx or dy):
            self.motion_event(dx,dy)
        if hasattr(self,"x"):self.x.XFlush(self.d)
        return active

    def motion_event(self,dx,dy):
        self.xt.XTestFakeRelativeMotionEvent(self.d,max(-300,min(300,dx)),max(-300,min(300,dy)),0)

    def close(self):
        self.update(0, force=True)
        self.x.XCloseDisplay(self.d)
