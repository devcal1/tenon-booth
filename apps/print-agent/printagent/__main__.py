"""Run the print agent.

    python3 -m printagent --config /etc/tenon/print-agent.json
    python3 -m printagent --fake --token dev       # no printer: a fake QW410 (for the booth app on a PC/emulator)

Config (JSON): {"token": "...", "port": 8631, "queue": "qw410", "spool": "/var/lib/tenon-print-agent", "lowAt": 20}
The token can also come from the PRINT_AGENT_TOKEN environment variable. Never commit it.
"""

from __future__ import annotations

import argparse
import json
import os
import sys

from . import VERSION
from .jobs import JobQueue
from .printer import CupsPrinter, FakePrinter
from .server import make_server


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(prog="printagent")
    ap.add_argument("--config")
    ap.add_argument("--fake", action="store_true", help="use a fake printer")
    ap.add_argument("--fake-seconds", type=float, default=6.0, help="seconds per sheet on the fake printer")
    ap.add_argument("--token")
    ap.add_argument("--port", type=int)
    ap.add_argument("--spool")
    a = ap.parse_args(argv)

    cfg = {}
    if a.config:
        with open(a.config) as f:
            cfg = json.load(f)
    token = a.token or os.environ.get("PRINT_AGENT_TOKEN") or cfg.get("token")
    if not token:
        print("No token: set it in the config, PRINT_AGENT_TOKEN or --token.", file=sys.stderr)
        return 2
    port = a.port or cfg.get("port", 8631)
    spool = a.spool or cfg.get("spool", "/var/lib/tenon-print-agent")
    low_at = cfg.get("lowAt", 20)

    printer = FakePrinter(seconds_per_sheet=a.fake_seconds, low_at=low_at) if a.fake else \
        CupsPrinter(queue=cfg.get("queue", "qw410"), low_at=low_at)
    queue = JobQueue(printer, spool)
    queue.start()
    server = make_server(queue, token, port=port)
    print(f"print agent {VERSION} on :{port} ({'fake printer' if a.fake else 'CUPS queue ' + printer.queue}), spool {spool}",
          file=sys.stderr, flush=True)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        queue.stop()
        server.server_close()
    return 0


if __name__ == "__main__":
    sys.exit(main())
