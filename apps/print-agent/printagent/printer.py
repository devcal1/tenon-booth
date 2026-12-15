"""Printer drivers: the QW410 through CUPS + Gutenprint, and a fake for tests and for working without hardware.

A driver prints ONE sheet at a time and reports whether it came out. The job queue (jobs.py) loops
over copies so the booth knows exactly how many sheets printed if the printer stops part way.
"""

from __future__ import annotations

import os
import subprocess
import threading
import time
from dataclasses import dataclass

from .status import PrinterStatus, parse


@dataclass
class SheetResult:
    printed: bool
    error: str | None = None


class Printer:
    def status(self) -> PrinterStatus: ...

    def print_sheet(self, path: str, page_size: str) -> SheetResult: ...

    def queue_length(self) -> int:
        """Sheets the print system still holds (CUPS keeps printing them if the agent restarts)."""
        return 0


class CupsPrinter(Printer):
    """The QW410 on a CUPS queue (set up by spike/qw410.sh setup or deploy/install.sh).

    Status comes from the Gutenprint backend directly. A sheet counts as printed when the media
    counter drops, which the spike showed happens once per 4x6 sheet, cut or not.
    """

    def __init__(self, queue: str = "qw410", backend: str = "/usr/lib/cups/backend/gutenprint53+usb",
                 low_at: int = 20, sheet_timeout: float = 120.0, poll: float = 1.0, lp_options: list[str] | None = None,
                 offline_grace: float = 10.0):
        self.queue = queue
        self.backend = backend
        self.low_at = low_at
        self.sheet_timeout = sheet_timeout
        self.poll = poll
        self.offline_grace = offline_grace
        self.lp_options = lp_options if lp_options is not None else ["-o", "StpLaminate=Glossy", "-o", "StpDeCurl=True"]

    def _run(self, args: list[str], env: dict | None = None, timeout: float = 30) -> str:
        r = subprocess.run(args, capture_output=True, text=True, timeout=timeout, env=env)
        # The backend writes status to stderr.
        return (r.stdout or "") + (r.stderr or "")

    def _device_uri(self) -> str | None:
        out = self._run(["lpstat", "-v", self.queue])
        parts = out.strip().split()
        return parts[-1] if parts and "://" in parts[-1] else None

    def status(self) -> PrinterStatus:
        if not self._device_uri():
            return parse("", self.low_at)
        # Standalone mode: with DEVICE_URI set the backend expects CUPS's job arguments and refuses -s.
        # It finds the printer by USB ID (one QW410 per agent).
        env = {k: v for k, v in os.environ.items() if k != "DEVICE_URI"}
        env["BACKEND"] = "dnpds40"
        try:
            return parse(self._run([self.backend, "-s"], env=env), self.low_at)
        except (subprocess.TimeoutExpired, OSError):
            return parse("", self.low_at)

    def queue_length(self) -> int:
        return sum(1 for l in self._run(["lpstat", "-o", self.queue]).splitlines() if l.strip())

    def _queued(self, job: str) -> bool:
        return any(l.split()[0] == job for l in self._run(["lpstat", "-o", self.queue]).splitlines() if l.strip())

    def print_sheet(self, path: str, page_size: str) -> SheetResult:
        before = self.status()
        out = self._run(["lp", "-d", self.queue, "-o", f"PageSize={page_size}", "-o", "StpiShrinkOutput=Expand",
                         "-o", "fit-to-page", *self.lp_options, path])
        # "request id is qw410-12 (1 file(s))"
        words = out.split()
        if "is" not in words:
            return SheetResult(False, f"lp refused the job: {out.strip()}")
        job = words[words.index("is") + 1]
        deadline = time.monotonic() + self.sheet_timeout
        while self._queued(job):
            if time.monotonic() > deadline:
                self._run(["cancel", job])
                return SheetResult(False, "timed out waiting for the printer")
            time.sleep(self.poll)
        # CUPS is done sending; wait for the printer to finish the sheet (media counter drops).
        # A brief "offline" is normal while CUPS lets go of the USB device, so only a lasting one counts.
        offline_since = None
        while time.monotonic() < deadline:
            now = self.status()
            if before.remaining is not None and now.remaining is not None and now.remaining < before.remaining:
                return SheetResult(True)
            if now.state == "offline":
                offline_since = offline_since or time.monotonic()
                if time.monotonic() - offline_since >= self.offline_grace:
                    return SheetResult(False, now.problem or now.text)
            else:
                offline_since = None
            if now.state in ("needs_staff", "fault"):
                return SheetResult(False, now.problem or now.text)
            if before.remaining is None and now.state == "ready":
                return SheetResult(True)  # can't count; trust a clean finish
            time.sleep(self.poll)
        return SheetResult(False, "timed out waiting for the sheet")


class FakePrinter(Printer):
    """Behaves like the QW410 without one: counts media down, can be told to fail."""

    def __init__(self, remaining: int = 150, capacity: int = 150, seconds_per_sheet: float = 0.0, low_at: int = 20,
                 media_type: str = "4x6 (PC)"):
        self.remaining = remaining
        self.capacity = capacity
        self.seconds = seconds_per_sheet
        self.low_at = low_at
        self.media_type = media_type
        self.code = 0
        self.offline = False
        self.lifetime = 0
        self.printed: list[tuple[str, str]] = []
        self._lock = threading.Lock()

    def _text(self) -> str:
        if self.offline:
            return ""
        from .status import CODES
        return (f"INFO: Printer Status: {CODES.get(self.code, 'Error')} ({self.code})\n"
                f"INFO: Media Type: {self.media_type}\n"
                f"INFO: Native Prints Remaining on Media: {self.remaining}\n"
                f"INFO: Native Prints Available on New Media: {self.capacity}\n"
                f"INFO: Lifetime Prints: {self.lifetime}\n")

    def status(self) -> PrinterStatus:
        with self._lock:
            return parse(self._text(), self.low_at)

    def print_sheet(self, path: str, page_size: str) -> SheetResult:
        if self.seconds:
            time.sleep(self.seconds)
        with self._lock:
            if self.offline:
                return SheetResult(False, "offline")
            if self.remaining <= 0:
                self.code = 1100
            if self.code not in (0, 900):
                return SheetResult(False, parse(self._text()).problem)
            self.remaining -= 1
            self.lifetime += 1
            self.printed.append((path, page_size))
            return SheetResult(True)
