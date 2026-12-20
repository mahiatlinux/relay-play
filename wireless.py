"""Unreliable low-latency video path negotiated over the paired TLS connection."""
import asyncio
import secrets
import socket
import struct
import time
from cryptography.hazmat.primitives.ciphers.aead import AESGCM

CHUNK = 1336
GROUP = 5
HEADER = struct.Struct(">III")


class Wireless:
    def __init__(self,modern):
        self.modern=modern
        self.group=GROUP if modern else 8
        self.encoder=None
        self.last_reset=0
        self.last_drop=0
        self.losses=0
        self.target=100
        self.good=0
        self.slow=0
        self.sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        self.sock.setblocking(False)
        self.sock.setsockopt(socket.SOL_SOCKET, socket.SO_SNDBUF, 196608)
        self.number = 0
        self.sent = {}
        self.samples = 0

    async def negotiate(self, out, send):
        local = out.get_extra_info("sockname")
        self.sock.bind(local)
        # AF41 requests video priority on access points that honor DSCP.
        try:
            self.sock.setsockopt(socket.IPPROTO_IP,socket.IP_TOS,0x88)
        except (AttributeError,OSError):
            pass  # Some Windows network drivers reserve traffic priority for the OS.
        key, challenge = secrets.token_bytes(16), secrets.token_bytes(16)
        self.cipher = AESGCM(key)
        await send(out, b"D", key+challenge)
        async with asyncio.timeout(.5):
            loop = asyncio.get_running_loop()
            while True:
                packet, addr = await loop.sock_recvfrom(self.sock, 64)
                if addr[0] == out.get_extra_info("peername")[0] and secrets.compare_digest(packet, challenge):
                    self.sock.connect(addr)
                    return True

    def write(self,command):
        if self.encoder and self.encoder.returncode is None and not self.encoder.stdin.is_closing():
            self.encoder.stdin.write(bytes([command]))

    def adjust(self,target):
        goal=max(50,min(100,target))
        if self.target!=goal:
            self.target=goal
            self.write(goal)
            print(f"Wireless bitrate target {goal}%")

    def refresh(self):
        now=time.monotonic()
        if now-self.last_reset < .065:
            return
        self.last_reset=now
        self.write(0)
        self.losses+=1
        if self.losses>=2 and now-self.last_drop>=3:
            self.adjust(self.target-15)
            self.last_drop=now
            self.losses=0

    def feedback(self,number,decode,rate):
        if number not in self.sent:
            return
        start,age = self.sent[number]
        elapsed = (time.monotonic()-start)*1000
        self.samples += 1
        if self.encoder and self.samples>2:
            network=elapsed-decode
            self.good=self.good+1 if network<24 and not self.losses else 0
            self.slow=self.slow+1 if network>36 else 0
            if self.slow>=2:
                self.adjust(self.target-15)
                self.slow=0
            elif self.good>=6:
                self.adjust(self.target+5)
                self.good=0
            if time.monotonic()-self.last_reset>2:
                self.losses=0
        if self.samples <= 5 or self.samples%20==0:
            print(f"{rate} fps released | capture + encode {age*1000:.1f} ms | "
                  f"send to decoder release ACK {elapsed:.1f} ms (incl. {decode} ms decoding)")

    def send_frame(self, frame, age):
        # Each TLS session has a fresh key. Sequence numbers never repeat under that key.
        self.number += 1
        self.sent[self.number] = time.monotonic(),age
        self.sent.pop(self.number-180,None)
        nonce = self.number.to_bytes(12, "big")
        data = self.cipher.encrypt(nonce, frame, None)
        size = len(data)
        pieces = (size+CHUNK-1)//CHUNK
        try:
            # One parity shard per group of fragments allows immediate recovery of
            # a missing fragment without a retransmission round trip.
            # Interleave the parity groups in flight. Adjacent packet losses
            # then hit separate protection groups and can both be repaired.
            groups = (pieces+self.group-1)//self.group
            parity = [0]*groups
            for column in range(self.group):
                for g in range(groups):
                    i = g*self.group+column
                    if i>=pieces:
                        continue
                    part = data[i*CHUNK:(i+1)*CHUNK]
                    self.sock.send(HEADER.pack(self.number,size,i)+part)
                    parity[g] ^= int.from_bytes(part,'little')
            for g,value in enumerate(parity):
                self.sock.send(HEADER.pack(self.number,size,pieces+g)+value.to_bytes(CHUNK,'little'))
        except BlockingIOError:
            # Never wait behind expired video in the kernel transmit queue.
            pass

    def close(self):
        self.sock.close()
