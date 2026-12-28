"""First-draft parser: Square kitchen ticket (Star line mode, Fresh KDS model) -> order.

Layout learned from real captures (D-026):

    **Ming**                         customer name (bold)
    ---------------------
    December 27, 2026                date
    10:48:48 PM                      time
    ---------------------
            **TO GO**                fulfilment (bold, centred)
    ---------------------
    ** 1 x** **Hummus Roasted**      item: quantity and name (bold)
         **Tomato Toast**            second name line (bold, not highlighted): wrapped name or variation
         [**No Trout Roe**]          modifier (highlighted)
         - some custom               note ("- ", plain), continues on indented plain lines
         notess
    ---------------------
    **tesdt**                        ticket profile
    **Square Register 0273**         device that took the order

The Square API copy is the source of truth (FR-ORD-11); this parse is for speed and offline use.
"""

from __future__ import annotations

import re
from dataclasses import asdict, dataclass, field

from starline import Line, decode_lines

ITEM = re.compile(r"^\s*(\d+)\s*[xX×]\s+(.*\S)\s*$")
SEP = re.compile(r"^\s*-{8,}\s*$")
DATE = re.compile(r"^[A-Z][a-z]+ \d{1,2}, \d{4}$")
TIME = re.compile(r"^\d{1,2}:\d{2}(:\d{2})?\s*[AP]M$")


@dataclass
class Item:
    qty: int
    name_lines: list[str]
    modifiers: list[str] = field(default_factory=list)
    notes: list[str] = field(default_factory=list)

    @property
    def name(self) -> str:
        return " ".join(self.name_lines)


@dataclass
class Ticket:
    customer: str | None = None
    date: str | None = None
    time: str | None = None
    fulfilment: str | None = None
    header_other: list[str] = field(default_factory=list)
    items: list[Item] = field(default_factory=list)
    footer: list[str] = field(default_factory=list)
    unparsed: list[str] = field(default_factory=list)

    def to_dict(self) -> dict:
        d = asdict(self)
        for it, src in zip(d["items"], self.items):
            it["name"] = src.name
        return d


def parse(data: bytes) -> Ticket:
    return parse_lines(decode_lines(data))


def parse_lines(lines: list[Line]) -> Ticket:
    t = Ticket()
    texts = [l.text.rstrip() for l in lines]
    seps = [k for k, s in enumerate(texts) if SEP.match(s)]
    first_item = next((k for k, s in enumerate(texts) if ITEM.match(s) and lines[k].bold), None)
    if first_item is None:
        t.unparsed = [s for s in texts if s.strip()]
        return t
    last_sep = max((k for k in seps if k > first_item), default=len(texts))

    # Header: everything before the first item, minus separators.
    for k in range(first_item):
        s = texts[k].strip()
        if not s or SEP.match(texts[k]):
            continue
        if DATE.match(s) and t.date is None:
            t.date = s
        elif TIME.match(s) and t.time is None:
            t.time = s
        elif t.customer is None and t.date is None and lines[k].bold:
            t.customer = s
        elif lines[k].bold and t.date is not None and t.fulfilment is None:
            t.fulfilment = s
        else:
            t.header_other.append(s)

    # Items.
    cur: Item | None = None
    in_note = False
    for k in range(first_item, last_sep):
        line, s = lines[k], texts[k]
        if not s.strip():
            in_note = False
            continue
        m = ITEM.match(s)
        if m and line.bold:
            cur = Item(int(m.group(1)), [m.group(2).strip()])
            t.items.append(cur); in_note = False
            continue
        body = s.strip()
        if cur is None:
            t.unparsed.append(body); continue
        if body.startswith("- ") and not line.bold:
            cur.notes.append(body[2:].strip()); in_note = True
        elif in_note and not line.bold and not line.highlight:
            cur.notes[-1] += " " + body
        elif line.highlight:
            cur.modifiers.append(body); in_note = False
        elif line.bold and not cur.modifiers and not cur.notes:
            cur.name_lines.append(body)
        else:
            t.unparsed.append(body)

    # Footer: after the separator that closes the items.
    t.footer = [texts[k].strip() for k in range(last_sep + 1, len(texts)) if texts[k].strip()]
    return t
