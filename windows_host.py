"""Windows desktop pairing and first-run setup for Relay Host."""
import asyncio
import hashlib
import os
from pathlib import Path
import queue
import shutil
import socket
import sys
import tempfile
import threading
import time
import tkinter as tk
import traceback
import urllib.request
import zipfile

import qrcode
import host

ROOT = Path(sys.executable if getattr(sys, "frozen", False) else __file__).resolve().parent
FFMPEG = host.CONFIG / "ffmpeg.exe"
URL = "https://www.gyan.dev/ffmpeg/builds/packages/ffmpeg-9.1-essentials_build.zip"
DIGEST = "b9bbbb3acece000cbeec994f856649354e52c773807841e78908374b24d658fd"
BG, PANEL, TEXT, MUTED, BLUE = "#0a0a0c", "#172542", "#f5f5f7", "#b8c7e4", "#2563eb"


def find_ffmpeg():
    for path in (os.getenv("RELAY_FFMPEG"), ROOT / "ffmpeg.exe", FFMPEG, shutil.which("ffmpeg.exe")):
        if path and Path(path).is_file():
            return str(Path(path).resolve())


def download_ffmpeg():
    # Download a standalone program only on request. Verify before extracting it.
    with tempfile.TemporaryDirectory(dir=host.CONFIG) as tmp:
        archive = Path(tmp) / "ffmpeg.zip"
        with urllib.request.urlopen(URL, timeout=40) as source, archive.open("wb") as target:
            shutil.copyfileobj(source, target)
        with archive.open("rb") as f:
            if hashlib.file_digest(f, "sha256").hexdigest() != DIGEST:
                raise ValueError("FFmpeg download failed verification")
        binary = Path(tmp) / "ffmpeg.exe"
        with zipfile.ZipFile(archive) as z, z.open("ffmpeg-9.1-essentials_build/bin/ffmpeg.exe") as src:
            with binary.open("wb") as out:
                shutil.copyfileobj(src, out)
        os.replace(binary, FFMPEG)


