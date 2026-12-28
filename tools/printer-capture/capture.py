#!/usr/bin/env python3
"""Moon KDS printer-capture tool (spike S1, S2, S5).

Pretends to be a network receipt/kitchen printer on this computer and saves
exactly what Square sends to it, then says whether the ticket is text or an image.

    python3 capture.py                 # listen and capture
    python3 capture.py decode FILE.bin # re-decode a saved capture

Needs only Python 3.9+, no extra packages. Runs on a Mac, Windows, Linux,
or an Android tablet with Termux. See README.md for the test steps.
"""

from __future__ import annotations

import argparse
import datetime as dt
import os
import socket
import struct
import sys
import threading
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from escpos import decode, image_to_png  # noqa: E402
import star  # noqa: E402
import json  # noqa: E402
import starline  # noqa: E402
import ticket  # noqa: E402

LOCK = threading.Lock()


def log(msg: str) -> None:
    with LOCK:
        print(f"[{dt.datetime.now().strftime('%H:%M:%S')}] {msg}", flush=True)


def stamp() -> str:
    return dt.datetime.now().strftime("%Y%m%d-%H%M%S-%f")[:-3]


# ---------------------------------------------------------------- status replies
class Responder:
    """Answers the status questions a POS asks a printer, so it doesn't show 'printer error'.

    These replies say 'online, paper OK, no errors'. They are best-effort: if Square
    still reports an error, the saved capture shows exactly which question it asked.
    """

    def __init__(self, model: str):
        self.model = model.encode("ascii", "replace")
        # Reply format from a real TSP143IIIU capture: ESC # * , "TSP100IIIUVer1.9" LF NUL (tsp143-bridge).
        self.star_fw = b"TSP100IIILANVer2.2"

    def replies(self, data: bytes) -> list[tuple[str, bytes]]:
        out: list[tuple[str, bytes]] = []
        i, n = 0, len(data)
        while i < n:
            b = data[i]
            if b == 0x10 and i + 2 < n and data[i + 1] == 0x04:           # DLE EOT n
                k = data[i + 2]
                out.append((f"DLE EOT {k}", bytes([0x16 if k == 1 else 0x12])))
                i += 3; continue
            if b == 0x1D and i + 2 < n:
                c, k = data[i + 1], data[i + 2]
                if c == 0x61:                                               # GS a n (auto status back)
                    out.append(("GS a", bytes([0x14, 0x00, 0x00, 0x0F])))
                    i += 3; continue
                if c == 0x72:                                               # GS r n
                    out.append((f"GS r {k}", b"\x00"))
                    i += 3; continue
                if c == 0x49:                                               # GS I n (printer ID)
                    if k in (1, 49):
                        rep = b"\x20"
                    elif k in (2, 3, 50, 51):
                        rep = b"\x00"
                    else:
                        rep = b"_" + {0x41: b"1.00", 0x42: b"EPSON", 0x43: self.model,
                                      0x44: b"000000000000"}.get(k, self.model) + b"\x00"
                    out.append((f"GS I {k}", rep))
                    i += 3; continue
            if b == 0x1B and data[i + 1:i + 4] == b"#*\n" and self.star_fw:  # Star ESC # * LF NUL (model + firmware)
                out.append(("Star firmware query (ESC # *)", b"\x1b#*," + self.star_fw + b"\n\x00"))
                i += 5 if data[i + 4:i + 5] == b"\x00" else 4; continue
            if b == 0x1B and data[i + 1:i + 3] == b"\x06\x01":             # Star ESC ACK SOH
                out.append(("Star status (ESC ACK SOH)", star.asb_frame(0)))
                i += 3; continue
            i += 1
        return out


# ---------------------------------------------------------------- TCP printer port
def save_job(out: Path, peer: str, port: int, data: bytes, asked: list[str], etbs: int = 0) -> None:
    base = out / f"{stamp()}_{peer.replace(':', '-').replace('.', '-')}_tcp{port}"
    Path(str(base) + ".bin").write_bytes(data)
    Path(str(base) + ".hex").write_text(hexdump(data))
    rep = decode(data)
    head = [f"Capture from {peer} on TCP {port}, {len(data)} bytes",
            "Status questions answered: " + (", ".join(sorted(set(asked))) or "none"),
            f"Star end-of-block marks (ETB) seen: {etbs}", ""]
    Path(str(base) + ".txt").write_text("\n".join(head) + rep.summary() + "\n")
    for k, img in enumerate(rep.images, 1):
        base.with_name(base.name + f"_img{k}.png").write_bytes(image_to_png(img))
    if starline.is_star_line_mode(data) and not rep.images:
        star_report(base, data)
        return
    log(f"Saved {base.name}.*  ->  {rep.verdict}")
    for line in rep.text_lines[:12]:
        if line.strip():
            log(f"    | {line}")


