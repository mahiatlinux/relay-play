#!/usr/bin/python3
"""Desktop pairing window. Only the local PC can open a pairing window."""
import gi
import os
from pathlib import Path
import socket
import subprocess
import sys
import time

gi.require_version("Gtk","4.0")
from gi.repository import Gtk,GLib,Gdk
from host import pair,lan_ip,CONFIG
from controls import list_windows
from sources import AUTO, choose, picker, selected
ROOT=Path(__file__).resolve().parent
sys.path.insert(0,str(ROOT/"lib"))
import qrcode


def label(value,style):
    widget=Gtk.Label(label=value,xalign=0)
    widget.set_wrap(True)
    widget.add_css_class(style)
    return widget


def command(action):
    return subprocess.run([ROOT/"relay",action],cwd=ROOT,stdout=subprocess.PIPE,
                          stderr=subprocess.STDOUT,text=True,timeout=10)


class Host(Gtk.Application):
    def __init__(self):
        super().__init__(application_id="io.masher.RelayHost")
        self.window=None
        self.code=None

    def do_activate(self):
        if self.window:
            self.reload_sources()
            if not self.code:self.refresh()
            self.window.present()
            return
        css=Gtk.CssProvider()
        css.load_from_data(b"""
        window { background:#0a0a0c; color:#f5f5f7; }
        dropdown button { background:#1f2025; border-radius:14px; padding:10px 16px; }
        dropdown popover contents, dropdown listview { background:#1f2025; color:#f5f5f7; }
        dropdown row { padding:9px; }
        dropdown row:selected { background:#2557ab; }
        .title { font-weight:800; font-size:26px; }
        .sub { color:#a9b7d6; font-size:14px; }
        .sheet { background:#172542; border-radius:24px; padding:22px; }
        .h2 { font-weight:700; font-size:20px; }
        .body { font-size:15px; }
        button { border:0; border-radius:50px; padding:12px 20px; box-shadow:none;
                 font-weight:700; color:white; background:#1f2025; }
        button:hover {background:#353642;}
        button.primary { background:#3b82f6; }
        button.primary:hover { background:#558ff9; }
        """)
        Gtk.StyleContext.add_provider_for_display(Gdk.Display.get_default(),css,800)
        self.window=Gtk.ApplicationWindow(application=self,title="Relay Host",resizable=False)
        main=Gtk.Box(orientation=Gtk.Orientation.VERTICAL,spacing=18)
        for side in ("start","end","top","bottom"):
            getattr(main,"set_margin_"+side)(26)
        self.window.set_child(main)
        main.append(label("Relay Host","title"))
        self.info=label("","sub")
        main.append(self.info)
        source=Gtk.Box(orientation=Gtk.Orientation.VERTICAL,spacing=8)
        source.append(label("Stream window","body"))
        line=Gtk.Box(spacing=12)
        self.choice=Gtk.DropDown(hexpand=True)
        self.choice.connect("notify::selected",self.choose_source)
        line.append(self.choice)
        refresh=Gtk.Button(label="Refresh")
        refresh.connect("clicked",self.reload_sources)
        line.append(refresh)
        source.append(line)
        self.source_note=label("","sub")
        source.append(self.source_note)
        main.append(source)
        self.play_button=None
        self.rows=[]
        self.loading=False
        row=Gtk.Box(spacing=22)
        row.add_css_class("sheet")
        main.append(row)
        self.qr=Gtk.Picture()
        self.qr.set_size_request(248,248)
        self.qr.set_valign(Gtk.Align.CENTER)
        row.append(self.qr)
        column=Gtk.Box(orientation=Gtk.Orientation.VERTICAL,spacing=14,valign=Gtk.Align.CENTER)
        column.set_size_request(294,-1)
        row.append(column)
        column.append(label("Pair a phone","h2"))
        for text in ("1. Use the same network as this PC.","2. Open Relay on Android and tap Scan QR code.","3. Scan this square, then focus the selected window."):
            widget=label(text,"body");widget.set_max_width_chars(31);column.append(widget)
        self.countdown=label("","sub")
        column.append(self.countdown)
        self.manual=Gtk.Expander(label="Enter a code instead")
        self.manual.set_child(label("","body"))
        main.append(self.manual)
        buttons=Gtk.Box(spacing=10)
        main.append(buttons)
        for title,callback in (("New code",self.refresh),("Stop host",self.stop),("Start game",self.play)):
            if title=="Start game" and not os.access(ROOT.parent/"play.sh",os.X_OK):continue
            button=Gtk.Button(label=title,hexpand=True)
            if title=="Start game":self.play_button=button
            if title=="New code":button.add_css_class("primary")
            button.connect("clicked",callback);buttons.append(button)
        main.append(label("Closing this window keeps Relay running. Use Stop host to end streaming.","sub"))
        self.window.connect("close-request",self.close)
        self.matrix=[]
        self.reload_sources()
        self.refresh()
        GLib.timeout_add_seconds(1,self.tick)
        self.window.present()

    def reload_sources(self,*_):
        self.loading=True
        try:
            self.rows,index,note=picker(list_windows())
            self.choice.set_model(Gtk.StringList.new([title for title,_ in self.rows]))
            self.choice.set_selected(index)
            self.source_note.set_label(note+"   ·   X11 / XWayland")
            if self.play_button:self.play_button.set_visible(self.rows[index][1]==AUTO)
        except (OSError,subprocess.SubprocessError):
            self.source_note.set_label("Window list unavailable. Check your X11 display and x11-utils.")
        finally:
            self.loading=False

    def choose_source(self,widget,*_):
        if self.loading or widget.get_selected()>=len(self.rows):return
        try:
            value=self.rows[widget.get_selected()][1]
            if value==selected():return
            choose(value)
        except OSError:
            self.source_note.set_label("Could not save the stream window.")
            return
        self.reload_sources()

    def refresh(self,*_):
        result=command("start")
        if result.returncode:
            self.info.set_label("Could not start Relay. "+result.stdout[:150]);return
        ip=lan_ip()
        self.info.set_label(socket.gethostname()+"   ·   "+ip+"   ·   Host running" if ip!="127.0.0.1" else "Connect this computer to your local network.")
        self.code=pair()
        self.end=time.monotonic()+300
        qr=qrcode.QRCode(box_size=1,border=4,error_correction=qrcode.constants.ERROR_CORRECT_M)
        qr.add_data("RELAY1|"+ip+"|"+self.code)
        self.matrix=qr.get_matrix()
        self.manual.get_child().set_label("PC address   "+ip+"        Code   "+" ".join(self.code[i:i+4] for i in range(0,32,4)))
        self.manual.get_child().set_selectable(True)
        size=len(self.matrix)
        unit=248//size
        pixels=bytearray(b"\xff"*(248*248*3))
        offset=(248-unit*size)//2
        for y,row in enumerate(self.matrix):
            for x,black in enumerate(row):
                if black:
                    for dy in range(unit):
                        start=3*((offset+y*unit+dy)*248+offset+x*unit)
                        pixels[start:start+unit*3]=bytes(unit*3)
        self.qr.set_paintable(Gdk.MemoryTexture.new(248,248,Gdk.MemoryFormat.R8G8B8,GLib.Bytes.new(bytes(pixels)),248*3))
        self.tick()

    def clear(self,note):
        if self.code:
            pending=CONFIG/"pair"
            try:
                if pending.read_text()==self.code[16:]:pending.unlink()
            except FileNotFoundError:pass
        self.code=None;self.matrix=[]
        self.qr.set_paintable(None)
        self.manual.get_child().set_label("")
        self.countdown.set_label(note)

    def tick(self):
        if self.code:
            remaining=int(self.end-time.monotonic())
            if remaining<=0:self.clear("Expired. Choose New code.")
            elif not (CONFIG/"pair").exists():self.clear("Code used. Phone paired.")
            else:self.countdown.set_label(f"One use   ·   {remaining//60}:{remaining%60:02d} remaining")
        return True

    def play(self,*_):
        subprocess.Popen([ROOT/"relay","play"],cwd=ROOT,start_new_session=True,
                         stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
        self.info.set_label("Relay running   ·   Focus the game window to enable controls.")

    def stop(self,*_):
        command("stop")
        self.clear("Select New code to start again.")
        self.info.set_label("Host stopped")

    def close(self,*_):
        self.clear("")
        return False


if __name__=="__main__":
    Host().run()