class Window:
    def __init__(self):
        self.root = tk.Tk()
        self.root.title("Relay Host")
        self.root.resizable(False, False)
        self.root.configure(bg=BG, padx=28, pady=24)
        self.root.protocol("WM_DELETE_WINDOW", self.close)
        self.messages = queue.Queue()
        self.loop = self.task = self.code = self.ip = None
        self.worker = None
        self.closed = False
        self.text(self.root, "Relay Host", 22, bold=True)
        self.status = self.text(self.root, "Starting…", 11, MUTED)
        card = tk.Frame(self.root, bg=PANEL, padx=22, pady=22)
        card.pack(fill="x", pady=(20, 16))
        self.qr = tk.Label(card, bg=PANEL, bd=0)
        self.qr.pack(side="left", padx=(0, 22))
        guide = tk.Frame(card, bg=PANEL)
        guide.pack(side="left")
        self.text(guide, "Pair a phone", 16, bold=True)
        for line in ("1. Join the same network on both devices.",
                     "2. Open Relay on Android and tap Scan QR code.",
                     "3. Scan the square, then focus your game on the PC."):
            self.text(guide, line, 11)
        self.timer = self.text(guide, "", 11, MUTED)
        self.manual = self.text(self.root, "", 11)
        actions = tk.Frame(self.root, bg=BG)
        actions.pack(fill="x", pady=(12, 10))
        self.primary = self.button(actions, "New code", self.refresh, BLUE)
        self.secondary = self.button(actions, "Enter a code instead", self.toggle)
        self.button(actions, "Stop host", self.close)
        self.text(self.root, "Keep this window open while you play. Closing it stops Relay.", 10, MUTED)
        self.start()
        self.tick()

    def text(self, parent, value, size, color=TEXT, bold=False):
        widget = tk.Label(parent, bg=parent.cget("bg"), fg=color, text=value, justify="left",
                          font=("Segoe UI", size, "bold" if bold else "normal"), anchor="w", bd=0)
        widget.pack(fill="x", pady=4)
        return widget

    def button(self, parent, title, callback, color="#24262c"):
        widget = tk.Button(parent, text=title, command=callback, font=("Segoe UI", 11, "bold"),
                           bg=color, fg=TEXT, activebackground="#374768", activeforeground=TEXT,
                           cursor="hand2", relief="flat", bd=0, padx=18, pady=10)
        widget.pack(side="left", expand=True, fill="x", padx=(0, 8))
        return widget

    def start(self):
        self.primary.config(state="disabled")
        self.secondary.config(state="disabled")
        binary = find_ffmpeg()
        if not binary:
            self.status.config(text="Video requires FFmpeg. Download the verified Windows build from gyan.dev (114 MB).")
            self.primary.config(text="Get FFmpeg", command=self.download, state="normal")
            self.secondary.config(text="Check again", command=self.start, state="normal")
            return
        os.environ["RELAY_FFMPEG"] = binary
        self.worker = threading.Thread(target=self.run_server, daemon=True)
        self.worker.start()

    def download(self):
        self.primary.config(state="disabled")
        self.secondary.config(state="disabled")
        self.status.config(text="Downloading and verifying FFmpeg…")
        def work():
            try:
                download_ffmpeg()
                self.messages.put(("downloaded", None))
            except Exception:
                traceback.print_exc()
                self.messages.put(("failed", None))
        threading.Thread(target=work, daemon=True).start()

    def run_server(self):
        async def serve():
            self.loop, self.task = asyncio.get_running_loop(), asyncio.current_task()
            if not self.closed:
                await host.main(lambda ip: self.messages.put(("ready", ip)))
        try:
            asyncio.run(serve())
        except asyncio.CancelledError:
            pass
        except Exception:
            traceback.print_exc()
            self.messages.put(("error", None))

    def refresh(self):
        self.code = host.pair()
        self.end = time.monotonic() + 300
        data = qrcode.QRCode(border=4, error_correction=qrcode.constants.ERROR_CORRECT_M)
        data.add_data(f"RELAY1|{self.ip}|{self.code}")
        matrix = data.get_matrix()
        size = len(matrix)
        image = tk.PhotoImage(width=size, height=size)
        image.put(" ".join("{" + " ".join("#000000" if v else "#ffffff" for v in row) + "}"
                           for row in matrix))
        scale = max(4, round(self.root.winfo_fpixels("2.5i") / size))
        self.image = image.zoom(scale, scale)
        self.qr.config(image=self.image)
        self.manual.config(text="")
        self.secondary.config(text="Enter a code instead", command=self.toggle, state="normal")
        self.timer.config(text="One use   ·   5:00 remaining")

    def toggle(self):
        if self.code:
            show = not self.manual.cget("text")
            key = " ".join(self.code[i:i+4] for i in range(0, 32, 4))
            self.manual.config(text=f"{self.ip}     ·     {key}" if show else "")
            self.secondary.config(text="Hide code" if show else "Enter a code instead")

    def clear(self, note):
        if self.code:
            pending = host.CONFIG / "pair"
            try:
                if pending.read_text() == self.code[16:]:
                    pending.unlink()
            except FileNotFoundError:
                pass
        self.code = None
        self.qr.config(image="")
        self.manual.config(text="")
        self.secondary.config(state="disabled")
        self.timer.config(text=note)

    def tick(self):
        try:
            kind, value = self.messages.get_nowait()
        except queue.Empty:
            kind = None
        if kind == "ready":
            self.ip = value
            self.status.config(text=f"{socket.gethostname()}   ·   {self.ip}   ·   Host running")
            if value == "127.0.0.1":
                self.status.config(text="Connect this PC to your local network, then restart Relay Host.")
            else:
                self.primary.config(text="New code", command=self.refresh, state="normal")
                self.refresh()
        elif kind == "error":
            self.status.config(text="Unable to start. Close any other Relay Host window and check the log in %LOCALAPPDATA%\\Relay.")
        elif kind == "downloaded":
            self.start()
        elif kind == "failed":
            self.status.config(text="Download failed. Put ffmpeg.exe next to Relay Host.exe and choose Check again.")
            self.primary.config(state="normal")
            self.secondary.config(state="normal")
        if self.code:
            left = int(self.end - time.monotonic())
            if left <= 0:
                self.clear("Expired. Choose New code.")
            elif not (host.CONFIG / "pair").exists():
                self.clear("Phone paired. Start the game on your PC.")
            else:
                self.timer.config(text=f"One use   ·   {left//60}:{left%60:02d} remaining")
        self.root.after(250, self.tick)

    def close(self):
        self.closed = True
        self.clear("")
        if self.task and not self.task.done():
            self.loop.call_soon_threadsafe(self.task.cancel)
        if self.worker:
            self.worker.join(3)
        self.root.destroy()


if __name__ == "__main__":
    host.CONFIG.mkdir(parents=True, exist_ok=True)
    if sys.stdout is None:
        sys.stdout = sys.stderr = (host.CONFIG / "host.log").open("w", buffering=1, encoding="utf-8")
    Window().root.mainloop()
