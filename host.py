#!/usr/bin/env python3
"""Relay LAN host for a single game window and its audio streams."""
import asyncio as aio
import hashlib
import ipaddress
import json
import os
from pathlib import Path
import secrets
import socket
import ssl
import struct
import subprocess
import sys
import time

from wireless import Wireless
from sources import CONFIG, selected, PAUSE
from encoders import detect,ffmpeg
WINDOWS=os.name=="nt"
if WINDOWS:
    from windows_input import Keyboard, game_window
else:
    from controls import Keyboard, game_window

PORT = 47964
QUALITY = [(960, 540, 30, 4000), (1280, 720, 30, 8000), (1920, 1080, 30, 14500), (1280, 720, 60, 9500),
           (1920, 1080, 60, 18000)]
busy = aio.Lock()


def lan_ip():
    if WINDOWS:
        addresses=socket.gethostbyname_ex(socket.gethostname())[2]
        try:
            # Route lookup only, without sending any packets.
            with socket.socket(socket.AF_INET,socket.SOCK_DGRAM) as route:
                route.connect(("192.0.2.1",80))
                addresses.insert(0,route.getsockname()[0])
        except OSError:
            pass
    else:
        addresses=subprocess.check_output(["hostname","-I"], text=True).split()
    for ip in addresses:
        addr = ipaddress.ip_address(ip)
        if addr.version == 4 and addr.is_private and not addr.is_loopback:
            return ip
    return "127.0.0.1"


def setup():
    os.umask(0o077)
    CONFIG.mkdir(parents=True, exist_ok=True, mode=0o700)
    cert, key = CONFIG/"host.pem", CONFIG/"host.key"
    if not cert.exists() or not key.exists():
        from datetime import datetime,timedelta,timezone
        from cryptography import x509
        from cryptography.hazmat.primitives import hashes,serialization
        from cryptography.hazmat.primitives.asymmetric import ec
        private=ec.generate_private_key(ec.SECP256R1())
        subject=x509.Name([x509.NameAttribute(x509.NameOID.COMMON_NAME,"Relay")])
        now=datetime.now(timezone.utc)
        identity=(x509.CertificateBuilder().subject_name(subject).issuer_name(subject)
                  .public_key(private.public_key()).serial_number(x509.random_serial_number())
                  .not_valid_before(now-timedelta(days=1)).not_valid_after(now+timedelta(days=3650))
                  .add_extension(x509.SubjectAlternativeName([x509.DNSName("Relay")]),critical=False)
                  .sign(private,hashes.SHA256()))
        key.write_bytes(private.private_bytes(serialization.Encoding.PEM,serialization.PrivateFormat.PKCS8,
                                             serialization.NoEncryption()))
        cert.write_bytes(identity.public_bytes(serialization.Encoding.PEM))
    token = CONFIG/"device.key"
    if not token.exists():
        token.write_text(secrets.token_hex(32))
    return cert, key, token.read_text()


def pair():
    cert, _, _ = setup()
    pin = hashlib.sha256(ssl.PEM_cert_to_DER_cert(cert.read_text())).hexdigest()
    code = secrets.token_hex(8)
    (CONFIG/"pair").write_text(code)
    return pin[:16] + code


def authorize(credential, token):
    if secrets.compare_digest(token.encode(), credential):
        return True
    pending = CONFIG/"pair"
    try:
        if (len(credential) == 16 and time.time() - pending.stat().st_mtime < 300
                and secrets.compare_digest(pending.read_bytes(), credential)):
            pending.unlink()
            return True
    except FileNotFoundError:
        pass
    return False


async def send(out, kind, data):
    out.write(struct.pack(">cI", kind, len(data)) + data)
    await aio.wait_for(out.drain(), 1)


async def stop(proc):
    if proc.returncode is None:
        try:
            proc.terminate()
            await aio.wait_for(proc.communicate(), 1)
        except (TimeoutError, ProcessLookupError):
            if proc.returncode is None:
                proc.kill()
            await proc.communicate()


