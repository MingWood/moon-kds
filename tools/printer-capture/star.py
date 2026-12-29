"""Star printer emulation for the capture tool: LAN discovery reply and ASB status.

So that Square lists this device as a Star LAN printer and believes jobs printed.
Wire formats follow the reverse-engineering of a real TSP143IIILAN published by the
tsp143-bridge project (MIT licence): github.com/gnaunited/tsp143-bridge
(star_discovery.py, stario_proto.py, research/notes-*.md). Not an official Star spec.
"""

from __future__ import annotations

import socket
import threading
import uuid

MAGIC = b"STR_BCAST"

# 302-byte reply captured from a real TSP100IIILAN (firmware V2.2); dynamic fields patched in.
_TEMPLATE = bytes.fromhex(
    "5354525f424341535400000000000000"
    "5253312e302e3100012e00220074008a"
    "012c00525453503130304c414e000000"
    "0000000056322e320000000056322e32"
    "00000000200000000000000031000011"
    "6213deef00000000c0a8008444484350"
    "000000000000000000000000ffffff00"
    "c0a80001001631000000000000000000"
    "0000000030003100310000a253746172"
    "00000000000000000000000000000000"
    "00000000000000000000000053544152"
    "00000000000000000000000000000000"
    "00000000000000000000000054535031"
    "34334949494c414e20285354525f542d"
    "30303129000000000000000000000000"
    "00000000000000000000000000000000"
    "0000000000000000000000005052494e"
    "54455200000000000000000000000000"
    "0000000000000000000000000002"
)
assert len(_TEMPLATE) == 302


def is_query(data: bytes) -> bool:
    return data[:9] == MAGIC


def query_version(data: bytes) -> str:
    return data[0x10:0x17].decode("ascii", "replace").strip("\x00") if len(data) >= 0x17 else "?"


def local_ip_for(peer: str) -> str | None:
    """The address of this device that `peer` can reach (sends no packet)."""
    try:
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as s:
            s.connect((peer, 22222))
            ip = s.getsockname()[0]
    except OSError:
        return None
    return None if ip.startswith("127.") or ip == "0.0.0.0" else ip


def fake_mac() -> bytes:
    n = uuid.getnode()
    mac = bytearray(n.to_bytes(6, "big"))
    mac[0] = (mac[0] & 0xFC) | 0x02  # locally administered, unicast
    return bytes(mac)


def discovery_reply(ip: str, mac: bytes, model: str = "TSP143IIILAN", short: str = "TSP100LAN") -> bytes:
    r = bytearray(_TEMPLATE)
    r[0x24:0x34] = short.encode("ascii")[:16].ljust(16, b"\x00")
    r[0x4E:0x54] = mac
    r[0x58:0x5C] = socket.inet_aton(ip)
    r[0x6C:0x70] = b"\xff\xff\xff\x00"
    r[0x70:0x74] = socket.inet_aton(ip.rsplit(".", 1)[0] + ".1")
    r[0xCC:0x10C] = f"{model} (STR_T-001)".encode("ascii")[:64].ljust(64, b"\x00")
    return bytes(r)


def mimic_reply(template: bytes, ip: str, mac: bytes) -> bytes:
    """Replay a discovery reply recorded from another device (e.g. Fresh KDS, via probe.py),
    with only its MAC, IP, subnet mask and gateway swapped for ours."""
    r = bytearray(template)
    if len(r) >= 0x74:
        r[0x4E:0x54] = mac
        r[0x58:0x5C] = socket.inet_aton(ip)
        r[0x6C:0x70] = b"\xff\xff\xff\x00"
        r[0x70:0x74] = socket.inet_aton(ip.rsplit(".", 1)[0] + ".1")
    return bytes(r)


