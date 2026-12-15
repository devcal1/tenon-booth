# Stage 3 soak test (2026-12-15)

20 prints on the QW410 through the installed print agent (WSL on the dev PC), as decided on 2026-12-15 (20 instead of 200+).

## Sheets
- Made with the booth's own print code (`SoakSheets`, run with `SOAK=1`) from the approved AI mockup photos, groups a, b, c, d, f, g.
- Mixed so that every combination came up: Twin Cards and Postcard, Doorway and Gallery templates, all five looks, and three venues. The venues were house Scooch, The Lark (a wine bar palette with an event line and a message), and a long name with macrons on a dark palette.
- Each print took about 25–28 s from the agent taking it to the counter dropping.

## Result
| | |
|---|---|
| Sheets out (printer media counter) | 20 (134 → 114) |
| Sheets the agent counted | 19 before the fix below, exact after it |
| Jobs lost or printed twice | 0 |
| Printer errors | 0 |

## Drills
1. **Agent restart mid-print, sheet 6 (before fix): found a bug.**
   - What happened: CUPS kept printing the sheet it already had, so the sheet came out, but the agent marked the job "stopped, 0 printed".
   - Why it matters: in the booth this would have refunded or reprinted a sheet the guest already had.
2. **The fix.**
   - Before each sheet the agent saves the media counter (`sheet_before`).
   - After a restart, the worker first waits for CUPS to empty, then counts the sheet as printed if the counter dropped. Only after that does it start the next job.
   - Five new tests cover it; 37 agent tests pass.
3. **Agent restart mid-print, sheet 13 (after fix): passed.** The job came back "done, 1 printed", sheet 14 waited until it was settled, and the counts matched (124 → 118 for 6 sheets).
4. **Printer disconnected (usbipd detach): passed.**
   - With the printer disconnected, a job was stopped at once with 0 printed and the error "offline". No paper was used.
   - After reconnecting, the printer read ready within 5 s and the next four sheets printed normally.

## Owner check
All 20 prints approved by the owner on 2026-12-15 ("Prints look good").

## Not covered here
- **A power cut to the printer itself mid-sheet.** It risks a jammed sheet and ribbon. Leave it for the Pi, with staff present.
- **A run long enough to change a roll.**
- **Pi 5 repeat:** the same 20 sheets once the Pi is bought.
