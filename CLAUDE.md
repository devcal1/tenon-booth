# Tenon Booth

Walk-in photo booth system: an Android kiosk app, a DNP DP-QW410 printer, cloud backend, payments, operator portal and guest gallery.

## Start of every session
Read `docs/DEVELOPMENT_PLAN.md` (stages), `docs/STATUS.md` (where we are) and `docs/DECISIONS.md` (what's locked in) before doing anything.

## Hardware
- Android 15, 10" tablet (kiosk, Device Owner / Lock Task).
- DNP DP-QW410 dye-sub, 4.5" roll media, 300 dpi. No official Android driver (see plan §2).
- Cabinet style: white, rounded corners, arched doorway, curtain, venue-themed wraps. Renders in `docs/reference/` (local only, not committed). Ignore the hardware list in that PDF.

## Working rules
- **Design as we go.** For creative or design choices, use a Fable 5.2 subagent (`Agent` with `model: "fable"`) to propose 2–4 directions. Build them as HTML in `review/<stage>/index.html`, open that in Chrome, and get the owner's approval before building.
- Record approved choices in `docs/DECISIONS.md`.
- At the end of a stage, update `docs/STATUS.md` and commit before the owner runs `/clear`.
- The repo is **public**: never commit secrets, `.env` files, customer data or venue data.