def star_text(data: bytes) -> tuple[str, dict]:
    """Star line-mode ticket: styled lines and the parsed order."""
    counts: dict[str, int] = {}
    lines = starline.decode_lines(data, counts)
    order = ticket.parse_lines(lines).to_dict()
    out = ["Verdict: TEXT (Star line mode, as sent to a Fresh KDS unit)",
           "Commands seen: " + ", ".join(f"{k} x{v}" for k, v in sorted(counts.items())), "",
           "---- Ticket text (**bold**, [highlighted]) ----"] + [l.marked() for l in lines] + [
           "", "---- Parsed order ----", json.dumps(order, indent=2)]
    return "\n".join(out) + "\n", order


def star_report(base: Path, data: bytes) -> None:
    text, order = star_text(data)
    p = Path(str(base) + ".txt")
    p.write_text(p.read_text().split("Verdict:")[0] + text)
    log(f"Saved {base.name}.*  ->  TEXT (Star line mode). Parsed order:")
    head = " · ".join(x for x in (order["customer"], order["fulfilment"], order["time"]) if x)
    log(f"    {head}")
    for it in order["items"]:
        extra = ", ".join(it["modifiers"] + [f'note: {n}' for n in it["notes"]])
        log(f"    {it['qty']} x {it['name']}" + (f"  ({extra})" if extra else ""))
    if order["unparsed"]:
        log(f"    ⚠ lines not understood: {order['unparsed']}")


STAR = star.StarPrinterState()
POLLS = {"n": 0}


def serve_tcp(port: int, out: Path, responder: Responder, idle: float) -> None:
    srv = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    try:
        srv.bind(("0.0.0.0", port))
    except OSError as e:
        log(f"Could not listen on TCP {port}: {e}")
        return
    srv.listen(8)
    log(f"Listening as a printer on TCP {port}")

    def handle(conn: socket.socket, addr) -> None:
        peer = f"{addr[0]}:{addr[1]}"
        conn.settimeout(idle)
        buf, asked = bytearray(), []
        stream = star.StarStream(STAR)
        quiet = 0.0
        announced = False
        fresh = STAR_MODEL["fresh"]
        try:
            if fresh and port != 9101:
                conn.sendall(STAR.frame())  # Fresh KDS greets with one status frame on the print port
            while True:
                try:
                    chunk = conn.recv(65536)
                except socket.timeout:
                    # Sender went quiet: save what we have, but keep the line open (StarIO keeps it).
                    if buf:
                        save_job(out, addr[0], port, bytes(buf), asked, stream.etbs)
                        buf, asked = bytearray(), []
                    quiet += idle
                    if quiet >= 30:
                        break
                    continue
                if not chunk:
                    break
                quiet = 0.0
                if not buf and not asked and (star.is_status_poll(chunk) or (fresh and port == 9101)):
                    # StarIO status poll (normally TCP 9101): two ASB frames (one for Fresh KDS), then close.
                    conn.sendall(STAR.frame() * (1 if fresh else 2))
                    POLLS["n"] += 1
                    if POLLS["n"] in (1, 10) or POLLS["n"] % 100 == 0:
                        log(f"Answered Star status poll #{POLLS['n']} from {addr[0]} on TCP {port}")
                    return
                if not announced:
                    log(f"Connection from {peer} on TCP {port}"); announced = True
                buf += chunk
                for name, rep in responder.replies(bytes(chunk)):
                    conn.sendall(rep); asked.append(name)
                for frame in stream.feed(bytes(chunk)):
                    conn.sendall(frame); asked.append("Star ASB")
        except OSError as e:
            log(f"{peer}: connection error {e}")
        finally:
            conn.close()
        if buf:
            save_job(out, addr[0], port, bytes(buf), asked, stream.etbs)
        elif not announced:
            log(f"{peer} on TCP {port} opened and closed without data (a 'printer there?' check)")

    while True:
        conn, addr = srv.accept()
        threading.Thread(target=handle, args=(conn, addr), daemon=True).start()


