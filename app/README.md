# Moon KDS app: sideload tests

This first build makes the tablet act as a **Fresh KDS unit** for the Square Terminal (D-026), and shows
every kitchen ticket it receives, already parsed. It is a diagnostic screen, not the final station UI.

What it does:

- runs an always-on foreground service ("Moon KDS is receiving tickets" notification), which:
  - answers Square's printer search on UDP 22222;
  - takes print jobs on TCP 9100 and status checks on TCP 9101;
- saves every raw ticket to app storage before showing it (FR-ORD-12), and reloads saved tickets after a restart;
- restarts itself after the tablet reboots, or after the app is updated;
- shows a top bar with the tablet's IP, whether emulation is on, and how many printer searches it answered;
- shows tickets newest first: customer, time, FOR HERE / TO GO, items with quantities, modifiers as pills,
  notes, and "⚠ Check ticket" when something didn't parse cleanly. Tap a ticket to see its raw lines
  (`**bold**`, `[highlighted]`).

Supports Android 8.0 (API 26) and newer: the Galaxy Tab A11+, the Tab S6 Lite and the URAO tablets.

## 1. Get the APK

The debug APK is `app-debug.apk`, about 8.5 MB. Get it from the Claude chat, or build it yourself
(see "Building" below).

## 2. Put it on the tablet

**Option A: USB cable and adb from the Mac** (most reliable)

1. On the tablet, open **Settings → About tablet → Software information** and tap **Build number** 7 times
   to turn on Developer options.
2. Open **Settings → Developer options** and turn on **USB debugging**.
3. On the Mac, install the Android platform tools once:

   ```bash
   brew install --cask android-platform-tools
   ```

4. Connect the tablet by USB, and tap **Allow** on the "Allow USB debugging?" prompt on the tablet.
5. Install the app:

   ```bash
   adb install -r ~/Downloads/app-debug.apk
   ```

   `-r` replaces an earlier version and keeps its saved tickets.

**Option B: no cable**

1. Download `app-debug.apk` on the tablet, for example from the Claude app or from a Google Drive link.
2. Tap the downloaded file. When Android asks, allow **Install unknown apps** for the app you opened it
   from (Chrome, Files, Drive, …), then go back and tap **Install**.
3. If Play Protect warns about an unknown developer, tap **More details → Install anyway**.
   The warning appears because the app is debug-signed, not from the Play Store.

## 3. First run on the tablet

1. Open **Moon KDS**.
2. Tap **Allow** for notifications. Android 13 and newer need this to show the always-on notification.
3. If the top bar shows the amber **"Battery saver on: tap to fix"** button, tap it and choose **Allow**.
   This stops Android from putting the service to sleep.
   - On Samsung tablets, also open **Settings → Battery → Background usage limits** and make sure Moon KDS
     is **not** under "Sleeping apps" or "Deep sleeping apps". Adding it to **Never sleeping apps** is the
     safest choice.
4. The top bar should now show a **green dot "Fresh KDS emulation on"** and **IP 192.168.x.x**.
   Write that IP down.
   - If the dot is red, the message under the bar says why. The most likely cause is another app already
     using port 9100: close the printer capture tool or Fresh KDS if they're running on this tablet.
5. Keep the tablet on the shop Wi-Fi, the same network as the Square Terminal. It's best to give the
   tablet a fixed IP (a DHCP reservation in the router), so the Terminal can always find it at the same
   address.

## 4. Point the Square Terminal at it

1. On the Terminal, open **Settings → Hardware → Printers** (on some versions, **Devices → Printers**) and
   tap **Search for printers** / **Add printer**.
2. A **Fresh KDS** unit should appear, at the tablet's IP. Select it and add it.
   - On the tablet, **Searches answered** goes up each time the Terminal searches.
   - If no unit appears, search again. Square sometimes needs two searches. Also check that the tablet
     screen is on, the app is open, and both devices are on the same Wi-Fi.
3. In that printer's settings, turn on **In-person order tickets / Kitchen tickets** for the categories or
   items you want, the same as you set up the real Fresh KDS. Turn receipts **off**.
4. Ring up a test order. The ticket should appear at the top of the tablet's list within about a second.
5. Tap the ticket to see the raw lines. If anything is shown with **⚠ Check ticket**, or looks wrong,
   send a screenshot of the ticket and its raw view.

> Square fixes a printer's type when it's added. This unit must be added as **Fresh KDS**, not as a Star
> printer by manual IP: a Star printer gets image tickets, which this app can't read (D-026).

## Using the station screen

From version 0.2 the app opens on the **station screen**, the real KDS view. The printer test screen is still
one tap away.

- **First run:** pick which station this tablet is: **Expo**, **Espresso**, **Batch / Drip**, **Food** or
  **Barback**. To change it later, tap the station name at the top left.
