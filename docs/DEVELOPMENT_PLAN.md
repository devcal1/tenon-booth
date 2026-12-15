# Tenon Booth: Development Plan

_Drafted 2026-12-14. A living plan: we design as we go, so update this file and `docs/STATUS.md` at the end of every stage._

## 1. What we're building

A walk-in photo booth in a white, rounded cabinet with an arched doorway, a curtain and venue-themed wraps (see the renders in `docs/reference/`). It's sold or placed into venues such as bars, mini-golf and cinemas. Guests pay, take photos and get a print plus a digital copy.

| Part | What it is |
|---|---|
| **Booth app** | Android 15 kiosk app on a 10" tablet. It handles attract, pay, capture, compose and print. |
| **Printer** | DNP DP-QW410 dye-sub printer on 4.5"-wide roll media at 300 dpi. Sizes include 4.5×8, 4.5×6, 4.5×4.5 and 2×4.5 strips, some depending on firmware. |
| **Cloud** | Device fleet, venues and events, templates, pricing, photo storage, guest galleries and sales data. |
| **Payments** | Card or tap payment at the booth, plus QR and phone payment, a free "host-paid event" mode and promo codes. |
| **Operator portal** | Web dashboard for us and venue owners: fleet health, sales, templates, pricing and alerts. |
| **Guest web** | QR-code gallery page to download and share photos. |
| **Owner app** | Android app on the owner's phone: admin controls and the admin page (Stage 4A), then a notification when a booth is used, a warning when paper is likely to run low, a gallery of past sessions and usage stats. |

## 2. Biggest risks (tackled first, in Stage 0)

1. **Printing from Android.** DNP ships Windows and macOS drivers only, and I found no official Android SDK. Options:
   - **A. Small Linux print server in the cabinet** (a Raspberry Pi 5 or similar) running CUPS + Gutenprint, which supports the QW410. The tablet sends a finished 300 dpi image over LAN or USB. Proven driver, little risk. _Current recommendation._
   - **B. Direct USB from the tablet.** Port Gutenprint's DNP backend protocol to the Android USB Host API. Needs no extra box, but it's real reverse-engineering work and fragile across firmware.
   - **C. Windows mini PC with DNP's official driver and hot folder.** Fully supported, but costlier and power-hungry, and Windows becomes a second platform to maintain.
2. **Camera quality.** The tablet's front camera under booth lighting may look poor next to a DSLR. Test early with real lighting (LED ring or softbox in the cabinet). Fallback: a USB UVC webcam on USB-C OTG.
3. **Kiosk lockdown.** The app must own the tablet (Device Owner + Lock Task mode), survive power cuts, auto-start, and update remotely.
4. **Card payments in Australia.** Choose between Stripe Terminal (Tap to Pay on Android, or a reader such as the S700 or M2), Square, or a local acquirer. Check device NFC certification, fees and settlement.

## 3. Proposed stack (confirmed at the Stage 0 gate)

- **Booth app:** Kotlin + Jetpack Compose, CameraX, Room (offline queue), WorkManager (sync), kiosk via Android Device Policy (Device Owner).
- **Print server (if Option A):** Raspberry Pi OS + CUPS + Gutenprint, plus a small HTTP print agent we write (Python or Go) that exposes printer status and media remaining.
- **Server (decided at the Stage 0 gate):** our own server on owner-run hardware. TypeScript: Fastify API + PostgreSQL + photos on local disk/MinIO, Docker Compose, exposed via a tunnel, encrypted off-site backups. Payments provider and webhooks: see `docs/DECISIONS.md`.
- **Web (portal + guest gallery):** Next.js + TypeScript, served from the same server.
- **Owner app:** Kotlin + Jetpack Compose (same toolchain as the booth app), push notifications from our server.
- **Monorepo:** `apps/booth-android`, `apps/owner-android`, `apps/print-agent`, `apps/web`, `packages/shared` (API schema/types), `infra/`, `docs/`.

## 4. How we work