# ---------------------------------------------------------------- discovery sniffers
STAR_MODEL = {"full": "TSP143IIILAN", "answer": True, "fresh": False, "mimic": None, "mimic_name": ""}
SHOW_MDNS = {"on": False}


def serve_udp(port: int, out: Path, mcast: str | None = None, label: str = "") -> None:
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM, socket.IPPROTO_UDP)
    s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    if hasattr(socket, "SO_REUSEPORT"):
        try:
            s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEPORT, 1)
        except OSError:
            pass
    try:
        s.bind(("", port))
        if mcast:
            s.setsockopt(socket.IPPROTO_IP, socket.IP_ADD_MEMBERSHIP,
                         struct.pack("4s4s", socket.inet_aton(mcast), socket.inet_aton("0.0.0.0")))
    except OSError as e:
        log(f"Could not listen on UDP {port} ({label}): {e}")
        return
    log(f"Watching UDP {port} ({label})")
    path = out / f"discovery_udp{port}.log"
    while True:
        data, addr = s.recvfrom(9000)
        try:
            handle_udp(s, port, out, path, label, data, addr)
        except Exception as e:  # never let one bad packet stop the listener
            log(f"Error handling UDP {port} packet from {addr[0]}: {e!r} (still listening)")


def handle_udp(s, port, out, path, label, data, addr) -> None:
    names = mdns_names(data) if port == 5353 else []
    if port == 5353 and not names:
        return
    with path.open("a") as f:
        f.write(f"{dt.datetime.now().isoformat()} from {addr[0]}:{addr[1]} {len(data)} bytes {' '.join(names)}\n")
        f.write(hexdump(data) + "\n")
    if port == 5353:
        # mDNS is noisy (Macs, TVs). Show it only with --show-mdns or if it looks printer- or Square-related.
        text = " ".join(names).lower()
        if SHOW_MDNS["on"] or any(k in text for k in ("star", "square", "pdl-datastream", "escpos", "epos")):
            log(f"mDNS from {addr[0]}: {', '.join(sorted(set(names)))[:200]}")
    elif port == 22222 and STAR_MODEL["answer"] and star.is_query(data):
        ip = star.local_ip_for(addr[0])
        if ip is None:
            log(f"Star discovery from {addr[0]}: no route back, not answering")
            return
        if STAR_MODEL["mimic"] is not None:
            reply, who = star.mimic_reply(STAR_MODEL["mimic"], ip, MAC), STAR_MODEL["mimic_name"]
        elif STAR_MODEL["fresh"]:
            reply, who = star.fresh_kds_reply(ip, MAC), "Fresh KDS"
        else:
            reply, who = star.discovery_reply(ip, MAC, STAR_MODEL["full"]), f"Star {STAR_MODEL['full']}"
        s.sendto(reply, addr)  # must come from port 22222
        log(f"Star discovery ({star.query_version(data)}) from {addr[0]} -> answered as {who} at {ip}")
    else:
        log(f"{label} packet from {addr[0]} ({len(data)} bytes) -> logged in {path.name}")


MAC = star.fake_mac()


def mdns_names(pkt: bytes) -> list[str]:
    """Pull service names out of an mDNS packet (enough to see what Square looks for)."""
    names: list[str] = []
    if len(pkt) < 12:
        return names
    qd, an, ns, ar = struct.unpack_from(">HHHH", pkt, 4)
    i = 12

    def name(i: int, depth: int = 0) -> tuple[str, int]:
        parts, jumped, end = [], False, i
        while i < len(pkt) and depth < 20:
            ln = pkt[i]
            if ln == 0:
                i += 1; break
            if ln & 0xC0 == 0xC0:
                if i + 1 >= len(pkt):
                    break
                ptr = ((ln & 0x3F) << 8) | pkt[i + 1]
                if not jumped:
                    end = i + 2
                jumped = True
                sub, _ = name(ptr, depth + 1)
                parts.append(sub); i = -1; break
            parts.append(pkt[i + 1:i + 1 + ln].decode("utf-8", "replace"))
            i += 1 + ln
        return ".".join(p for p in parts if p), (end if jumped else i)

    try:
        for _ in range(qd):
            nm, i = name(i); names.append("?" + nm); i += 4
        for _ in range(an + ns + ar):
            nm, i = name(i)
            rtype, _, _, rdlen = struct.unpack_from(">HHIH", pkt, i)
            i += 10
            if rtype == 12:  # PTR
                target, _ = name(i); names.append(f"{nm}->{target}")
            else:
                names.append(nm)
            i += rdlen
    except (struct.error, IndexError):
        pass
    return names


