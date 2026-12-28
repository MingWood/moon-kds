#!/usr/bin/env python3
"""Ask a device the questions a Square Terminal asks a printer, and save every answer.

Run it on a laptop against a tablet running Fresh KDS, to learn how Fresh KDS presents
itself to Square, so the capture tool can present itself the same way:

    python3 probe.py 192.168.4.226

Results go to probes/probe_<ip>_<time>.txt (hex of every reply) and the raw replies
to probes/*.bin. Needs only Python 3.9+.
"""

from __future__ import annotations

import argparse
import datetime as dt
import socket
import struct
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from capture import hexdump, mdns_names  # noqa: E402

STAR_QUERY = b"STR_BCAST" + bytes(7) + b"RQ1.0.0\x00" + b"\x00\x1c" + b"\x64\x31"
EPSON_QUERY = b"EPSONQ\x03\x00\x00\x00\x00\x00\x00\x00"  # replaced by Square's own if --epson-log given
TCP_PORTS = [80, 443, 515, 631, 1865, 8008, 8080, 8443, 9100, 9101, 9102, 9103, 22222, 3289]
TCP_QUESTIONS = [
    ("Star firmware query (ESC # * LF NUL)", b"\x1b#*\n\x00"),
    ("Star status (ESC ACK SOH)", b"\x1b\x06\x01"),
    ("Star status poll (0x32 + 50 NUL, as on 9101)", b"\x32" + bytes(50)),
    ("ESC/POS status (DLE EOT 1)", b"\x10\x04\x01"),
    ("ESC/POS model (GS I 67)", b"\x1dI\x43"),
]


class Report:
    def __init__(self, ip: str, out: Path):
        self.out = out
        self.name = f"probe_{ip.replace('.', '-')}_{dt.datetime.now().strftime('%Y%m%d-%H%M%S')}"
        self.lines: list[str] = [f"Probe of {ip} at {dt.datetime.now().isoformat()}", ""]

    def say(self, msg: str) -> None:
        print(msg, flush=True); self.lines.append(msg)

    def data(self, label: str, b: bytes) -> None:
        safe = "".join(c if c.isalnum() else "_" for c in label)[:40]
        (self.out / f"{self.name}_{safe}.bin").write_bytes(b)
        self.lines += [hexdump(b), ""]
        print(hexdump(b)[:1200], flush=True)

    def save(self) -> Path:
        p = self.out / f"{self.name}.txt"
        p.write_text("\n".join(self.lines) + "\n")
        return p


def udp_ask(r: Report, ip: str, port: int, payload: bytes, label: str, wait: float) -> None:
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    try:
        s.bind(("", port))  # Square's queries come from the same port; some devices reply there
        how = f"from port {port}"
    except OSError:
        s.bind(("", 0)); how = f"from port {s.getsockname()[1]} (port {port} busy)"
    s.settimeout(wait)
    s.sendto(payload, (ip, port))
    r.say(f"\n== {label}: sent {len(payload)} bytes to UDP {port} {how}")
    got = 0
    try:
        while True:
            d, a = s.recvfrom(9000)
            if a[0] != ip or d == payload:  # ignore our own question echoed back
                continue
            got += 1
            r.say(f"Reply {got} from {a[0]}:{a[1]}, {len(d)} bytes")
            r.data(f"{label}_{got}", d)
    except socket.timeout:
        pass
    if not got:
        r.say("No reply.")
    s.close()


def mdns_ask(r: Report, ip: str, wait: float) -> None:
    names = ["_services._dns-sd._udp.local", "_pdl-datastream._tcp.local", "_printer._tcp.local",
             "_ipp._tcp.local", "_star-printer._tcp.local", "_http._tcp.local"]
    q = bytearray(struct.pack(">HHHHHH", 0, 0, len(names), 0, 0, 0))
    for n in names:
        for part in n.split("."):
            q += bytes([len(part)]) + part.encode()
        q += b"\x00" + struct.pack(">HH", 12, 0x8001)  # PTR, unicast response wanted
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    s.bind(("", 0)); s.settimeout(wait)
    s.sendto(bytes(q), (ip, 5353))
    r.say("\n== mDNS: asked which services it offers")
    got = False
    try:
        while True:
            d, a = s.recvfrom(9000)
            if a[0] == ip:
                got = True
                r.say("Services: " + ", ".join(sorted(set(mdns_names(d)))))
                r.data("mdns", d)
    except socket.timeout:
        pass
    if not got:
        r.say("No reply.")


def tcp_scan(r: Report, ip: str, wait: float) -> list[int]:
    r.say("\n== Open TCP ports")
    open_ports = []
    for p in TCP_PORTS:
        try:
            socket.create_connection((ip, p), timeout=wait).close()
            open_ports.append(p)
        except OSError:
            pass
    r.say("Open: " + (", ".join(map(str, open_ports)) or "none of " + ", ".join(map(str, TCP_PORTS))))
    return open_ports


def tcp_ask(r: Report, ip: str, port: int, wait: float) -> None:
    for label, payload in TCP_QUESTIONS:
        r.say(f"\n== TCP {port}: {label}")
        try:
            c = socket.create_connection((ip, port), timeout=wait)
        except OSError as e:
            r.say(f"Could not connect: {e}"); continue
        # Some printers greet first; read anything sent before we ask.
        c.settimeout(0.5)
        try:
            hello = c.recv(4096)
            if hello:
                r.say(f"Sent first, before any question ({len(hello)} bytes):"); r.data(f"{port}_greeting", hello)
        except (socket.timeout, OSError):
            pass
        c.settimeout(wait)
        buf = b""
        try:
            c.sendall(payload)
            while True:
                d = c.recv(4096)
                if not d:
                    break
                buf += d
        except (socket.timeout, OSError):
            pass
        c.close()
        if buf:
            r.say(f"Reply, {len(buf)} bytes:"); r.data(f"{port}_{label}", buf)
        else:
            r.say("No reply.")


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("ip", help="address of the device to probe (e.g. the Fresh KDS tablet)")
    ap.add_argument("--out", default="probes")
    ap.add_argument("--wait", type=float, default=2.0, help="seconds to wait for each reply")
    ap.add_argument("--epson-log", help="discovery_udp3289.log from the capture tool, to send Square's exact Epson query")
    a = ap.parse_args()
    out = Path(a.out); out.mkdir(exist_ok=True)
    r = Report(a.ip, out)
    epson = EPSON_QUERY
    if a.epson_log:
        hexes = []
        for line in Path(a.epson_log).read_text().splitlines():
            if line[:8].isdigit() and "  " in line:
                hexes += line[10:57].split()
            elif hexes:
                break
        if hexes:
            epson = bytes.fromhex("".join(hexes))
    r.say(f"Probing {a.ip}. Make sure Fresh KDS is open on that tablet and the screen is on.")
    udp_ask(r, a.ip, 22222, STAR_QUERY, "Star discovery", a.wait)
    udp_ask(r, a.ip, 3289, epson, "Epson discovery", a.wait)
    mdns_ask(r, a.ip, a.wait)
    for p in tcp_scan(r, a.ip, a.wait):
        if p in (9100, 9101, 9102, 9103):
            tcp_ask(r, a.ip, p, a.wait)
    print(f"\nSaved {r.save()}  (send me this file, or paste everything above)")


if __name__ == "__main__":
    main()
