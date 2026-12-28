# Moon KDS core engine (WS-4, milestone M1)

`core:model`, `core:state` and `core:ingest` are pure Kotlin, with no Android or server APIs, so the same code runs on the tablets and in `cloud-server` (§7.5). `core:sync` adds kotlinx-serialization-json and kotlinx-coroutines. `core:printer`, `core:store` and `core:net` use only JVM APIs that Android also has.

| Module | What it holds |
|---|---|
| `core:model` | IDs (UUIDv7 event ids), hybrid logical clock, events, version vectors, routing and formatting config |
| `core:state` | Folds an order's events into what every tablet shows: routing, bumps, Expo check-off, explicit clear, moves, timers, labels. `DisplayNumbers` resolves #1–#999 daily order numbers (FR-ORD-13) the same way on every tablet |
| `core:ingest` | Printer path: decodes the Star line-mode text Square sends to a Fresh KDS unit, parses kitchen tickets (items, modifiers, notes, FOR HERE / TO GO sections), derives the order key both ingest tablets agree on (D-027), and builds `OrderReceived` events. Tested on real captured tickets |
| `core:printer` | Fresh KDS printer emulation for the ingest tablets (D-026): answers Square's Star printer search as Fresh KDS, greets and answers status like Fresh, splits the print stream into tickets on Star's document markers, and hands each ticket on. Plain `java.net`, which Android supports |
| `core:sync` | Event log interface and in-memory reference, the peer-to-peer sync protocol (`Replica`), the wire format (`Wire`, JSON v1), `SyncNode` (coroutines: push, relay, 2 s anti-entropy, per-peer status for the diagnostics screen), and the shop simulation (in test fixtures) |
| `core:store` | Durable `SqliteEventLog` behind a small `SqlDb` interface (exec, query, transaction). `JdbcSqlDb` serves the JVM and tests; Android will plug in `android.database.sqlite`. WAL mode with `synchronous=FULL`, one transaction per event, a persisted gap-free version vector, and `prune()` that only drops events that are older than the cutoff and acked by the cloud |
| `core:net` | LAN transport: WebSocket (Java-WebSocket) over mutual TLS on port 7443. `ShopCerts` creates the shop CA and each tablet's certificate (CN = device id). Only certificates from the shop CA are accepted. Peers come from a list and can be added while running (`addPeer`, fed by mDNS in the app); the device with the smaller id dials, and dropped links are redialled. `ShopCerts.devCa(seed)` is a **test-only** CA derived from a seed, so debug tablets sync without pairing |
| `core:engine` | What a tablet runs: the durable log, a `Projection` rebuilt from it on start, a `SyncNode` for transports to attach to, printer tickets in (`ingest`), and display numbering. Pure JVM, tested over SQLite |

## Run the tests

```bash
./gradlew test
```

## What the tests prove

- **Same state everywhere:** any arrival order and any duplicate events give the same order state.
- **No lost events:** the simulation runs 9 devices (8 tablets plus the cloud) over 40 random shop days. It includes dropped and duplicated messages, partitions, clock skew of ±5 s, reboots, and a replacement tablet that joins mid-day. Every device ends with every event and the same screen state.
- **Locked wire format:** golden JSON for every payload and frame type. Unknown event types from a newer tablet pass through byte-identical, so sync never stalls on a mixed fleet.
- **Durable log:** events and the version vector survive close and reopen. Gaps hold the vector back until filled. Duplicates are no-ops. Pruning never drops recent or unacked events. The shop simulation also runs over SQLite, and a reboot reopens the database file.
- **Sync node:** pushes reach peers with no wait. A line of three tablets relays events. Lost frames are repaired by anti-entropy. A tablet that loses Wi-Fi catches up when its links come back, and the status shows connected, last seen, lag and the cloud ack.
- **LAN over mTLS (real localhost sockets):** three tablets converge. One stops, the others keep working, and it catches up when it restarts. Certificates from another CA are refused in both directions, even one that copies a shop device id. A dialler refuses a shop device that is not the peer it meant to reach.
- **Display numbers:** the tablet that first ingested an order claims the next free number as an event. Claims made apart are settled when tablets meet: the earlier HLC keeps the number and the other order is numbered again. Any arrival order gives the same numbers on every tablet, and a restart makes no new claim.
- **Engine:** a printed ticket becomes a numbered order that survives a restart. Both ingest tablets printing one ticket give one order with one number on both.
- **Exact catch-up:** a tablet that missed 1,200 events gets them in batches of 500, with nothing missing.
- **Shop rules:** the two printed copies plus the Square API copy make one order, and the API data wins. Routing is by category, with a default station so nothing is dropped. Expo never auto-clears. A moved item starts fresh at its new station. Rule changes apply to the next order, not to tickets already showing. Timers use the shortest threshold.

## Not yet built

- Running the Android `SqlDb` (`app/.../data/AndroidSqlDb.kt`), mutual TLS and mDNS on real tablets.
- Real pairing (a CA on the Expo master that issues certificates) and certificate revocation. Debug builds use the test-only `devCa`.
- The cloud link and its acks. `SyncNode` treats the peer named `cloud` as the source of `cloudAck`, and `prune()` deletes nothing until the cloud acknowledges events, so the tablet log grows until then.
- An order whose numbering tablet is off and whose claim lost a clash stays unnumbered until that tablet returns.
