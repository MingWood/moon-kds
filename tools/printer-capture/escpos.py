"""Decode a captured print job into a readable report.

Handles the two command families Square is likely to send:
  * ESC/POS (Epson and most clones): text, formatting commands, raster images.
  * Star (StarPRNT / Star Line Mode): text, Star raster images.

The goal is not a full printer emulator. It answers the S1 questions:
is the ticket text or an image, which commands are used, and what does it say.
"""

from __future__ import annotations

import struct
import zlib
from dataclasses import dataclass, field

ESC, GS, DLE, FS, LF, CR = 0x1B, 0x1D, 0x10, 0x1C, 0x0A, 0x0D


@dataclass
class Image:
    kind: str          # e.g. "GS v 0", "ESC *", "GS ( L", "Star raster"
    width: int         # pixels
    height: int        # pixels
    rows: list[bytes]  # 1 bit per pixel, MSB first, each row ceil(width/8) bytes


@dataclass
class Report:
    text_lines: list[str] = field(default_factory=list)
    commands: dict[str, int] = field(default_factory=dict)
    images: list[Image] = field(default_factory=list)
    text_bytes: int = 0
    total_bytes: int = 0

    def count(self, name: str) -> None:
        self.commands[name] = self.commands.get(name, 0) + 1

    @property
    def verdict(self) -> str:
        img_px = sum(i.width * i.height for i in self.images)
        if self.images and self.text_bytes < 40:
            return "IMAGE: the ticket is sent as a picture (OCR would be needed)"
        if self.images:
            return f"MIXED: text plus {len(self.images)} image(s) ({img_px} pixels), e.g. a logo"
        if self.text_bytes:
            return "TEXT: the ticket is sent as plain text (no OCR needed)"
        return "EMPTY: no printable content found (status probe or unknown format)"

    def summary(self) -> str:
        out = [f"Verdict: {self.verdict}",
               f"Total bytes: {self.total_bytes}, printable text bytes: {self.text_bytes}"]
        if self.images:
            for n, i in enumerate(self.images, 1):
                out.append(f"Image {n}: {i.kind}, {i.width}x{i.height} px")
        out.append("Commands seen: " + (", ".join(f"{k} x{v}" for k, v in sorted(self.commands.items())) or "none"))
        out.append("")
        out.append("---- Decoded text ----")
        out.extend(self.text_lines or ["(none)"])
        return "\n".join(out)


