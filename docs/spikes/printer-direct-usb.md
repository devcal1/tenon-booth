# Spike: printer Option B (tablet drives the QW410 directly over USB)

**Status:** assessment written 2026-12-14; hands-on feasibility test not yet run (needs a USB-C OTG adapter, ideally one with charging pass-through).

## What it would take
Today the Pi path has two Gutenprint stages:
1. **`rastertogutenprint` + `libgutenprint`** turn our image into a DNP print job (headers + image planes). For DNP printers the colour work happens in the printer's firmware (it has its own colour tables, e.g. `QW410_SD_300_0100.CWD`), so the job is close to raw 300 dpi RGB with DNP commands around it.
2. **`gutenprint53+usb` (the `dnpds40` backend)** sends the job over USB, waits for buffers, and reads status, media type, counters and errors. Its only external dependency is **libusb**.

On Android, we'd use `UsbManager` to open the printer and hand the file descriptor to libusb (`libusb_wrap_sys_device`, supported on Android), or rewrite the protocol in Kotlin on top of `UsbDeviceConnection` bulk transfers.

| Approach | Effort | Notes |
|---|---|---|
| B1. Cross-compile the Gutenprint backend (+ the DNP part of libgutenprint) with the Android NDK; run as a separate process or JNI | ~1–2 weeks to a reliable print with status | Reuses proven code. **GPL-2+**: our build of it must be GPL and its source offered to anyone we distribute it to (the repo is public anyway). Keeping it a separate executable keeps the rest of the app clear of the GPL. |
| B2. Reimplement the DNP job format and USB protocol in Kotlin | ~2–4 weeks plus firmware-quirk hunting | No C toolchain in the app. Must be written from DNP/public documentation, not by translating the GPL code, or it's a derivative anyway. Higher risk of edge-case bugs (buffers, media checks, errors). |

## Practical risks (bigger than the software)
1. **One USB-C port.** The PRITOM M10_R04 has a single USB-C port for both power and USB host. A 24/7 kiosk must charge **while** driving the printer. Many budget tablets can't charge in host mode, or only with specific "OTG + PD charging" adapters. **This is the first thing to test**, because if it fails Option B is dead on this tablet.
2. **USB permission prompt.** Android asks the user to allow the app to use a USB device. With a `USB_DEVICE_ATTACHED` filter and "always open" ticked once, it persists, but can come back after an app reinstall or update. Device Owner has no API to pre-grant it, so a field technician may need to tap once.
3. **Reliability under load.** A long dye-sub job over a flaky OTG link, with the printer re-enumerating on errors or door-open, all in the same process as the guest UI. The Pi isolates this.
4. **Cable run.** USB 2.0 is good to ~5 m; printer and tablet sit close in the cabinet, so that's fine.

## What Option B buys
- No Pi: saves ~A$270–320 per booth, one less box to power, image and update.
- Simpler wiring and one less network hop.

## What it costs
- 1–4 weeks of extra work in Stage 3, on top of a hardware compatibility question per tablet model.
- Fragile across tablet models, which matters if the generic tablet changes between batches.

## Feasibility test (half a day, once we have an adapter)
1. USB-C OTG adapter with charging pass-through (USB-C PD in + USB-A host out), plus the printer's USB-A-to-B cable.
2. Check the tablet **charges while hosting** (battery % rises with the printer connected and idle; then during a print).
3. Check the tablet sees the printer: `adb shell dumpsys usb` / `lsusb`-style listing of VID 1452 PID 9201.
4. If both pass: a quick status read from the spike app (open device, claim interface, send the DNP status query) to show the protocol works from Android. A full print comes later, in Stage 3.

## Recommendation
Keep **Option A (Pi)** as the main plan: it's proven today. Run the half-day feasibility test above before committing either way. If the tablet can't charge while hosting, Option B is off for this hardware.
