"""X11 window selection and keyboard or mouse input for Relay."""
import ctypes as C
import re
import os
import subprocess
import time
from pathlib import Path
from sources import AUTO, DEFAULT, PAUSE, Window, resolve, selected

BASE = Path(__file__).resolve().parent
BINDINGS = Path(os.environ.get("RELAY_BINDINGS", BASE.parent / "xbox-fun-game/bindings.ini"))
SCHEMA = [line.split() for line in (BASE/"android/assets/controls.txt").read_text().splitlines()
          if line and not line.startswith("#")]
assert len(SCHEMA) <= 63


def xinfo(*args):
    return subprocess.check_output(args, text=True, errors="replace", stderr=subprocess.DEVNULL,
                                   env={**os.environ, "LC_ALL":"C.UTF-8"}, timeout=3)


def list_windows(choice=None):
    if choice == PAUSE:
        return []
    tree = xinfo("xwininfo", "-root", "-tree")
    clients = {int(i, 16) for i in re.findall(r"0x[0-9a-f]+", xinfo("xprop", "-root", "_NET_CLIENT_LIST"))}
    found = []
    for handle,title,instance,kind,width,height in re.findall(
            r'^\s*(0x[0-9a-f]+) "(.*)": \("([^"]*)" "([^"]*)"\)\s+(\d+)x(\d+)[+-]', tree, re.M):
        wid, width, height = int(handle,16), int(width), int(height)
        app = instance or kind
        if not app or (clients and wid not in clients) or width < 320 or height < 180:
            continue
        if choice == AUTO and app.casefold() != DEFAULT.casefold():
            continue
        if choice and choice.get("mode") == "window" and wid != choice.get("handle"):
            continue
        try:
            props = xinfo("xprop", "-id", handle, "_NET_WM_PID", "_NET_WM_STATE", "_NET_WM_WINDOW_TYPE")
            if any(flag in props for flag in ("_NET_WM_STATE_HIDDEN", "_NET_WM_WINDOW_TYPE_DESKTOP",
                                               "_NET_WM_WINDOW_TYPE_DOCK", "_NET_WM_WINDOW_TYPE_TOOLTIP")):
                continue
            match = re.search(r"_NET_WM_PID.*?=\s*(\d+)", props)
            pid = int(match[1]) if match else 0
            if pid == os.getpid() or (title == "Relay Host" and "relay" in app.lower()):
                continue
            if "IsViewable" not in xinfo("xwininfo", "-id", handle, "-stats"):
                continue
        except (subprocess.CalledProcessError, subprocess.TimeoutExpired):
            continue  # Window closed during enumeration.
        found.append(Window(wid, pid, app, title, width, height))
    return found


def game_window():
    choice = selected()
    w = resolve(list_windows(choice), choice)
    capture, width, height = w.handle, w.width, w.height
    # Wine may present the game inside an otherwise empty parent window.
    if w.app.lower().endswith(".exe"):
        children = xinfo("xwininfo", "-id", hex(w.handle), "-children")
        windows = [(int(a)*int(b), int(xid,16), int(a), int(b)) for xid,a,b in
                   re.findall(r'^\s*(0x\w+) .*?\s+(\d+)x(\d+)[+-]', children, re.M)
                   if int(a) >= 640 and int(b) >= 360]
        if windows:
            _, capture, width, height = max(windows)
    return w.handle, capture, width, height, w.pid, w.app


def mapping(app="vodka.exe"):
    options = {}
    use_ini = "RELAY_BINDINGS" in os.environ or app.casefold() == "vodka.exe"
    for line in (BINDINGS.read_text(encoding="utf-8-sig").splitlines() if use_ini and BINDINGS.is_file() else []):
        if "=" in line and not line.startswith("#"):
            key, value = line.split("=", 1)
            options[key.strip()] = [s.strip() for s in value.split(",")]
    if options.get("Enabled") == ["0"]:
        raise RuntimeError("Enable keyboard controls in your launcher")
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
        self.keys = [self.code(k) for k in mapping(window[5])]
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