- **Stage gates.** Each stage ends with a demo or review and your approval before the next one starts.
- **Creative gates (🎨).** Where design input is needed, a **Fable 5.2 subagent** writes 2–4 creative directions: names, visuals, copy and flows. These become HTML mockups in `review/<stage>/index.html`, opened in Chrome for you to approve or mix. Nothing creative is locked in without your sign-off.
- **`/clear` points (⟲).** Between stages. Before each `/clear` I update `docs/STATUS.md` (what's done, decisions, next steps) and commit. After `/clear`, start the next stage with:
  > _"Read CLAUDE.md, docs/DEVELOPMENT_PLAN.md and docs/STATUS.md, then start Stage N."_
- **Decisions log.** Every approved choice goes in `docs/DECISIONS.md`.
- **Secrets.** The GitHub repo is **public**. No keys, venue data or customer data in git. Use `.env` files (gitignored) and platform secret stores.

---

## 5. Stages

### Stage 0: Foundations and hardware spikes
**Goal:** de-risk the hardware and lock in the architecture.
- Repo scaffold (monorepo layout, `.gitignore`, `CLAUDE.md`, docs).
- **Printer spike:** print a 4.5×8 test image via Option A (Pi + CUPS + Gutenprint). Record print time, cutter behaviour (strip cutting) and status and media-count readout. Assess Option B only if you want to avoid the extra box.
- **Camera spike:** a bare CameraX test app on the actual tablet. Capture stills at max resolution in booth-like lighting and compare front camera vs USB webcam.
- **Kiosk spike:** provision the tablet as Device Owner, Lock Task, boot-to-app.
- **Payments research:** a short comparison of Stripe / Square / others for AU, covering Tap to Pay support on the chosen tablet, fees and hardware.
- **Deliverables:** spike reports in `docs/spikes/`, test prints photographed, `DECISIONS.md` updated.
- **Gate:** you approve the printer path, camera choice, cloud stack and payment provider.

⟲ **/clear**

### Stage 1: Product and experience design 🎨 ✅ (gate passed 2026-12-14)
**Goal:** decide what the booth *is* and how it feels.
- 🎨 Fable subagent: brand/name directions for the booth and its UI, inspired by the renders (white, soft curves, arch motif, warm lighting, venue-themable wraps).
- Feature scope workshop: what the booth can and can't do in v1, e.g. photo strips, GIF/boomerang, filters, props overlays, multiple layouts, digital-only mode, AI backgrounds (later?), guestbook messages.
- Guest flow map: attract → choose layout → pay → pose and countdown → capture ×N → review/retake → compose → print + QR → thank you. Include error and timeout paths (printer out of media, payment declined, guest walks away).
- 🎨 Booth screen mockups (portrait or landscape to be confirmed by tablet mounting) as clickable HTML prototypes.
- 🎨 Print layout templates with venue-branding zones. **Re-decide the base format first:** the QW410 only cuts across the roll (no 2×6 strip pair). Candidates: 4×6 "wide strip" of stacked frames, 2 × 4×3 cards (div2), 3 × 4×2 mini-strips (div3), 4×8/4.5×8 if that media is used. Templates need a bleed margin (edges crop).
- **Deliverables:** `review/stage1/index.html` (opened in Chrome), `docs/PRODUCT_SPEC.md` (v1 feature list + flow).
- **Gate:** you approve the v1 scope, flow, visual direction and print templates.

⟲ **/clear**

### Stage 2: Booth app core (offline, no payments)
**Goal:** a working booth on the real tablet that captures and composes photos.
- Compose app shell with the guest flow state machine, idle timeouts and attract loop.
- CameraX capture pipeline: live preview, countdown, burst/multi-shot, flash/light trigger hook.
- Template engine: render the Doorway and Gallery templates at 300 dpi (4x6 = 1200×1800 px) from a JSON template format shared with the cloud (seeded by the zone specs in `review/stage1/templates.html`).
- Local storage + session records (Room). Hidden operator menu (PIN-protected) for settings and test prints.
- Unit tests for the state machine and template rendering. Screenshot tests for key screens.
- **Gate:** demo on the tablet. Full flow ends with a composed image saved on the device.

⟲ **/clear**

### Stage 3: Printing integration
**Goal:** reliable unattended printing.
- Print agent (on the Pi, or in-app if Option B): job queue, retries, status polling, media remaining, error codes (out of paper, ribbon, door open, jam).
- Booth app ↔ print agent protocol: submit job, progress, completion, and failure surfaced to the guest and operator.
- div2 cutting for Twin Cards. Test print the templates: edge crop, cut position, colours, QR scan.
- Low-media and fault alerts held locally until the cloud exists.
- Media remaining reported after every job (feeds the owner app's low-paper forecast in Stage 6A).
- Soak test: 20 prints from the AI mockup photos (owner decision 2026-12-15, was 200+), with recovery drills (agent restart, printer disconnect) inside the 20.
- **Gate:** soak test report + sample prints approved.

⟲ **/clear**

### Stage 4: Cloud backend ✅ (gate passed 2026-12-15)
**Goal:** booths become managed, connected devices.
- Data model: organisations/venues → booths → events → sessions → photos; templates, pricing and promo codes.
- Device enrolment and auth (per-booth credentials, revocable).
- Every booth has a short name set by the owner (e.g. "Booth 2 · Holey Moley Sydney") plus a fixed ID, so several booths are told apart everywhere: portal, owner app, alerts and reports. The name is editable and follows the booth between venues; history stays with the ID. The booth's operator menu shows it.
- Config/template sync to booths, offline-first with eventual consistency.
- Photo upload pipeline (background, resumable) + storage retention policy.
- Telemetry: heartbeat, printer status, media level, app version, crash reports.
- Session events with what the guest chose (product, look, template, retakes, extra copies, digital-only, price), so the owner app and portal can report usage.
- API schema in `packages/shared`. Integration tests against a local Postgres (Docker). Server setup: tunnel, backups, UPS, monitoring.
- **Gate:** a booth enrolled, syncing config, uploading photos and reporting health.

⟲ **/clear**

### Stage 4A: Admin phone app 🎨
**Goal:** the owner runs the booths from their phone: the everyday admin controls, and the whole admin page when needed.
Needs only Stage 4. This is the first version of the owner app (`apps/owner-android`, Kotlin + Compose); Stage 6A adds notifications, paper forecasts, gallery and stats to the same app.
- **Sign-in (decided 2026-12-15): the phone has its own key.** The portal gets a Phones section: make a one-time code, see each phone and when it was last used, cut it off. The app swaps the code for a key kept in the Android Keystore. Its requests use a new address that skips Umbrel's login and checks the key every time; the portal and `/admin` stay behind Umbrel's login. Works on the public address through the tunnel (changed 2026-12-15 at the owner's request), and over Tailscale. No key or password in the repo or the APK.
- 🎨 Look (approved 2026-12-15): **Pocket Desk with extras**, `review/stage4a/index.html`.
- **Booths (home screen):** every booth by name with online/offline, printer, paper left, battery and last heard from.
- **Admin controls:** connection code, rename/move, staff PIN, cut off a booth (with a confirmation), prices, events, promo codes, back up now. These all exist in the admin API today. Remote restart and remote update are Stage 8.
- **Photos:** a Photos tab with the portal's Session roll at phone width: every guest session by day, newest first, tap for the print and photos. View only.
- **Admin page:** opens the full portal inside the app, and the portal's pages are checked and fixed at phone width.
- Clear messages when the phone can't reach the server (no internet, or Tailscale off) or the sign-in has run out. App lock with fingerprint or phone PIN.
- **Install by wireless debugging:** one script builds the app and pushes it over Wi-Fi (`adb pair` once, then `adb connect` and `adb install -r`). It targets the phone by its device ID so it can never install on the booth tablet. Signed with one fixed key kept outside the repo, so updates install over the top. Needs Android 11 or later, with the phone and dev PC on the same Wi-Fi. Steps go in the app's README.
- Tests for the API client, sign-in and error states; screenshot tests for the main screens.
- **Gate:** the app is pushed to your phone over Wi-Fi. From the phone you see Booth 1's live status, rename it and see the tablet follow, and open the full admin page, both at home and on mobile data. An update then installs over the top and keeps you signed in.

⟲ **/clear**

### Stage 5: Payments
**Goal:** guests can pay. Venues and we get paid correctly.
- Provider integration chosen in Stage 0 (e.g. Stripe Terminal Tap to Pay / reader on Android).
- Pricing modes: pay per session, extra prints, free/host-paid event, promo/voucher codes, coin/token not supported (to be confirmed).
- Payment ↔ session linkage. Automatic refund or credit when a print fails after payment.
- Webhooks → sales ledger. Revenue split per venue (if venues share revenue).
- Test-mode end-to-end, then a small live pilot.
- **Gate:** end-to-end paid session in test mode, reconciliation report correct.

⟲ **/clear**

### Stage 6: Operator portal 🎨
**Goal:** run the fleet without touching the booths.
- 🎨 Fable subagent: portal look and feel, matched to the booth brand from Stage 1.
- Fleet dashboard: online/offline, printer status, media remaining, last session, alerts.
- Venue/event management, pricing, booth assignment.
- Template editor: upload venue artwork, place photo slots and text, preview at print size.
- Sales and usage reports, CSV export. Roles: super-admin (us) vs venue owner (their booths only).
- Alerting: email/push for offline booth, low media, printer fault (phone push is the owner app, Stage 6A).
- **Gate:** you run a mock venue end-to-end from the portal.

⟲ **/clear**

### Stage 6A: Owner phone app 🎨
**Goal:** the owner knows what every booth is doing from their phone, without opening the portal.
Built for several booths: every notification, warning, gallery item and stat carries the booth's name (from Stage 4).
Extends the Stage 4A app. Needs Stage 3 (media count) and Stage 4 (sessions, photos and telemetry in the cloud). Uses the same API as the portal.
- 🎨 Fable subagent: notification style and the new screens, in the look approved in Stage 4A.
- **Booths list (home screen, from Stage 4A):** add the paper forecast, last session and today's count to each row. Tap a booth for its own gallery, stats and alerts.
- **Booth used:** a push notification per session, titled with the booth's name ("Booth 2 · Holey Moley: Twin Cards, Neon look, $5"), grouped per booth on the phone. Digest (hourly/daily) and quiet hours, with notifications on or off per booth.
- **Paper likely low:** per booth, named in the warning, forecast from its media remaining and its own recent print rate ("about 40 prints left, likely out by Saturday 9 pm"). Warn when it's under a threshold or forecast to run out before the next restock window. Also: printer fault, ribbon/media out, booth offline.
- **Gallery (bonus):** builds on the Stage 4A Photos tab: filter by booth and event, open the guest gallery link, share or delete a session.
- **Usage stats (bonus):** sessions per day/hour and by weekday, busiest times, product mix, which looks and templates guests pick, retake rate, extra copies, takings, failed prints. Filter by booth, venue and date range, and compare booths side by side.
- Move from the Stage 4A sign-in to an owner account (same roles as the portal), sessions kept on the phone, works with a weak signal.
- Push delivery choice at the start of the stage: Firebase Cloud Messaging (most reliable on Android) or a self-hosted push service on our server. Recorded in `docs/DECISIONS.md`.
- Install over wireless debugging as in Stage 4A; Play Store only if venue owners get the app too.
- **Gate:** with at least two booths (one can be simulated), your phone gets a correctly named notification within a minute of a real session and a named low-paper warning from a test booth, and shows the booths list, gallery and stats per booth for a week of test data.

⟲ **/clear**

### Stage 7: Guest digital experience 🎨
**Goal:** the print is the souvenir, the digital copy is the share.
- 🎨 Fable subagent: gallery page and share design, venue-branded.
- QR on screen and on the print → mobile gallery page (download, share, GIF/boomerang if in scope).
- Optional email/SMS delivery (consent captured), privacy notice, auto-expiry of galleries.
- AU privacy compliance pass (Privacy Act / APPs): retention, deletion requests, no face data stored beyond need.
- **Gate:** scan a real print's QR on a phone, get the photos.

⟲ **/clear**

### Stage 8: Hardening and field pilot
**Goal:** a booth survives a real venue for weeks.
- Remote updates (OTA for the app, managed updates for the print agent), remote config and remote restart.
- Watchdogs: app crash restart, camera/printer reconnect, network loss (offline payments policy).
- Physical install checklist: mounting, cable management, ventilation for the printer, power-on sequence, curtain/lighting.
- Pilot at one venue for 2–4 weeks with daily health review and a fix-forward cadence.
- **Gate:** pilot metrics (uptime, failed prints, payment success, session count) meet agreed targets.

⟲ **/clear**

### Stage 9: Launch and iteration
- Provisioning playbook for new booths (tablet setup, print box image, enrolment).
- Venue onboarding pack, pricing and support process.
- Backlog of v2 ideas from the pilot (AI backgrounds, video messages, multi-booth events, white-label).

---

## 6. Open questions for you

1. **Tablet model and mounting.** Which Android 15 tablet exactly, and will it be portrait or landscape in the cabinet wall?
2. **Extra hardware.** OK to add a small print box (Raspberry Pi) and LED lighting inside the cabinet?
3. **Business model.** Do we sell booths, rent them, revenue-share with venues, or all three? This shapes the portal and payments.
4. **Price point and products.** The render shows "$5". Is it one product, or several (strip vs 4×6, extra copies)?
5. **Connectivity.** Will venues provide Wi-Fi, or should each booth have 4G/5G?
6. **Branding.** Is "Tenon" the guest-facing brand, or is each booth venue-branded with a small Tenon mark?
