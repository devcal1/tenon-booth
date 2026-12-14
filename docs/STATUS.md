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
- Camera: the front camera is poor. Test a USB UVC webcam on the tablet over USB-C OTG (owner to supply a webcam + OTG adapter), plus booth-style lighting.
- Pi 5: buy (list in `docs/spikes/pi5-purchase-au.md`), then repeat the printer spike on it (same `qw410.sh`).
- Payments: decide whether to contact Stripe sales about the UX700 (unattended reader, private preview in AU).
- Spike app is still Device Owner on the tablet (remove from its admin panel when done).
- Stage 0 gate: approve printer path, camera choice, cloud stack (Supabase), payment provider.
- Base print format: deferred to Stage 1 (see DECISIONS).
