"""Local window picker shared by both desktop hosts and the streaming service."""
import json
import os
from pathlib import Path
from typing import NamedTuple

CONFIG = (Path(os.environ["LOCALAPPDATA"]) / "Relay" if os.name == "nt"
          else Path.home() / ".config" / "relay-play")
PREFERENCE = CONFIG / "source.json"
DEFAULT = os.getenv("RELAY_GAME_EXE") or "vodka.exe"
AUTO = {"mode": "auto"}
PAUSE = {"mode": "pause"}


class Window(NamedTuple):
    handle: int
    pid: int
    app: str
    title: str
    width: int
    height: int

    @property
    def choice(self):
        # Titles often include a live FPS counter. They are for display only.
        return {"mode": "window", "handle": self.handle, "pid": self.pid, "app": self.app}

    @property
    def label(self):
        name = " ".join(self.title.split())
        if len(name) > 45:
            name = name[:44] + "…"
        return f"{name}   ·   {self.app}" if name and name != self.app else self.app


def selected():
    try:
        value = json.loads(PREFERENCE.read_text(encoding="utf-8"))
        return value if isinstance(value, dict) else PAUSE
    except FileNotFoundError:
        return AUTO
    except (OSError, ValueError):
        return PAUSE


def choose(value):
    CONFIG.mkdir(mode=0o700, parents=True, exist_ok=True)
    tmp = CONFIG / f".source-{os.getpid()}.tmp"
    tmp.write_text(json.dumps(value), encoding="utf-8")
    os.replace(tmp, PREFERENCE)


def resolve(windows, choice):
    if choice == AUTO:
        matches = [w for w in windows if w.app.casefold() == DEFAULT.casefold()]
        if DEFAULT.casefold() == "vodka.exe" and os.name != "nt":
            matches = [w for w in matches if "| VODKA" in w.title.upper()]
        if matches:
            return max(matches, key=lambda w: w.width * w.height)
    elif choice == PAUSE:
        raise RuntimeError("Sharing paused. Choose a window in Relay Host.")
    else:
        for w in windows:
            if w.choice == choice:
                return w
    raise RuntimeError("Open your game and choose its window in Relay Host.")


def picker(windows):
    choice = selected()
    rows = [(f"Automatic   ·   {DEFAULT}", AUTO), ("Pause sharing", PAUSE)]
    labels = [w.label for w in windows]
    for w in sorted(windows, key=lambda w: w.label.casefold()):
        label = w.label
        if labels.count(label) > 1:
            label += f"   ·   #{w.handle:x}"
        rows.append((label, w.choice))
    for index, (_, value) in enumerate(rows):
        if value == choice:
            break
    else:
        index = len(rows)
        rows.append((f"Unavailable   ·   {str(choice.get('app', 'Previous window'))[:40]}", choice))
    try:
        active = resolve(windows, choice)
        note = f"{active.width} × {active.height}   ·   Focus this window to enable controls."
    except RuntimeError:
        note = ("Sharing paused" if choice == PAUSE else
                "Start your game, then refresh and select its window.")
    return rows, index, note