async def native_video(exe,window,mode,wireless,out):
    proc = await aio.create_subprocess_exec(str(exe),str(window[1]),*map(str,mode),
        stdin=aio.subprocess.PIPE,stdout=aio.subprocess.PIPE)
    wireless.encoder=proc
    w,h,fps,kbps=mode
    frames=0
    try:
        while line:=await aio.wait_for(proc.stdout.readline(),3):
            stamp,size=map(int,line.split())
            if size<1 or size>1000000:
                raise RuntimeError("Encoder returned an invalid video packet")
            packet=await aio.wait_for(proc.stdout.readexactly(size),1)
            pts=stamp/1e6
            age=(time.time() if pts>1e9 else time.monotonic())-pts
            wireless.send_frame(packet,age)
            frames+=1
            if frames==1:
                if wireless.metadata:
                    await send(out,b"B",b"NVIDIA NVENC")
                print(f"Native NVENC {w}x{h} at {fps}, up to {kbps} kbps")
    finally:
        wireless.encoder=None
        await stop(proc)
    if frames and await aio.to_thread(game_window)!=window:
        raise RuntimeError("Game window changed")


def capture_source(window,fps,modern):
    if WINDOWS:
        if modern:
            source=f"gfxcapture=hwnd={window[1]}:capture_cursor=0:capture_border=0:max_framerate={fps},hwdownload,format=bgra"
            return ["-f","lavfi","-i",source]
        return ["-f","gdigrab","-draw_mouse","0","-framerate",str(fps),"-i",f"hwnd={window[1]}"]
    return ["-f","x11grab","-draw_mouse","0","-framerate",str(fps),
            "-window_id",str(window[1]),"-i",os.environ["DISPLAY"]]