def decode(data: bytes) -> Report:
    r = Report(total_bytes=len(data))
    line = bytearray()
    i, n = 0, len(data)

    def flush() -> None:
        r.text_lines.append(line.decode("cp437", errors="replace").rstrip())
        line.clear()

    def need(k: int) -> bool:
        return i + k <= n

    while i < n:
        b = data[i]
        if b == LF:
            flush(); i += 1; continue
        if b == CR:
            i += 1; continue
        if 0x20 <= b <= 0x7E or b >= 0x80:
            line.append(b); r.text_bytes += 1; i += 1; continue

        if b == ESC and need(2):
            c = data[i + 1]
            # Star raster mode: ESC * r A (enter), ESC * r B (exit), ESC * r ... other settings
            if c == 0x2A and need(3) and data[i + 2] == 0x72:
                sub = data[i + 3] if need(4) else 0
                if sub == 0x41:  # 'A' enter raster
                    r.count("Star raster: enter (ESC * r A)")
                    i = _star_raster(data, i + 4, r)
                    continue
                r.count(f"Star raster setting (ESC * r {chr(sub) if 32 <= sub < 127 else hex(sub)})")
                j = data.find(b"\x00", i + 4)  # most ESC * r settings end with NUL
                i = j + 1 if j != -1 else n
                continue
            if c == 0x2A and need(5):  # ESC * m nL nH d...  (bit image, one band)
                m, nl, nh = data[i + 2], data[i + 3], data[i + 4]
                cols = nl + 256 * nh
                bpc = 3 if m in (32, 33) else 1
                end = i + 5 + cols * bpc
                r.count("ESC * (bit image band)")
                _add_band(r, data[i + 5:end], cols, bpc * 8)
                i = end; continue
            if c == 0x40:
                r.count("ESC @ (initialise)"); i += 2; continue
            if c in (0x45, 0x47, 0x2D, 0x21, 0x61, 0x4D, 0x74, 0x52, 0x7B, 0x56, 0x20, 0x33, 0x4A, 0x64, 0x65, 0x70, 0x63):
                names = {0x45: "ESC E (bold)", 0x47: "ESC G (double strike)", 0x2D: "ESC - (underline)",
                         0x21: "ESC ! (print mode)", 0x61: "ESC a (align)", 0x4D: "ESC M (font)",
                         0x74: "ESC t (code page)", 0x52: "ESC R (charset)", 0x7B: "ESC { (upside down)",
                         0x56: "ESC V (rotate)", 0x20: "ESC SP (char spacing)", 0x33: "ESC 3 (line spacing)",
                         0x4A: "ESC J (feed)", 0x64: "ESC d (feed lines)", 0x65: "ESC e (reverse feed)",
                         0x70: "ESC p (cash drawer)", 0x63: "ESC c (panel/paper settings)"}
                r.count(names[c])
                if c == 0x70:
                    i += 5
                elif c == 0x63:
                    i += 4
                else:
                    i += 3
                if c in (0x64, 0x4A):
                    flush()
                continue
            if c == 0x32:
                r.count("ESC 2 (default line spacing)"); i += 2; continue
            # Star line-mode emphasis / size commands: ESC E, ESC F, ESC i n1 n2, ESC W n, ESC h n, ESC d n (cut)
            if c == 0x69 and need(4):
                r.count("Star ESC i (char size)"); i += 4; continue
            r.count(f"ESC 0x{c:02X} (other)"); i += 2; continue

        if b == GS and need(2):
            c = data[i + 1]
            if c == 0x76 and need(8) and data[i + 2] == 0x30:  # GS v 0 m xL xH yL yH d...
                xl, xh, yl, yh = data[i + 4:i + 8]
                wb, h = xl + 256 * xh, yl + 256 * yh
                body = data[i + 8:i + 8 + wb * h]
                r.images.append(Image("GS v 0", wb * 8, h, [body[k * wb:(k + 1) * wb] for k in range(h)]))
                r.count("GS v 0 (raster image)")
                i = i + 8 + wb * h; continue
            if c == 0x28 and need(5):  # GS ( X pL pH ...  (function blocks, incl. GS ( L graphics)
                fn, pl, ph = data[i + 2], data[i + 3], data[i + 4]
                ln = pl + 256 * ph
                r.count(f"GS ( {chr(fn) if 32 <= fn < 127 else hex(fn)} (function, {ln} bytes)")
                i = i + 5 + ln; continue
            if c == 0x38 and need(3) and data[i + 2] == 0x4C:  # GS 8 L p1 p2 p3 p4 ... (large graphics)
                ln = struct.unpack_from("<I", data, i + 3)[0]
                r.count(f"GS 8 L (graphics, {ln} bytes)")
                i = i + 7 + ln; continue
            if c == 0x56:  # cut
                r.count("GS V (cut)"); flush()
                i += 3 if need(3) and data[i + 2] in (0, 1, 48, 49) else 4
                continue
            if c in (0x21, 0x42, 0x61, 0x72, 0x49, 0x48, 0x66, 0x68, 0x77, 0x4C, 0x57):
                names = {0x21: "GS ! (char size)", 0x42: "GS B (reverse)", 0x61: "GS a (auto status back)",
                         0x72: "GS r (status request)", 0x49: "GS I (printer ID request)", 0x48: "GS H (HRI)",
                         0x66: "GS f (HRI font)", 0x68: "GS h (barcode height)", 0x77: "GS w (barcode width)",
                         0x4C: "GS L (left margin)", 0x57: "GS W (print width)"}
                r.count(names[c])
                i += 4 if c in (0x4C, 0x57) else 3
                continue
            if c == 0x6B:  # barcode
                r.count("GS k (barcode)")
                j = data.find(b"\x00", i + 3)
                i = j + 1 if j != -1 else n
                continue
            r.count(f"GS 0x{c:02X} (other)"); i += 2; continue

        if b == DLE and need(3) and data[i + 1] == 0x04:
            r.count(f"DLE EOT {data[i + 2]} (real-time status request)"); i += 3; continue
        if b == FS and need(2):
            r.count(f"FS 0x{data[i + 1]:02X} (Kanji/NV)"); i += 2; continue
        if b == 0x0C:
            r.count("FF (form feed)"); flush(); i += 1; continue
        if b == 0x07:
            r.count("BEL (buzzer)"); i += 1; continue
        if b == 0x1A:
            r.count("SUB (Star: cut/end)"); i += 1; continue
        r.count(f"control 0x{b:02X}"); i += 1

    if line:
        flush()
    while r.text_lines and not r.text_lines[-1]:
        r.text_lines.pop()
    return r


