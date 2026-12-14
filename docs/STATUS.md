# Status

**Current stage:** Stage 0 complete (gate passed 2026-12-14). Next: Stage 1, product and experience design.

## Stage 0 results
- **Printer (Option A approved):** QW410 prints end to end through CUPS + Gutenprint 5.3.4 (run in WSL with usbipd as a Pi stand-in). ~25 s per 4x6, cuts land on the lines, colour good, edges crop (templates need bleed), full status/media/error readout. Loaded media is 4"-wide 4x6. See `docs/spikes/printer.md`.
- **Cutter constraint:** cuts only across the roll, so no 2x6 strip pair. Base print format to be decided at the start of Stage 1.
- **Option B (direct USB from tablet):** assessed, parked. Needs a charge-while-hosting test with an OTG + PD adapter. See `docs/spikes/printer-direct-usb.md`.
- **Tablet:** PRITOM M10_R04, Rockchip RK3562, 3.1 GB RAM, 1280x800, no NFC, Play services present.
- **Camera (decided):** tablet front camera, 1600x1200. Poor in room light; plan is cabinet lighting + locked AE/AWB + tone curve, multi-frame layouts. See `docs/spikes/camera.md`.
- **Kiosk:** passes. Boot-to-kiosk in ~52 s with screen lock = None; exit path fixed. See `docs/spikes/kiosk.md`.
- **Server (decided):** own hardware, TypeScript (Fastify + Next.js) + PostgreSQL + MinIO/local photos in Docker Compose, tunnel, off-site backups, UPS.
- **Payments:** deferred to before Stage 5. Research in `docs/spikes/payments-research.md`.
- Code: `apps/print-agent/spike/` (test charts, `qw410.sh`), `apps/booth-android/spike/` (camera + kiosk spike app).

## Carried forward
- Buy a Pi 5 (`docs/spikes/pi5-purchase-au.md`) and repeat the printer spike on it before Stage 3.
- Lit camera test (cabinet-style LED, locked AE/AWB, printed 3-frame 4x6) early in Stage 2.
- Spike app is still Device Owner on the tablet: remove it (admin panel → Remove Device Owner) before the real booth app is provisioned.
- Payments decision before Stage 5 (Stripe UX700 preview application if going Stripe).
- Dev PC printer setup: keep WSL running (`wsl -d Ubuntu-24.04 -- sleep infinity`) and `usbipd attach --wsl --busid 1-1` after printer resets.

## Next (Stage 1)
Start with: "Read CLAUDE.md, docs/DEVELOPMENT_PLAN.md and docs/STATUS.md, then start Stage 1."
First item: base print format (4" media, across-only cuts) via Fable directions and real-size mockups.
