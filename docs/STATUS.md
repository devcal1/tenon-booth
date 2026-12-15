# Status



**Current stage:** Stage 4 (cloud backend) passed its gate on 2026-12-15. Next: finish Stage 2 at the tablet, then the Stage 4A gate (admin phone app: released and installed 2026-12-15, owner's try-out left), then Stage 5 (payments). Stage 2 has tablet checks left (lit camera test, tune looks, Big Mirror at 1 m); Stage 3 has the Pi 5 repeat left.

## Next up (handoff)
- **Stage 4 gate passed (owner, 2026-12-15).** Left over: buy a UPS for the server.
- **Stage 2, needs the owner at the tablet:** lit camera test with cabinet-style light (locked exposure and white balance), tune the five looks on real photos, check Big Mirror at 1 m.
- **Stage 3:** repeat the 20-print soak on the Pi 5 once it's bought.
- **Stage 4A (admin phone app), started 2026-12-15:** sign-in decided (the phone's own key, see `docs/DECISIONS.md`). Look approved: Pocket Desk with extras, plus a Photos tab. **Server 0.6.1 is live and the app is on the owner's phone** (see Stage 4A progress). Signed in; a few gate checks left.
- **Before Stage 5:** choose the payment provider (`docs/spikes/payments-research.md`).
- **Tablet power:** it runs down on this PC's USB port (45% to 23% over 2026-12-15). Check that it gains charge on its own supply with the booth running.
- `main` was checked for secrets and pushed to GitHub on 2026-12-15. The repo is public: check again before each push.

## Stage 4A progress (started 2026-12-15)

- **Server 0.6.0 (on the Umbrel since 2026-12-15):** phones sign in with a one-time code for their own key (`/app/*`, migration `003_phones.sql`, tables `phones` and `phone_codes`). Portal → Phones adds and cuts off phones. Phones can't manage phones, and `/app` doesn't exist on the public entrance. 38 API tests.
- **App 0.1.0** `apps/owner-android`: booths, one booth and its controls, venues (prices, events, promo codes), photos, server (backup, full admin page, app lock, sign out). Unit and screen tests pass.
- **Tried in an emulator (Android 15) against a local server with sample data:** sign-in, rename, PIN refusal, connection code, cut-off, prices, events, photos, admin page, no connection and back, app lock, phone cut off.
- **`install.ps1`** (wireless debugging) tried on the emulator: install, update over the top, and refusing a device with the booth app.
- **Login wall checked on the live 0.6.0 (2026-12-15, over Tailscale):** `/` and `/admin/*` still go to Umbrel's login; `/app/admin/*` refuses a missing or wrong key (401); path tricks (`/app/../admin`, encoded and backslash forms) reach no admin data. `/app` is 404 on the public address. `/app/portal/` serves the page itself without a login (no data in it), by design.
- **On the owner's phone (2026-12-15):** 0.1.0 installed with `install.ps1`. Signing key and password are in `%USERPROFILE%\.scooch` on this PC: keep a copy, updates need it.
- **Home network:** this PC and the phone (Wi-Fi) couldn't reach the Umbrel (wired) at its LAN address on 2026-12-15; cause not confirmed, possibly the router. The app uses the Umbrel's Tailscale address meanwhile.
- **Phone app through the public address (0.6.1, 2026-12-15; owner's choice):** port 8641 now also has `/app/*`, tunnel rule `^/(v1/|app/|health$)`. Cloudflare is told to keep no copies, the web login cookie is https-only there, the admin page needs the login to load, and wrong-code lockouts count a whole IPv6 /64. 38 API tests; the rule script was rehearsed in WSL with the real cloudflared; admin page in the app tried in the emulator. App 0.1.1 in the repo only changes wording.
- **Live and checked from outside (2026-12-15):** the owner updated to 0.6.1 and ran the tunnel script. On the public address `/app/hello` answers, `/app/admin/*` and `/app/portal/*` are 401 without a key (wrong key and cookie too), `/`, `/admin/*` and path tricks are 404, Cloudflare keeps no copies. Umbrel's login still guards `/` and `/admin` on 8640. **The owner's phone signed in through it and shows Booth 1.** App 0.1.1 then installed over the top (first-install date kept).
- **Left for the gate (owner):** still signed in after the 0.1.1 update; rename Booth 1 and see the tablet follow; open the admin page; the same on mobile data.

## Stage 4 progress (started 2026-12-15)

- **Server host:** the owner's Umbrel box (umbrelOS 2.0.1), as the Umbrel app `tenon-scooch` on port 8640. See `infra/README.md`. (First ran as a hand-run Compose stack in `~/scooch`; that folder was deleted on 2026-12-15 once backups were proved.)
- **Dev PC:** Docker Engine installed in WSL Ubuntu; `pnpm db:up` starts the test Postgres (`infra/compose.dev.yml`, port 55432, data in memory).
- **API contract** `packages/shared` (zod → JSON Schemas in `schema/` for the booth app): enrolment, config, heartbeat, crash reports, session records, event batches, resumable uploads.
- **API** `apps/api` (Fastify + Postgres, migration `001_init.sql`): orgs → venues → booths → events → sessions → photos, templates, prices, promo codes, booth name history, keys, heartbeats, crashes. Admin API (`ADMIN_TOKEN`): orgs, venues, prices, events, templates, promo codes, booths (create, rename/move with history, staff PIN, enrolment code, revoke, fleet list with online/printer/media). Device API: enrol, config with ETag, heartbeat, crashes, session upsert, idempotent events, resumable photo upload. Hourly housekeeping deletes photos past venue retention.
- **Tests:** 20 integration tests against Postgres 17 (`cd apps/api && pnpm test` after `pnpm db:up`), all passing.
- **Booth app 0.3.0 (2026-12-15):** `cloud/` package. Operator menu → Server: address + one-time code connects the booth; key encrypted with the Android Keystore. Sync loop every heartbeat (60 s): heartbeat → config if its version changed (applied when the booth is next on Attract) → crash reports → usage events (Room outbox) → session records → photos of closed sessions (only while idle, 512 KB resumable chunks). Venue, event, prices, template and staff PIN (PBKDF2 hash) come from the server while connected and show read-only in the menu. Room v1 → v2 migration keeps existing sessions. 66 app + 35 core tests (6 new: sync against a fake server, migration).
- **On the tablet against Umbrel (2026-12-15):** enrolled as **Booth 1 · Scooch HQ** (`bth_ZP23M94M1D`, org "Scooch", venue "Scooch HQ": starter names, rename any time). Server sees it online with app 0.3.0, kiosk on, printer ready 114/150, battery, free disk. The 6 sessions already on the tablet synced and all 25 photo files (14 MB) arrived. Renaming the booth on the server reached the tablet within a minute. **Stage 4 gate items shown:** enrolled, syncing config, uploading photos, reporting health. Tablet uses the server's LAN address `http://192.168.1.159:8640` until the tunnel exists.
- **Admin portal (2026-12-15):** Control Desk look, in `apps/api/portal` (plain HTML/JS, served by the API at `/`). Booth table and detail, connection codes, rename/move, staff PIN, cut-off, venues, prices, events, promo codes, address tablets use. Try it with sample data: `pnpm --filter @tenon/api portal:dev` (this PC only). Not applied by the booth app yet: venue colours, max extra copies, promo codes (Stage 5).
- **Umbrel app `tenon-scooch` (2026-12-15):** image 0.2.0 is in the Umbrel's loopback registry; app files are committed in the local `tenon-umbrel-store` clone. Release with `infra/umbrel/release.sh`. Data move from the Compose stack: `infra/umbrel/move-from-compose.sh`, rehearsed in WSL (counts match, booth key still works). **Live since 2026-12-15:** installed from the store, data moved (1 booth, 6 sessions, 25 photos, 39 events, all matched), tablet syncing with its existing key. Checked from the LAN: portal and `/admin` go to Umbrel's login (path tricks too), `/v1` needs a booth key.

- **Found on the tablet:** pressing its power button turns the screen off, and Android then blocks the app's network, so the booth shows offline until it is woken (13:04 to 13:52 that day). **Fixed in booth app 0.3.1 (2026-12-15):** in kiosk, `kiosk/StayAwake.kt` turns the screen back on by itself.
  - On the tablet, with presses sent over adb: lit again about 1.5-2 s after each press on Attract, also after double and rapid presses; still locked, network not blocked (Android only blocks it 5 s after the screen goes off).
  - Mid-session: presses just before and around poses 2, 3 and 4; all four photos came out, the Postcard printed and counted, and the session uploaded.
  - A press during a photo used to be able to refund the guest and leave the booth on "Back soon". The camera now waits to reopen and tries a second time. Also fixed: a camera that timed out never reported it, which left the booth stuck on the pose.
  - 75 app + 35 core tests.

- **Backups (2026-12-15):** built and rehearsed end to end in WSL; live since 0.4.0. See `infra/README.md`. **Running since 2026-12-15:** set up by the owner; the first backup (30 photos, 18 MB) reached the NAS and matched. Restore from the real NAS copy tested the same day with `infra/umbrel/restore-test.sh`: 11 tables and all 30 photo files matched the live app. The old `~/scooch` folder was deleted from the Umbrel the same day, with the owner's OK.
- **Photos tab (2026-12-15):** built as Session roll (0.4.0 in the repo), checked with sample data only. **Live** on the Umbrel as 0.4.0 since 2026-12-15 (store pushed, login wall checked, the booth uploaded a session straight after the update). Booths don't make or upload GIFs yet; the tab shows them once they do.
- **Sample shoots (2026-12-15):** three invented shoots (Twin Cards, Postcard with an event, Digital only) in their own panel under the real photos, as the example for future layouts. Files in `data/photos/samples`, never database rows. `infra/umbrel/samples.sh` puts them on the server, `samples.sh remove` takes them off. The pictures stay out of git.

- **Booth app 0.3.2 (2026-12-15), on the tablet:**
  - **Photo clean-up:** the tablet deletes a session's photos 7 days after they were sent (the record stays; photos not sent yet are never deleted). Runs at start and hourly, only while idle; also clears left-over test prints after a day. On the tablet a planted left-over folder was deleted and all 8 real sessions stayed (the first are due from 2026-12-22).
  - **Empty template fixed:** session `E2XFBBENYP` had no template because the server has none set, so the booth printed its own `door` and recorded nothing. It now records the one it printed with. Older sessions stay empty.
  - `E2XFBBENYP` otherwise checked from the tablet: closed ok, 1 sheet, photos sent, no usage events left to send (the server accepted them; its database was not read directly).
  - 79 app + 35 core tests.

- **Tunnel live (2026-12-15):** `https://api.scoochbooth.com.au`, Cloudflare Tunnel. See `infra/README.md` (Public address). Checked from outside: `/health` 200, booth config 401 without a key, portal and `/admin` 404 (path tricks too).
  - API 0.5.0 (on the Umbrel since 2026-12-15): a second entrance on port 8641 with only the booth API; the portal's entrance refuses Cloudflare traffic. 29 API tests.
  - Umbrel app: `tunnel` container on its own network, pushed with 0.5.0. It started by itself once the set-up script had run.
  - `infra/umbrel/tunnel-setup.sh` is on the Umbrel as `scooch-tunnel-setup.sh`. Rehearsed in WSL with the real cloudflared, then run for real by the owner the same day.
  - Booth app 0.3.3 (on the tablet): server address is https unless typed otherwise; plain http only on private networks. 79 app tests (+1 skipped) + 35 core.
  - **Domain:** the owner registered `scoochbooth.com.au` at GoDaddy. Added to the owner's Cloudflare account (free plan) and the name servers changed to `cruz`/`karl.ns.cloudflare.com` on 2026-12-15; active the same day.
  - **Booth 1 syncs through the public address (2026-12-15)**, with a new key. Always Use HTTPS is on in Cloudflare. Right after the name server change Google's DNS still had the old GoDaddy answers; the owner cleared them on Google's cache page.
  - **Photo upload through the tunnel checked (2026-12-15):** session `7BF02YF8Q0` (Postcard, 4 poses, 1 retake, 1 sheet printed): all 5 files (2.5 MB) arrived within 2 seconds and match the tablet's by sha256. Its template is recorded as `door`, so the 0.3.2 fix is confirmed.

- **Monitoring (2026-12-15):** API 0.5.1 has a public `/v1/status` (server, backup, disk: ok or not, nothing else), released to the store. The watcher is UptimeRobot's free plan, set up as in `infra/README.md` (Monitoring). 0.5.1 is on the Umbrel, and the three monitors run in the owner's UptimeRobot account (email alerts). The server monitor was first made with the rule reversed, which raised a real incident on 2026-12-15 (about 17:29) and cleared once corrected; both the down and up emails reached the owner. Phone alerts need the UptimeRobot app signed in, then Push in-app ticked on each monitor. 30 API tests.

### Still to do in Stage 4
- Possible follow-up: delete one session's photos early from the portal (guest or venue request), with a confirmation. Copies in the backups would need to go too.
- **Power button: done.** Owner checked at the tablet (2026-12-15): the real button and leaving kiosk both work. Left over:
  - On this PC's USB port the tablet runs down while in use (45% to 41% in about half an hour on 2026-12-15). Check it charges on its own supply: a flat tablet is an offline booth.
  - The cabinet should still cover the button.
- UPS.
- ~~Gate: a booth enrolled, syncing config, uploading photos and reporting health~~ passed 2026-12-15.

## Stage 2 progress

Built without the tablet (owner's choice); review page `review/stage2/index.html` shows the real app screens and print sheets (images in `review/stage2/shots/`, local only, made by the screenshot tests).

- **Project:** `apps/booth-android` (`:core` plain Kotlin, `:app` Android). See its README.

- **Guest flow:** pure state machine per `docs/PRODUCT_SPEC.md`, all timeouts, error paths and refunds; `BoothController` runs it with fake camera/card reader/printer behind real interfaces.

- **Print:** template JSON (Doorway, Gallery) from the Stage 1 zone specs, 300 dpi renderer, real QR codes (ZXing), the five prototype looks as colour matrices.

- **Storage:** Room session records saved before capture; power-cut recovery finishes the oldest open session (resumes at Get Ready for the next missing pose if capture was incomplete).

- **UI:** all Big Mirror screens on a 1280x800 design canvas, operator menu (5 taps top-left, PIN).

- **Kiosk (code only, 2026-12-15):** `kiosk/Kiosk.kt` ports the spike's lockdown (Device Owner + Lock Task, HOME alias, boot receiver, no status bar/keyguard, stay on while powered). Kiosk turns on by itself when the booth is Device Owner; staff can leave it, enter it again or remove Device Owner from the operator menu. As owner the booth grants itself the camera. Provisioning steps are in the app README.
  - **On the tablet (2026-12-15):** spike app removed as Device Owner and uninstalled; booth app installed and set as Device Owner with the README steps. On launch: Lock Task LOCKED, status and nav bars gone, camera granted itself. **Reboot passes:** back straight into the booth, locked, camera still granted (Android's own boot to screen-on ~76 s, booth starts ~7 s later as the home app). **Leave/enter kiosk passes:** Leave kiosk unlocks the tablet, brings back the status bar and makes Home go to the normal launcher; reopening the booth doesn't re-lock by itself; Enter kiosk locks again with the booth as Home.

- **Camera (code only, 2026-12-15):** `hw/CameraXCamera.kt` uses the front camera at its highest resolution. The live mirror is a PreviewView in TextureView mode, so the "eyes up" dimming works. Stills are turned upright for either landscape way up and can be flipped to match the mirror, with an 8 s timeout that goes to the camera-failed screen. Operator menu settings: tablet or fake camera, brightness (exposure steps), lock exposure and white balance (locks 1.5 s after the camera starts), and mirror prints (off by default).
  - **On the tablet (2026-12-15):** live mirror works full screen and upright, mirrored like a real mirror (shirt logo reads backwards); countdown clear; last second dims to "Eyes up here"; pose 1 still came out upright and true left-right (mirror prints off). Full sessions ran through on the fake printer with no crash; the owner's Twin Cards and Postcard test sessions were pulled off the tablet and printed on the QW410 through the installed agent (counter 138 → 136). **Stripes fixed:** the faint horizontal stripes on those prints were not light flicker (50 Hz anti-banding is now set anyway, correct for Australia) but the camera's fine 4-row sensor pattern turning into stripes when a 1600 px photo was drawn straight into a small window. The renderer now shrinks each photo by true area averaging first; on the tablet the ripple dropped about 6x (big window 1.82 → 0.30, small 2.83 → 0.45) and the new sheet shows no stripes; **owner confirmed on a QW410 print: stripes gone** (counter 136 → 135). The pink cast came with the light on those poses, not the camera; recheck under the cabinet light. Capture time: **542 ms** for a 1600x1200 still (operator Test photo; spike was 532 ms). **Other way up passes:** with the tablet turned 180° the screen follows, the mirror stays upright and the still comes out upright and true left-right. Still to check: lit camera test (cabinet light), tune the looks.

- **Operator tools (2026-12-15):** Staff PIN change (4–8 digits, not 2580) with a red warning while the default is in use; test photo (shows size and capture time, for tuning under the cabinet light); test print of Twin Cards or Postcard from the last test photo, not saved as a session.

- **Tests:** 80 (flow, templates, renderer pixel/QR checks, still orientation, PIN rules, test print, Room, whole-booth engine on virtual time, 22 screenshots).

- **Mockup photos:** 15 of the Stage 1 set plus audience group D (d1–d3) approved; d4, F and G queued for Gemini after its daily limit (E not wanted). Prompts and approval log in `review/stage1/photo-prompts.md`.



### Still to do in Stage 2

- On the tablet: remove the spike app as Device Owner, provision the booth (README steps), check kiosk enter/leave/reboot.

- On the tablet: check the live mirror (orientation, crop, eyes-up dimming), still orientation both ways up, capture time; lit camera test with locked AE/AWB; tune the five looks on real photos.

- Check Big Mirror on the tablet (legibility at 1 m, tap reach, eyes-up blackout).

- ~~Move the operator PIN to cloud config~~ done in Stage 4: set it per booth on the server (`PATCH /admin/booths/:id {operatorPin}`).

- Real gallery domain (Stage 7).



## Stage 3 progress (started early, 2026-12-15)

- **Print agent** `apps/print-agent` (Python 3 stdlib): HTTP API with token, SQLite job queue that survives restarts, one sheet at a time, a sheet counts when the QW410 media counter drops, idempotent job ids, status parsed to ready/busy/needs_staff/fault/offline with problem codes, media width checked against the print mode, low-media flag. Fake printer mode with fault injection. systemd unit + install script. 32 tests, also run in WSL.

- **Booth app:** `AgentPrinter` (upload with retry on the same job id, poll to the end, returns sheets printed, reason in the operator alerts), printer settings in the operator menu. 85 booth tests.

- **Tested with the QW410 (WSL, 2026-12-15):** status read correctly (Idle, 4x6 media, 143/150 left; real output kept in `tests/fixtures`). Twin Cards x1 printed and counted in 33 s; Postcard x2 printed and counted one by one (~30 s a sheet), counter 143 → 140. Fixed a bug found doing this: the status call set `DEVICE_URI`, which puts the backend in CUPS mode so it refused `-s` (the agent would always have said offline). A short "offline" right after CUPS finishes is now tolerated (10 s).
- **Printer alerts on the booth (2026-12-15):** the booth polls the agent every 15 s and alerts only on a change: printer stopped and why in staff words ("out of paper", "printer door open", "not answering"), the reason changing, "ready again", and "paper low: N prints left" once per roll. A print that stops short checks the printer straight away rather than at the next poll. Not ready → "Digital only today" (as before). The operator menu shows "Printer now" (green ready with prints left, amber low, red stopped). 89 booth tests. Alerts are still local to the tablet; they reach the owner's phone in Stage 4/6A.
- **Print fonts (2026-12-15):** owner picked A · Squish (Fredoka) on `review/stage2/fonts.html`. Bundled in the app (`assets/fonts/Fredoka.ttf` + its OFL licence), set by `print/PrintType.kt` (weight/width per role, long names narrow to width 75 before shrinking, quieter name on Gallery). Fredoka has no macron letters (ā, Ē, Ō): those fall back to the system font. 92 booth tests. Printed a Doorway Twin Card and a Gallery Postcard on the QW410 (counter 140 → 138); **owner checked them: good** (first Gallery print, so Gallery is print-approved too).
- **Soak test, 20 prints (2026-12-15):** 20 sheets of AI mockup photos, all templates, formats, looks and three venues, through the installed agent (counter 134 → 114), with no lost, duplicated or failed jobs. The agent-restart drill found that a sheet CUPS was already printing came out but counted as 0. Fixed: the agent saves the counter before each sheet and settles it after a restart. On re-test the count was exact. Printer-disconnect drill: the job stopped at once with 0 printed. Report: `docs/reports/stage3-soak.md`. **Owner checked all 20 prints (2026-12-15): good.**
- **Tablet → agent over Wi-Fi works (2026-12-15):** the tablet's own Twin Cards session printed on the QW410 through the agent (job `KQEDQNEHCK-…`, counter 135 → 134), the booth waited for the real print, and "Printer now" in the operator menu reads the real printer ("Ready, 135 of 150 prints left"). Dev PC set-up: `%USERPROFILE%\.wslconfig` with `networkingMode=mirrored` (agent on the PC's address, 192.168.1.134:8631) and a WSL (Hyper-V) firewall rule `Tenon-PrintAgent-8631` allowing TCP 8631 from 192.168.1.0/24 (owner added it as admin). Token typed on the tablet straight from the root-only config, never shown.
- **Owner checked the three sheets (2026-12-15): good.** Edge crop, Twin Cards cut position, colours and QR scan all fine.



### Still to do in Stage 3

- Throughput: one sheet at a time costs ~5 s a sheet over the Stage 0 figure; fine for now, revisit if queues build.


- Repeat the soak test on the Pi 5 (same 20 sheets) once it's bought.



## Stage 1 results

All approved by the owner; details in `docs/DECISIONS.md` and `docs/PRODUCT_SPEC.md`. Review pages in `review/stage1/` (open in Chrome).

- **Brand: Scooch** (loud, playful; Night/Lime/Hot pink). Venue-led theming, small "by Scooch" mark, white-label option. Desk name check in `docs/brand/name-check-scooch.md`; formal trade mark search before launch. "Tenon" stays the internal project name. (`brand.html`)

- **Print format: Twin Cards** (4x6 cut div2 → two 4x3 cards, 3 poses each) as base; **Postcard** (uncut 4x6, 4 poses) and **Digital only** as products chosen up front; extra copies on review. (`index.html`)

- **v1 scope:** 3–5 filters, flipbook GIF in gallery, one retake per pose, venue frame only (no digital props). Out: AI backgrounds, guestbook, boomerang.

- **Guest flow:** pay before posing; Ready! button (4 s countdown, auto after 30 s); review auto-prints at 45 s; no back after payment; error paths defined. (`flow.html`)

- **Screens: C · Big Mirror** clickable prototype, defaults approved. (`screens.html`)

- **Print templates: Doorway** (default) + **Gallery** (quiet), Twin Card + Postcard each, zone specs at 300 dpi, 1200x1800 PNG export. (`templates.html`)



## Carried forward from Stage 1

- Realistic mockup photos: owner generates from `review/stage1/photo-prompts.md` into `review/stage1/photos/` (gitignored); the pages pick them up.

- Stage 2: check Big Mirror on the real tablet (legibility at 1 m, tap reach, "eyes up" blackout); design and tune the 3–5 filters for the front camera; real QR codes.

- ~~Stage 3: test print Doorway and Gallery sheets~~ done 2026-12-15, owner approved.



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



## Carried forward from Stage 0

- Buy a Pi 5 (`docs/spikes/pi5-purchase-au.md`) and repeat the printer spike on it before Stage 3.

- Lit camera test (cabinet-style LED, locked AE/AWB, printed 3-frame 4x6) early in Stage 2.

- Spike app is still Device Owner on the tablet: remove it (admin panel → Remove Device Owner) before the real booth app is provisioned.

- Payments decision before Stage 5 (Stripe UX700 preview application if going Stripe).

- Dev PC printer setup: keep WSL running (`wsl -d Ubuntu-24.04 -- sleep infinity`; WSL otherwise shuts down when idle and takes the agent with it) and re-attach the printer after a printer or WSL restart: `usbipd detach --busid 1-2` then `usbipd attach --wsl --busid 1-2` (bus ID moved from 1-1; check `usbipd list`). On the Pi none of this applies.



## Next (Stage 2, continued)

Start with: "Read CLAUDE.md, docs/DEVELOPMENT_PLAN.md and docs/STATUS.md, then continue Stage 2."

First: connect the tablet, remove the spike app as Device Owner, provision the booth app (apps/booth-android/README.md), then test kiosk and camera and do the lit camera test.

