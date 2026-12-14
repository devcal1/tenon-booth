# Spike: printer (DNP DP-QW410 via CUPS + Gutenprint)

**Status:** in progress. Driver confirmed; waiting on the first physical print.
**Path under test:** plan Option A (Linux print box with CUPS + Gutenprint). Until a Pi 5 arrives we run the same stack in WSL2 Ubuntu 24.04 on the dev PC, with the printer passed through over USB by `usbipd-win`. The software is the same as on the Pi (Debian-family distro, same Gutenprint backend), so a pass here should carry straight over to the Pi.

## Setup (dev PC)
1. `winget install dorssel.usbipd-win` (done 2026-12-14, v5.3.0).
2. WSL: `apt install cups printer-driver-gutenprint usbutils bc` (done; Gutenprint 5.3.4, CUPS 2.4.7).
3. Plug in the QW410 and power it on. In an admin PowerShell, once: `usbipd bind --busid <id>`. After that, each session: `usbipd attach --wsl --busid <id>`.
4. In WSL as root: `apps/print-agent/spike/qw410.sh setup`, then `status`, then `print`.
5. Test charts: `python apps/print-agent/spike/make_test_images.py` writes 300 dpi PNGs to `spike/out/` (gitignored).

## Findings so far
- **Gutenprint 5.3.4 has a native `dnp-qw410` driver** (`gutenprint.5.3://dnp-qw410/expert`). No porting needed for Option A.
- Driver page sizes (in points, 72 per inch): widths 4.5" (`w324`) and 4" (`w288`); lengths 3, 4, 4.5, 6, 6.75 and 8".
  Cut modes: `w324h432-div2` (4.5×6 → 2 × 4.5×3), `-div3` (3 × 4.5×2), `w324h576-div2` (4.5×8 → 2 × 4.5×4), `-div4` (4 × 4.5×2), plus combos with a 4.5×2 offcut (`_w324h144`).
- Options worth using: `StpLaminate` (Glossy/Matte/PartialMatte overcoat), `StpPrintSpeed` (Normal/LowSpeed), `StpNoCutWaste`, `StpDeCurl`.
- ⚠️ **The cutter only cuts across the roll.** Every output is 4.5" (or 4") wide, so a classic **2×6 strip pair can't be produced and cut** on this printer. The closest options are a 4.5"-wide "wide strip" (4.5×6 or 4.5×8) or 4.5×2 / 4.5×3 / 4.5×4 cut pieces. **This needs an owner decision** (it affects the v1 product in `DECISIONS.md`). To be confirmed on the physical print.

## Printer readout (2026-12-14, via WSL)
- Serial QW4C65033102, firmware **QW410 01.10**, lifetime counter 33. Status comes from the `dnpds40` backend: `BACKEND=dnpds40 gutenprint53+usb -s` (status), `-i` (info), `-n` (counters).
- Error codes come through clearly: "Ribbon End (1200)" with no media loaded, then "Paper End (1100)" with the ribbon in but paper not fed.
- Media reported: **"4x6 (PC)", 150 prints**. Check the box label: the driver also has a 4"-wide paper path, and the media width decides our layouts.
- WSL quirk: the printer drops off the usbipd attachment whenever it resets (e.g. the door is opened). Re-run `usbipd attach --wsl --busid 1-1` (or use `--auto-attach`). The Pi won't have this.

## To record from the physical prints
| Test | Result |
|---|---|
| 4.5×8 full: print time (submit → page out) | _pending_ |
| 4.5×6 full: print time | _pending_ |
| 4.5×6-div2 / -div3, 4.5×8-div2 / -div4: cut accuracy vs red dashed markers, waste strip | _pending_ |
| Bleed / crop at edges (red border, 0.1" grid) | _pending_ |
| Colour and skin tones vs screen (Glossy vs Matte) | _pending_ |
| `status`: media type, prints remaining, ribbon, error reporting (open door, remove media) | _pending_ |
| Back-to-back jobs (5 in a row): throughput | _pending_ |

Photos of the test prints go in `docs/reference/` (local only) or are linked from here.
