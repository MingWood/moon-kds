# Moon KDS core engine (WS-4, milestone M1)

Pure Kotlin, no Android or server APIs, so the same code runs on the tablets and in `cloud-server` (§7.5).

| Module | What it holds |
|---|---|
| `core:model` | IDs (UUIDv7 event ids), hybrid logical clock, events, version vectors, routing and formatting config |
| `core:state` | Folds an order's events into what every tablet shows: routing, bumps, Expo check-off, explicit clear, moves, timers, labels |
| `core:ingest` | Printer path: decodes the Star line-mode text Square sends to a Fresh KDS unit, parses kitchen tickets (items, modifiers, notes, FOR HERE / TO GO sections), derives the order key both ingest tablets agree on (D-027), and builds `OrderReceived` events. Tested on real captured tickets |
| `core:printer` | Fresh KDS printer emulation for the ingest tablets (D-026): answers Square's Star printer search as Fresh KDS, greets and answers status like Fresh, splits the print stream into tickets on Star's document markers, and hands each ticket on. Plain `java.net`, which Android supports |
| `core:sync` | Event log interface and in-memory reference, the peer-to-peer sync protocol (`Replica`), and the shop simulation tests |

## Run the tests

```bash
./gradlew test
```

## What the tests prove

- **Same state everywhere:** any arrival order and any duplicate events give the same order state.
- **No lost events:** the simulation runs 9 devices (8 tablets plus the cloud) over 40 random shop days. It includes dropped and duplicated messages, partitions, clock skew of ±5 s, reboots, and a replacement tablet that joins mid-day. Every device ends with every event and the same screen state.
- **Exact catch-up:** a tablet that missed 1,200 events gets them in batches of 500, with nothing missing.
- **Shop rules:** the two printed copies plus the Square API copy make one order, and the API data wins. Routing is by category, with a default station so nothing is dropped. Expo never auto-clears. A moved item starts fresh at its new station. Rule changes apply to the next order, not to tickets already showing. Timers use the shortest threshold.

## Not yet built

SQLite-backed log, the WebSocket transport (mTLS, mDNS), and cloud upload with acks. The printer emulator has run against test sockets only, not yet against the Square Terminal. The `EventLog` interface is what the SQLite version will implement.
