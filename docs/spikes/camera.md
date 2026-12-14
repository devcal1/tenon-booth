# Spike: camera (tablet front camera vs USB webcam)

**Status:** spike app built (`apps/booth-android/spike`); waiting for the tablet to be connected.

**Tablet:** generic "Android 15 – Tab10" from Temu. The exact make, SoC and camera sensor are unknown until we read them off the device. The spike app writes `device-report.txt` with manufacturer, SoC, Android version and patch level, RAM, NFC, Google Play services, USB host, and every camera (facing, max JPEG resolution, Camera2 hardware level).

## Steps
1. Install the spike app (see `kiosk.md` steps 1 and 3; Device Owner isn't needed for the camera test).
2. Pull the report: `adb pull /sdcard/Android/data/au.tenon.spike/files/device-report.txt`.
3. Set the tablet landscape at booth height. Light the subject with whatever's closest to booth lighting (LED panel/ring, warm-white), seated about 1–1.5 m away, ideally 2–3 people.
4. Capture with each camera listed (front, back, and any USB webcam on USB-C OTG; it shows up as "external/USB" if the tablet supports UVC).
5. Pull the photos: `adb pull /sdcard/Android/data/au.tenon.spike/files/captures`.
6. Compare at print size: a 4.5×6 photo slot is about 1350×1800 px at 300 dpi, and a strip frame needs about 1350×900. Check noise, skin tones, sharpness, white balance and capture latency (shown on screen).

## Results
| Camera | Max resolution | Capture latency | Quality at print size | Notes |
|---|---|---|---|---|
| Front | _pending_ | | | |
| Back | _pending_ | | | |
| USB webcam (if any) | _pending_ | | | |

## Watch-outs for a generic tablet
- Advertised specs (Android version, RAM, camera MP) on budget tablets are often inflated. The report reads the real values.
- If there's no Google Play services or no NFC, **Tap to Pay is ruled out** (it already is for unattended use; see `payments-research.md`).
- A Camera2 level of LEGACY limits manual control (exposure/white-balance locking). Booth lighting would then have to do more of the work, or we'd move to a UVC webcam.
