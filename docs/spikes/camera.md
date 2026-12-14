# Spike: camera (tablet front camera vs USB webcam)

**Status:** first captures done 2026-12-14 (room lighting only; booth-lighting test still to do).

**Tablet:** generic "Android 15 – Tab10" from Temu. The exact make, SoC and camera sensor are unknown until we read them off the device. The spike app writes `device-report.txt` with manufacturer, SoC, Android version and patch level, RAM, NFC, Google Play services, USB host, and every camera (facing, max JPEG resolution, Camera2 hardware level).

## Device report (read from the tablet)
- **PRITOM M10_R04** (maker "incar"), Rockchip **RK3562**, Android 15 (SDK 35), user build, release keys, verified boot green, bootloader locked.
- RAM **3.1 GB**, screen **1280×800** @ 160 dpi, **no NFC**, Google Play services present, USB host yes.
- Cameras: **front 1600×1200 (1.9 MP)**, back 3264×2448 (8 MP), both Camera2 **LIMITED**.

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
| Front (cam 1) | 1600×1200 | ~450 ms | Poor: washed out, low contrast, colour cast at one edge, soft. Below a 4.5×6 slot (1350×1800 portrait); only enough for small strip frames | Room light, untuned |
| Back (cam 0) | 3264×2448 | ~750 ms | Not judged (faces into the wall when mounted) | |
| USB webcam (if any) | _pending_ | | | |

## Watch-outs for a generic tablet
- Advertised specs (Android version, RAM, camera MP) on budget tablets are often inflated. The report reads the real values.
- If there's no Google Play services or no NFC, **Tap to Pay is ruled out** (it already is for unattended use; see `payments-research.md`).
- A Camera2 level of LEGACY limits manual control (exposure/white-balance locking). Booth lighting would then have to do more of the work, or we'd move to a UVC webcam.

## Decision (2026-12-14)
No webcam: **v1 uses the tablet's front camera** (1600×1200). Plan to get the most from it:
- **Resolution is enough for multi-frame layouts.** A frame in a 3–4 frame layout on a 4×6 is roughly 1200×500–900 px at 300 dpi, within 1600×1200. A single full-page 4×6 portrait (1200×1800) would need upscaling, so prefer multi-frame templates (feeds into the Stage 1 format decision).
- **Lighting does most of the work:** soft, even, bright front light in the cabinet (LED panel or ring, diffused, ~4000–5000 K) so the sensor runs at low gain. Today's washed-out test was untuned room light.
- **In-app tuning (Stage 2):** lock exposure and white balance once the cabinet light is fixed (Camera2 LIMITED allows AE/AWB lock), plus a fixed tone curve (contrast, saturation, skin-tone-safe) applied before composing.
- Keep a **UVC webcam as the fallback** if a lit test still looks poor.
- **First real print (2026-12-14):** a front-camera selfie in room light, with no tuning, scaled to a full 4×6 (1600→1800 px) and printed on the QW410 in 27 s. Owner verdict: **good enough**. Lighting and tuning should only improve on that.
- Next camera test: once there's cabinet-like lighting, capture with locked AE/AWB and print a 3-frame 4×6 to judge at real size.
