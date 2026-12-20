"""Rank the H.264 backends available to the host's FFmpeg installation."""
from dataclasses import dataclass
from pathlib import Path
import os
import re
import subprocess


@dataclass(frozen=True)
class Encoder:
    name: str
    device: str = ""
    label: str = ""

    def options(self, width, height):
        init, upload = [], ""
        fmt = "nv12"
        if self.name == "h264_nvenc":
            opts = "-preset p3 -surfaces 4 -rc-lookahead 0 -dpb_size 1 -tune ull -zerolatency 1 -delay 0 -rc cbr"
        elif self.name == "h264_amf":
            opts = "-usage ultralowlatency -quality speed -rc cbr"
        elif self.name == "h264_qsv":
            if self.device:
                init = ["-init_hw_device","vaapi=va:"+self.device,"-init_hw_device","qsv=qs@va","-filter_hw_device","qs"]
                upload = ",hwupload=extra_hw_frames=12"
            opts = "-preset veryfast -async_depth 1 -look_ahead 0"
        elif self.name == "h264_vaapi":
            init = ["-vaapi_device",self.device]
            upload = ",hwupload"
            opts = "-async_depth 1 -rc_mode CBR"
        elif self.name == "h264_vulkan":
            init = ["-init_hw_device","vulkan=vk:"+self.device,"-filter_hw_device","vk"]
            upload = ",hwupload"
            opts = "-async_depth 1 -tune ull -rc_mode cbr"
        else:
            fmt = "yuv420p"
            opts = "-preset ultrafast -tune zerolatency"
        vf = (f"scale={width}:{height}:force_original_aspect_ratio=decrease:force_divisible_by=2:"
              f"out_color_matrix=bt709:flags=bilinear,pad={width}:{height}:(ow-iw)/2:(oh-ih)/2,"
              f"setsar=1,format={fmt}{upload}")
        return init,vf,opts.split()


def hardware():
    nodes=[]
    for path in sorted(Path("/sys/class/drm").glob("renderD*")):
        try:
            vendor=(path/"device/vendor").read_text().strip().lower()
        except OSError:
            vendor="other"
        dev="/dev/dri/"+path.name
        if os.access(dev,os.R_OK|os.W_OK):
            nodes.append((vendor,dev))
    return nodes


def ffmpeg():
    return os.environ.get("RELAY_FFMPEG","ffmpeg")


def available():
    info=subprocess.check_output([ffmpeg(),"-hide_banner","-encoders"],text=True,timeout=4,creationflags=getattr(subprocess,"CREATE_NO_WINDOW",0))
    return set(re.findall(r'^\s*V\S*\s+(\S+)',info,re.M))


def candidates(nodes, codecs, nvidia):
    # FFmpeg listing a backend says nothing about driver support or free VRAM.
    # The caller keeps a backend only if it actually returns encoded frames.
    vendors={v for v,_ in nodes}
    if nvidia and "h264_nvenc" in codecs:
        yield Encoder("h264_nvenc",label="NVIDIA NVENC")
    if "h264_amf" in codecs and ("0x1002" in vendors or not vendors):
        yield Encoder("h264_amf",label="AMD AMF")
    intel=[p for v,p in nodes if v=="0x8086"]
    if "h264_qsv" in codecs:
        for node in intel or ([""] if not nodes else []):
            yield Encoder("h264_qsv",node,"Intel Quick Sync")
    if "h264_vaapi" in codecs:
        for vendor,node in nodes:
            if vendor!="0x10de":
                brand={"0x1002":"AMD ","0x8086":"Intel "}.get(vendor,"")
                yield Encoder("h264_vaapi",node,brand+"VAAPI")
    if "h264_vulkan" in codecs:
        for i in range(max(1,len(nodes))):
            yield Encoder("h264_vulkan",str(i),"Vulkan Video")
    yield Encoder("libx264",label="CPU · x264")


def detect():
    if os.name=="nt":
        codecs=available()
        return False,list(candidates([],codecs,True))
    nodes=hardware()
    nvidia=Path("/dev/nvidiactl").exists() or any(v=="0x10de" for v,_ in nodes)
    return nvidia,list(candidates(nodes,available(),nvidia))