def _star_raster(data: bytes, i: int, r: Report) -> int:
    """Read Star raster lines: 'b' n1 n2 d...  and 'z' blank-line skips, until ESC * r B."""
    rows: list[bytes] = []
    width_bytes = 0
    n = len(data)
    while i < n:
        b = data[i]
        if b == 0x62 and i + 3 <= n:  # 'b' n1 n2
            ln = data[i + 1] + 256 * data[i + 2]
            row = data[i + 3:i + 3 + ln]
            rows.append(row); width_bytes = max(width_bytes, ln)
            i += 3 + ln; continue
        if b == ESC and data[i + 1:i + 4] == b"*rB":
            r.count("Star raster: exit (ESC * r B)")
            i += 4; break
        if b == ESC and data[i + 1:i + 3] == b"*r":
            j = data.find(b"\x00", i + 3)
            r.count("Star raster setting")
            i = j + 1 if j != -1 else n; continue
        if b == 0x1A or b == 0x0C:  # end of page / cut inside raster mode
            r.count("Star raster: page end"); i += 1; continue
        i += 1
    if rows:
        r.images.append(Image("Star raster", width_bytes * 8, len(rows),
                              [row.ljust(width_bytes, b"\x00") for row in rows]))
    return i


def _add_band(r: Report, body: bytes, cols: int, dots: int) -> None:
    """ESC * bands are column-major; convert to rows and append to the last ESC * image."""
    bpc = dots // 8
    wb = (cols + 7) // 8
    rows = [bytearray(wb) for _ in range(dots)]
    for x in range(cols):
        for k in range(bpc):
            v = body[x * bpc + k] if x * bpc + k < len(body) else 0
            for bit in range(8):
                if v & (0x80 >> bit):
                    y = k * 8 + bit
                    rows[y][x // 8] |= 0x80 >> (x % 8)
    if r.images and r.images[-1].kind == "ESC *" and r.images[-1].width == wb * 8:
        r.images[-1].rows.extend(bytes(x) for x in rows)
        r.images[-1].height += dots
    else:
        r.images.append(Image("ESC *", wb * 8, dots, [bytes(x) for x in rows]))


def image_to_png(img: Image) -> bytes:
    """Encode a 1-bit image as PNG (black = printed dot), with no third-party libraries."""
    wb = (img.width + 7) // 8
    raw = b"".join(b"\x00" + bytes(255 - x for x in row.ljust(wb, b"\x00")[:wb]) for row in img.rows)

    def chunk(t: bytes, d: bytes) -> bytes:
        return struct.pack(">I", len(d)) + t + d + struct.pack(">I", zlib.crc32(t + d) & 0xFFFFFFFF)

    ihdr = struct.pack(">IIBBBBB", img.width, img.height, 1, 0, 0, 0, 0)
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", ihdr) + chunk(b"IDAT", zlib.compress(raw, 9)) + chunk(b"IEND", b"")