async def video(out, window, quality, wireless):
    exe = Path(__file__).resolve().parent/"build/capture"
    nvidia,backends=await aio.to_thread(detect)
    if nvidia and wireless and wireless.modern and window[2]*9==window[3]*16 and os.access(exe,os.X_OK):
        try:
            await native_video(exe,window,QUALITY[quality],wireless,out)
        except (OSError,TimeoutError,aio.IncompleteReadError) as err:
            print("Direct encoder unavailable:",err)
        print("Using command-line encoder")
    w,h,fps,kbps = QUALITY[quality]
    for backend,modern in ((b,m) for b in backends for m in ([True,False] if WINDOWS else [False])):
        encoder=backend.name
        init,filters,opts=backend.options(w,h)
        print("Opening",backend.label,backend.device)
        # framecrc gives the exact access unit size before the corresponding H.264
        # packet. No need to buffer the next frame to detect a NAL boundary.
        cmd = [ffmpeg(),"-nostdin","-loglevel","error","-copyts",*init,"-filter_threads","4","-thread_queue_size","1","-probesize","32","-analyzeduration","0",*capture_source(window,fps,modern),
               "-map","0:v","-fps_mode","passthrough","-enc_time_base",f"1:{fps}","-vf",filters,
               "-colorspace","bt709","-color_trc","bt709","-color_primaries","bt709",
               "-c:v",encoder,*opts,"-profile:v","high","-refs","1","-bf","0","-g",str(max(8,fps//4) if wireless else fps),"-b:v",f"{kbps}k",
               "-maxrate",f"{kbps}k","-bufsize",f"{kbps*3//fps}k",
               "-f","tee","[f=framecrc:flush_packets=1]pipe:2|[f=h264:flush_packets=1]pipe:1"]
        proc = await aio.create_subprocess_exec(*cmd, stdout=aio.subprocess.PIPE, stderr=aio.subprocess.PIPE,
                                                creationflags=getattr(subprocess,"CREATE_NO_WINDOW",0))
        frames = 0
        tb = 1e-6
        try:
            while line := await aio.wait_for(proc.stderr.readline(), 3):
                if line.startswith(b"#tb 0:"):
                    num,den = line.split(b":")[1].split(b"/")
                    tb = int(num)/int(den)
                if line.startswith(b"#"):
                    continue
                if not line.startswith(b"0,"):
                    print(line.decode(errors="replace").rstrip())
                    continue
                size = int(line.split(b",")[4])
                packet = await aio.wait_for(proc.stdout.readexactly(size), 2)
                if wireless:
                    pts = int(line.split(b",")[2])*tb
                    age = time.time()-pts if pts > 1e9 else time.monotonic()-pts
                    wireless.send_frame(packet,age)
                else:
                    await send(out, b'V', packet)
                frames += 1
                if frames == 1:
                    if wireless and wireless.metadata:
                        await send(out,b"B",backend.label.encode())
                    print(f"Streaming {w}x{h} at {fps} with {encoder}")
        except (TimeoutError,aio.IncompleteReadError) as err:
            print(backend.label,"stalled",err)
        finally:
            await stop(proc)
        if await aio.to_thread(game_window)!=window:
            break
    raise RuntimeError("Game capture ended")


def output_ports(window):
    """Prefer the selected PID, then a unique application match for Wine."""
    pid, app = window[4], window[5].casefold()
    graph = json.loads(subprocess.check_output(["pw-dump"], timeout=3))
    nodes, names, ports = set(), set(), []
    for obj in graph:
        props = obj.get("info", {}).get("props", {})
        if props.get("media.class") == "Stream/Output/Audio":
            if pid and str(props.get("application.process.id")) == str(pid):
                nodes.add(obj["id"])
            elif any(str(props.get(k, "")).casefold() == app for k in
                     ("application.process.binary", "application.name", "node.name")):
                names.add(obj["id"])
        if props.get("port.direction") == "out" and props.get("audio.channel") in ("FL", "FR"):
            ports.append((props.get("node.id"), str(obj["id"]), props["audio.channel"]))
    if not nodes and len(names) == 1 and (not pid or app.endswith(".exe")):
        nodes = names
    return [(port, channel) for node,port,channel in ports if node in nodes]


async def audio(out, status, window):
    name = "Relay-" + secrets.token_hex(4)
    proc = None
    try:
        if WINDOWS:
            helper=Path(__file__).resolve().parent/"relay-audio.exe"
            proc=await aio.create_subprocess_exec(str(helper),str(window[4]),stdout=aio.subprocess.PIPE,
                                                  creationflags=subprocess.CREATE_NO_WINDOW)
        else:
            # Target 0 explicitly disables autoconnection to the default microphone.
            proc = await aio.create_subprocess_exec(
                "pw-record","-a","--target","0","--latency","480","--rate","48000","--format","s16",
                "--channels","2","-P",f'{{ node.name = "{name}" }}',"-",stdout=aio.subprocess.PIPE)
            await aio.sleep(.25)
            linked = set()
            for port,ch in await aio.to_thread(output_ports, window):
                if not await aio.to_thread(subprocess.call, ["pw-link","-P",port,name+":input_"+ch]):
                    linked.add(ch)
            if len(linked) != 2:
                raise RuntimeError("No stereo game stream")
        while True:
            pcm = await aio.wait_for(proc.stdout.readexactly(1920), 3)
            status["audio"] = True
            await send(out, b'A', pcm)
    except (OSError, RuntimeError, TimeoutError, aio.IncompleteReadError, ValueError, subprocess.SubprocessError) as err:
        print("Game audio unavailable:", err)
    finally:
        status["audio"] = False
        if proc:
            await stop(proc)
    await aio.Future()


async def inputs(reader, out, keyboard, status, wireless):
    mask, last, report = 0, time.monotonic(), 0
    previous = None
    while True:
        dx = dy = 0
        try:
            packet = await aio.wait_for(reader.readexactly(12), .008)
            if packet[0]==0x41 and wireless:
                wireless.refresh()
                continue
            if packet[0]==0x40 and wireless:
                _,number,decode,rate = struct.unpack(">IIHH",packet)
                wireless.feedback(number,decode,rate)
                if wireless.modern and number in wireless.sent:
                    _,age=wireless.sent[number]
                    await send(out,b"T",struct.pack(">HB",max(0,min(65535,round(age*1000))),wireless.target))
                continue
            mask, dx, dy = struct.unpack(">Qhh", packet)
            if mask >> 63:
                await send(out, b"P", b"")
            last = time.monotonic()
        except TimeoutError:
            pass
        now = time.monotonic()
        if now-last > 2:
            raise TimeoutError("Input heartbeat stopped")
        active = keyboard.update(mask, dx, dy, force=now-last > .35)
        flags = int(active) | (int(status["audio"]) << 1)
        if flags != previous or now-report > 1:
            await send(out, b'S', bytes([flags]))
            previous, report = flags, now


async def watch_source(choice, window):
    # Both GUIs write the preference atomically. The phone reconnects using its
    # existing pairing, with fresh video, audio and key state for the new window.
    while True:
        for _ in range(5):
            await aio.sleep(.2)
            if selected() != choice:
                return
        if await aio.to_thread(game_window) != window:
            return


async def client(reader, out, token):
    try:
        line = await aio.wait_for(reader.readline(), 4)
        fields = line.strip().split()
        if len(fields)==2 and fields[0] in (b"STATUS", b"STATUS2") and secrets.compare_digest(fields[1],token.encode()):
            state, source = "Ready", ""
            try:
                target = await aio.to_thread(game_window)
                source = target[5].replace("|", " ")[:48]
            except (OSError,RuntimeError,subprocess.SubprocessError):
                state = "Paused" if selected() == PAUSE else "Waiting for game"
            if busy.locked():
                state="In use"
            summary = socket.gethostname()[:63] + "|" + state
            if fields[0] == b"STATUS2":
                summary += "|" + source
            await send(out,b"H",summary.encode())
            return
        if (len(fields) != 3 or fields[0] not in (b"RELAY1", b"RELAY2", b"RELAY3", b"RELAY4") or fields[2] not in (b'0',b'1',b'2',b'3',b'4')
                or not authorize(fields[1], token)):
            await send(out, b'E', b"Pairing expired. Get a new code on the PC.")
            return
        await send(out, b'K', token.encode())
        async with aio.timeout(3):
            await busy.acquire()
        try:
            try:
                choice = selected()
                window = await aio.to_thread(game_window)
                keyboard = Keyboard(window)
            except (OSError, RuntimeError, subprocess.SubprocessError) as err:
                await send(out, b'W', str(err).encode())
                return
            wireless = None
            if fields[0] in (b"RELAY3",b"RELAY4"):
                await send(out,b"H",socket.gethostname().encode())
            if fields[0] in (b"RELAY2",b"RELAY3",b"RELAY4") and out.get_extra_info("peername")[0] != "127.0.0.1":
                candidate = Wireless(fields[0]!=b"RELAY2")
                candidate.metadata=fields[0]==b"RELAY4"
                try:
                    await candidate.negotiate(out, send)
                    wireless = candidate
                    print("Wi-Fi video using encrypted datagrams")
                except (TimeoutError, OSError):
                    candidate.close()
                    print("UDP unavailable, using TLS video")
            status = {"audio":False}
            print("Connected", out.get_extra_info("peername")[0])
            tcp = out.get_extra_info("socket")
            tcp.setsockopt(socket.SOL_SOCKET,socket.SO_SNDBUF,65536)
            tcp.setsockopt(socket.IPPROTO_TCP,socket.TCP_NODELAY,1)
            tasks = [aio.create_task(task) for task in (video(out,window,int(fields[2]),wireless),audio(out,status,window),
                                                       inputs(reader,out,keyboard,status,wireless),
                                                       watch_source(choice,window))]
            try:
                done,_ = await aio.wait(tasks, return_when=aio.FIRST_COMPLETED)
                for task in done:
                    task.result()
            finally:
                for task in tasks:
                    task.cancel()
                keyboard.close()
                if wireless:
                    wireless.close()
                await aio.gather(*tasks,return_exceptions=True)
                print("Session ended")
        finally:
            busy.release()
    except (ValueError, OSError, aio.IncompleteReadError, RuntimeError, subprocess.SubprocessError) as err:
        print(type(err).__name__, str(err)[:180])
    finally:
        out.close()


async def main(on_ready=None):
    cert,key,token = setup()
    tls = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    tls.load_cert_chain(cert,key)
    ip = lan_ip()
    server = await aio.start_server(lambda r,w: client(r,w,token), list({"127.0.0.1",ip}), PORT,
                                    ssl=tls,ssl_handshake_timeout=4,limit=512)
    print(f"Relay listening on {ip} and USB, TCP {PORT}")
    if on_ready:on_ready(ip)
    async with server:
        await server.serve_forever()


if __name__ == "__main__":
    if sys.argv[1:] == ["pair"]:
        print(pair())
    elif sys.argv[1:] == ["ip"]:
        print(lan_ip())
    else:
        aio.run(main())
