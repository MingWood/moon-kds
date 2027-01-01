# Moon KDS test tools (work stream WS-2)

Two small tools for the M0 tests in the design doc (§9). Both need only **Python 3.9 or newer** and no other packages.
They run on a Mac, Windows or Linux laptop, or on an Android tablet with Termux.

| Tool | For | What it does |
|---|---|---|
| `printer-capture/capture.py` | S1, S5 (and S2 later) | Pretends to be a network printer, saves every byte Square sends, and says whether the ticket is **text** or an **image**. Also logs how Square searches for printers. |
| `ping-logger/ping_log.py` | S8, S9 | Pings a device every second, saves the results, and reports lost and slow pings each minute. |

Getting Python: on a Mac, `python3` is usually already there (Terminal › `python3 --version`).
On Windows, install it from python.org and tick "Add to PATH".

---

## S1: What does Square send? (printer-capture)

**Goal:** a saved sample of what the Terminal sends for every printer model it offers, especially the "Fresh KDS" entry.
**Time:** about 30–45 minutes, best outside service hours. Fresh's own printer stations are not touched.

### Before you start
1. Put the laptop on the **same Wi-Fi as the Terminal** (the KDS network).
2. Give the laptop a **fixed address** in UniFi (*Client devices › the laptop › Settings › Fixed IP*), so Square can find it again.
3. Copy the `tools/printer-capture` folder to the laptop.

### Run the tool
```bash
cd printer-capture
python3 capture.py
```
It prints the laptop's address (give Square that one) and starts listening on ports 9100 and 9101.
It also **answers Square's Star printer search**, so Square should list it as a Star **TSP143IIILAN** (a common
Star LAN receipt printer), and it answers Star's status checks so Square believes each ticket printed.
Use `--no-star-reply` to only watch the search without answering. The Star reply format comes from the
[tsp143-bridge](https://github.com/gnaunited/tsp143-bridge) project's reverse engineering (MIT licence).
On a Mac, click **Allow** if asked whether Python may accept incoming connections.
Leave it running for the whole test.

### On the Square Terminal
Make a **new** printer station just for this test (for example "Moon test"), so Fresh's stations stay as they are.
Then, for each printer model Square offers, in this order:
1. Impact kitchen printers (Epson TM-U220 class).
2. Epson thermal (TM-m30 or TM-T88 class).
3. Star thermal (TSP100 or TSP143 LAN).
4. The **"Fresh KDS"** entry.

For each model:
- Point the test station at the laptop. If Square lets you type an IP address, use the laptop's. If it only lists printers it finds by itself, write down which ones it lists and whether the laptop shows up; the tool records what Square was searching for either way.
- Press **Print test** (if offered).
- Ring up one **real test order** routed to the test station, with modifiers (for example a decaf oat latte and a pastry with a note), then void or refund it.
- Note anything Square shows on screen, such as "printer error" or "printer offline".

Each job appears in the tool's window with a one-line verdict, for example
`TEXT: the ticket is sent as plain text (no OCR needed)`.

### Afterwards
- Delete the "Moon test" printer station.
- Stop the tool with **Ctrl+C**.
- Send me the `captures` folder (zip it). It contains, for each job: the raw bytes (`.bin`), a hex view (`.hex`),
  the decoded text and verdict (`.txt`), any images as `.png`, and the discovery logs.
  Add a short note of which model each capture was and anything Square showed on screen.

To re-read a capture later: `python3 capture.py decode captures/FILE.bin`

---

## S1b: How does Fresh KDS present itself? (probe)

Square fixes a printer's type when it's added, from what the device says about itself. To make the capture tool
look like a Fresh KDS unit, we first record what a real Fresh KDS tablet says.

1. On the test tablet, install and open **Fresh KDS**, and set it up as Square's KDS (as you would in the shop).
   Keep it open with the screen on. Note its address (Fresh's settings, or UniFi *Client devices*).
2. On the laptop (same Wi-Fi), with `printer-capture` copied over:
   ```bash
   cd printer-capture
   python3 probe.py 192.168.4.226
   ```
   (use the Fresh tablet's address). It sends the Star and Epson printer searches the Terminal sends, asks which
   network services it offers, checks which ports are open, and asks the printer questions Square asks.
3. Send me the `probes` folder (zip it), or paste everything it printed.

Optional: if you have the capture tool's `captures/discovery_udp3289.log`, add `--epson-log` with its path so the
probe sends Square's exact Epson search.

---

## S5: Two printers at once (printer-capture)

Same as S1, with the tool running on **two devices** with different addresses (the laptop, plus a second laptop or an
Android tablet with Termux), and the test station's tickets going to both. Note whether both receive every ticket, how
far apart in time, and what Square does if you stop one of them mid-test.

---

## S8: Label printer over USB-C

The plan is one tablet cabled to each Star mC-Label3 (D-029). Test one printer first, outside service:

1. Turn off the Square Terminal's Bluetooth printing to this printer: remove the printer in Square, and unpair it.
2. Install Moon KDS 0.3.2 on the Galaxy Tab A11+ (`app/README.md`). Open **⋯ → Label printer test**.
3. Use the **USB-C to USB-C cable that came with the printer** (1 m). Any USB-C to USB-C cable that carries data and
   charging also works; a charge-only cable doesn't. Star's order for Android: tablet on, connect the cable to the
   printer's **USB-C** port, then turn the printer on.
4. If Android asks, choose **Moon KDS** and **Always**, so it doesn't ask again. The screen should say
   "Star printer connected by USB" and that the battery is charging.
5. Print a short and a long label. Check that the long one is longer, and that both cut cleanly.
6. Check it recovers. After each of these, wait a few seconds and print again, and note any pop-up:
   - unplug the cable and plug it back in
   - restart the tablet
   - turn the printer off and on
7. Leave it connected for a few hours with a print now and then, and check the battery hasn't gone down.

Send a photo of the two labels and of the test screen, which lists each print with its time. If the printer isn't
found, try Star's printer setup app from Google Play, to tell a cable problem from a Moon KDS problem.

## S8 (network printers only): Label printer lag (ping-logger)

Only needed if a label printer ends up on Ethernet or a Wi-Fi bridge instead of USB.

1. Find the Star printer's address in UniFi (*Client devices*), and give it a fixed IP while you're there.
2. On a laptop on the same Wi-Fi, run this during a busy period, for an hour or two:
   ```bash
   cd ping-logger
   python3 ping_log.py 192.168.1.50 --tcp 9100 --label "Star label printer"
   ```
   (use the printer's real address). Lost or slow pings print as they happen, and there's a summary every minute.
3. Stop with **Ctrl+C** and send me the CSV file from the `pings` folder, with a note of when labels felt slow.
4. If the printer has a Wi-Fi power-saving setting, turn it off and repeat. If it has an Ethernet port, repeat on Ethernet.

---

## For developers

Tests: `cd printer-capture && python3 -m unittest discover -s tests -v`

The capture tool answers the common printer status questions (ESC/POS `DLE EOT`, `GS a`, `GS r`, `GS I`, and Star
`ESC ACK SOH`) with "online, paper OK" so the Terminal doesn't flag an error. Those replies are a best guess; the
`.txt` file lists every question that was asked, so they can be corrected from real captures.
