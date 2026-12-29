"""First-draft parser: Square kitchen ticket (Star line mode, Fresh KDS model) -> order.

Layout learned from real captures (D-026), printed in double width (20 characters a line):

    **Ming**                         customer name (bold)
    ---------------------
    December 27, 2026                date
    10:54:30 PM                      time
    ---------------------
          **FOR HERE**               fulfilment heading (bold); a ticket can have several sections
    ---------------------
    ** 2 x** **CryoMilk**            item: quantity and name (bold)
         **Cortado**                 name continued: Square wraps names longer than the line
         [**Hot**]                   modifier (highlighted); long ones wrap onto more highlighted lines
         - some custom               note ("- ", plain), continues on indented plain lines
         notess
    ---------------------
          **TO GO**                  next section
    ---------------------
    ...
    ---------------------
    **tesdt**                        ticket profile
    **Square Register 0273**         device that took the order

Square has no order numbers; Moon KDS assigns its own (FR-ORD-13).
The Square API copy is the source of truth (FR-ORD-11); this parse is for speed and offline use.
"""

from __future__ import annotations

import re
from dataclasses import asdict, dataclass, field

from starline import Line, decode_lines

WIDTH = 20  # characters per line at double width
ITEM = re.compile(r"^\s*(\d+)\s*[xX×]\s+(.*\S)\s*$")
SEP = re.compile(r"^\s*-{8,}\s*$")
DATE = re.compile(r"^[A-Z][a-z]+ \d{1,2}, \d{4}$")
TIME = re.compile(r"^(\d{1,2}:\d{2}(?::\d{2})?\s*[AP]M)(?:\s+(.*\S))?$")


@dataclass
class Item:
    qty: int
    name_lines: list[str]
    fulfilment: str | None = None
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
    staff: str | None = None    # printed after the time when someone is signed in on the Terminal
    fulfilments: list[str] = field(default_factory=list)
    header_other: list[str] = field(default_factory=list)
    items: list[Item] = field(default_factory=list)
    footer: list[str] = field(default_factory=list)
    unparsed: list[str] = field(default_factory=list)

    def to_dict(self) -> dict:
        d = asdict(self)
        for it, src in zip(d["items"], self.items):
            it["name"] = src.name
        return d


def _unbalanced(s: str) -> bool:
    return s.count("(") > s.count(")") or s.count("[") > s.count("]")


def _wrapped(prev_full: str, body: str, joined: str, known: set[str] | None) -> bool:
    """Is `body` the rest of the line above, wrapped by Square, rather than a new entry?

    Square only wraps when the next word didn't fit, so a line whose first word would have
    fitted on the line above is always a new entry. Beyond that: if the shop's catalog is known,
    the joined text must be a real modifier name; without it, we join only when the line above
    clearly isn't finished (an open bracket) or this line starts in lower case.
    """
    first = body.split()[0] if body.split() else ""
    if len(prev_full.rstrip()) + 1 + len(first) <= WIDTH:
        return False
    if known is not None:
        return joined.lower() in known
    return _unbalanced(prev_full) or body[:1].islower()


def parse(data: bytes, known_modifiers: set[str] | None = None) -> Ticket:
    return parse_lines(decode_lines(data), known_modifiers)


def parse_lines(lines: list[Line], known_modifiers: set[str] | None = None) -> Ticket:
    known = {m.lower() for m in known_modifiers} if known_modifiers else None
    t = Ticket()
    texts = [l.text.rstrip() for l in lines]
    item_rows = [k for k, s in enumerate(texts) if ITEM.match(s) and lines[k].bold]
    if not item_rows:
        t.unparsed = [s for s in texts if s.strip()]
        return t
    seps = [k for k, s in enumerate(texts) if SEP.match(s)]
    end = max((k for k in seps if k > item_rows[-1]), default=len(texts))

    section: str | None = None
    cur: Item | None = None
    in_note = False
    prev_full = ""
    for k in range(end):
        line, s = lines[k], texts[k]
        body = s.strip()
        if not body or SEP.match(s):
            in_note = False
            continue
        if cur is None and k < item_rows[0] and t.date is None:
            if DATE.match(body):
                t.date = body
            elif t.customer is None and line.bold:
                t.customer = body
            else:
                t.header_other.append(body)
            continue
        tm = TIME.match(body)
        if tm and t.time is None and cur is None:
            t.time, t.staff = tm.group(1), tm.group(2); continue
        m = ITEM.match(s)
        if m and line.bold:
            cur = Item(int(m.group(1)), [m.group(2).strip()], section)
            t.items.append(cur); in_note = False; prev_full = s
            continue
        # A bold line standing alone between separators is a section heading (FOR HERE, TO GO, ...).
        if line.bold and not line.highlight and SEP.match(texts[k - 1] if k else "") and \
                k + 1 < len(texts) and SEP.match(texts[k + 1]):
            section = body
            if body not in t.fulfilments:
                t.fulfilments.append(body)
            cur = None
            continue
        if cur is None:
            t.header_other.append(body) if not t.items else t.unparsed.append(body)
            continue
        if body.startswith("- ") and not line.bold:
            cur.notes.append(body[2:].strip()); in_note = True
        elif in_note and not line.bold and not line.highlight:
            cur.notes[-1] += " " + body
        elif line.highlight:
            if cur.modifiers and _wrapped(prev_full, body, f"{cur.modifiers[-1]} {body}", known):
                cur.modifiers[-1] = f"{cur.modifiers[-1]} {body}"
            else:
                cur.modifiers.append(body)
            in_note = False
        elif line.bold and not cur.modifiers and not cur.notes:
            cur.name_lines.append(body)
        else:
            t.unparsed.append(body)
        prev_full = s

    t.footer = [texts[k].strip() for k in range(end + 1, len(texts)) if texts[k].strip()]
    return t
