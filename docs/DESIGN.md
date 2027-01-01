# Moon KDS — Design Document

| | |
|---|---|
| **Status** | DRAFT, revision 0.38 |
| **Owner** | Moonwake Roasters |
| **Last updated** | 2027-01-01 |
| **Benchmark** | Fresh KDS (the feature set and reliability we must meet or beat) |

> This document is the single source of truth for requirements, architecture and decisions.
> Every requirement has a stable ID (e.g. `FR-ORD-01`). Code, tests and commits should reference those IDs.
> Items marked **❓** are open questions. **§0 tracks the work streams and what is waiting on Ming.**

---

## 0. Work streams (progress tracker)

> **Updated:** 2026-12-28. This section is the live view of the parallel work. Every update to a stream changes its row here.
> Status: 🟢 in progress · 🟡 **waiting on Ming** · ⛔ blocked · ⚪ not started · ✅ done

### 0.1 Waiting on Ming
| # | What | Stream | Notes |
|---|---|---|---|
| 1 | **Confirm tablet details:** how many URAO and how many Galaxy Tab S6 Lite tablets; the Android version on the Galaxy Tab A11+ and S6 Lite; the URAO's physical RAM (*Settings › About tablet*) | WS-1 | Quick, no tools needed |
| 2 | **S2, offline printing:** unplug the modem's cable line *and* cellular backup (or pull the WAN cable from the UniFi gateway) during a quiet moment, take a test order in Square's Offline Mode, and note whether Fresh's tablets still receive the ticket | WS-1 | Fresh's existing printer stations are enough for this; no new tools |
| 3 | **S8, label printers over USB-C (two Star mC-Label3):** Ethernet can't reach one of them and is doubtful for the other, so the plan is one tablet cabled to each printer (D-029). Test one printer with the Galaxy Tab A11+ (steps in `tools/README.md`, S8): it charges and prints over the same cable, and reconnects by itself after unplugging and restarts | WS-1 | Use app 0.3.2 and the USB-C cable that came with the printer. Turn off the Square Terminal's Bluetooth printing to that printer for the test |
| 4 | **UniFi check:** on the Wi-Fi network the tablets use, confirm *Client Device Isolation* is off and multicast/mDNS is not blocked | WS-1 | Screenshot of the SSID settings is enough |
| 5 | **Review mockups** round 1 ([page](https://claude.ai/artifact/11Khifni86GGKmhwBeSawm): Espresso station, Expo, early-clear dialog) and round 2 ([page](https://claude.ai/artifact/S5Ezp7Q21LAji2Z29mG6RZ): order lookup, moving a misrouted item, formatting rules). Each page has "For you to decide" questions (5 in all). Sources in `docs/mockups/` | WS-3 | Comment on the pages or reply in chat |
| 7 | ✅ **S1, capture what Square sends:** run the printer-capture tool on a laptop and point a test printer station at it, for each printer model including "Fresh KDS" (steps in `tools/README.md`, about 30–45 min outside service) | WS-1 | Done: the Fresh KDS model gets text (D-026) |
| 8 | ✅ **Install the test app on the Galaxy Tab A11+** (steps in `app/README.md`), add it in Square as the Fresh KDS unit, send a kitchen ticket, and check it shows up parsed | WS-4 | Tell me what the screen shows, or what went wrong |
| 9 | **Two-tablet sync test:** one tablet works (0.3.1 confirmed). Install the app on a second tablet and check orders appear on both with the same number, and catch up after Wi-Fi drops (`app/README.md` §5) | WS-4 | Needs a second tablet |
| 10 | ✅ **Pick the KDS font** from the 5 samples sent in chat (Barlow, Inter, Atkinson Hyperlegible Next, IBM Plex Sans, Source Sans 3) | WS-3 | Source Sans 3 chosen (app 0.3.1) |
| 6 | **Square developer app (D-018):** create a "Moon KDS" application in the Square Developer Dashboard (sandbox first) | WS-5 | I'll send step-by-step instructions; no secrets in chat |

### 0.2 Streams
| ID | Stream | Who | Status | Done so far | Next step | Depends on |
|---|---|---|---|---|---|---|
| WS-1 | **Shop and Square tests** (M0 spikes S1, S2, S5, S7, S8, S9) | Ming (hands-on), Claude (instructions, analysis) | 🟡 | Spike list (§9); tools for S1, S5 and S8 ready | Ming: items 1–4 and 7 above. Claude analyses captures as they arrive | WS-2 for S9 |
| WS-2 | **Test tooling** for the spikes: a printer-capture tool (pretends to be a network printer, saves every byte Square sends, decodes text vs image), a label-printer ping logger, and the S9 endurance test app | Claude | 🟢 | ✅ Printer-capture tool and ✅ ping logger in `tools/`, with tests and step-by-step instructions (`tools/README.md`) | S9 endurance app, built with the WS-4 Android skeleton | — |
| WS-3 | **UI/UX mockups** (static renderings, no app code): station screen, Expo with item check-off, off-screen counter, "why isn't this here?" panel, routing fix mid-service, formatting rules settings, label layout, Moonbase dashboard pages | Claude, then Ming reviews | 🟡 | Round 1 ([page](https://claude.ai/artifact/11Khifni86GGKmhwBeSawm)) and round 2 ([page](https://claude.ai/artifact/S5Ezp7Q21LAji2Z29mG6RZ)) at 1280×800 | Ming reviews (item 5 above). Round 3 after feedback: drink label, Samsung 10.4" layout, Moonbase dashboard pages | — |
| WS-4 | **Core engine** (M1): event log, hybrid clock, order state, sync protocol, routing and formatting rules engine, all pure Kotlin with simulation tests | Claude | 🟢 | ✅ Gradle project (`core/`), ✅ event model and hybrid clock, ✅ order state (routing, bumps, Expo check-off, explicit clear, moves, timers, labels), ✅ sync protocol with version vectors. ✅ ticket parser in Kotlin (`core:ingest`, D-026/027). ✅ printer emulator (`core:printer`, Fresh KDS behaviour). ✅ SQLite event log (`core:store`), ✅ sync node and wire format, ✅ encrypted tablet-to-tablet link (`core:net`, mutual TLS), ✅ Android app shell (`app/`). ✅ app 0.2.0: durable log, LAN sync, order numbers (`core:engine`), station screen. 74 core + 15 app tests, including a 9-device simulation of 40 shop days with dropped messages, partitions, clock skew, reboots and a replaced tablet (`core/README.md`) | Try app 0.2.0 on two tablets (item 9); real pairing to replace the test-only shop CA; cloud link with acks; shop config from Moonbase | — |
| WS-5 | **Square API spike** (S4): the separate Moon KDS Square app (D-018), sandbox orders, webhook and poll timing, the read-only scopes | Ming (create app), Claude (scripts) | 🟡 | Decision D-018 | Ming: item 6 above; Claude: sandbox scripts | Ming's Square app |
| WS-6 | **Cloud foundation** (M4 groundwork): `cloud-server` skeleton, `kds` schema migrations, Docker image, Compose service and Nginx `/kds/` snippet for Moonbase | Claude | 🟢 | ✅ `cloud:server` (Ktor): tablets upload over `/kds/relay`, the cloud acks only committed events (so tablets may prune), relays between tablets, folds orders/items/ticket times with the shared core for Moonbase's read-only views. ✅ `kds` schema (Flyway V1). ✅ Challenge login with the shop certificate (`core:net` CloudAuth), device revocation. ✅ Image (idles at about 130 MB, capped at 384 MB), Compose file, Nginx snippet, image workflow, deploy steps (`cloud/README.md`). ✅ Tablet app: cloud sync turns on when a URL is set. 6 tests on a real Postgres. ✅ **Running on staging** (`cloud/deploy/staging.py`), smoke test passed through the public URL: `wss://d21tu8hhnmb2dn.cloudfront.net/kds/relay` | Point a debug tablet at the staging relay; Square webhook with WS-5; internal write API with WS-7 | — |
| WS-7 | **Moonbase dashboard pages** (stats, remote routing, device health) | Claude | ⚪ | Design §7.4.4 | After the WS-3 mockups are agreed | WS-3, WS-6; Moonbase repo access |

### 0.3 Log
| Date | Stream | Update |
|---|---|---|
| 2026-12-28 | All | Design questions closed (rev 0.32). Tracker created; streams WS-1..WS-7 defined |
| 2026-12-28 | WS-3 | Mockups round 1 ready for review |
| 2026-12-28 | WS-2 | Printer-capture tool and ping logger ready (`tools/`); S1 and S8 can run |
| 2026-12-28 | WS-3 | Mockups round 2 ready: order lookup, move a misrouted item, formatting rules |
| 2026-12-28 | WS-1 | Label printer is a Star mC-Label3. Test and master Expo tablet is a Samsung Galaxy Tab A11+ (D-025) |
| 2026-12-28 | WS-4 | Core engine started: event model, order state and sync protocol, with 20 passing tests including the shop simulation |
| 2026-12-28 | WS-1 | S1 first result: once the capture tool answered Star discovery and the firmware query, the Terminal listed it as a Star TSP143IIILAN and printed to it. As a Star printer, Square sends tickets as **raster images**. The Fresh KDS model (text, D-019) is next to try |
| 2026-12-28 | WS-1 | **S1 key result ✅: as a Fresh KDS unit, the Terminal sends tickets as plain text** (Star line-mode commands, no image). Fresh presents itself through Star's LAN search with manufacturer "Fresh", model "KDS" (recorded with `probe.py`); the capture tool now copies it (D-026) |
| 2026-12-28 | WS-2 | Capture tool decodes Star line mode and parses kitchen tickets into orders (draft parser, `tools/printer-capture/ticket.py`), tested on the first real ticket: customer, time, fulfilment, items, modifiers (highlighted) and notes all read correctly. To port to Kotlin for the ingest tablets |
| 2026-12-28 | WS-2 | Parser handles mixed FOR HERE / TO GO tickets, quantities and wrapped modifiers (second real ticket). Moon KDS order numbers added (FR-ORD-13, D-027) |
| 2026-12-28 | WS-4 | Ticket parser moved into the Kotlin core (`core:ingest`): real tickets become `OrderReceived` events, both ingest copies merge, items route via the catalog |
| 2026-12-28 | WS-4 | Fresh KDS printer emulator in Kotlin (`core:printer`): search reply, status frames, tickets split on Star document markers. Tested over local sockets |
| 2026-12-28 | WS-4 | Android app shell (`app/`): background service runs the Fresh KDS emulator, saves raw tickets, shows parsed tickets on a diagnostic screen. Debug APK built; not yet installed on a tablet (new item 8 in §0.1) |
| 2026-12-28 | WS-4 | Storage and sync merged: SQLite event log that survives power loss and only prunes what the cloud has, sync node with per-peer lag for diagnostics, WebSocket link with mutual TLS on port 7443. 61 core tests pass; not yet run on a tablet |
| 2026-12-28 | WS-4 | **First end-to-end test passed:** the Square Terminal found the Galaxy Tab A11+ as a Fresh KDS unit and sent a mixed TO GO / FOR HERE ticket, parsed correctly on the tablet. Fix: the staff name printed after the time is now split off (app 0.1.1, confirmed on the tablet) |
| 2026-12-28 | WS-4/WS-3 | App 0.2.0: Moonwake icon; orders stored durably and synced between tablets (mDNS, test-only shop CA); Moon KDS order numbers #1–#999 (FR-ORD-13); station screen with picker, timers, bump/recall, Expo check and clear. Routing uses placeholder config. Not yet run on a tablet |
| 2026-12-29 | WS-3 | App 0.3.0 from Ming's tablet feedback: full screen, black icon, light mode follows the tablet, long tickets grow sideways, lighter type and modifier pills, stronger dividers, header tap clears, searchable Recall with partial recall, metal frame on the station picker |
| 2026-12-29 | WS-3 | KDS font is **Source Sans 3** (Adobe, SIL OFL), with tabular figures for timers and numbers (app 0.3.1) |
| 2026-12-29 | WS-1 | Label printer: the mC-Label3 is paired to the Square Terminal over Bluetooth, with Ethernet but no Wi-Fi. Labels on hold until Ming confirms whether Ethernet can reach it |
| 2026-12-29 | WS-6 | Cloud foundation built and tested (not yet deployed): Postgres log in schema `kds`, upload with acks, relay, read models, health and internal API, Docker image run with Compose against Postgres 17. Sync fix found on the way: a tablet joining after its peers pruned old days, or a peer with a gap, could make two devices resend the same batch forever; peers now send a *floor* ("skip below here") and only continue unbroken runs. Placeholder routing moved into the core so tablets and cloud route alike |
| 2026-12-29 | WS-6 | **Moon Cloud deployed to staging** (image `sha-4139b30`) next to Moonbase: own database `kds` on the box's Postgres 17, container at 138 MB of its 384 MB cap just after start, CloudFront `/kds/*` to port 8090. Smoke test with two simulated tablets passed through the public URL: login, upload with acks, relay both ways, catch-up after going offline. Port 8090 has its own security group (`moon-kds-staging`), because CloudFront's prefix list fits only once within the 60-rule quota of Moonbase's group. Not yet tried with a real tablet |
| 2027-01-01 | WS-1 | Label printing plan: USB-C from a tablet beside each of the two mC-Label3 printers, with the Square Terminal's Bluetooth printing turned off (D-029). To be tested first (item 3 in §0.1) |
| 2027-01-01 | WS-4 | App 0.3.2: **Label printer test** screen (⋯ → Label printer test) prints a short and a long label over USB-C with the StarXpand SDK, and shows the connection, charging and print times. Built and unit-tested; not yet run with a real printer. The printer ships with the USB-C cable it needs |

---

## 1. Purpose & scope

Build a kitchen display system (KDS) from scratch for a coffee shop that takes orders on a
**Square Terminal**. Orders go to **several Android tablets**, each showing a different slice of the
work (Espresso, Slow Bar, Slow Bar Barback, Food, Barback, Expo). An action on one tablet, such as bumping
an order, must show up on every other tablet straight away.

A **cloud component** records statistics (ticket times, throughput, item mix), holds configuration
and backups, and gives devices a second way to talk to each other.

**The top priority is robustness.** The shop must keep running when the internet goes down, and
a single tablet failing must not stop it.

### 1.1 Goals
1. Feature parity with Fresh KDS for what a coffee shop actually uses (see §4).
2. Keep working through internet outages, Wi-Fi blips, and a tablet dying or rebooting.
3. Fast and easy to read during a rush: one tap to bump, readable from about 1.5 m away, no lag.
4. Accurate speed-of-service statistics.
5. Cheap to run: off-the-shelf Android tablets, low cloud cost, no per-device subscription.

### 1.2 Non-goals (for v1)
- Replacing Square POS or handling payments.
- Inventory management, labour scheduling, payroll.
- Running more than one location (the design should leave room for it, but v1 won't build it).
- iOS tablets.

---

## 2. Background: how Fresh KDS works (benchmark reference)

### 2.1 Two integration modes
Fresh KDS (Android/iPad app) can get orders from Square in two ways, chosen per tablet in
*Settings › General › Integration Type*:

| | **Printer mode** ("printer emulation") | **Orders API mode** |
|---|---|---|
| Transport | **Local Wi-Fi/LAN**: the Square device "prints" to the tablet. **Not Bluetooth.** | Square cloud → Fresh cloud → tablet |
| Needs internet? | No: Fresh's docs say it works over the local network without internet | Yes |
| Square-side setup | Each tablet added as a **printer station** (*Settings › Hardware › Printers › Create Printer Station*, model **"Fresh KDS"**), with categories picked per station. Repeat on every Square device. | One OAuth connection in the Fresh dashboard |
| Routing | Done **in Square** by category per printer station | Done in Fresh |
| Data quality | "Occasional parsing issues" | Structured data |
| Lost tickets | **"Cannot be recovered"** after network problems (fire-and-forget) | Recoverable |
| Fresh's recommendation | Use only for locations with poor or unreliable internet | **Preferred** |

Operational quirks of printer mode, from Fresh's troubleshooting docs:
- The tablet only advertises itself as a printer **while the app is open in the foreground**. Sleep or minimising breaks it.
- Android's **randomised (private) MAC address must be turned off** (*Wi-Fi › Advanced › MAC address type › Device MAC*), and a **static IP / DHCP reservation** is recommended. Square can also add the printer by IP (*Advanced Printer Setup*).
- It doesn't work if the Square device is acting as a hotspot. Mixed 2.4/5 GHz SSIDs cause trouble.
- **"Fresh KDS" appears as its own printer model inside Square POS.** A Square developer-forum answer says
  "Fresh KDS read like a printer would", that "they don't actually get the data from APIs", and that the
  implementation is undocumented.
- **Origins:** Fresh started out as a pure printer emulator. A Loyverse forum user reports "FreshKDS already
  integrated an Epson Printer Emulator when you select Square as your POS". Early on, Fresh only worked with
  the iOS Square app, which is consistent with emulating a printer that app supported. The dedicated "Fresh KDS"
  entry came later.
- **No evidence was found of a handshake, licence check or authentication** in the Fresh printer entry. The most
  likely explanation is a Square printer driver that sends a mildly altered (likely text-based) print stream. This
  is unverified until we capture it (spike S1).

Sources: [Fresh: treat KDS as a printer](https://help.freshkds.com/en/articles/6289591-how-do-i-treat-fresh-kds-as-a-printer-square),
[Fresh: printer emulation troubleshooting](https://help.freshkds.com/en/articles/6411775-why-won-t-my-square-pos-connect-to-fresh-kds-printer-emulation),
[Fresh: Orders API](https://help.freshkds.com/en/articles/5983132-how-do-i-use-fresh-kds-with-orders-api-square),
[Square dev forum: custom KDS as hardware](https://developer.squareup.com/forums/t/how-can-i-connect-my-custom-kds-web-app-as-hardware-like-fresh-kds/23570).

### 2.2 What this means for us
Square POS only prints to printers it recognises: its supported **Star Micronics** and **Epson** network
models, plus partner models like Fresh. To be a "printer" without Fresh's special slot, our tablet would have to
**emulate a supported Star or Epson LAN printer**: answer the vendor's discovery protocol (Star: UDP 22222;
Epson: its own discovery) and accept print jobs on TCP 9100.

⚠ **Key risk:** independent reverse-engineering reports say **Square sends tickets to Star and Epson printers as
raster bitmaps, not text** ([Epson TM-m30 analysis](https://wes4m.io/posts/epson_rev/);
[Star TSP143 bridge](https://github.com/jeff-johnson/tsp143-bridge)). If that's true, an emulated printer
receives a **picture of the ticket**, and we would have to **OCR** it. The "Fresh KDS" model slot and impact-printer models are the most
likely to get text instead (see S1); otherwise we would OCR the image to get items and modifiers. OCR of
machine-rendered, fixed-font text is very accurate, but it's a new failure surface (layout changes in
Square updates, long modifier lists, special characters). This must be proven in the **M0 spike** before we commit.

✔ **Owner expectation (D-019):** Moon KDS registers as the **"Fresh KDS" printer model**, which Fresh already uses today, and that path is expected to carry **text, not a raster image**. So OCR is a **contingency only**: it is not built for the MVP unless S1 shows raster. Images that Moon KDS prints (labels, tickets) are rendered by Moon KDS itself and sent to the Star (§4.9.2), so no printing depends on Square's images.

⚠ **Conflicting evidence about offline:** Fresh says printer mode works without internet. Some Square
community and accessory pages say network printers **can't be used in Square's Offline Mode**, and a
community answer says offline Terminal sales don't reach Fresh. → **Test on the actual Terminal with the WAN unplugged** (M0).

### 2.3 Features to match
Routing by category/item to screens, expo screen, item-level and order-level bumping, recall,
colour-coded timers, all-day item counts, modifier highlighting, bump bar support, customer SMS,
customer-facing status screen, prep-time reports in a web dashboard, per-screen layouts, and an
option to show open (unpaid) checks.

**Where we aim to beat it:**
1. **One Square-side printer, not eight.** Square sends every ticket to one or two "ingest" tablets, and our own
   inter-tablet sync does the per-station routing (see §7.3). This removes most of the per-tablet Square setup.
2. **Printer path and API path at the same time**, reconciled, so we get the LAN/offline speed of printer mode
   **and** the structured, recoverable data of the API. Fresh makes you pick one.
3. Peer-to-peer replication, so no single tablet or cloud is a point of failure.

✔ **Q-BENCH-1 resolved (2026-12-27, not exhaustive):** Fresh runs in the background as a backup (D-012). Features the shop **relies on daily**, all P0 and marked in §4: category-based routing (FR-RTE-01); ticket colours turning yellow then red after times set **per category** (FR-UI-02); a new-ticket sound only at the right station's tablet (FR-UI-08); recalling an order (FR-UI-04); panning and zooming the queue, sorted by arrival time (FR-UI-15); and **item-level check-off**, where Expo checks off items as they come out and the ticket clears only when every item is done (FR-UI-03, FR-UI-16). **Not used today:** any statistics features, so the dashboard stats (FR-STA-03..05) stay P1 or lower. **Pain points with Fresh** (each now has a requirement):
- Few tickets fit on screen, and there's no way to tell how many are off to the side → FR-UI-17, FR-UI-18.
- Unreliable: items sometimes missing on one tablet but shown on the others, from connection issues or glitches with no visible cause → FR-UI-19, plus the peer-to-peer sync design (§7.2, D-020).
- Text is sometimes small, and tickets carry information nobody needs → FR-UI-20.
- Routing is managed on the Square side, so fixing a misroute mid-service means taking the Terminal away from customers → FR-RTE-13 (and D-011: routing lives in Moon KDS).
- Clearing items needs precise taps → FR-UI-21. This is why physical buttons were first considered; better touch targets are the chosen fix (D-016).

---

## 3. Shop context & assumptions

| ID | Assumption | Confirm? |
|---|---|---|
| A-01 | **Exactly 1 Square Terminal** running Square Point of Sale | ✔ confirmed |
| A-02 | **8 Android tablets today; the count will change.** The design must handle adding or removing tablets without Square-side changes (FR-RTE-07) | ✔ confirmed |
| A-03 | One shop Wi-Fi network on the **UniFi Dream gateway** (D-022), with clients allowed to see each other (client device isolation off) | ✔ network known; SSID settings to check in M0 |
| A-04 | Peak volume of about 60–120 orders per hour, 1–8 items per order | ✔ accepted as the working figure (2026-12-27) |
| A-05 | **One register (the Terminal), no online orders.** Every order is in person on the Terminal | ✔ confirmed (2026-12-26) |
| A-08 | Today, kitchen tickets and labels fire **only after the customer pays and tips**, which adds delay before the bar sees an order (see §4.9.1) | ✔ confirmed (2026-12-26) |
| A-09 | Drink labels print on a **Star Micronics mC-Label3** label printer (model confirmed 2026-12-28) that sometimes takes **5–10 s** to print. Fresh KDS tablets on Square printer profiles get tickets more reliably | ✔ reported (2026-12-26); model ❓ |
| A-06 | **Stations: Espresso, Slow Bar, Slow Bar Barback, Food, Barback, Expo** (six). Expo and Barback are the ingest tablets (D-015). **Naming:** use exactly these names: "Barback" (one word, capital B, never "bar back"), "Slow Bar", "Slow Bar Barback". "Barback" on its own always means the ingest tablet, never Slow Bar Barback | ✔ confirmed (2026-12-27) |
| A-07 | Staff are not technical, so setup and recovery must be guided and run from the tablets | ✔ assumed |

---

## 4. Functional requirements

Priority: **P0** = must have for first use in the shop, **P1** = needed for parity with Fresh, **P2** = nice to have.
Fresh column: ✔ = Fresh has it, ~ = partial, ✘ = Fresh doesn't have it, ? = unknown.

### 4.1 Order ingestion (ORD)
| ID | Requirement | Pri | Fresh | Status |
|---|---|---|---|---|
| FR-ORD-01 | Receive every Square order (Terminal, Online, third-party) with line items, modifiers, notes, customer name, fulfillment type and source | P0 | ✔ | Draft |
| FR-ORD-02 | A new order shows on screen within **3 s (p95)** of payment while online | P0 | ✔ | Draft |
| FR-ORD-03 | Ingestion is **idempotent**: duplicate webhooks or polls never create duplicate tickets | P0 | ✔ | Draft |
| FR-ORD-04 | Reconciliation: periodic poll of Square Orders API catches anything a webhook missed | P0 | ? | Draft |
| FR-ORD-05 | Handle order updates, cancellations and refunds (ticket marked or removed, with a visual alert) | P0 | ✔ | Draft |
| FR-ORD-06 | Scheduled or future orders (Square Online pickup times) appear at a configurable lead time before they're due | P1 | ✔ | Draft |
| FR-ORD-07 | Manual "offline order" entry on any tablet when Square is unreachable (see §6.1). **Deferred:** paper is the v1 fallback (D-013) | P2 | ✘ | Deferred |
| FR-ORD-08 | Orders taken on the Terminal in Square's offline mode are ingested once Square uploads them, flagged "late" and not double-counted | P0 | ? | Draft |
| FR-ORD-09 | **Primary ingest = LAN printer path:** a tablet appears to the Terminal as a network kitchen printer and turns each ticket into a structured order by parsing its text (expected via the "Fresh KDS" model, D-019; OCR only if S1 shows raster) | P0 | ✔ | Spike (M0) |
| FR-ORD-10 | **Printer path redundancy:** two or more tablets can be ingest printers at once, with duplicate tickets merged into one order | P0 | ✘ | Draft |
| FR-ORD-11 | **Reconciliation:** when the API path is available, each printer-path ticket is matched to its Square order (by ticket/order number and time). The API data replaces any parse guesses, and missing tickets are back-filled | P0 | ✘ | Draft |
| FR-ORD-12 | **Parse confidence:** low-confidence parses are shown as is, with a "check ticket" marker, never silently dropped. The raw ticket is kept so staff can view it | P0 | ✘ | Draft |
| FR-ORD-13 | **Moon KDS order numbers:** Square prints no order number, so Moon KDS gives every order a short number of its own (for example #1 to #999, restarting each business day), shown the same on every tablet and Moonbase. Printed copies of one order are matched by register, time to the second and items, not by number (D-027) | P1 | ✘ | Owner input |
| FR-ORD-14 | **Ticket layout handled (from S1 captures):** customer name, date, time; several fulfilment sections on one ticket (FOR HERE and TO GO, set per item); quantity; item names Square wraps over several lines; highlighted modifiers, including ones that wrap; notes that wrap; ticket profile and register in the footer. Wrapped modifiers are joined using the Square catalog when available | P0 | ✘ | From captures |
| FR-ORD-13 | The ingest tablet keeps its printer listener running in a foreground service, so it isn't lost when the screen sleeps or the app is in the background (Fresh's weak spot) | P0 | ✘ | Draft |

### 4.2 Routing & stations (RTE)
| ID | Requirement | Pri | Fresh | Status |
|---|---|---|---|---|
| FR-RTE-01 | Route line items to stations by Square category, item, or modifier rules. **Used daily in Fresh (Q-BENCH-1).** | P0 | ✔ | Draft |
| FR-RTE-02 | One order can split across several stations, each seeing only its own items (with an optional "other items" hint) | P0 | ✔ | Draft |
| FR-RTE-03 | Expo station sees the whole order and the bump status from every prep station | P0 | ✔ | Draft |
| FR-RTE-04 | Any tablet can take over any station's role (failover) in two taps or fewer | P0 | ~ | Draft |
| FR-RTE-05 | A tablet can show more than one station (e.g. a quiet day runs on one screen) | P1 | ✔ | Draft |
| FR-RTE-06 | Routing rules are edited on the **master KDS tablet** or remotely through the cloud (FR-RTE-09/10), and synced everywhere | P1 | ✔ | Decided (D-011) |
| FR-RTE-07 | **Routing lives in Moon KDS, not Square.** Adding, removing or reassigning a tablet needs no change in Square POS settings | P0 | ✘ | Decided (D-011) |
| ~~FR-RTE-08~~ | ~~Optional "Square-routed" mode (one Square printer station per tablet, Fresh-style)~~. **Dropped by D-011:** Moon KDS handles all routing | — | ✔ | Dropped |
| FR-RTE-09 | **Master KDS tablet owns routing.** One tablet is designated master. Routing is set and handled there, and every change it accepts is published as a versioned `ConfigChanged` event to all tablets. If the master is offline, tablets keep routing with the last synced rules. Another tablet can be promoted to master from the admin screen (PIN) | P0 | ✘ | Decided (D-011) |
| FR-RTE-10 | **Routing exposed to the web:** the master tablet mirrors its current routing rules to the cloud, so they can be **viewed and changed remotely** from the web dashboard. A remote change goes cloud → relay → master tablet, which validates it, applies it and publishes it as the next routing version. The dashboard shows whether each change is *pending*, *applied* (with version) or *rejected* (with reason), plus the change history (who, when, before/after) | P0 | ✘ | Decided (D-011) |
| FR-RTE-11 | **Remote change safety:** remote edits need dashboard login (owner/admin role). Conflicting edits are resolved by the master in arrival order against the version they were based on (a stale edit is rejected and shown, never silently merged). Any routing version can be rolled back from the tablet or the web | P0 | ✘ | Draft |
| FR-RTE-12 | **Offline behaviour:** while the shop or the master is offline, remote edits queue in the cloud as *pending* and apply when the master reconnects. Routing on the floor never waits on the cloud | P0 | ✘ | Draft |
| FR-RTE-13 | **Fix routing mid-service without the Terminal:** from any tablet, staff can move a misrouted item or ticket to another station in two taps, and the owner can fix the rule itself on the master tablet or from Moonbase, effective within seconds. Nothing is ever changed on the Square Terminal, which stays free for taking orders. **Fixes a Fresh pain point (Q-BENCH-1).** | P0 | ✘ | Draft |

### 4.3 Display & interaction (UI)
| ID | Requirement | Pri | Fresh | Status |
|---|---|---|---|---|
| FR-UI-01 | Ticket grid (tiles) layout, plus an optional rail/list layout | P0 | ✔ | Draft |
| FR-UI-02 | Elapsed-time timer per ticket that turns **yellow, then red** after set times (e.g. 3 and 5 min), with the thresholds **configurable per Square category** (and optionally overridden per station). A ticket holding several categories takes the **shortest** threshold among the items shown at that station, and each item can show its own colour (confirmed by owner, 2026-12-27). **Used daily in Fresh (Q-BENCH-1).** | P0 | ✔ | Draft |
| FR-UI-03 | Bump a whole order with one tap; check off single items by tapping an item (see FR-UI-16 for Expo). **Used daily in Fresh (Q-BENCH-1).** | P0 | ✔ | Draft |
| FR-UI-04 | Recall / undo the last N bumped orders (at least the last 20, or last 30 min). **Used daily in Fresh (Q-BENCH-1).** | P0 | ✔ | Draft |
| FR-UI-05 | Highlight modifiers, allergies and notes (e.g. "OAT", "EXTRA HOT", allergy keywords in red), driven by the formatting rules in §4.8 | P0 | ✔ | Draft |
| FR-UI-06 | Show order number or customer name, source (in-store, online, delivery) and dine-in or to-go | P0 | ✔ | Draft |
| FR-UI-07 | All-day counts: running totals of items outstanding (e.g. "6× Oat Latte") | P1 | ✔ | Draft |
| FR-UI-08 | Audible chime on a new order, **only on the tablets whose station receives items from it** (no sound elsewhere), with the sound configurable per station. **Used daily in Fresh (Q-BENCH-1).** | P0 | ✔ | Draft |
| FR-UI-09 | Item consolidation: identical items with identical modifiers grouped as "2×" | P1 | ✔ | Draft |
| FR-UI-10 | Mark in progress / started (e.g. tap the header), visible to other stations | P1 | ~ | Draft |
| FR-UI-11 | Prioritise or rush a ticket; pin it to the front | P2 | ? | Draft |
| ~~FR-UI-12~~ | Hardware bump bar / keypad / arcade-button support. **Parked (D-016)**, see §11.1 | — | ✔ | Parked |
| FR-UI-13 | Status bar on every screen showing connectivity (LAN peers, cloud, Square) at all times | P0 | ~ | Draft |
| FR-UI-14 | Dark theme by default, large touch targets (≥ 48 dp, ideally 64 dp), readable from 1.5 m | P0 | ✔ | Draft |
| FR-UI-15 | **Pan and zoom the queue:** staff can scroll (pan) through every open order in the station's queue and pinch to zoom out to see more tickets at once or in to read one. Orders are always sorted **by the time they came in, oldest first**. A recalled order goes back to its original place in that order. **Used daily in Fresh (Q-BENCH-1).** | P0 | ✔ | Draft |
| FR-UI-16 | **Item-level check-off at Expo:** Expo checks off individual items as they come out (e.g. the food when it arrives), and items bumped at a prep station show as ready on Expo. **Clearing the whole ticket is always an explicit action** (a tap on the ticket header); checking off items never clears it on its own. When every item is checked off, the ticket shows clearly that it is complete and ready to clear. Clearing it while items are still unchecked asks for confirmation (owner decision, 2026-12-27). Checked items stay visible (struck through) until the ticket clears, and any check-off can be undone. **Used daily in Fresh (Q-BENCH-1).** | P0 | ✔ | Draft |
| FR-UI-17 | **Dense ticket layout:** tickets size to their content (a one-drink ticket is short), so many more fit on screen than in Fresh. Ticket width, text size and density are adjustable per station, and the default must show at least 8 typical tickets on the shop's **10.1" 1280×800** tablets (§8). **Fixes a Fresh pain point (Q-BENCH-1).** | P0 | ~ | Draft |
| FR-UI-18 | **Off-screen counter:** whenever tickets are off screen, a large badge on that edge shows **how many** (e.g. "+12 →") and the age of the oldest one hidden, coloured by the same yellow/red thresholds. Tapping it scrolls there. **Fixes a Fresh pain point (Q-BENCH-1).** | P0 | ✘ | Draft |
| FR-UI-19 | **"Why isn't this here?" diagnostics:** on any tablet, staff can look up an order and see where each item was routed and why (the rule that matched), and which tablets have it. Every tablet continuously compares its copy with its peers; if it is behind or differs, it says so on screen ("missing 3 updates from Expo, catching up") instead of silently showing less. Connection problems and routing causes are named in plain words. **Fixes a Fresh pain point (Q-BENCH-1).** | P0 | ✘ | Draft |
| FR-UI-20 | **Choose what a ticket shows:** per station, hide fields nobody uses (e.g. POS device name, ticket headers, unused order details) and set the text size, so the important lines are large. The same applies to anything Moon KDS prints (labels, FR-LBL-01). **Fixes a Fresh pain point (Q-BENCH-1).** | P0 | ~ | Draft |
| FR-UI-21 | **Forgiving taps:** the whole item row, full width and at least 64 dp tall, is the tap target for checking off an item, and the whole ticket header for the ticket. No small checkboxes or precise taps. Every check-off shows a short undo (FR-UI-04). This is the chosen alternative to physical buttons (D-016). **Fixes a Fresh pain point (Q-BENCH-1).** | P0 | ~ | Draft |

### 4.4 Cross-device sync (SYN)
| ID | Requirement | Pri | Fresh | Status |
|---|---|---|---|---|
| FR-SYN-01 | A bump, recall or start on any tablet shows on all tablets within **500 ms (p95)** over LAN | P0 | ~ | Draft |
| FR-SYN-02 | Sync works over the LAN **without internet** | P0 | ✘? | Draft |
| FR-SYN-03 | Sync falls back to the cloud relay when the LAN path fails (e.g. a tablet on a different SSID) | P1 | ✔ | Draft |
| FR-SYN-04 | A tablet that reboots or rejoins catches up to the full current state automatically, with no operator action | P0 | ✔ | Draft |
| FR-SYN-05 | Conflicting actions (two tablets bump or recall the same ticket at once) resolve deterministically, and every tablet ends up in the same state | P0 | ? | Draft |
| FR-SYN-06 | Devices discover each other automatically on the LAN (mDNS), with manual IP entry as a fallback | P0 | ~ | Draft |

### 4.5 Customer-facing (CUS)
| ID | Requirement | Pri | Fresh | Status |
|---|---|---|---|---|
| ~~FR-CUS-01~~ | Customer order-status board. **Parked as a phase two candidate (D-024)**, see §11.2 | — | ✔ | Parked |
| ~~FR-CUS-02~~ | "Your order is ready" text. **Parked as a phase two candidate (D-024)**, see §11.2 | — | ✔ | Parked |

### 4.6 Statistics & cloud (STA)
| ID | Requirement | Pri | Fresh | Status |
|---|---|---|---|---|
| FR-STA-01 | Record a timestamp for every lifecycle event (received, displayed, started, item bumped, station bumped, expo bumped, recalled) | P0 | ✔ | Draft |
| FR-STA-02 | Events are kept on the devices while offline and uploaded once connectivity returns, **with no loss** (the full rules are NFR-REL-07) | P0 | ? | Draft |
| FR-STA-03 | Dashboard (in Moonbase, §7.4.4): average and p90 ticket time by station, hour and day; orders per hour; item mix; slowest items | P1 | ✔ | Draft |
| FR-STA-04 | Export to CSV | P2 | ✔ | Draft |
| FR-STA-05 | Live view of current queue depth and ticket ages from anywhere (owner on phone) | P2 | ? | Draft |

### 4.7 Configuration & admin (ADM)
| ID | Requirement | Pri | Fresh | Status |
|---|---|---|---|---|
| FR-ADM-01 | Pair a new tablet by scanning a QR code or entering a PIN shown on an existing tablet or the dashboard | P0 | ~ | Draft |
| FR-ADM-02 | Admin settings behind a PIN | P0 | ✔ | Draft |
| FR-ADM-03 | Config is versioned and synced (local and cloud), so a replacement tablet comes up fully configured | P0 | ✔ | Draft |
| FR-ADM-04 | Kiosk mode: app starts on boot, staff can't leave it, and it stays awake | P0 | ~ | Draft |
| FR-ADM-05 | Square OAuth connection is managed from the dashboard, using Moon KDS's **own Square app with read-only scopes**, separate from Moonbase's Square access (§7.4.5) | P0 | ✔ | Draft |
| FR-ADM-06 | Guided setup checklist for ingest tablets: Device MAC, static IP / DHCP reservation, battery-optimisation exemption, Square printer station test print | P0 | ~ | Draft |

### 4.8 Custom ticket formatting (FMT)
Staff need to spot certain options at a glance, e.g. **decaf** or **dark roast** espresso, or **oat** vs
**almond** milk. Formatting is configured on a settings screen (and on the dashboard) as a list of **rules**.

| ID | Requirement | Pri | Fresh | Status |
|---|---|---|---|---|
| FR-FMT-01 | **Settings screen for formatting rules** (behind the admin PIN): create, edit, reorder, enable/disable and delete rules | P0 | ~ | Draft |
| FR-FMT-02 | **Rule match** on any of: modifier (e.g. "Decaf", "Oat Milk"), modifier group (e.g. "Milk"), item, category, keyword in notes, order type/source. Match by Square catalog ID when known (API path), **and** by normalised name (printer path), with case- and whitespace-insensitive matching and an optional regex | P0 | ✘ | Draft |
| FR-FMT-03 | **Rule styles:** text colour, background/pill colour, bold, uppercase, larger font, icon/badge (e.g. ☕ DECAF), border or tint on the whole item or the whole ticket, optional blink for critical rules (e.g. allergies) | P0 | ~ | Draft |
| FR-FMT-04 | **Rename / abbreviate / hide:** display "Oat Milk" as "OAT", hide noise modifiers such as "Regular" or "Whole Milk (default)", and set the modifier order (e.g. shots → milk → syrup → temp) | P0 | ~ | Draft |
| FR-FMT-05 | **Scope:** each rule applies to all stations or to selected stations or tablets (e.g. milk colours only on the bar) | P0 | ✘ | Draft |
| FR-FMT-06 | **Conflict resolution:** rules have an explicit priority. When several match, styles merge in priority order (highest wins per property) | P0 | ✘ | Draft |
| FR-FMT-07 | **Live preview** in the editor with a sample ticket and real recent tickets | P0 | ✘ | Draft |
| FR-FMT-08 | **Option picker** built from the Square catalog (API path) and from modifier names seen on recent tickets, so staff pick "Almond Milk" from a list instead of typing it | P1 | ✘ | Draft |
| FR-FMT-09 | **Accessibility:** colour is never the only signal. Every colour rule also gets text or a badge; the palette is colour-blind safe and legible on the dark theme (≥ 4.5:1 contrast check in the editor) | P0 | ✘ | Draft |
| FR-FMT-10 | **Rules sync** to all tablets as versioned `ConfigChanged` events, work offline, and can be exported/imported as JSON (back up and share between shops) | P0 | ✘ | Draft |
| FR-FMT-11 | **Item-level styles:** e.g. tint all iced drinks blue, or flag items with 3+ modifiers as "complex" | P1 | ✘ | Draft |
| FR-FMT-12 | **Day-one presets (decided, D-009): milk types and espresso types only.** Each milk option gets its own colour (e.g. oat, almond, soy, coconut, skim, half & half). Each espresso option gets its own colour (e.g. decaf, half-caf, dark roast, other house espresso options). The exact list comes from the shop's Square modifier groups. Other presets (extra shot, iced, allergy keywords) ship disabled | P0 | ✘ | Decided |
| FR-FMT-13 | **Sound or attention rules:** a matching item can trigger a distinct chime (e.g. allergy) | P2 | ✘ | Draft |

Example rule set (starter preset sketch):

| Match | Display as | Style |
|---|---|---|
| Modifier "Decaf" | `DECAF` | purple pill, white bold text |
| Modifier "Half Caf" | `½ CAF` | purple outline pill |
| Modifier "Dark Roast" (espresso group) | `DARK` | dark-brown pill, cream text |
| Modifier "Oat Milk" | `OAT` | amber pill |
| Modifier "Almond Milk" | `ALMOND` | tan pill with ◆ badge |
| Modifier "Soy Milk" | `SOY` | green pill |
| Modifier "Whole Milk" | *(hidden, default)* | — |
| Notes contain "allerg", "nut", "gluten" | as typed | red tint on the whole ticket + ⚠ badge, blink 3 s |

### 4.9 Ticket timing and label printing (FIRE, LBL)
*Source: discussion with Ming, 2026-12-26.* The main pain today is **label printer lag**. ⚠ Statements about Square
and Star behaviour in this section are **to be verified** in the spikes listed.

#### 4.9.1 Fire tickets before payment ("Send and Stay")
- ⚠ *To verify:* Square's **Send & Stay** (Quick Service mode, Open Checks on, a "Stay" button added to checkout) reportedly fires
  tickets to printers and KDS **before** payment on Square Terminal. It may need **Square Plus or Premium (~$49/mo)**. One forum
  seller said switching modes started a Plus trial automatically.
- This removes the pay-and-tip wait from ticket time. It also means orders can change or be voided after they're fired, so the KDS must handle that.

| ID | Requirement | Pri | Fresh | Status |
|---|---|---|---|---|
| FR-FIRE-01 | Show orders **fired before payment** (Send & Stay / open checks), marked "unpaid" until payment, then cleared without moving or re-chiming the ticket | P1 | ✔ (Show Open Checks) | ⚠ Verify (S7) |
| FR-FIRE-02 | **Add-after-Stay:** items added to an already-fired check appear on the same ticket, highlighted as new, and route to their stations | P1 | ? | ⚠ Verify (S7) |
| FR-FIRE-03 | **Voids after firing:** a voided item or check is struck through with an alert on every affected station, never silently removed | P1 | ? | ⚠ Verify (S7) |
| FR-FIRE-04 | Stats record both **fired time** and **paid time**, so ticket-time reports stay comparable before and after Send & Stay | P2 | ✘ | Draft |

#### 4.9.2 Compact custom labels printed by Moon KDS
- Moon KDS owns the label layout and prints **directly to the Star label printer from an Android tablet** (StarXpand SDK).
- ⚠ *To verify:* on **continuous liner-free stock**, label length follows the printed image plus a cut command, so labels can be compact and vary in size.
- ⚠ *To verify:* Star printers often accept **one connection at a time**, so **Square should stop printing to the Star** once Moon KDS owns labels. Otherwise the two senders compete and add lag.

| ID | Requirement | Pri | Fresh | Status |
|---|---|---|---|---|
| FR-LBL-01 | Moon KDS renders drink labels from its own **template** (item, modifiers with the FMT abbreviations, customer name, ticket #, "n of m" for multi-drink orders) | P1 | ~ | Decided (D-014) |
| FR-LBL-02 | Each label printer has **one designated tablet**, connected by **USB-C** (D-029), that prints straight to it via the StarXpand SDK, with no internet needed. Other tablets' labels reach it over the LAN sync. If a tablet or printer fails, its labels can go to the other printer | P1 | ✘ | ⚠ Verify (S8) |
| FR-LBL-03 | **Compact, variable-length labels:** length fits the content plus a cut command on continuous liner-free stock | P1 | ✘ | ⚠ Verify (S8) |
| FR-LBL-04 | **Print queue with status:** retries on failure, shows "label printing / failed / done" per drink, and offers a one-tap reprint. A failure is never silent | P1 | ✘ | Draft |
| FR-LBL-05 | **One sender at a time:** only the printer's own label tablet holds its connection. Setup checklist reminds staff to remove the Star from Square's printer stations and turn off the Square Terminal's Bluetooth printing to it | P1 | ✘ | Draft |
| FR-LBL-06 | Trigger options: print labels when the order is received (default) or when a station starts it | P2 | ✘ | Draft |
| FR-LBL-07 | **Printer keep-alive:** for a network-connected printer, label tablets send a periodic **ICMP ping** (not port 9100) and log the round-trip time. Over USB, the tablet watches the connection and reconnects by itself | P1 | ✘ | Draft |
| FR-LBL-08 | Printer health in the status bar: connected or not (last ping for a network printer), last successful print, average print latency; alert if latency goes over 3 s | P1 | ✘ | Draft |

#### 4.9.3 Wi-Fi printer checks (do these first; no code needed)
*Applies only to a printer on the network. The mC-Label3s have no Wi-Fi, and the plan is USB-C (D-029).*

⚠ *To verify:* the likely cause of the 5–10 s lag is the printer's **Wi-Fi link or power saving**. Try, in order:
1. **Ethernet** if the printer has a port.
2. A **fixed IP** (DHCP reservation).
3. Turn off **Wi-Fi power saving** in the printer's web settings.
4. Run a **continuous ping** to the printer during a rush and look for spikes or dropouts.

Ming's note: the Moon KDS tablets will probably send that periodic ping themselves to keep the printers' Wi-Fi warm (plain ICMP, not port 9100), which is FR-LBL-07.

---

## 5. Non-functional requirements

| ID | Requirement | Target |
|---|---|---|
| NFR-REL-01 | **No single point of failure on site**: losing any one tablet does not stop the others from syncing | Required |
| NFR-REL-02 | **Internet outage**: tablets keep syncing with each other, and all existing tickets stay fully workable | Required |
| NFR-REL-03 | **No data loss**: each event is durably written (SQLite WAL, fsync) before the UI acknowledges it | Required |
| NFR-REL-04 | App crash or reboot: back to the same screen and state in under 10 s | Required |
| NFR-REL-05 | Cloud outage: same behaviour as an internet outage; the shop never depends on our cloud being up | Required |
| NFR-REL-06 | Clock skew between tablets must not corrupt ordering or stats (use a hybrid logical clock) | Required |
| NFR-REL-07 | **No order history lost across a cloud or internet outage.** When the cloud comes back, it ends up with the complete history of the outage: every order, item and lifecycle event, with its original timestamps. Specifically: **(a)** every tablet keeps every event locally and deletes none until the cloud has acknowledged it, so any one surviving tablet is enough to restore the history; **(b)** on reconnect, upload resumes from the cloud's version vector, is idempotent on `event_id`, and is retried until acknowledged; **(c)** the cloud also pulls Square's orders for the outage window, so orders that never reached a tablet still appear in the history (marked as Square-only); **(d)** local storage holds at least **7 days** of events with the cloud unreachable (expected outages last hours, half a day at most), and the app warns staff and the owner well before that fills; **(e)** removing customer names and phone numbers (NFR-SEC-03) clears only those fields and never deletes the order record; **(f)** the dashboard shows "history complete up to *time*" and marks any gap still being filled | Required |
| NFR-PERF-01 | UI interaction latency under 100 ms; 60 fps scrolling with 50+ open tickets | Target |
| NFR-PERF-02 | Order showing on screen within 3 s p95 while online (FR-ORD-02); sync within 500 ms p95 on LAN (FR-SYN-01) | Target |
| NFR-SEC-01 | All LAN traffic authenticated (per-device keys issued at pairing) and encrypted (TLS or Noise) | Required |
| NFR-SEC-02 | Square tokens: the refresh token only in the cloud; the read-only access token also on the two ingest tablets (Expo, Barback), Keystore-encrypted; never on other tablets (D-021) | Required |
| NFR-SEC-03 | No customer PII kept longer than needed (keep names and phone numbers 24 h on device, configurable in the cloud) | Target |
| NFR-OPS-01 | Remote logs and crash reports; device health on the dashboard (battery, last seen, version) | Target |
| NFR-OPS-02 | Staged app updates (one tablet first), never during open hours unless forced | Target |
| NFR-COST-01 | **No new hosting:** Moon Cloud runs on the existing Moonbase EC2 and Aurora. Added cost is only extra storage and traffic, under $10/month for one shop | Target |

---

## 6. Robustness & failure modes (the core of the design)

### 6.1 Where orders come from: two independent paths
Square POS on the Terminal is a closed app. Orders leave it in only two ways:

| Path | Transport | Works without internet? | Data | Recoverable? |
|---|---|---|---|---|
| **P1: Printer path** (primary) | Terminal → LAN → ingest tablet(s) emulating a network kitchen printer | **Likely**, per Fresh; ⚠ conflicting reports, so verify in M0 | Ticket as **text** (expected via the "Fresh KDS" model, D-019); bitmap plus OCR only as a contingency | No, so we add redundant ingest tablets plus P2 reconciliation |
| **P2: API path** (backup and source of truth) | Square cloud → webhooks to Moon Cloud, **and** the on-site Orders API poll | No | Fully structured | Yes, by polling since the last cursor |

How they work together:
- **Normal operation:** P1 puts the ticket on screen in about 1 s. P2 arrives a few seconds later, matches the
  ticket (FR-ORD-11), and quietly fixes any parse errors and adds structured metadata such as the customer name, source and catalog IDs.
- **Internet down:** P1 keeps feeding the KDS (if M0 confirms the Terminal still prints offline). When the internet
  returns, P2 back-fills and reconciles.
- **Printer path broken** (ingest tablet asleep or crashed, Wi-Fi glitch): the second ingest tablet covers it, and P2 back-fills anything missed within seconds while online.
- **Both down** (internet out **and** the Terminal won't print offline): fall back per Q-OFF-1.

✔ **Q-OFF-1: Fallback if both paths are down** (decided, D-013). Options considered:
- **(a) Paper fallback:** staff work from Terminal receipts. *Simplest.*
- **(b) Manual quick-entry on a tablet** from the synced Square catalog, matched to Square orders later.
- **(c) Our own POS front-end** (Mobile Payments SDK with a Square Reader). Big scope.
- ✔ **Decided (D-013): (a) paper.** Staff work from Terminal receipts if both paths are down. Revisit (b) only if M0 shows this happens often.

✔ **Q-OFF-2 resolved (D-022): cellular backup already exists.** The shop's Comcast Business modem has its own cellular backup, already connected to the UniFi Dream gateway, so a cable outage fails over to cellular with nothing new to buy. Moon KDS needs nothing special for this: it only makes outbound connections, so a changed public IP on failover doesn't matter. F1 (internet fully down) now needs both the cable line and cellular to fail. ~~Are you open to an extra cellular backup for the router (an LTE failover modem, about $10–20/mo)?~~
It covers far more outages than any software fallback and helps Square's own payments too.

### 6.2 Failure-mode table
| # | Failure | Effect | Mitigation | Req |
|---|---|---|---|---|
| F1 | Internet down | API path and cloud unreachable | Printer path keeps ingesting over the LAN; LAN sync continues; stats buffered; banner "Internet offline — printer path only"; fallback per Q-OFF-1 | NFR-REL-02 |
| F1b | Ingest tablet asleep, crashed or off Wi-Fi | Printer path partly or fully lost | Two or more ingest tablets (FR-ORD-10); foreground service (FR-ORD-13); API back-fill; **alert on every screen if no ingest printer is healthy** | FR-ORD-10 |
| F1c | Parse error | Wrong or missing item on screen | Confidence marker plus raw image (FR-ORD-12); API reconciliation overwrites it within seconds | FR-ORD-11/12 |
| F1d | Square update changes ticket layout | Parser breaks | Parser is template-driven and versioned; golden-ticket regression tests; API path keeps orders correct | FR-ORD-11 |
| F1e | Ingest tablet's IP changes | Terminal can't reach the printer | DHCP reservation + Device MAC (setup checklist); health check shows "last ticket received" | FR-ADM-06 |
| F2 | Our cloud down (internet OK) | If the cloud is the only ingest path, no new orders | **Two ingest paths**: cloud webhook receiver **and** the on-site ingest tablets polling the Square API directly (see §7.3) | NFR-REL-05 |
| F3 | Wi-Fi / LAN down, internet OK via cellular | Tablets can't see each other | Cloud relay path (FR-SYN-03) | FR-SYN-03 |
| F4 | Wi-Fi fully down | Each tablet isolated | Each keeps working on its own local state; merges on reconnect (CRDT/event log) | FR-SYN-04/05 |
| F5 | One tablet dies | Its station is gone | Any tablet takes over the role (FR-RTE-04); state lives on every device | NFR-REL-01 |
| F6 | ~~Hub tablet dies~~ | Not applicable: there is no hub (D-020) | Peer-to-peer design (§7.2); the routing master is not a runtime hub (§7.3.1) | NFR-REL-01 |
| F7 | App crash / OS reboot | Brief blackout on one screen | Boot-start, state from SQLite, catch up from peers | NFR-REL-04 |
| F8 | Duplicate / out-of-order webhooks | Duplicate tickets | Idempotent on Square order ID + version | FR-ORD-03 |
| F9 | Order edited or refunded after the ticket is shown | Staff make the wrong thing | Visible "CHANGED" or "CANCELLED" state with a chime | FR-ORD-05 |
| F10 | Tablet clock wrong | Bad ordering or stats | Hybrid logical clocks; cloud and Square timestamps used for stats | NFR-REL-06 |
| F11 | Square OAuth token expires or is revoked | Ingest silently stops | Auto-refresh; loud alert on every screen and email to owner | FR-ADM-05 |
| F12 | Router reboots and IPs change | Peers lost | mDNS rediscovery; peers identified by device key, not IP | FR-SYN-06 |

---

## 7. Architecture (proposed)

### 7.1 Overview
```
                     ┌──────────────────── Square Cloud ────────────────────┐
                     │  Orders API · Webhooks · Catalog API · OAuth         │
                     └──────┬───────────────────────────────▲───────┬───────┘
                   webhooks │                     sync up   │       │ P2: API poll
                            ▼                               │       │ (backup path)
              ┌──────────────────────────┐                  │       │
              │ Moon Cloud (Moonbase AWS)│                  │       │
              │ • webhook receiver (P2)  │                  │       │
              │ • event store / stats DB │                  │       │
              │ • config & backup        │                  │       │
              │ • relay (WebSocket)      │                  │       │
              │ • API for Moonbase UI    │                  │       │
              └──────────┬───────────────┘                  │       │
             WSS (relay, │ stats upload, config)            │       │
   ══════════════════════╪══════════ shop internet ═════════╪═══════╪══════
                         │                                  │       │
  ┌──────────────────────┴──────── shop LAN (Wi-Fi) ────────┴───────┴──────┐
  │                                                                        │
  │   ┌─────────────────┐   P1: "print" kitchen ticket (TCP 9100)          │
  │   │ Square Terminal │────────────┬───────────────────┐                 │
  │   └─────────────────┘            ▼                   ▼                 │
  │                         ┌────────────────┐   ┌────────────────┐        │
  │                         │ Ingest tablet 1│   │ Ingest tablet 2│        │
  │                         │ (Expo)         │   │ (Barback)      │        │
  │                         │ printer emu +  │   │ printer emu +  │        │
  │                         │ ticket parser  │   │ ticket parser  │        │
  │                         └───────┬────────┘   └───────┬────────┘        │
  │                                 │  OrderReceived     │                 │
  │                                 ▼  events (deduped)  ▼                 │
  │   ◀════════ peer-to-peer event-log sync (WebSocket, mDNS) ════════▶    │
  │   ┌────────┐ ┌────────┐ ┌────────┐ ┌────────┐ ┌────────┐ ┌────────┐    │
  │   │ Tab 3  │ │ Tab 4  │ │ Tab 5  │ │ Tab 6  │ │ Tab 7  │ │ Tab 8  │    │
  │   └────────┘ └────────┘ └────────┘ └────────┘ └────────┘ └────────┘    │
  │   every tablet: full replica (SQLite) + routing rules → its stations   │
  └────────────────────────────────────────────────────────────────────────┘
```
Square only knows about **one or two printers**. Moon KDS decides which tablet shows which item.

### 7.2 Sync model: replicated event log (decided, D-020)
- All state changes are **immutable events**: `OrderReceived`, `OrderUpdated`, `ItemBumped`,
  `StationBumped`, `OrderRecalled`, `ConfigChanged`, and so on. Each event carries
  `{event_id (UUIDv7), device_id, hlc_timestamp, payload}`.
- Each tablet stores the **full event log** for the business day plus a materialised view (current tickets) in SQLite.
- Sync is **anti-entropy**: peers exchange version vectors (`device_id → highest seq seen`) and send
  each other the missing events. Gossip runs over WebSocket on the LAN, and through the cloud relay when it's reachable.
- Ticket state is derived **deterministically** from the event set (a CRDT-style merge). For example, bump
  versus recall is resolved by HLC order, so every device converges no matter what order events arrive in.
- **Why not a leader/hub?** A single hub is simpler but is a single point of failure (F6), and hub
  election on flaky Wi-Fi is risky. With peer-to-peer replication, any surviving tablet carries the
  whole state. The event volume is tiny (a few thousand events a day), so a full replica on every device costs almost nothing.

✔ **Q-ARCH-1 resolved (D-020):** peer-to-peer replication, no hub tablet. Robustness is the top requirement: if any one tablet has problems (power, crash, Wi-Fi), the others keep every order and keep syncing, which maximizes the chance that orders reach the right station.

### 7.3 Order ingestion

#### 7.3.1 Printer path (P1): Square-routed vs Moon-routed
| | **Square-routed** (Fresh style) | **Moon-routed** (recommended) |
|---|---|---|
| Square printer stations | One per tablet (8 today) | **1–2 ingest stations, "all categories"** |
| Where routing lives | Square categories per printer | Moon KDS rules, synced over the LAN |
| Add or move a tablet | Edit Square on the Terminal | Pick a station on the tablet; Square untouched |
| Item- or modifier-level routing | Category only | Category, item, modifier, order type |
| Expo sees the whole order | Needs its own "all" printer | Built in |
| Terminal print load per order | Up to 8 jobs over Wi-Fi | 1–2 jobs |
| Depends on inter-tablet sync | No | **Yes** (it's P2P, local-first, and has no single point of failure, see §7.2) |
| If an ingest tablet dies | Only its station is lost | Covered by the second ingest tablet |

**Decided (D-011): Moon-routed only.** Square-routed mode (FR-RTE-08) is dropped. Routing is owned by the master KDS tablet and can be viewed and changed remotely through the cloud (FR-RTE-09..12).

How the master fits the peer-to-peer design (§7.2): the master is the **only writer of routing config**, not a runtime hub. Orders, bumps and sync still flow peer to peer, and every tablet routes locally from the replicated rules, so losing the master only pauses routing *edits*, never service.

#### 7.3.2 Printer emulation (needs the M0 spike)
- **Discovery:** answer Square's printer discovery for one supported model (Star LAN, e.g. TSP143IIILAN or TSP100IV,
  on UDP 22222, or Epson TM-m30-class), or rely on Square's "Advanced Printer Setup" by IP and skip discovery.
- **Job intake:** TCP 9100 (raw/StarPRNT/ESC-POS), plus whatever status channel the model needs (Star uses TCP 9101 status).
  The ack must look like a real printer's, or Square will show "printer error".
- **Decode:** text → parse directly with the template parser. *Contingency only, if S1 shows raster (D-019):* render to bitmap → **on-device OCR**
  (ML Kit Text Recognition, offline) → the same template parser (header, ticket #, name, order type, items, indented modifiers, notes).
- **Dedupe key:** Square ticket/order number + time window + content hash (FR-ORD-10).
- **Reconcile with P2:** match on the ticket number shown on the Square order (`ticket_name`/display number) plus time.
  Each field is tagged by source; API data wins.
- **Legal / ToS:** emulating a generic printer protocol for interoperability is our working assumption. We **do not**
  use or imitate the "Fresh KDS" model. ⏸ **Q-LEGAL-1:** Square seller ToS check, **deferred to a later phase** (D-023).

#### 7.3.3 API path (P2)
1. **Cloud webhook:** Square webhook (`order.created`, `order.updated`, `order.fulfillment.updated`, `payment.*`)
   → Moon Cloud → fetch full order → `OrderReceived` event → pushed to tablets over the relay.
2. **On-site poll:** one or more tablets marked "ingestor" poll the Square
   Orders API (`SearchOrders`, updated since the last cursor) every 2–5 s while online, and write the same `OrderReceived` events.
   This keeps orders flowing **when our cloud is down but the internet is up** (F2).
- Both paths produce events keyed on `square_order_id + version`, so duplicates collapse (FR-ORD-03).
- ✔ **Q-ARCH-2 resolved (D-021):** the **read-only** Moon KDS Square token (D-018) lives on the **Expo and Barback** ingest tablets only, encrypted with the Android Keystore. No separate on-site box, which would be one more device that can fail.
  - The cloud holds the refresh token and delivers each new access token to the two ingest tablets over the encrypted, authenticated sync/relay channel. Square access tokens last about 30 days, far longer than the expected outages, so a cloud outage never stops the poll.
  - Other tablets never receive the token. A lost or replaced ingest tablet is removed from the device list, and the token can be revoked in Square at any time without touching Moonbase.
- Check during the Square API spike: polling rate limits and the real webhook latency.

### 7.4 Cloud component (Moon Cloud)
Moon Cloud runs on the **existing Moonbase AWS stack** (D-017). It adds no new hosting.
The shop never depends on it: tablets treat it as one more peer, and NFR-REL-07 covers catching up after an outage.

#### 7.4.1 What it does
- Receives Square's order webhooks and fetches the full order (P2), and back-fills Square's orders after an outage (NFR-REL-07c).
- Stores the long-term event log, the order history and stats.
- Keeps the master copy of settings (routing mirror, formatting rules) and their history.
- Relays sync frames between tablets that can't reach each other on the LAN (WebSocket).
- Device registry and health; pairing support. (Ready texts are a phase two candidate, §11.2.)
- Serves an **internal API to Moonbase**, which owns every web screen (§7.4.4).

#### 7.4.2 Hosting
- **Service:** a Kotlin/Ktor server (`cloud-server`), built as **its own Docker image** and added as a **separate container** to the Docker Compose deploy on the Moonbase EC2 instances: one on **staging**, one on **production**. It restarts and deploys independently of Moonbase.
- **Why Ktor and not the Moonbase Python backend:** the server reuses the pure-Kotlin core (events, HLC, fold, ticket parser, reconciliation) unchanged, so the cloud computes exactly what the tablets compute (§7.5.4).
- **Isolation on a shared box:** Compose memory and CPU limits on the container and a capped JVM heap, so a KDS problem can't starve Moonbase. A health check and `restart: unless-stopped`.
- **Network (Q-CLOUD-3):** public HTTPS reaches each instance through its DNS, then the **Nginx** already running on that EC2 instance. Nginx splits out the KDS requests and proxies them to the `cloud-server` container over the Compose network:
  - **Staging:** a Cloudflare DNS name points at the staging EC2 instance.
  - **Production:** the domain bought for Moonbase points at the production EC2 instance.
  - **Routing:** a `/kds/` path prefix on the existing host names (recommended), so no new DNS records or certificates are needed. A `kds.` subdomain is the alternative if the path gets in Moonbase's way.
  - **Under `/kds/`:** `/kds/square/webhook` for Square (sandbox on staging, production on production), `/kds/relay` for the tablets' WebSocket, and `/kds/health` for uptime checks. The internal API is **not** exposed through Nginx; Moonbase reaches it only on the Compose network.
  - **Nginx settings for the relay:** pass the WebSocket `Upgrade` and `Connection` headers, and raise `proxy_read_timeout` well above the 1 s heartbeat (e.g. 1 h). If Cloudflare proxies staging traffic, its idle timeout is not a problem, because the heartbeat keeps the connection busy.
  - **Webhook signatures:** Square signs each webhook with the exact public URL, so Nginx must keep the host and path unchanged (`proxy_set_header Host`, `X-Forwarded-Proto`) for the HMAC check to pass.
- **Coupling trade-off:** a bad Moonbase deploy, an EC2 restart or a busy Aurora cluster takes Moon Cloud down too. This is accepted because the shop runs without the cloud and loses no history (NFR-REL-05, NFR-REL-07). Moonbase deploys should leave the KDS container running where possible.
- **Region:** whatever Moonbase uses. Relay latency matters little since the relay is only a fallback.

#### 7.4.3 Storage
- **Database:** the existing **managed Postgres (Aurora)** cluster, with a **separate `kds` schema** and its **own database user**. Moonbase's schemas are untouched. **Staging has no Aurora:** Moonbase staging runs Postgres as a container on the staging EC2 instance, deployed by hand (side-loaded) so schema changes and tests are quick. Moon Cloud staging uses a `kds` schema in that same Postgres container (Q-CLOUD-2). Staging data is disposable: no backups, and it can be reset at any time. The same migrations run on both, so staging also tests each migration before it reaches Aurora.
- **Migrations:** owned by `cloud-server` (e.g. Flyway), run on container start, only inside the `kds` schema.
- **Tables (proposed):**
  - `events`: append-only copy of the tablets' log, primary key `event_id`, with device, seq, HLC, type and JSON payload. Inserts are idempotent (`ON CONFLICT DO NOTHING`), which is what makes re-uploads safe.
  - `device_cursors`: the cloud's version vector, i.e. the highest seq received per device; the upload resumes from here.
  - `orders`, `order_items`, `ticket_timings`: read models folded from `events` by the shared core, used by stats and Moonbase.
  - `square_orders`: Square's own copy of each order (webhook, fetch, outage back-fill), linked to `orders`; orders only Square has are flagged.
  - `config_versions`: every routing and formatting change, with who made it and when.
  - `devices`: registry, pairing public keys, last seen, app version, battery.
- **Size:** small. At roughly 500 orders a day, 10 events an order and 1 KB an event, about 5 MB a day, or 2 GB a year, so history is kept **indefinitely**.
- **Backups:** Aurora's automated backups with point-in-time restore cover the `kds` schema with no extra setup. Confirm the retention period covers at least 7 days. Add a periodic logical export of the `kds` schema (e.g. weekly `pg_dump` to S3) so KDS data can be restored on its own without rolling back Moonbase. The tablets' local logs are a last-resort source for recent events.
- **Privacy:** customer names and phone numbers are cleared from `orders` and event payloads after the retention period (NFR-SEC-03). Order records stay.
- **Secrets:** the Square access and refresh tokens and the DB password are kept in AWS Secrets Manager or SSM Parameter Store (or the stack's existing secret store), never in the image or the Compose file. Tokens are encrypted at rest.

#### 7.4.4 Dashboard and every web screen: in Moonbase
All cloud UI is built **inside the Moonbase app** (Python backend, React/TypeScript front end), not as a separate dashboard. "Dashboard" in this doc means these Moonbase pages (D-017). They cover:
- **Stats** (FR-STA-03..05): ticket times, orders per hour, item mix, live queue.
- **Remote routing and formatting** (FR-RTE-10..12, FMT): view and edit, with pending/applied/rejected status.
- **Device health and monitoring** (NFR-OPS-01): last seen, version, battery, sync lag, the "history complete up to" marker (NFR-REL-07f), webhook and upload health.
- **Admin:** pairing codes (FR-ADM-01), the Square connection (FR-ADM-05).

How Moonbase talks to Moon Cloud:
- **Reads** (stats, history, health): the Moonbase backend reads **read-only views** in the `kds` schema through a read-only database role. That's simple and fast for reporting, and Moon Cloud stays the only writer.
- **Writes** (routing and formatting edits, pairing, Square connection): the Moonbase backend calls the **`cloud-server` internal API** over the Compose network with a service token, passing the signed-in Moonbase user and role. `cloud-server` turns each change into a signed event and relays it to the master tablet. Moonbase never writes to the `kds` schema directly.
- **Login and roles:** Moonbase's own login. Owner/admin roles gate remote edits (FR-RTE-11).

#### 7.4.5 Square access: separate from Moonbase (D-018)
- Moonbase already has Square API access for managing items. **Moon KDS does not reuse it**: no shared application, token, webhook subscription or code path.
- **Own Square application:** a separate app in the Square Developer Dashboard ("Moon KDS"), with its own application ID, secret, webhook subscriptions and signature key. A sandbox app for staging, a production app for production.
- **Own, read-only permissions:** the shop's Square account authorizes the app through **OAuth with only the scopes Moon KDS needs**:
  - `ORDERS_READ` for orders, webhooks, the poll and the outage back-fill;
  - `ITEMS_READ` for catalog categories and modifiers, used by routing and formatting rules;
  - `MERCHANT_PROFILE_READ` for locations;
  - `PAYMENTS_READ` only if the `payment.*` webhooks turn out to be needed.

  No write scopes, so Moon KDS can never change items, prices or orders. If a later feature needs to write (e.g. marking an order ready in Square), that scope is added deliberately and recorded here.
- **Why OAuth and not the app's personal access token:** a personal access token carries the full permissions of the account, while an OAuth token is limited to the scopes granted. ⚠ *To verify in M0:* that a second OAuth app can be authorized on the same seller account alongside Moonbase's, and that the scopes above cover the Orders, Catalog and webhook calls.
- **Managing it:** permissions are seen and revoked in the shop's Square account (*Apps*) without touching Moonbase. The token is refreshed automatically (F11) and stored in the secret store (§7.4.3).
- **Tablets:** the on-site poll (P2) uses the same read-only Moon KDS token, which limits the damage if a tablet is lost (see Q-ARCH-2, NFR-SEC-02).

#### 7.4.6 Monitoring and alerts
- Shown in Moonbase (above), plus alerts sent outside the stack, so they still arrive when the EC2 box is down:
  - an uptime check on the public health endpoint;
  - no Square webhook received during open hours for 15 minutes while the tablets report new orders;
  - a tablet not seen for 10 minutes during open hours;
  - upload backlog older than 1 hour once the cloud is reachable;
  - the database backup or `kds` export failing.
- Container logs go to the stack's existing log destination (e.g. CloudWatch).

### 7.5 Android app: technology choice

#### 7.5.1 What the stack must do well (from the requirements)
1. **Raw networking:** a TCP 9100 server and UDP discovery responder for printer emulation (FR-ORD-09); LAN WebSocket server and client; mDNS.
2. **Always on in the background:** a foreground service that keeps the printer listener and sync engine alive when the screen sleeps (FR-ORD-13), plus boot start and kiosk / Device Owner (FR-ADM-04).
3. **Hardware input:** keyboard **and gamepad** key events, long-press, and focus handling (FR-INP-*). *Parked (D-016), but Kotlin keeps the option open.*
4. **On-device OCR**, only as a contingency if tickets turn out to be raster (ML Kit, offline; D-019).
5. **Rendering:** smooth with 50+ tickets and many styled pills (FMT) on a cheap tablet.
6. **A deterministic, heavily tested core:** event log, HLC, reducers, sync protocol, ticket parser and formatting rules engine. Ideally shared with the cloud.
7. Maintainable by a small team for years, with good tooling and AI-assist support.

#### 7.5.2 Options compared
Score: ●●● strong · ●● adequate (some extra work) · ● weak (significant custom native work) · ✘ not possible

| Criterion | **Kotlin native** (Jetpack Compose) | **Kotlin Multiplatform** (shared core + Compose) | **React Native** (TypeScript, New Architecture / Expo) | **Flutter** (Dart) | **.NET MAUI** (C#) | **Web / PWA** in a kiosk browser (or Capacitor) | **Java native** (Views) |
|---|---|---|---|---|---|---|---|
| TCP 9100 server / UDP discovery | ●●● platform APIs | ●●● | ●● community libs (`react-native-tcp-socket`, `-udp`); custom native module for anything unusual | ●●● `dart:io` sockets built in | ●●● .NET sockets | ✘ browsers cannot listen on sockets (Capacitor: native plugin needed) | ●●● |
| mDNS (NsdManager) | ●●● | ●●● | ●● `react-native-zeroconf` | ●● `nsd` / `multicast_dns` | ●● bindings | ✘ | ●●● |
| Foreground service, survives screen off | ●●● | ●●● | ● JS runtime is unreliable in the background; ends up needing a native Kotlin service anyway | ●● `flutter_foreground_task`, background isolate | ●● | ✘ | ●●● |
| Kiosk / Device Owner / boot start | ●●● | ●●● | ●● native module | ●● plugin / native code | ●● | ● managed browser kiosk only | ●●● |
| Keyboard **+ gamepad** input | ●●● full `KeyEvent` / `InputDevice` | ●●● | ● keyboard via lib; **gamepad needs a custom native module** | ●● keyboard good; gamepad via plugin | ●● | ●● Keyboard + Gamepad API in Chrome | ●●● |
| On-device OCR (ML Kit) | ●●● first-party | ●●● | ●● wrapper libs | ●● `google_mlkit_text_recognition` | ● | ● (Tesseract.js, slow) | ●●● |
| UI performance on cheap tablets | ●●● | ●●● | ●● good with the New Architecture; long lists need care | ●●● | ●● | ●● | ●● verbose |
| Dev speed / UI iteration | ●● | ●● | ●●● fast refresh, huge ecosystem | ●●● hot reload | ●● | ●●● | ● |
| Over-the-air updates without the Play Store | ●● self-hosted APK updates via Device Owner | ●● | ●●● EAS Update / CodePush for JS changes | ●● (Shorebird) | ● | ●●● instant | ●● |
| Share core logic with the cloud | ●● (Ktor server in Kotlin) | ●●● **same code** on device and server | ●●● TypeScript on device, Workers and dashboard | ● Dart servers are niche | ●● ASP.NET | ●●● | ●● |
| Share UI with the web dashboard | ✘ | ● (Compose for Web, immature) | ●● React concepts, separate components | ●● Flutter Web (meh for dashboards) | ● | ●●● same app | ✘ |
| Testability of the sync core (deterministic simulation, property tests) | ●●● JVM tests, Kotest | ●●● | ●● Jest + fast-check | ●● | ●● | ●● | ●● |
| Native code needed for *our* requirements | none | none | **many modules** (service, sockets, gamepad, kiosk, maybe OCR) | some plugins | some | **most features impossible** | none |
| Long-term risk | low (Google first-party) | low–med (KMP stable; Compose MP newer) | med (dependency churn, RN upgrades) | low–med | med–high (MAUI maturity) | low for UI, but disqualified for ingest | low, but legacy style |
| iOS later (non-goal) | ✘ | ●● | ●●● | ●●● | ●● | ●●● | ✘ |

#### 7.5.3 Takeaways
- **Web/PWA is out** for ingest and sync tablets (no listening sockets, no background service). It could still serve a read-only customer status board (FR-CUS-01) or the dashboard.
- **React Native** is excellent for typical app UIs, but this project's hardest parts (socket server, always-on service, gamepad input, kiosk, possibly OCR) all sit **outside** what RN does natively. We would write and maintain those in Kotlin anyway, then bridge them into JS, with **two languages and a bridge in the critical path**. Its strongest advantages (OTA updates, TypeScript shared with a web dashboard) are real but don't outweigh this.
- **Flutter** is the strongest cross-platform option here (sockets built in, good performance, good keyboard handling), but it still needs plugins for the service, kiosk and gamepad, and Dart is weak for sharing logic with the cloud.
- **Kotlin native** has zero gaps against the requirements. Every hard requirement is a first-party Android API.

#### 7.5.4 Recommendation
**Kotlin, with Jetpack Compose for the UI, and the core as a Kotlin Multiplatform (pure Kotlin) module.**
- `core-*` modules (events, HLC, reducers, sync protocol, ticket parser, formatting rules engine) are pure Kotlin with no Android
  dependencies. They're unit- and simulation-tested on the JVM, and **reused unchanged in the cloud server (Ktor)**, so reconciliation and stats use the
  exact same logic as the tablets.
- The Android app is a thin shell: Compose UI, foreground service, sockets, NsdManager, input, ML Kit.
- **Web dashboard:** built inside the existing **Moonbase** app (Python backend, React/TypeScript front end), reading from Moon Cloud (§7.4.4). The UI isn't shared with the tablets, which is fine because a dashboard and a KDS screen are different products.
- The cloud server is **Ktor in its own container on the Moonbase EC2 instances** (D-017), so it shares the Kotlin core.
- Runner-up: **Flutter**, if fast UI iteration or iOS ever becomes more important than first-party Android access.

Implementation notes:
- Min SDK 26 (Android 8), target the latest version.
- **SQLite** through SQLDelight (multiplatform), so the cloud and tests can share schema and queries.
- **Ktor** embedded server and client for LAN WebSockets, and **NsdManager** (mDNS) for discovery.
- Foreground service keeps the printer listener and sync engine alive. `BOOT_COMPLETED` starts the app, and lock-task (kiosk) mode is set up through Android Device Owner provisioning.
- Module layout (proposed):
  `core-model` (events, reducers, HLC) · `core-sync` · `core-format` (rules engine) · `core-ticket` (printer-stream parser) ·
  `android-ingest` (printer emulation, ticket parser, Square poll) · `data` (SQLDelight) · `ui-kds` · `ui-admin` · `app` · `cloud-server`.

✔ **Q-TECH-1 resolved (D-008):** Kotlin native + a shared Kotlin core. The owner has no language preference.

### 7.6 Data model (sketch)
```
Order        { id, square_order_id, square_version, display_number, customer_name,
               source, fulfillment_type, pickup_at, created_at, notes, state }
LineItem     { id, order_id, catalog_item_id, name, qty, modifiers[], note, station_ids[], state }
Station      { id, name, routing_rules[], timer_thresholds, sound, layout }
FormatRule   { id, priority, enabled, scope (all | station_ids[] | device_ids[]),
               match { kind: modifier|modifier_group|item|category|note_keyword|order_type,
                       catalog_id?, name_normalised?, regex? },
               style { text_color?, bg_color?, bold?, uppercase?, size?, badge?, tint: item|ticket?, blink_s? },
               display { rename?, hide?, sort_rank? }, sound? }
// KeyMapping is parked with physical input (D-016, §11.1)
Device       { id, name, public_key, assigned_station_ids[], role_flags (ingestor, expo…) }
Event        { event_id, device_id, hlc, type, payload }   // the only thing that is synced
```
Order states: `NEW → IN_PROGRESS → READY (per station) → COMPLETED (expo)`, plus `CANCELLED`, and `RECALLED` goes back to the previous state.

---

## 8. Hardware

| Item | Proposal | ❓ |
|---|---|---|
| Tablets | **Test and master Expo tablet: Samsung Galaxy Tab A11+** (11"; Android version and resolution to confirm). It is the first device for S9 and development, and in production it is the **Expo** tablet, which is also an ingest tablet (D-015) and the **routing master** (FR-RTE-09) (D-025). **Also in use:** mostly URAO 10.1" tablets, plus **one or two Samsung Galaxy Tab S6 Lite 10.4"** (Android version and screen resolution to confirm). Confirm the exact count of each. **URAO:** **Android 16**, octa-core, 128 GB storage, **1280×800 IPS**. RAM was given as "36 GB", which is likely a mishearing; confirm the physical RAM (budget tablets often list physical plus virtual RAM). **Both models are design and test targets**: layouts must work on both screens, and S9 runs on both. Replacements should be one of these or better. Proposal: once S9 shows which model is more reliable, use that model for the two critical ingest tablets (Expo, Barback). The Samsung has a built-in battery protection limit, which is one point in its favour. Watch-outs for a budget brand, checked in S9: aggressive background-app killing, Wi-Fi drop-outs, whether Google Play services are present, hardware-backed Keystore, and charge limiting | ✔ known (Q-HW); RAM to confirm |
| Mounts | VESA or under-cabinet arms, splash-resistant cases | |
| Power | Always-on chargers; battery-protection mode (charge to 85%) where the device supports it. If the URAO has no charge limit, use a smart plug or timer to cycle charging, since a battery held at 100% all day can swell | Check in S9 |
| Network | **Existing:** Comcast Business modem with built-in cellular backup, into a UniFi Dream gateway (D-022). KDS tablets on one SSID/VLAN with client device isolation **off** and multicast (mDNS) allowed on that network; ideally a UPS on the modem and gateway | Confirm UniFi SSID settings in M0 |
| ~~Optional~~ | ~~Raspberry Pi 5 / mini-PC as an always-on peer and ingestor~~: not needed (D-021) | — |
| Label printer | **Two Star Micronics mC-Label3** (confirmed): Ethernet, Bluetooth and USB-C, no Wi-Fi. Plan: **USB-C** to a tablet beside each one (D-029), which Star documents as data plus up to 20 W of charging over one cable, with StarXpand support on Android. ⚠ To verify in S8: charging and printing together on our tablets, and the liner-free / variable-length label settings | Liner-free stock? |
| Buttons | **Parked (D-016)**, not in the MVP. Options and trade-offs are kept in §11.1 | — |

---

## 9. Milestones (draft)

| M | Scope | Exit criteria |
|---|---|---|
| M0 | **Design sign-off** (this doc) + **Square spikes** (below) | All P0 ❓ resolved; go/no-go on the printer path |

**M0 spikes** (need the real Terminal, one spare Android tablet, and a laptop on the shop LAN):
1. **S1, what does Square send?** Add emulated LAN printers and capture the bytes for a test print and real orders. Which models does the Terminal offer? Text or raster? Try in this order:
   - (a) **Impact (dot-matrix) kitchen printers, e.g. Epson TM-U220 class.** These are poor at graphics, so Square very likely sends them **plain text**. That would avoid OCR entirely. ⚠ First confirm the model is on Square's supported list for the Terminal.
   - (b) Epson thermal (TM-m30/TM-T88 class).
   - (c) Star thermal (TSP100/TSP143 LAN).
   - (d) **The "Fresh KDS" printer entry:** what does Square send to it, and how does it find the device (mDNS/Bonjour, UDP broadcast, IP)? Is there any handshake or status exchange?
   - **Every printer model the Terminal offers** gets a captured, documented sample ticket in `docs/protocols/` for posterity, whatever we end up using.
2. **S2, offline printing:** unplug the router's WAN, take orders on the Terminal in Offline Mode. Does it still print to LAN printers?
3. **S3, OCR accuracy** (contingency, only if S1 shows raster; D-019): 200+ real tickets incl. long modifier lists; target ≥ 99.5% exact line accuracy after the template parser.
4. **S4, API timing:** webhook and poll latency vs the printer path; confirm a field that reliably links a printed ticket to its Square order.
5. **S5, multi-printer behaviour:** Terminal with 2 ingest printers. Are both printed in parallel? Is there a retry if one is down? Error pop-ups on the Terminal?
6. **S6, button reliability (parked, D-016; not run for the MVP):** at the real bar location during service hours, compare wired USB, a BT keypad and an ESP32 Wi-Fi prototype. Run 1,000 presses each, including presses after 5/30/120 min idle, a microwave or blender running, and a router reboot. Measure missed and duplicate presses, latency, and reconnect time against FR-INP-16.
7. **S7, Send & Stay:** confirm whether Send & Stay works on the Terminal and whether it needs Square Plus/Premium. Check that Fresh KDS (and the printer path) receives the fired ticket, items added after Stay, and voids.
8. **S8, label printer (Star mC-Label3) over USB-C (D-029):** With the Square Terminal's Bluetooth printing off, cable a tablet to the printer. Confirm it charges and prints over one cable, and reconnects by itself after unplugging, a tablet restart and a printer restart. Then print a compact variable-length label via StarXpand, confirm the cut, and measure print latency through a rush. If USB fails: Ethernet where it can reach, or a Wi-Fi-to-Ethernet bridge (Star lists its own Wi-Fi unit, MCW10, as an option for this printer).
9. **S9, shop tablet check (Samsung Galaxy Tab A11+ first, then URAO 10.1" Android 16 and Samsung Galaxy Tab S6 Lite 10.4"):** on each model, run the app's foreground service with the printer listener (TCP 9100) and sync for a full 12 h day, screen on and plugged in, and confirm Android never kills it. Check mDNS discovery, Wi-Fi stability and reconnect, Keystore (hardware-backed or not), whether Google Play services are present, charge limiting, and rendering speed with 50+ tickets (NFR-PERF-01).

| M | Scope | Exit criteria |
|---|---|---|
| M1 | `core-model` + `core-sync`: event log, HLC, reducers, LAN sync between emulators | Property tests: random event orders converge |
| M2 | Single-station KDS UI fed by the **printer path** (ingest + parse), plus the API poll for reconciliation | Orders on screen < 2 s; bump/recall; reconciliation fixes injected parse errors |
| M3 | Multi-station routing, expo, multi-tablet LAN sync, failover, **formatting rules editor (FMT P0)** | Chaos test: kill/rejoin tablets, Wi-Fi off/on; a full rush shift run |
| M4 | Cloud: `cloud-server` container on Moonbase staging then production, `kds` schema on Aurora, webhook ingest, relay, stats upload, first KDS pages in Moonbase | Offline buffer replays with no loss: after a simulated multi-day cloud outage, the cloud's order history matches the tablets' and Square's exactly (NFR-REL-07) |
| M5 | Pilot in the shop, with Fresh KDS still running unbumped in the background as a backup (D-012); fix what the bar finds | 2 weeks with no lost tickets (cross-check against Fresh's ticket list) |
| M6 | Parity extras: all-day counts, reports (customer board and ready texts are phase two, §11.2) | Fresh parity matrix fully green for P1 |

---

## 10. Testing strategy
- **Deterministic simulation tests** for sync: N virtual devices, random network partitions, delays,
  duplicate deliveries and reboots; check that every device converges and no event is lost.
- **Property-based tests** on reducers (event order independence where required).
- **Square sandbox** integration tests; recorded webhook fixtures.
- **Outage replay test (NFR-REL-07):** run the shop simulation for several simulated days with the cloud unreachable, reboot and replace tablets during that time, then reconnect; the cloud's order history must match the union of the tablets' logs and Square's orders, with nothing missing or duplicated.
- **Chaos drills on real hardware** before the pilot: pull router power mid-rush simulation, kill the app, airplane-mode a tablet.
- **Performance test:** synthetic 150 orders/hour for 3 h on the shop's URAO 10.1" tablet (§8).

---

## 11. Future considerations (parked)

Ideas that are **not in the MVP** and not committed for later. Each keeps its research so it can be picked up again.

### 11.1 Physical input: hotkeys, bump bars and arcade buttons (INP)
> **Parked (D-016): out of scope for the MVP, and not committed for any later release either.** Kept here for reference in case it comes back. The priorities and statuses below are from before it was parked and no longer apply.

Goal: staff can bump items and orders with **big physical buttons** (arcade-style, wet-hands friendly)
without touching the screen. Touch always keeps working alongside.

| ID | Requirement | Pri | Fresh | Status |
|---|---|---|---|---|
| FR-INP-01 | Accept input from **USB HID keyboards** (wired, via USB-C OTG) and **Bluetooth HID keyboards** | P0 | ✔ | Draft |
| FR-INP-02 | Accept input from **HID gamepad/joystick encoders** (the cheap "zero-delay" USB arcade encoders appear as gamepads, not keyboards) | P0 | ✘ | Draft |
| FR-INP-03 | **Per-tablet key mapping screen** with a "press a button to assign" learn mode. Any key or gamepad button can map to any action | P0 | ~ | Draft |
| FR-INP-04 | **Actions:** next/previous ticket, next/previous item, bump selected item, bump selected ticket, **direct bump ticket by position (1–9)**, start/in-progress, recall last, undo, scroll page, toggle all-day view, rush/pin | P0 | ✔ | Draft |
| FR-INP-05 | **Visible selection cursor** (thick, high-contrast outline, readable from the button box position), with **large position numbers (1–9) on each ticket header** for direct bumps, that the buttons move. The cursor follows sensibly when tickets arrive or leave (never jumps onto a newly arrived ticket mid-action) | P0 | ✔ | Draft |
| FR-INP-06 | **Long-press and double-press** can be mapped separately (e.g. long-press "bump" = recall), with configurable thresholds | P1 | ✘ | Draft |
| FR-INP-07 | **Safety:** debounce (default 150 ms), ignore repeats while held, and a short undo toast after every hardware bump | P0 | ~ | Draft |
| FR-INP-08 | **Presets** for common layouts: 2-button (next + bump), 4-button (prev/next/bump/recall), 10-key bump bar (Fresh-style), numeric keypad | P1 | ~ | Draft |
| FR-INP-09 | Device status shown in the status bar (keyboard/gamepad connected), with an alert if a configured device disconnects | P1 | ✘ | Draft |
| FR-INP-10 | Input never leaks out of kiosk mode (no system shortcuts like Home/Alt-Tab reaching Android) | P0 | ✘ | Draft |
| FR-INP-11 | **Remote buttons:** a button box can act on any station's tickets (action sent as an event over sync), not just the tablet it's paired with | P1 | ✘ | Draft |
| FR-INP-12 | **Initial scope (D-010): only the Expo tablet gets physical buttons.** Other stations stay touch-only, but the same input stack is available to them later | P0 | — | Decided |
| FR-INP-13 | **End-to-end acknowledgement:** each press shows a result on the button box itself (LED/beeper: green = applied, red = rejected/failed) **only after** the KDS has applied the action, plus on-screen feedback. Staff never have to guess whether a press counted | P0 | ✘ | Draft |
| FR-INP-14 | **Exactly-once presses:** each press carries a device ID and sequence number. Retransmits are deduped, and nothing is replayed after a reconnect unless it's still valid (a press older than 2 s is dropped and shown red) | P0 | ✘ | Draft |
| FR-INP-15 | **Link health:** heartbeat every ≤ 1 s. A lost link is detected within 3 s and shows a loud banner on Expo ("BUTTONS DISCONNECTED — use touch") and a red LED on the box | P0 | ✘ | Draft |
| FR-INP-16 | **Reliability targets (verified in spike S6 at the real bar location):** 0 missed and 0 duplicate presses in 1,000; p95 press-to-screen latency ≤ 150 ms; **no lost first press after idle** (the main Bluetooth weakness) | P0 | ✘ | Draft |
| FR-INP-17 | **Buttons follow the Expo role:** if the Expo tablet fails and another tablet takes the role (FR-RTE-04), the button box rebinds automatically without re-pairing | P1 | ✘ | Draft |
| FR-INP-18 | **Power:** prefer mains (USB wall adapter) at the box. If battery powered, report the battery level and alert at 20% | P0 | ✘ | Draft |
| FR-INP-19 | **Touch is always the fallback.** No workflow requires the buttons | P0 | ✔ | Draft |

Hardware notes (detail in §8):
- **Arcade buttons + USB encoder** (~$15–30): the simplest option. Choose a **keyboard-mode** encoder (e.g. I-PAC-style) or a gamepad-mode encoder, since both are supported (FR-INP-01/02).
- **DIY:** an RP2040 or ESP32 board running keyboard firmware (QMK/KMK) acts as a USB or BLE keyboard. Easy to make wireless.
- **Power:** a USB-C OTG device blocks the tablet's charging port unless you use an **OTG hub with power pass-through** (verify per tablet model). Bluetooth avoids this but needs batteries or power, and adds pairing and drop-out risk.
- **Wet environment:** sealed arcade buttons or IP65 keypads; mount the box away from the steam wand.

#### 11.1.1 Wireless vs wired buttons: trade-off (Expo)
Robustness is the top priority, but the button box needs to sit at the bar, away from the Expo tablet.

| Option | How | Reliability risks | Mitigations | Location convenience | Verdict |
|---|---|---|---|---|---|
| **A. Wired USB** | Arcade buttons + USB encoder → OTG hub with power pass-through → tablet (active USB extension cable if far) | Lowest. Risks: cable damage, the hub/charging combo on some tablets, and a cable run across the bar | Cable channel / under-counter routing; test the specific hub with the specific tablet | ✘ cable tied to the tablet | Most reliable; use if S6 shows wireless isn't good enough |
| **B. Bluetooth HID keypad** (off the shelf, or DIY BLE) | Paired to the Expo tablet as a keyboard | **Highest.** First press after sleep is often lost or slow (BLE power saving); random drops/re-pairing; Android reconnect behaviour varies by tablet; batteries; 2.4 GHz congestion; **no acknowledgement** (a keyboard can't learn whether its press was applied); tied to one tablet, so it can't follow Expo failover | Disable sleep on DIY firmware; mains power; heartbeat via a "keep-alive" key; but no true ack | ✔ | Prototype only, not for production |
| **C. 2.4 GHz dongle keypad** (Logitech-style receiver) | USB receiver in the tablet | Better than BT at reconnecting, but it still occupies the USB port (OTG + power issue again), sleeps, and has no ack | — | ✔ (but dongle on tablet) | Not recommended |
| **D. Wi-Fi button box (ESP32), our own protocol** — **recommended** | Mains-powered ESP32 + arcade buttons + status LED/beeper. Talks to the KDS over the shop LAN with our authenticated protocol (presses with sequence numbers, ack, heartbeat) | Depends on Wi-Fi, but **so does the whole KDS already**, so it adds no new dependency. Custom firmware to maintain. Wi-Fi reconnect after a router reboot takes a few seconds | Ack + LED feedback (FR-INP-13); exactly-once (FR-INP-14); heartbeat + alert (FR-INP-15); no sleep (mains); **can talk to any tablet, so it follows Expo failover** (FR-INP-17); optional Ethernet (ESP32 with PoE/Ethernet) | ✔ anywhere with power | **Best reliability among wireless options**, and the only one with a real "did it work?" signal |
| **E. Hybrid** | Box D firmware also exposes **USB HID** when a cable is plugged in | Fallback if Wi-Fi is down | Same box, plug in a cable in an emergency | ✔ / ✘ | Nice-to-have on top of D |

**Recommendation:**
1. **Prototype quickly with B** (an off-the-shelf BT keypad, ~$20) to settle the button layout and workflow with staff. Treat it as disposable.
2. **Production: D**, an ESP32 Wi-Fi button box, mains powered, with acknowledged presses and status LEDs, plus E (USB fallback) if cheap.
3. **Spike S6** measures A, B and D side by side at the real bar location. If D misses the FR-INP-16 targets, fall back to A.

Why D beats Bluetooth for robustness: wireless itself isn't the main risk. The risk is **not knowing whether a press arrived**. A keyboard protocol (B, C) is fire-and-forget. Our own protocol (D) gives an acknowledgement, dedupe, link monitoring and failover, which makes failures *visible* instead of silent.

✔ **Line of sight (resolved, Q-INP-2):** the Expo screen is always visible from the button box, though sometimes just out of reach.
So positional actions ("bump ticket 3") and cursor-based actions are both safe to offer. Design for reading from a distance: large
position numbers on each ticket header and a thick, high-contrast cursor (FR-INP-05). The undo (FR-INP-07) stays as normal error recovery.

---

### 11.2 Phase two candidates
> Not needed for the first pass (D-024), but worth building later. Unlike §11.1, these are likely to come back.

| ID | Idea | Notes |
|---|---|---|
| FR-CUS-01 | **Customer status board:** a screen facing customers (a spare tablet or TV by pickup) showing names or order numbers in two columns, "In progress" and "Ready". It updates live from the KDS, so a ticket moves to Ready the moment Expo clears it | Could be a read-only peer on the LAN, so it works without internet. A web page (PWA) is enough for it (§7.5) |
| FR-CUS-02 | **"Your order is ready" text:** an SMS to the customer when Expo clears their order, if Square has a phone number | Needs a texting service (cost per message) and the internet; sent by Moon Cloud. Customer phone numbers fall under NFR-SEC-03 |
| FR-ORD-15 | **Voided and edited orders:** when an order is voided or changed in Square, update or remove it on the tablets (via the API path, since the printer path sends no change tickets to Fresh KDS today) | Phase one handles these verbally, as the shop does with Fresh today (D-028) |

---

## 12. Open questions (consolidated)

| ID | Question | Blocks |
|---|---|---|
| ~~Q-BENCH-1~~ | ✔ Resolved: daily-use features and pain points recorded in §2.3 and §4 (FR-UI-15..21, FR-RTE-13 added); no stats used today | — |
| ~~Q-A-01..06~~ | ✔ Resolved: all shop assumptions confirmed (§3). The Star label printer model is found in S8 | — |
| ~~Q-OFF-1~~ | ✔ Resolved: paper fallback (D-013) | — |
| ~~Q-ING-1~~ | ✔ Resolved: Moon KDS handles all routing, owned by the master tablet and editable remotely via the cloud (D-011) | — |
| ~~Q-ING-2~~ | ✔ Resolved: Expo and Barback are the two ingest tablets (D-015), on different power outlets (confirmed 2026-12-27) | — |
| ~~Q-ING-3~~ | ✔ Resolved: Fresh KDS keeps running in the background as a backup, with no staff bumping it; staff bump only Moon KDS (D-012) | — |
| ⏸ Q-LEGAL-1 | **Deferred to a later phase (D-023).** Square ToS check on printer emulation, especially since production relies on the "Fresh KDS" entry (D-019), which carries a third party's name in the Square UI | Later phase |
| ⏸ Q-PART-1 | **Deferred to a later phase (D-023).** Ask Square Developer Relations whether a KDS can join the partner printer/KDS integration Fresh uses (a sanctioned route with its own printer entry) | Later phase |
| ~~Q-OFF-2~~ | ✔ Resolved: already in place, Comcast Business cellular backup into the UniFi gateway (D-022) | — |
| ~~Q-ARCH-1~~ | ✔ Resolved: peer-to-peer, no hub (D-020) | — |
| ~~Q-ARCH-2~~ | ✔ Resolved: read-only token on the Expo and Barback tablets, no on-site box (D-021) | — |
| ~~Q-CLOUD-1~~ | ✔ Resolved: Ktor container on the Moonbase AWS stack, Aurora `kds` schema, UI in Moonbase (D-017) | — |
| ~~Q-CLOUD-2~~ | ✔ Resolved: no staging Aurora. Staging uses the Postgres container on the staging EC2 instance, with a `kds` schema, deployed by hand like the rest of staging | — |
| ~~Q-CLOUD-3~~ | ✔ Resolved: Cloudflare DNS for staging and Moonbase's own domain for production, each pointing at its EC2 instance; the existing Nginx routes `/kds/` to the `cloud-server` container | — |
| ~~Q-CLOUD-4~~ | ✔ Resolved: Moonbase's Square access is not reused. Moon KDS gets its own Square app and an OAuth token with read-only scopes (D-018). Still to verify in M0: a second app on the same seller account, and the exact scopes | M0 |
| ~~Q-TECH-1~~ | ✔ Resolved: Kotlin (D-008) | — |
| ~~Q-FMT-1~~ | ✔ Resolved: milk and espresso types on day one (D-009). Still to do: confirm the exact modifier lists and colours from the Square catalog | M3 |
| ~~Q-INP-1~~ | ✔ Resolved: Expo only; wireless preferred if it passes S6 (D-010) | — |
| ~~Q-INP-2~~ | Parked with physical input (D-016) | — |
| ~~Q-INP-3~~ | Parked with physical input (D-016) | — |
| ~~Q-LBL-1~~ | ✔ Resolved: Moon KDS takes over label printing; Square stops printing to the Star (D-014) | — |
| ~~Q-CUS~~ | ✔ Resolved: both parked as phase two candidates (D-024, §11.2) | — |
| ~~Q-HW~~ | ✔ Resolved: mostly URAO 10.1" Android 16, 1280×800, 128 GB (RAM to confirm), plus one or two Samsung Galaxy Tab S6 Lite 10.4" (counts and Android version to confirm). Bump bars parked (D-016). Checks in S9 | — |

---

## 13. Decision log

| Date | ID | Decision | Rationale |
|---|---|---|---|
| 2026-10-30 | D-001 | Fresh KDS is the main benchmark | Owner direction |
| 2026-10-30 | D-002 | Robustness / offline operation is the top priority, above feature breadth | Owner direction |
| 2026-10-30 | D-003 | One Square Terminal; 8 tablets now, count variable | Owner input |
| 2026-10-30 | D-004 | **Primary ingest = tablet acts as a LAN network printer for the Terminal** (like Fresh printer mode, which uses Wi-Fi/LAN, not Bluetooth). Square API is the backup and reconciliation path | Owner direction; only path that can work without internet |
| 2026-10-30 | ~~D-005~~ | ~~Do not use or imitate the "Fresh KDS" printer model~~: **superseded by D-006** | Was based on an assumed handshake or licence check, for which no evidence was found |
| 2026-10-30 | D-006 | Spike S1 captures and documents the message format of **every** printer model the Terminal offers, **including the "Fresh KDS" entry**. The production ingest format is chosen from the results (text over raster; simplest robust option) | Evidence suggests the Fresh entry is a lightly modified printer stream, probably the most decodable; decide on data, not assumption |
| 2026-11-01 | D-007 | Custom formatting rules (FMT) and physical button input (INP) are P0 requirements | Owner direction |
| 2026-11-01 | D-008 | **Kotlin** (Jetpack Compose UI + shared pure-Kotlin core, Ktor cloud) | Owner has no language preference; Kotlin has no gaps against the requirements (§7.5) |
| 2026-11-01 | D-009 | Day-one formatting presets: **milk types and espresso types** | Owner input |
| 2026-11-01 | D-010 | Physical buttons on the **Expo tablet only** to start. Wireless preferred for placement at the bar, **if** it passes the S6 reliability spike; recommended design is an ESP32 Wi-Fi box with acknowledged presses. **Parked by D-016.** | Owner input; robustness first |
| 2026-12-27 | D-011 | **Moon KDS handles all routing** (Q-ING-1). For Moon KDS, Square sends every ticket to the ingest tablets only (Fresh's own printer stations stay while it runs as a backup, D-012). Routing is set and handled on the **master KDS tablet**, and exposed to the web so it can be viewed and changed remotely through the cloud (FR-RTE-09..12). Square-routed mode (FR-RTE-08) is dropped | Owner decision (Ming) |
| 2026-12-27 | D-012 | **Fresh KDS keeps running in parallel, for now, in the background only** (Q-ING-3). It stays as a backup that no one bumps; staff bump only Moon KDS. The Square printer stations Fresh uses stay alongside the Moon KDS ingest stations, so the M0 spikes and the M5 pilot run next to it | Owner decision (Ming): "Fresh will still run, but only in the background without any people bumping it." |
| 2026-12-27 | D-013 | **Paper is the fallback** when both the printer path and the API path are down (Q-OFF-1). Manual entry (FR-ORD-07) is deferred | Owner decision (Ming): "Yeah, paper is fine as a fallback. There's no issue with that." |
| 2026-12-27 | D-014 | **Moon KDS takes over label printing** (Q-LBL-1). It prints straight to the Star from a tablet (§4.9.2), and Square stops printing to the Star. FR-LBL-* become committed scope | Owner decision (Ming): "I would prefer if MoonKDS takes over the ticket printing." (voice transcription; given in answer to Q-LBL-1) |
| 2026-12-27 | D-015 | **Expo and Barback are the two ingest tablets** (Q-ING-2). They are the only Moon KDS tablets that receive orders from the Square Terminal (as printer stations), and they share every order with the other tablets over LAN sync. They are on **different power outlets**, so one outlet failing can't take out both |  Owner decision (Ming): "Expo and Barback are the two tablets that should get all the orders from the Square Terminal." |
| 2026-12-27 | D-016 | **Physical buttons are out of scope for the MVP and parked as a future consideration** (§11.1), with no commitment to build them later. This parks the INP part of D-007 and all of D-010; touch is the only input | Owner decision (Ming) |
| 2026-12-27 | D-017 | **Moon Cloud runs on the existing Moonbase AWS stack** (Q-CLOUD-1): a separate Ktor Docker container in the Moonbase Compose deploy on the staging and production EC2 instances, with its own `kds` schema and database user on the Aurora Postgres. **All web UI (dashboard, remote config, monitoring) is built in the Moonbase app** (Python + React/TypeScript) | Owner direction (Ming): reuse existing infrastructure |
| 2026-12-27 | D-018 | **Moon KDS has its own Square application and token**, separate from Moonbase's Square access, authorized by OAuth with read-only scopes (`ORDERS_READ`, `ITEMS_READ`, `MERCHANT_PROFILE_READ`, and `PAYMENTS_READ` if needed) (Q-CLOUD-4) | Owner direction (Ming): decouple the two, with permissions managed separately |
| 2026-12-27 | D-019 | **The printer path is expected to deliver text, not images.** Moon KDS registers with Square as the "Fresh KDS" printer model, as Fresh does today. OCR becomes a contingency, built only if S1 shows raster. Moon KDS renders its own images for anything it prints. The Square API stays as the backup order path, the outage back-fill and the catalog source | Owner input (Ming) |
| 2026-12-27 | D-020 | **Peer-to-peer replication with no hub tablet** (Q-ARCH-1). Every tablet holds the full log; losing any one tablet never stops ordering or sync | Owner (Ming): robustness is the number one non-functional requirement |
| 2026-12-27 | D-021 | **The read-only Square token lives on the Expo and Barback tablets** (Keystore-encrypted), with the refresh token in the cloud; no dedicated on-site box (Q-ARCH-2) | Owner approval (Ming); token is read-only (D-018), and an extra box would be another point of failure |
| 2026-12-27 | D-022 | **Internet backup already exists:** the Comcast Business modem's cellular backup feeds the UniFi Dream gateway; no extra LTE modem (Q-OFF-2) | Owner input (Ming) |
| 2026-12-27 | D-023 | **Q-LEGAL-1 (Square ToS review) and Q-PART-1 (Square partner program) are deferred to a later phase.** They no longer block M0 or the build | Owner decision (Ming) |
| 2026-12-27 | D-024 | **Customer status board and ready texts are not in the first pass**; both are kept as phase two candidates (§11.2) (Q-CUS) | Owner decision (Ming): interesting, not necessary yet |
| 2026-12-28 | D-025 | **A Samsung Galaxy Tab A11+ is the test tablet and the production Expo tablet**, which makes it an ingest tablet and the routing master. Losing it doesn't stop the shop: Barback keeps ingesting, every tablet keeps routing with the last rules (FR-RTE-09), and the master role moves to another tablet in two taps (FR-RTE-04) | Owner input (Ming) |
| 2026-12-28 | D-026 | **S1 confirmed D-019: the "Fresh KDS" printer model receives text.** A device that answers Square's Star LAN search (UDP 22222) like Fresh KDS (manufacturer "Fresh", command set "Fresh", model "KDS"), greets with one Star status frame on TCP 9100 and answers status on 9101, is added by Square as a Fresh KDS unit and receives kitchen tickets as Star line-mode text. As a generic Star printer it receives raster images instead. OCR stays a contingency only. Moon KDS's ingest tablets will present themselves this way | S1 capture (Ming and Claude) |
| 2026-12-28 | D-027 | **Moon KDS assigns order numbers** (FR-ORD-13). Square tickets carry none. The order key that matches printed copies and the API copy is derived from the ticket (register name, date and time to the second, customer, items), so both ingest tablets compute the same key on their own. The short display number is assigned by whichever ingest tablet sees the order first; if two assign the same number at once, the earlier event by HLC keeps it and the other order takes the next free one, so every tablet ends with the same numbers | Owner input (Ming) and S1 captures |
| 2026-12-28 | D-028 | **Voids and edits are phase two** (§11.2, FR-ORD-15). Staff handle them verbally today, and Fresh KDS doesn't show them either | Owner input (Ming) |
| 2027-01-01 | D-029 | **Label printers connect by USB-C** to a tablet beside each one, and the Square Terminal's Bluetooth printing to them is turned off. Subject to the S8 test | Owner direction (Ming): Ethernet can't reach one printer and is doubtful for the other; there is room for a tablet beside each. A cable avoids Bluetooth pairing and reconnect problems. Trade-off: each printer depends on its tablet, and that tablet's USB-C port is taken |

---

## 14. Revision history
| Rev | Date | Notes |
|---|---|---|
| 0.1 | 2026-10-30 | First draft: requirements skeleton, failure modes, proposed architecture |
| 0.2 | 2026-10-30 | Researched how Fresh works with Square (printer mode over LAN vs Orders API). Printer path becomes primary ingest, with redundancy, OCR risk and reconciliation. Moon-routed vs Square-routed comparison. M0 spikes S1–S5. Assumptions A-01/A-02 confirmed |
| 0.3 | 2026-10-30 | Fresh printer-entry evidence reviewed: no handshake or licence evidence found; Fresh began as an Epson printer emulator. D-005 superseded by D-006: S1 captures every printer type, including the Fresh entry |
| 0.4 | 2026-11-01 | Added §4.8 custom formatting rules (FMT), §4.9 peripheral input / arcade buttons (INP), and the technology comparison matrix plus recommendation (§7.5) |
| 0.5 | 2026-11-01 | Resolved Q-TECH-1 (Kotlin), Q-FMT-1 (milk + espresso), Q-INP-1 (Expo only). Added the wireless-vs-wired button trade-off (§4.9.1), FR-INP-12..19 and spike S6 |
| 0.6 | 2026-11-01 | Expo screen always visible from the button box: positional bumps are fine; FR-INP-05 is now sized for reading from a distance |
| 0.7 | 2026-12-27 | Notes from the 2026-12-26 discussion with Ming: one register, no online orders; label printer lag. Added §4.10 (Send & Stay firing, compact Moon-printed labels, Wi-Fi printer checks and ICMP keep-alive), spikes S7–S8 and Q-LBL-1. Square and Star facts marked to verify |
| 0.8 | 2026-12-27 | Resolved Q-ING-1 (D-011): Moon KDS handles all routing. Added FR-RTE-09..12 (master tablet owns routing; remote view and change via the cloud with pending/applied/rejected status, history and rollback; offline queueing). Dropped FR-RTE-08 |
| 0.9 | 2026-12-27 | Resolved Q-ING-3 (D-012): Fresh KDS keeps running in the background as an unbumped backup; staff bump only Moon KDS. Updated D-011 wording and the M5 pilot to match |
| 0.10 | 2026-12-27 | Resolved Q-OFF-1 (D-013: paper fallback; manual entry deferred) and Q-LBL-1 (D-014: Moon KDS takes over label printing; Square stops printing to the Star) |
| 0.11 | 2026-12-27 | Resolved Q-ING-2 (D-015): Expo and Barback are the two ingest tablets. Updated A-06 and the §7.1 diagram labels |
| 0.12 | 2026-12-27 | Q-ING-2 follow-up: Expo and Barback confirmed on different power outlets (D-015) |
| 0.13 | 2026-12-27 | Physical buttons parked (D-016): moved the INP requirements and button trade-off from §4.9 to a new §11 Future considerations; FR-UI-12, S6, Q-INP-2/3, the button hardware row and the input module are parked, and buttons are removed from M3. §4.10 is renumbered §4.9; later sections shift by one |
| 0.14 | 2026-12-27 | Naming convention: "Barback" is the one name for the second ingest tablet (A-06) |
| 0.15 | 2026-12-27 | Added NFR-REL-07: no order history lost across a cloud or internet outage (keep every event until the cloud acks, resumable idempotent upload, Square back-fill for the outage window, 30 days of local storage, history-complete marker). Added the outage replay test and tightened the M4 exit criterion. Removed the parked bump bar from M6 |
| 0.16 | 2026-12-27 | NFR-REL-07: minimum offline storage set to 7 days (owner input: cloud outages expected to last hours, half a day at most) |
| 0.17 | 2026-12-27 | Resolved Q-CLOUD-1 (D-017): Moon Cloud as its own container on the Moonbase EC2 instances, `kds` schema on Aurora, all web UI in Moonbase. Rewrote §7.4 (hosting, storage and tables, backups, the Moonbase read/write split, monitoring). Updated NFR-COST-01, FR-STA-03, §7.5.4, the §7.1 diagram and M4. Added Q-CLOUD-2..4 |
| 0.18 | 2026-12-27 | Resolved Q-CLOUD-2: staging uses the Postgres container on the staging EC2 instance (no staging Aurora), deployed by hand; staging KDS data is disposable |
| 0.19 | 2026-12-27 | Resolved Q-CLOUD-3: public HTTPS via Cloudflare DNS (staging) and Moonbase's domain (production) to the existing Nginx on each EC2 instance, which routes `/kds/` to the `cloud-server` container. Added the routes and the Nginx settings for WebSockets and webhook signatures |
| 0.20 | 2026-12-27 | Resolved Q-CLOUD-4 (D-018): Moon KDS gets its own Square app and an OAuth token with read-only scopes, separate from Moonbase's Square access. Added §7.4.5; monitoring is now §7.4.6. Updated FR-ADM-05 |
| 0.21 | 2026-12-27 | D-019: printer path expected to carry text via the "Fresh KDS" model, so OCR is a contingency only (FR-ORD-09/11/12, F1c, §7.1, §7.3, S3, M2, module list). Fixed a broken sentence in §2 |
| 0.22 | 2026-12-27 | Resolved Q-ARCH-1 (D-020): peer-to-peer, no hub. Updated §7.2, F2 and F6 |
| 0.23 | 2026-12-27 | Resolved Q-ARCH-2 (D-021): read-only Square token on the two ingest tablets, refresh token in the cloud, no on-site box. Updated §7.3.3 and NFR-SEC-02 |
| 0.24 | 2026-12-27 | Resolved Q-OFF-2 (D-022): existing Comcast Business cellular backup into a UniFi Dream gateway. Updated the §8 network row (UniFi SSID settings to confirm in M0) and removed the optional on-site box |
| 0.25 | 2026-12-27 | Deferred Q-LEGAL-1 and Q-PART-1 to a later phase (D-023) |
| 0.26 | 2026-12-27 | Confirmed A-04 (peak volume guess is fine for now) and A-06: the stations are Espresso, Slow Bar, Slow Bar Barback, Food, Barback and Expo. Updated §1 |
| 0.27 | 2026-12-27 | Resolved Q-BENCH-1: recorded the Fresh features used daily. FR-UI-02 thresholds now per category; FR-UI-08 chime only on the receiving station's tablets; added FR-UI-15 (pan/zoom queue sorted by arrival) and FR-UI-16 (Expo item-level check-off, ticket clears when every item is done) |
| 0.28 | 2026-12-27 | Q-BENCH-1 pain points with Fresh: added FR-UI-17 (dense layout), FR-UI-18 (off-screen counter), FR-UI-19 (missing-item diagnostics), FR-UI-20 (choose fields and text size), FR-UI-21 (forgiving taps) and FR-RTE-13 (fix routing mid-service without the Terminal) |
| 0.29 | 2026-12-27 | Owner confirmed two details: mixed-category tickets take the shortest threshold (FR-UI-02), and, for Expo, clearing a ticket is always an explicit action, never automatic on the last check-off (FR-UI-16) |
| 0.30 | 2026-12-27 | Resolved Q-CUS (D-024): customer status board and ready texts moved to a new §11.2 Phase two candidates. Updated §4.5, §7.4.1 and M6 |
| 0.31 | 2026-12-27 | Resolved Q-HW: the shop's tablets are mostly URAO 10.1" Android 16, 1280×800 (RAM to confirm). Added spike S9 for the tablet, a charging note, and set the layout and performance targets to this tablet. Added the one or two Samsung Galaxy Tab S6 Lite 10.4" tablets as a second target model |
| 0.32 | 2026-12-27 | All open questions resolved or deferred: closed Q-A-01..06 and marked Q-OFF-1 as decided. Only Q-LEGAL-1 and Q-PART-1 remain, deferred (D-023); the rest are M0 spike checks |
| 0.33 | 2026-12-28 | Added §0 Work streams tracker: what is waiting on Ming, seven parallel streams (WS-1..WS-7) and a log |
| 0.34 | 2026-12-28 | Label printer confirmed as Star mC-Label3 (A-09, §8, S8). Samsung Galaxy Tab A11+ is the test tablet and the master Expo tablet (D-025, §8, S9) |
| 0.35 | 2026-12-28 | D-026: S1 confirms that the Fresh KDS printer model receives tickets as text; how Fresh presents itself to Square is recorded |
| 0.36 | 2026-12-28 | FR-ORD-13 (Moon KDS order numbers, D-027) and FR-ORD-14 (ticket layout learned from S1 captures) |
| 0.37 | 2026-12-28 | D-028: voided and edited orders moved to phase two (FR-ORD-15 in §11.2) |
| 0.38 | 2027-01-01 | D-029: label printers connect by USB-C, pending S8. Updated FR-LBL-02/05/07/08, §4.9.3, §8 and S8 |
