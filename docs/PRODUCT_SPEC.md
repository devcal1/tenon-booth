# Product spec (v1)

_Stage 1 working document. Decisions behind each line are in `docs/DECISIONS.md`._

## Products a guest can buy
| Product | Output | Notes |
|---|---|---|
| **Twin Cards** (base) | One 4x6 cut into 2 × 4x3 identical cards, 3 poses each | Venue footer with 0.7" QR and small "by Tenon" mark |
| **The Postcard** | One uncut 4x6: arched hero + 3 outtakes | Priced separately; more room for venue branding |
| **Digital only** | Gallery link, no print | Cheaper. Also offered automatically when the printer is down |
| Extra copies | Another sheet of the chosen layout | Offered on the review screen |

All prices are configurable per venue. Every session gets a digital gallery (QR).

## Features in v1
- Layout choice at the start (Twin Cards / Postcard / Digital only).
- Capture: 3 poses (Twin Cards) or 4 (Postcard), countdown before each, **one retake per pose** from a short preview.
- **3–5 filters** chosen on the review screen (looks to be designed and tuned for the front camera).
- Venue frame artwork around the photos (no digital props; physical props in the booth).
- Gallery: stills plus a **flipbook GIF** made from the poses.

## Not in v1
- Face-tracked or drag-on sticker props.
- AI or green-screen backgrounds (v2, after the pilot).
- Guestbook messages (comes with event mode).
- Boomerang/video clips.

## Guest flow (approved 2026-12-14)
Payment comes **before posing** (decided 2026-12-14). Timeouts are starting values, configurable in the operator menu.

| # | Screen | What happens | Leaves by | Idle timeout |
|---|---|---|---|---|
| 0 | **Attract** | Venue artwork loop, sample cards, "Tap to start". Shows the booth's state: normal, "Digital only today" (printer down), or "Back soon" (can't take payment) | Tap → 1 | — |
| 1 | **Choose** | Twin Cards / Postcard / Digital only, with prices. Print options greyed out if the printer is down. Promo code link | Pick → 2; Back → 0 | 30 s → 0 |
| 2 | **Pay** | Total on screen, prompt to tap card on the reader. Free/host-paid event mode skips this. Valid 100% promo code skips this | Approved → 3; Cancel → 1 | 60 s → cancel payment, → 0 |
| 3 | **Get ready** | "Payment confirmed", "Look at the camera above the screen", how many poses, lights come up, big **Ready!** button. Tapping it starts a 4 s countdown into pose 1 | Ready! → 4 s → 4 | 30 s → starts the 4 s countdown anyway |
| 4 | **Pose ×N** | 3 poses (Twin Cards) or 4 (Postcard / Digital). 5-second countdown, capture, 4 s preview with **Retake** (once per pose) | After last pose → 5 | Auto-continues; never waits for a tap |
| 5 | **Review** | Composed card preview, 3–5 filter thumbnails, "+ extra copies" (separate card tap), Print / Finish | Print → 6 | 45 s → print with current choices |
| 6 | **Printing** | Progress (~25 s per sheet), gallery QR already shown so guests can scan while they wait | Done → 7 | — |
| 7 | **Thank you** | "Collect your cards below", gallery QR, venue message | Tap or timeout → 0 | 20 s → 0 |

Digital-only sessions skip 6 and go 5 → 7 (the button reads "Finish").

### Error and edge paths
| Situation | What the guest sees | What the booth does |
|---|---|---|
| Guest walks away after paying | Nothing: the session finishes on its own | Starts after the Ready! timeout, captures, auto-prints at review timeout, cards wait in the tray |
| Payment declined / reader error | "Payment didn't go through", try again or go back | Logs it; no session created |
| Booth offline (no Wi-Fi) | Attract shows "Back soon" (card payment needs network) unless in free event mode | Keeps queued uploads; recovers on its own when the network returns |
| Printer out of media / ribbon / fault **before** choosing | Print options greyed, "Digital only today" | Operator alert (held locally until the cloud exists) |
| Printer fails **after** payment | "Sorry, your print didn't come out. Your photos are in the gallery and you've been refunded / credited" + QR | Automatic refund or credit (Stage 5), operator alert, session marked for follow-up |
| Media runs out mid-way through extra copies | Same as above, for the copies not printed | Partial refund of the unprinted copies |
| Camera fails | "Sorry, this booth needs a hand" | Refund if paid, switch to "Back soon", operator alert |
| Power cut or app crash mid-session | On reboot, the booth finishes any paid session that hasn't printed (prints it, or shows its QR) before returning to attract | Paid sessions are written to local storage before capture starts |
| Gallery upload pending (offline) | QR works anyway: page says "Your photos are on their way" until uploaded | QR is made on the booth from the session ID; upload queued |
| Guest taps Back during capture | No back button after payment | — |

## Screen layout
**C · Big Mirror** (approved 2026-12-14), prototype in `review/stage1/screens.html`.

### Prototype defaults (approved 2026-12-14)
Filled in while building the prototype; approved by the owner:
- Countdown 4 s for pose 1 (after Ready!), 5 s for later poses and retakes.
- Free event / 100% promo: a 4 s "On the house" screen instead of Pay.
- Extra copies: Print with extras opens a second card tap (20 s, "Skip extras"); max 3 extras. If review times out, only the paid sheet prints.
- Review's 45 s timer restarts on any tap.
- Extra timeouts: declined 30 s, print failed 30 s, camera failed 20 s.
- Placeholder prices $5 Twin Cards / $7 Postcard / $3 Digital / $3 per extra copy (real prices are per venue).

## Print templates
**Doorway** (default) and **Gallery** (quiet option), each as Twin Card + Postcard. Approved 2026-12-14; see `review/stage1/templates.html` (zone specs in px at 300 dpi) and `docs/DECISIONS.md`.
