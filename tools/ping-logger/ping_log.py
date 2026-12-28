#!/usr/bin/env python3
"""Moon KDS ping logger (spike S8: label printer latency, and Wi-Fi checks in S9).

Pings a device once a second, writes every result to a CSV file, and prints a
summary each minute: how many pings were lost and how slow the slowest were.
Optionally also times a TCP connection to a port (9100 for printers), which
shows whether the printer is ready to take a job, not just awake.

    python3 ping_log.py 192.168.1.50
    python3 ping_log.py 192.168.1.50 --tcp 9100 --label "Star label printer"

Needs only Python 3.9+ and the system's ping command. Ctrl+C to stop; a final
summary is printed.
"""

from __future__ import annotations

import argparse
import csv
import datetime as dt
import platform
import re
import socket
import statistics
import subprocess
import time
from pathlib import Path

TIME_RE = re.compile(r"time[=<]\s*([\d.]+)\s*ms", re.I)


def icmp(host: str, timeout_s: float) -> float | None:
    """One ping. Returns round-trip ms, or None if lost."""
    system = platform.system()
    if system == "Windows":
        cmd = ["ping", "-n", "1", "-w", str(int(timeout_s * 1000)), host]
    elif system == "Darwin":
        cmd = ["ping", "-c", "1", "-W", str(int(timeout_s * 1000)), host]
    else:
        cmd = ["ping", "-c", "1", "-W", str(max(1, int(round(timeout_s)))), host]
    try:
        p = subprocess.run(cmd, capture_output=True, text=True, timeout=timeout_s + 2)
    except (subprocess.TimeoutExpired, FileNotFoundError):
        return None
    m = TIME_RE.search(p.stdout)
    return float(m.group(1)) if (p.returncode == 0 and m) else None


def tcp(host: str, port: int, timeout_s: float) -> float | None:
    t0 = time.perf_counter()
    try:
        with socket.create_connection((host, port), timeout=timeout_s):
            return (time.perf_counter() - t0) * 1000
    except OSError:
        return None


def summarize(rows: list[tuple[float | None, float | None]], title: str, use_tcp: bool) -> str:
    def part(vals: list[float | None], name: str) -> str:
        ok = sorted(v for v in vals if v is not None)
        lost = len(vals) - len(ok)
        if not ok:
            return f"{name}: {len(vals)} sent, all lost"
        p95 = ok[min(len(ok) - 1, int(len(ok) * 0.95))]
        slow = sum(1 for v in ok if v > 500)
        return (f"{name}: {len(vals)} sent, {lost} lost ({100 * lost / len(vals):.1f}%), "
                f"median {statistics.median(ok):.0f} ms, p95 {p95:.0f} ms, max {ok[-1]:.0f} ms, "
                f"over 500 ms: {slow}")
    out = [title, "  " + part([r[0] for r in rows], "ping")]
    if use_tcp:
        out.append("  " + part([r[1] for r in rows], "tcp "))
    return "\n".join(out)


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("host", help="IP address of the printer or tablet")
    ap.add_argument("--tcp", type=int, help="also time a TCP connection to this port (e.g. 9100)")
    ap.add_argument("--interval", type=float, default=1.0, help="seconds between pings (default 1)")
    ap.add_argument("--timeout", type=float, default=2.0, help="seconds before a ping counts as lost (default 2)")
    ap.add_argument("--label", default="", help="name to put in the file name, e.g. 'Star label printer'")
    ap.add_argument("--out", default="pings", help="folder for CSV files (default: pings)")
    a = ap.parse_args()

    out = Path(a.out); out.mkdir(parents=True, exist_ok=True)
    tag = re.sub(r"[^A-Za-z0-9]+", "-", a.label or a.host).strip("-")
    path = out / f"{dt.datetime.now():%Y%m%d-%H%M%S}_{tag}.csv"
    print(f"Pinging {a.host}{' and TCP ' + str(a.tcp) if a.tcp else ''} every {a.interval:g} s. "
          f"Writing {path}. Ctrl+C to stop.", flush=True)

    all_rows: list[tuple[float | None, float | None]] = []
    minute: list[tuple[float | None, float | None]] = []
    next_summary = time.time() + 60
    with path.open("w", newline="") as f:
        w = csv.writer(f)
        w.writerow(["time", "ping_ms", "tcp_ms"])
        try:
            while True:
                t0 = time.time()
                p = icmp(a.host, a.timeout)
                t = tcp(a.host, a.tcp, a.timeout) if a.tcp else None
                w.writerow([dt.datetime.now().isoformat(timespec="seconds"),
                            "" if p is None else f"{p:.1f}", "" if (t is None or not a.tcp) else f"{t:.1f}"])
                f.flush()
                all_rows.append((p, t)); minute.append((p, t))
                if p is None or (p or 0) > 500:
                    print(f"{dt.datetime.now():%H:%M:%S}  {'LOST' if p is None else f'slow {p:.0f} ms'}", flush=True)
                if time.time() >= next_summary:
                    print(summarize(minute, f"{dt.datetime.now():%H:%M} last minute", bool(a.tcp)), flush=True)
                    minute, next_summary = [], time.time() + 60
                time.sleep(max(0.0, a.interval - (time.time() - t0)))
        except KeyboardInterrupt:
            pass
    print("\n" + summarize(all_rows, "Whole run", bool(a.tcp)))
    print(f"Saved {path}")


if __name__ == "__main__":
    main()