def fresh_kds_reply(ip: str, mac: bytes) -> bytes:
    """Fresh KDS's reply as recorded on 2026-12-28: Star layout, but manufacturer "Fresh",
    command set "Fresh", model "KDS", and most other fields zero. Bytes after 0xF0 were not
    seen yet and are left zero; use --mimic with the recorded .bin for an exact copy."""
    r = bytearray(302)
    r[0:9] = MAGIC
    r[0x5C:0x60] = b"DHCP"
    r[0x8C:0x91] = b"Fresh"
    r[0xAC:0xB1] = b"Fresh"
    r[0xCC:0xCF] = b"KDS"
    return mimic_reply(bytes(r), ip, mac)


# ---------------------------------------------------------------- ASB status
def encode_etb(counter: int) -> int:
    """5-bit ETB counter into ASB byte 7 (bits 1,2,3,5,6)."""
    c = counter & 0x1F
    return ((c & 0x07) << 1) | ((c & 0x18) << 2)


def decode_etb(b7: int) -> int:
    return ((b7 >> 1) & 0x07) | ((b7 >> 2) & 0x18)


def asb_frame(counter: int, etb_executed: bool = False) -> bytes:
    """11-byte LAN-form ASB frame: online, cover closed, paper OK."""
    return bytes([0x23, 0x86, 0x02 if etb_executed else 0x00, 0, 0, 0, 0, encode_etb(counter), 0, 0, 0])


def is_status_poll(data: bytes) -> bool:
    """StarIO's TCP 9101 status poll: 0x32 followed by zeros (51 bytes)."""
    return len(data) >= 1 and data[0] == 0x32 and not any(data[1:51])


class StarPrinterState:
    """Printer-wide ETB counter, shared by the print port and the status port."""

    def __init__(self) -> None:
        self.lock = threading.Lock()
        self.etb = 0
        self.just_printed = False

    def frame(self) -> bytes:
        with self.lock:
            return asb_frame(self.etb, self.just_printed)

    def reset(self) -> None:
        with self.lock:
            self.etb, self.just_printed = 0, False

    def bump(self) -> None:
        with self.lock:
            self.etb = (self.etb + 1) & 0x1F
            self.just_printed = True


class StarStream:
    """Follows a Star print stream across chunks: counts ETBs (skipping raster data),
    and tracks the ESC RS E (reset counter) and ESC RS a (enable ASB) commands.

    feed() returns ASB frames to send back on the print port.
    """

    def __init__(self, state: StarPrinterState) -> None:
        self.state = state
        self.buf = bytearray()
        self.pos = 0
        self.raster = False
        self.asb = False
        self.etbs = 0

    def feed(self, chunk: bytes) -> list[bytes]:
        self.buf += chunk
        out: list[bytes] = []
        b, i, n = self.buf, self.pos, len(self.buf)
        while i < n:
            c = b[i]
            if self.raster and c == 0x62:                      # 'b' n1 n2 <data>: one raster line
                if i + 3 > n:
                    break
                ln = b[i + 1] | (b[i + 2] << 8)
                if i + 3 + ln > n:
                    break
                i += 3 + ln; continue
            if c == 0x1B:
                if i + 1 >= n:
                    break
                d = b[i + 1]
                if d == 0x2A:                                  # ESC * r X ...
                    if i + 3 >= n:
                        break
                    if b[i + 2] == 0x72:
                        x = b[i + 3]
                        if x == 0x41:
                            self.raster = True
                        elif x == 0x42:
                            self.raster = False
                elif d == 0x1E:                                # ESC RS ...
                    if i + 3 >= n:
                        break
                    sub, arg = b[i + 2], b[i + 3]
                    if sub == 0x45:                            # ESC RS E n: reset ETB counter
                        self.state.reset()
                        i += 4; continue
                    if sub == 0x61:                            # ESC RS a n: automatic status back
                        self.asb = arg not in (0, 0x30)
                        if self.asb:
                            out.append(self.state.frame())
                        i += 4; continue
                i += 2; continue
            if c == 0x17 and not self.raster:                  # ETB: end of a block
                self.state.bump(); self.etbs += 1
                if self.asb:
                    out.append(self.state.frame())
            i += 1
        self.pos = i
        return out
