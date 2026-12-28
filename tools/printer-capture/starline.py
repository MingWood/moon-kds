"""Decoder for Star line-mode text, as Square sends it to a Fresh KDS unit (D-026).

Turns the byte stream into lines of styled spans (bold, highlighted, double width),
so the ticket parser can tell items, modifiers and notes apart by their style.
Command set: Star Line Mode (StarPRNT), as seen in real captures from a Square Terminal.
"""

from __future__ import annotations

from dataclasses import dataclass, field

ESC, GS, RS, LF, CR, ETB = 0x1B, 0x1D, 0x1E, 0x0A, 0x0D, 0x17


@dataclass
class Span:
    text: str
    bold: bool = False
    highlight: bool = False
    wide: bool = False


@dataclass
class Line:
    spans: list[Span] = field(default_factory=list)

    @property
    def text(self) -> str:
        return "".join(s.text for s in self.spans)

    def _styled(self, attr: str) -> bool:
        """True if every non-blank character has the style."""
        chars = [getattr(s, attr) for s in self.spans for ch in s.text if not ch.isspace()]
        return bool(chars) and all(chars)

    @property
    def bold(self) -> bool:
        return self._styled("bold")

    @property
    def highlight(self) -> bool:
        return self._styled("highlight")

    def marked(self) -> str:
        """Text with style marks: **bold**, [highlight]."""
        out = []
        for s in self.spans:
            t = s.text
            if s.bold and t.strip():
                t = f"**{t}**"
            if s.highlight and t.strip():
                t = f"[{t}]"
            out.append(t)
        return "".join(out)


def is_star_line_mode(data: bytes) -> bool:
    """Star document or ETB-counter commands mark a Star line-mode stream."""
    return b"\x1b\x1d\x03" in data or b"\x1b\x1eE" in data


def decode_lines(data: bytes, counts: dict[str, int] | None = None) -> list[Line]:
    counts = counts if counts is not None else {}

    def count(name: str) -> None:
        counts[name] = counts.get(name, 0) + 1

    lines: list[Line] = [Line()]
    bold = highlight = wide = False
    i, n = 0, len(data)

    def put(ch: str) -> None:
        cur = lines[-1].spans
        if cur and (cur[-1].bold, cur[-1].highlight, cur[-1].wide) == (bold, highlight, wide):
            cur[-1].text += ch
        else:
            cur.append(Span(ch, bold, highlight, wide))

    while i < n:
        b = data[i]
        if b == ESC and i + 1 < n:
            c = data[i + 1]
            if c == 0x45:                      # ESC E: bold on (no argument in Star)
                bold = True; count("ESC E (bold on)"); i += 2; continue
            if c == 0x46:                      # ESC F: bold off
                bold = False; count("ESC F (bold off)"); i += 2; continue
            if c == 0x34:                      # ESC 4: highlight on
                highlight = True; count("ESC 4 (highlight on)"); i += 2; continue
            if c == 0x35:                      # ESC 5: highlight off
                highlight = False; count("ESC 5 (highlight off)"); i += 2; continue
            if c in (0x57, 0x68) and i + 2 < n:  # ESC W n / ESC h n: double width / height
                if c == 0x57:
                    wide = data[i + 2] in (1, 0x31)
                count(f"ESC {chr(c)} {chr(data[i + 2]) if 32 <= data[i + 2] < 127 else data[i + 2]} (size)")
                i += 3; continue
            if c == 0x69 and i + 3 < n:        # ESC i n1 n2: character size
                count("ESC i (character size)"); i += 4; continue
            if c == 0x64 and i + 2 < n:        # ESC d n: cut
                count(f"ESC d {data[i + 2]} (cut)"); i += 3; continue
            if c == 0x61 and i + 2 < n:        # ESC a n: feed n lines
                count("ESC a (feed lines)")
                for _ in range(data[i + 2]):
                    lines.append(Line())
                i += 3; continue
            if c == GS and i + 2 < n:
                d = data[i + 2]
                if d == 0x03 and i + 5 < n:    # ESC GS ETX s n1 n2: document start (3) / end (4)
                    count(f"ESC GS ETX {data[i + 3]} (document {'start' if data[i + 3] == 3 else 'end' if data[i + 3] == 4 else 'control'})")
                    i += 6; continue
                if d == 0x61 and i + 3 < n:    # ESC GS a n: alignment
                    count("ESC GS a (align)"); i += 4; continue
                count(f"ESC GS 0x{d:02X} (other)"); i += 3; continue
            if c == RS and i + 3 < n:          # ESC RS x n
                count(f"ESC RS {chr(data[i + 2])} (status control)"); i += 4; continue
            if c == 0x2A and i + 3 < n and data[i + 2] == 0x72:  # ESC * r X: raster mode settings
                count(f"ESC * r {chr(data[i + 3])} (raster mode)"); i += 4; continue
            if c == 0x40:
                count("ESC @ (initialise)"); i += 2; continue
            count(f"ESC 0x{c:02X} (other)"); i += 2; continue
        if b == LF:
            lines.append(Line()); i += 1; continue
        if b == ETB:
            count("ETB (end of block)"); i += 1; continue
        if b == CR or b < 0x20:
            i += 1; continue
        put(chr(b) if b < 0x80 else bytes([b]).decode("cp1252", "replace"))
        i += 1
    while lines and not lines[-1].text.strip():
        lines.pop()
    while lines and not lines[0].text.strip():
        lines.pop(0)
    return lines
