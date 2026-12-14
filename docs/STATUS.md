# Status

**Current stage:** Stage 0 in progress (started 2026-12-14).

## Done
- Development plan approved; plan §6 open questions answered (see `docs/DECISIONS.md`).
- Monorepo scaffold: `apps/booth-android`, `apps/print-agent`, `apps/web`, `packages/shared`, `infra/`, `docs/spikes/`.
- **Printer spike setup (dev PC stand-in for the Pi):** usbipd-win 5.3.0 installed; WSL Ubuntu 24.04 has CUPS 2.4.7 + Gutenprint 5.3.4 with a native `dnp-qw410` driver. Test-chart generator and `qw410.sh` (setup/status/print with timing) in `apps/print-agent/spike/`. Runbook and findings in `docs/spikes/printer.md`.
- **Finding:** the QW410 cutter only cuts across the 4.5" roll, so a 2×6 strip pair can't be printed and cut. The v1 product needs rethinking (owner decision pending; confirm on a physical print first).
- **Camera + kiosk spike app** (`apps/booth-android/spike`, builds with `./gradlew assembleDebug`): device report, CameraX max-res capture per camera (including USB/external), Device Owner + Lock Task + boot-to-app with a 5-tap corner escape. Runbooks in `docs/spikes/camera.md` and `docs/spikes/kiosk.md`.
- **Payments research** (`docs/spikes/payments-research.md`): recommends Stripe Terminal + Connect with a separate reader (unattended-approved UX700 is in private preview in AU, so apply to Stripe now; develop on an S700). Tap to Pay on the tablet is ruled out for unattended use. Fallback: Nayax.
- **Pi 5 shopping list** (`docs/spikes/pi5-purchase-au.md`): Core Electronics, about A$268–320 per booth.

## Next (Stage 0)
- Printer: prints end to end via CUPS + Gutenprint on 4" (4x6) media, ~25 s per 4x6; cuts land on the lines, colour good, edges crop (templates need bleed). Repeat on the Pi.
- Tablet: PRITOM M10_R04 (RK3562, 3 GB, no NFC, 1.9 MP front cam). Kiosk passes (boot-to-kiosk ~52 s, screen lock must be None); spike app still Device Owner. Front camera looks poor: plan a UVC webcam test.
- Owner: decide on the strip format once the cutter behaviour is confirmed on paper.
- Owner: buy a Pi 5 (list ready) and decide whether to contact Stripe sales about the UX700.
- Stage 0 gate: approve printer path, camera choice, cloud stack (Supabase), payment provider.
