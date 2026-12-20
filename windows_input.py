"""Windows game selection and foreground-only scan-code input."""
import ctypes as C
from ctypes import wintypes as W
import os
from controls import Keyboard as BaseKeyboard, mapping

from sources import Window, resolve, selected

user = C.WinDLL("user32", use_last_error=True)
kernel = C.WinDLL("kernel32",use_last_error=True)
user.GetForegroundWindow.restype=W.HWND
kernel.OpenProcess.restype=W.HANDLE
kernel.QueryFullProcessImageNameW.argtypes=[W.HANDLE,W.DWORD,W.LPWSTR,C.POINTER(W.DWORD)]
user.SetProcessDPIAware()
ENUM=C.WINFUNCTYPE(W.BOOL,W.HWND,W.LPARAM)


def list_windows(choice=None):
    windows=[]
    @ENUM
    def visit(hwnd, unused):
        handle=W.HWND(hwnd)
        if not user.IsWindowVisible(handle) or user.IsIconic(handle):
            return True
        if choice and choice.get("mode") == "window" and hwnd != choice.get("handle"):
            return True
        title = C.create_unicode_buffer(512)
        if not user.GetWindowTextW(handle, title, len(title)):
            return True
        kind = C.create_unicode_buffer(128)
        user.GetClassNameW(handle, kind, len(kind))
        if kind.value in ("Progman", "WorkerW", "Shell_TrayWnd", "Shell_SecondaryTrayWnd"):
            return True
        cloaked = W.DWORD()
        C.windll.dwmapi.DwmGetWindowAttribute(handle, 14, C.byref(cloaked), C.sizeof(cloaked))
        if cloaked.value:
            return True
        rect=W.RECT()
        user.GetClientRect(handle,C.byref(rect))
        if rect.right<320 or rect.bottom<180:
            return True
        pid=W.DWORD()
        user.GetWindowThreadProcessId(handle,C.byref(pid))
        if pid.value == os.getpid():
            return True
        process=kernel.OpenProcess(0x1000,False,pid)
        if not process:
            return True
        try:
            size=W.DWORD(32768)
            path=C.create_unicode_buffer(size.value)
            if not kernel.QueryFullProcessImageNameW(process,0,path,C.byref(size)):
                return True
            exe=os.path.basename(path.value).lower()
            windows.append(Window(hwnd, pid.value, exe, title.value, rect.right, rect.bottom))
        finally:
            kernel.CloseHandle(W.HANDLE(process))
        return True
    user.EnumWindows(visit,0)
    return windows


def game_window():
    choice = selected()
    w = resolve(list_windows(choice), choice)
    return w.handle, w.handle, w.width, w.height, w.pid, w.app


class Mouse(C.Structure):
    _fields_=[("x",W.LONG),("y",W.LONG),("data",W.DWORD),("flags",W.DWORD),
              ("time",W.DWORD),("extra",C.c_size_t)]


class Key(C.Structure):
    _fields_=[("vk",W.WORD),("scan",W.WORD),("flags",W.DWORD),
              ("time",W.DWORD),("extra",C.c_size_t)]


class Event(C.Union):
    _fields_=[("mouse",Mouse),("key",Key)]


class Input(C.Structure):
    _fields_=[("type",W.DWORD),("value",Event)]


def send(kind,event):
    data=Input(kind,event)
    user.SendInput(1,C.byref(data),C.sizeof(data))


class Keyboard(BaseKeyboard):
    def __init__(self,window):
        self.window=window
        self.keys=[self.code(key) for key in mapping(window[5])]
        self.held={}
        self.alt=self.code("Alt")
        self.motion=set(self.keys[:8])
        self.allow=False

    def focused(self):
        return user.GetForegroundWindow()==self.window[0]

    def code(self,key):
        aliases={"Mouse1":-1,"Mouse2":-2,"Mouse3":-3,"Mouse4":-4,"Mouse5":-5,
                 "WheelUp":-6,"WheelDown":-7,"Esc":27,"Backspace":8,"Enter":13,
                 "Tab":9,"Space":32,"Ctrl":17,"Shift":16,"Alt":18,"CapsLock":20,
                 "Left":37,"Up":38,"Right":39,"Down":40,"Delete":46,
                 "bracketleft":219,"bracketright":221}
        if key in aliases:return aliases[key]
        if len(key)==1 and key.isascii() and key.isalnum():return ord(key.upper())
        if key.startswith("F") and key[1:].isdigit() and 1<=int(key[1:])<=12:
            return 111+int(key[1:])
        return 0

    def emit(self,key,down):
        if key>0:
            flags=8 | (0 if down else 2) | int(key in (37,38,39,40,46))
            scan=user.MapVirtualKeyW(key,0)
            if scan:send(1,Event(key=Key(0,scan,flags,0,0)))
        elif key in (-6,-7):
            if down:send(0,Event(mouse=Mouse(0,0,120 if key==-6 else -120,0x800,0,0)))
        else:
            flag={-1:2,-2:8,-3:32,-4:128,-5:128}[key]
            send(0,Event(mouse=Mouse(0,0,{-4:1,-5:2}.get(key,0),flag if down else flag*2,0,0)))

    def motion_event(self,dx,dy):
        send(0,Event(mouse=Mouse(max(-300,min(300,dx)),max(-300,min(300,dy)),0,1,0,0)))

    def close(self):
        self.update(0,force=True)