- **Tickets** appear oldest first. Each shows the Moon KDS number (#1, #2, …), the customer, FOR HERE / TO GO,
  and a timer. The header turns amber after 3 minutes and red after 5 (Food: 5 and 8).
- **Tap an item** to bump it (it's struck through). Tap again to undo. **Bump** at the bottom of the
  ticket finishes the whole ticket at this station.
- **Expo** sees every item, with the station it's at and READY or WAITING. Tap an item to check it off.
  When every station is done the ticket turns green and **Clear** removes it.
- **Recall:** the strip at the bottom holds the last 10 finished tickets. Tap one to bring it back.
- **⋯** (top right) opens the printer diagnostics: every print job received, and its raw lines.

Placeholders in this version:
- Routing to stations is a built-in first guess (`ui/DefaultConfig.kt`), mostly by item name, because printed
  tickets don't carry Square categories yet. Moonbase will send the real config.
- Orders live on this tablet only and are not kept across an app restart (only the raw tickets are, and
  they are replayed). Storage and sync between tablets come next.

## 5. Version 0.2.0: orders on every tablet

From 0.2.0 each ticket also becomes an order in the tablet's event log (SQLite, written to disk
before anything is shown), with a Moon KDS number (#1–#999, starting again each day). Tablets on
the same Wi-Fi find each other and keep their logs in step, so an order received on one shows on
all of them, and a tablet that was off catches up when it comes back.

- Each tablet gets a permanent id like `tab-1a2b3c` on first run. It's shown in the notification.
- Tablets find each other with mDNS (`_moonkds._tcp`) and connect on TCP **7443**, encrypted, with
  certificates from the shop CA.
- **Test only:** debug builds all share a CA built into the app, so any two debug tablets trust
  each other with no pairing step. Real pairing replaces this before the app goes into service.
- Updating from 0.1.x: tickets saved by 0.1.x are imported into the log once, on first start.

### Testing with two tablets

1. Install 0.2.0 on both tablets and open it on each. Both must be on the shop Wi-Fi, not a guest
   network, and on the same subnet.
2. Pull down the notification on each tablet and note its id (`tab-…`).
3. Only one tablet needs to be the Fresh KDS unit in Square for this test. Ring up an order.
4. The order should appear on both tablets within a second or two, with the same number.
5. Turn Wi-Fi off on the second tablet, ring up two more orders, then turn Wi-Fi back on. The
   second tablet should catch up within a few seconds.
6. Power-cut test: ring up an order, then hold the power button and restart the tablet straight
   away. After it boots the order must still be there.

If the tablets don't find each other (some routers block mDNS), give them each other's address by
hand. With a USB cable and adb, on each tablet:

```bash
adb shell "run-as com.moonwake.kds sh -c 'echo \"tab-1a2b3c 192.168.4.226\" > files/peers.txt'"
```

Put the *other* tablet's id and IP in each file (one tablet per line), then force-stop and reopen
the app. Sync logs: `adb logcat -s MoonKdsSync`.

## Label printer test (0.3.2)

**⋯ → Label printer test** prints test labels on a Star mC-Label3 connected to the tablet's USB-C port (D-029), and
shows the connection, the battery and how long each print took. Steps: `tools/README.md`, S8. Logs:
`adb logcat -s MoonKdsLabel`.

## Troubleshooting

| What you see | What to try |
|---|---|
| Installing an update says "App not installed" | The new APK was signed by a different build machine. Uninstall Moon KDS, then install it again. This erases the tablet's saved orders and station choice. |
| Red dot, "Address already in use" | Another app has port 9100 open. Close it, then force-stop and reopen Moon KDS. |
| Terminal never finds the unit | Make sure both are on the same Wi-Fi and the same subnet (some routers isolate a "guest" band). Restart Moon KDS so it takes the Wi-Fi multicast lock again. |
| Tickets stop after the tablet sleeps | Do step 3.3 again (battery exemption, Samsung "Never sleeping apps"). |
| "⚠ Check ticket · …" on a card | The job arrived but didn't parse. The raw ticket is saved; send a screenshot of the raw view. |

Logs: `adb logcat -s MoonKdsPrinter` on the Mac shows every search answered and every job received.
Raw tickets are saved in the app's private storage (`files/tickets/*.bin`). This is a debug build, so
`adb shell run-as com.moonwake.kds ls files/tickets` lists them.

## Building

The app module is included only when an Android SDK is configured (`ANDROID_HOME`, `ANDROID_SDK_ROOT`, or
`sdk.dir` in `local.properties`), so `./gradlew test` for the core still works on machines without one.

```bash
echo "sdk.dir=$HOME/Library/Android/sdk" > local.properties
```

```bash
./gradlew :app:assembleDebug :app:testDebugUnitTest
```

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`. Toolchain: AGP 8.7.3, Kotlin 2.0.21 with
the Compose compiler plugin, Compose BOM 2024.12.01, compileSdk/targetSdk 35, minSdk 26, JDK 17+.
