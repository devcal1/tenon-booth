# Print agent

Runs on the in-cabinet print box (Raspberry Pi 5, Raspberry Pi OS Lite; WSL Ubuntu on the dev PC until the Pi arrives)
with CUPS + Gutenprint driving the DNP DP-QW410. A small HTTP API for the booth app: submit a sheet, follow the job,
read printer status and media remaining. Python 3 standard library only, so nothing to install beyond CUPS.

## Layout
| Path | What |
|---|---|
| `printagent/status.py` | Parses the Gutenprint `dnpds40` status output into ready / busy / needs_staff / fault / offline, problem codes (out_of_paper, cover_open, ...), media type and width, prints remaining. Booth print modes → CUPS page sizes for the loaded media |
| `printagent/printer.py` | `CupsPrinter` (lp + lpstat + the backend; a sheet counts as printed when the media counter drops) and `FakePrinter` |
| `printagent/jobs.py` | SQLite job queue, one worker, one sheet at a time. Survives restarts: queued jobs carry on, a job cut off mid-print is marked stopped |
| `printagent/server.py` | HTTP API (below) |
| `deploy/` | `install.sh` (installs/updates, makes the config and token) and the systemd unit |
| `spike/` | Stage 0 printer spike tools (`docs/spikes/printer.md`) |

## API (header `Authorization: Bearer <token>`)
| Call | What |
|---|---|
| `GET /health` | No auth. `{"ok": true, "version": ...}` |
| `GET /v1/status` | `state`, `problem`, `code`, `text`, `media_type`, `media_width`, `remaining`, `capacity`, `low`, `lifetime`, `queue`, `printingJob` |
| `PUT /v1/jobs/<id>?mode=4x6-div2&copies=2` | Body: the PNG/JPEG sheet. 201 created, 200 if that id already exists (never prints twice) |
| `GET /v1/jobs/<id>` | `state` (queued, printing, done, stopped, failed, cancelled), `printed`, `copies`, `error` |
| `DELETE /v1/jobs/<id>` | Cancel while still queued |
| `POST /v1/fake` | Only with `--fake`: set `code` (e.g. 1100 paper end, 1000 cover open), `remaining`, `offline`, `media_type` |

Print modes: `4x6`, `4x6-div2`, `4x6-div3`, `4x8`, `4x8-div2`, `4x8-div4` on 4" media; the same with `4.5x` on 4.5" media.
A mode the loaded media can't print fails the job without printing.

## Run
```
python -m unittest discover -s tests -t .           # tests (Windows or Linux)
python -m printagent --fake --token dev              # fake QW410 on :8631, for the booth app on a PC/emulator
sudo deploy/install.sh                               # print box: install/update; token goes in /etc/tenon/print-agent.json (root only, not printed)
sudo cat /etc/tenon/print-agent.json                 # read the token to enter on the booth
```
On the dev PC (WSL): attach the printer first (`usbipd attach --wsl --busid <id>`, see `docs/spikes/printer.md`), and
for the tablet to reach the agent, WSL needs mirrored networking (`networkingMode=mirrored` in `.wslconfig`) and a
Windows firewall rule for port 8631.

Booth app: operator menu → Printer → turn on "Use the print agent", enter `http://<print box IP>:8631` and the token.

**Dev PC (WSL) as the print box:** the tablet can only reach the agent with WSL in mirrored networking
(`%USERPROFILE%\.wslconfig`: `[wsl2]` `networkingMode=mirrored`, then `wsl --shutdown`) and a WSL firewall rule, run once as admin:
`New-NetFirewallHyperVRule -Name "Tenon-PrintAgent-8631" -DisplayName "Tenon print agent (port 8631, local network)" -Direction Inbound -VMCreatorId '{40E0AC32-46A5-438A-A0B2-2B479E8F2E90}' -Protocol TCP -LocalPorts 8631 -RemoteAddresses 192.168.1.0/24 -Action Allow`.
Keep WSL running (`wsl -d Ubuntu-24.04 -- sleep infinity`) and re-attach the printer with usbipd after a restart.