def hexdump(data: bytes) -> str:
    lines = []
    for off in range(0, len(data), 16):
        chunk = data[off:off + 16]
        hx = " ".join(f"{b:02x}" for b in chunk)
        tx = "".join(chr(b) if 32 <= b < 127 else "." for b in chunk)
        lines.append(f"{off:08x}  {hx:<47}  {tx}")
    return "\n".join(lines)


def local_ips() -> list[str]:
    ips = set()
    try:
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        s.connect(("10.255.255.255", 1)); ips.add(s.getsockname()[0]); s.close()
    except OSError:
        pass
    try:
        for info in socket.getaddrinfo(socket.gethostname(), None, socket.AF_INET):
            ips.add(info[4][0])
    except OSError:
        pass
    return sorted(ip for ip in ips if not ip.startswith("127."))


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="cmd")
    d = sub.add_parser("decode", help="decode a saved .bin capture")
    d.add_argument("file")
    ap.add_argument("--out", default="captures", help="folder for captures (default: captures)")
    ap.add_argument("--ports", default="9100,9101", help="TCP printer ports to listen on (default: 9100,9101)")
    ap.add_argument("--model", default="TM-T88V", help="model name reported if asked (default: TM-T88V)")
    ap.add_argument("--idle", type=float, default=3.0, help="seconds of silence that end a job (default: 3)")
    ap.add_argument("--no-discovery", action="store_true", help="don't watch for printer discovery packets")
    ap.add_argument("--star-model", default="TSP143IIILAN", help="Star model to announce (default: TSP143IIILAN)")
    ap.add_argument("--as-fresh", action="store_true", help="behave like a Fresh KDS tablet (search reply, status frames, no firmware reply)")
    ap.add_argument("--mimic", help="answer the printer search with this recorded reply (.bin from probe.py)")
    ap.add_argument("--star-fw", help="text for the Star firmware reply (default TSP100IIILANVer2.2)")
    ap.add_argument("--show-mdns", action="store_true", help="print every mDNS packet (always saved to the log file)")
    ap.add_argument("--no-star-reply", action="store_true", help="only log Star discovery, don't answer it")
    a = ap.parse_args()

    if a.cmd == "decode":
        data = Path(a.file).read_bytes()
        rep = decode(data)
        if starline.is_star_line_mode(data) and not rep.images:
            print(star_text(data)[0]); return
        print(rep.summary())
        for k, img in enumerate(rep.images, 1):
            p = Path(a.file).with_name(Path(a.file).stem + f"_img{k}.png")
            p.write_bytes(image_to_png(img)); print(f"Wrote {p}")
        return

    STAR_MODEL["full"], STAR_MODEL["answer"] = a.star_model, not a.no_star_reply
    SHOW_MDNS["on"] = a.show_mdns
    STAR_MODEL["fresh"] = a.as_fresh
    if a.as_fresh and not a.star_fw:
        a.star_fw = ""  # Fresh KDS doesn't answer the firmware query
    if a.mimic:
        STAR_MODEL["mimic"], STAR_MODEL["mimic_name"] = Path(a.mimic).read_bytes(), f"a copy of {Path(a.mimic).name}"
    out = Path(a.out); out.mkdir(parents=True, exist_ok=True)
    log("Moon KDS printer-capture tool. Press Ctrl+C to stop.")
    log("This computer's addresses: " + (", ".join(local_ips()) or "unknown") + "  (give Square one of these)")
    log(f"Captures go to {out.resolve()}")
    responder = Responder(a.model)
    if a.star_fw is not None:
        responder.star_fw = a.star_fw.encode("ascii", "replace")
    threads = [threading.Thread(target=serve_tcp, args=(int(p), out, responder, a.idle), daemon=True)
               for p in a.ports.split(",") if p.strip()]
    if not a.no_discovery:
        for port, mc, label in ((3289, None, "Epson discovery"), (22222, None, "Star discovery"),
                                (5353, "224.0.0.251", "mDNS / Bonjour")):
            threads.append(threading.Thread(target=serve_udp, args=(port, out, mc, label), daemon=True))
    for t in threads:
        t.start()
    log("Ready. Now open the printer search on the Square Terminal (other mDNS chatter is saved, not shown).")
    try:
        threading.Event().wait()
    except KeyboardInterrupt:
        log("Stopped.")
        os._exit(0)


if __name__ == "__main__":
    main()
