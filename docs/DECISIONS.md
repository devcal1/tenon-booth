# Decisions log

| Date | Decision | Why |
|---|---|---|
| 2026-12-14 | Hardware baseline: Android 15 10" tablet + DNP DP-QW410 | Owner spec |
| 2026-12-14 | Printing via Raspberry Pi 5 print box in the cabinet (CUPS + Gutenprint), tablet sends finished images over LAN/USB | No official DNP Android driver; Gutenprint supports QW410; lowest risk, gives printer status/media count |
| 2026-12-14 | Tablet mounted landscape in the back wall | Suits seated groups on the bench; front camera usually centred on the long edge |
| 2026-12-14 | Business model: support revenue share, outright sale and event hire. Revenue share built first, others layered on | Owner wants all three; staging keeps Stages 5/6 manageable |
| 2026-12-14 | v1 products: base 2x6 strip pair + digital gallery, with extra copies and 4x6 upgrade offered on the review screen. Prices configurable per venue | Simple guest choice with an upsell; prices TBD per venue |
| 2026-12-14 | Connectivity: venue Wi-Fi only (no 4G). Booth app must be offline-first: queue uploads/telemetry, clear "card payments unavailable" state when offline, captive-portal handling in setup | Lowest cost; offline resilience compensates |
| 2026-12-14 | Branding is a per-venue portal setting: venue-led with small "by Tenon" mark by default; white-label as a paid option | Fits the mixed business model |
| 2026-12-14 | Stage 0 printer spike runs the Pi software stack (CUPS + Gutenprint) in WSL Ubuntu with the QW410 passed through by usbipd-win, until a Pi 5 is bought | No Pi on hand; same driver stack, proves Option A today |
| 2026-12-14 | Tablet for spikes: generic "Android 15 – Tab10" (Temu); exact make/SoC to be read from the device | Owner's hardware |
| 2026-12-14 | Printer path Option A (CUPS + Gutenprint) proven on the dev PC: prints, cuts, colour and status all good. Templates get a bleed/safe margin because edges crop | Printer spike passed; Pi 5 run still to repeat |
| 2026-12-14 | Hardware constraint: QW410 cuts only across the roll (4" or 4.5" wide outputs), so the "2x6 strip pair" in the v1 products can't be printed and cut. Base product format to be re-decided | Printer spike finding |
| 2026-12-14 | Base print format re-decided in Stage 1 from real-size print-template mockups (Fable directions), not now | Owner choice; Stage 0 doesn't depend on it |
| 2026-12-14 | v1 camera: the tablet's front camera (1600x1200), with good cabinet lighting, locked exposure/white balance and an in-app tone curve. Favour multi-frame print layouts. UVC webcam stays the fallback | Owner has no webcam; resolution suffices for multi-frame layouts |
| 2026-12-14 | **Stage 0 gate: printer path = Option A**, a Raspberry Pi 5 print box (CUPS + Gutenprint) | Proven on the dev PC. Option B (direct USB from the tablet) assessed in `docs/spikes/printer-direct-usb.md`; kept as a later cost-saving experiment pending a charge-while-hosting test |
| 2026-12-14 | **Stage 0 gate: cloud = our own server on owner-run hardware**, not Supabase/Firebase or a cloud host | Owner wants full control |
| 2026-12-14 | Own-hardware requirements: public access only via a tunnel (no open ports; e.g. Cloudflare Tunnel), admin over Tailscale, encrypted off-site backups of Postgres + photos, UPS, uptime monitoring. Booths stay offline-first so server outages only delay sync | Single machine holds the sales ledger and guest photos |
| 2026-12-14 | Server stack: TypeScript end to end. Fastify API + Next.js (portal + guest gallery) + PostgreSQL, photos on local disk or MinIO (S3-compatible), all in Docker Compose. Shared types in `packages/shared`; booth app uses a documented REST API | One language for API and web; portable to a hosted VPS later if needed |
| 2026-12-14 | **Stage 0 gate: payment provider deferred** until before Stage 5. Research stands (Stripe Terminal + Connect with the UX700 unattended reader, Nayax fallback; Tap to Pay ruled out) | Owner choice; Stages 1–4 don't depend on it |
| 2026-12-14 | **Stage 0 gate passed** (printer, camera, server stack decided; payments deferred) | Owner review 2026-12-14 |
