"""Job queue: kept in SQLite so jobs survive a power cut, printed one sheet at a time by one worker.

Job states:
    queued    waiting for the printer
    printing  sheets going out (printed counts up)
    done      every copy printed
    stopped   the printer stopped part way (out of paper, door open, fault); printed < copies
    failed    could never print (wrong media loaded, unknown print mode, missing file)
    cancelled cancelled before it started

The booth submits with its own job id (session id + attempt), so a retried upload never prints twice.
"""

from __future__ import annotations

import os
import sqlite3
import threading
import time
from dataclasses import dataclass

from .printer import Printer
from .status import PrinterStatus, page_size

FINAL = ("done", "stopped", "failed", "cancelled")


@dataclass
class Job:
    id: str
    mode: str
    copies: int
    state: str
    printed: int
    error: str | None
    created: float
    updated: float

    def to_json(self) -> dict:
        return dict(id=self.id, mode=self.mode, copies=self.copies, state=self.state, printed=self.printed,
                    error=self.error, created=self.created, updated=self.updated)


class JobQueue:
    def __init__(self, printer: Printer, spool: str, db_path: str | None = None, keep_days: float = 7,
                 settle_grace: float = 30.0, settle_timeout: float = 180.0):
        self.printer = printer
        self.spool = spool
        os.makedirs(spool, exist_ok=True)
        self.db = sqlite3.connect(db_path or os.path.join(spool, "jobs.db"), check_same_thread=False)
        self.db.execute("""CREATE TABLE IF NOT EXISTS jobs (
            id TEXT PRIMARY KEY, mode TEXT NOT NULL, copies INTEGER NOT NULL, state TEXT NOT NULL,
            printed INTEGER NOT NULL DEFAULT 0, error TEXT, file TEXT, created REAL NOT NULL, updated REAL NOT NULL)""")
        # Media counter just before the sheet in flight went to CUPS; NULL when no sheet is in flight.
        if "sheet_before" not in [r[1] for r in self.db.execute("PRAGMA table_info(jobs)")]:
            self.db.execute("ALTER TABLE jobs ADD COLUMN sheet_before INTEGER")
        self.db.commit()
        self.keep_days = keep_days
        self.settle_grace = settle_grace
        self.settle_timeout = settle_timeout
        self._db_lock = threading.Lock()
        # Held while a sheet is printing: the backend can't answer status while CUPS holds the USB device.
        self.printer_lock = threading.Lock()
        self._wake = threading.Event()
        self._stop = threading.Event()
        self._worker: threading.Thread | None = None
        self.last_status: PrinterStatus | None = None
        self.current: str | None = None
        self._recover()

    # ------------------------------------------------------------------ storage

    def _q(self, sql: str, args: tuple = ()) -> list[tuple]:
        with self._db_lock:
            rows = self.db.execute(sql, args).fetchall()
            self.db.commit()
            return rows

    def _set(self, job_id: str, **cols) -> None:
        cols["updated"] = time.time()
        keys = ", ".join(f"{k} = ?" for k in cols)
        self._q(f"UPDATE jobs SET {keys} WHERE id = ?", (*cols.values(), job_id))

    def get(self, job_id: str) -> Job | None:
        rows = self._q("SELECT id, mode, copies, state, printed, error, created, updated FROM jobs WHERE id = ?", (job_id,))
        return Job(*rows[0]) if rows else None

    def pending(self) -> int:
        return self._q("SELECT COUNT(*) FROM jobs WHERE state IN ('queued', 'printing')")[0][0]

    def _recover(self) -> None:
        """After a restart, a job that was mid-print can't be trusted to continue: stop it where it got to.

        A job with a sheet in flight (sheet_before set) is left to _settle, which runs first thing in the
        worker: CUPS keeps printing a sheet it already has when the agent restarts, so that sheet may still
        come out and must be counted.
        """
        for (job_id,) in self._q("SELECT id FROM jobs WHERE state = 'printing' AND sheet_before IS NULL"):
            self._set(job_id, state="stopped", error="print agent restarted mid-job")
            self._drop_file(job_id)

    def _settle(self) -> None:
        """Count the sheet each interrupted job had in flight, once the printer has finished with it."""
        rows = self._q("SELECT id, copies, printed, sheet_before FROM jobs WHERE state = 'printing' AND sheet_before IS NOT NULL")
        if not rows:
            return
        with self.printer_lock:
            deadline = time.monotonic() + self.settle_timeout
            while self.printer.queue_length() > 0 and time.monotonic() < deadline:
                time.sleep(1)
            for job_id, copies, printed, before in rows:
                grace = time.monotonic() + self.settle_grace
                while True:
                    st = self.printer.status()
                    self.last_status = st
                    if st.remaining is not None and st.remaining < before:
                        printed += 1
                        break
                    if time.monotonic() >= grace or st.state in ("needs_staff", "fault"):
                        break
                    time.sleep(1)
                if printed >= copies:
                    self._set(job_id, state="done", printed=printed, sheet_before=None)
                else:
                    self._set(job_id, state="stopped", printed=printed, sheet_before=None,
                              error="print agent restarted mid-job")
                self._drop_file(job_id)

    # ------------------------------------------------------------------ API

    def submit(self, job_id: str, mode: str, copies: int, data: bytes) -> tuple[Job, bool]:
        """Add a job. Returns (job, created); an existing id returns the existing job untouched."""
        if (j := self.get(job_id)) is not None:
            return j, False
        if not 1 <= copies <= 20:
            raise ValueError("copies must be 1-20")
        safe = "".join(c for c in job_id if c.isalnum() or c in "-_")[:80]
        if not safe:
            raise ValueError("bad job id")
        path = os.path.join(self.spool, f"{safe}.png")
        with open(path + ".part", "wb") as f:
            f.write(data)
        os.replace(path + ".part", path)
        now = time.time()
        self._q("INSERT INTO jobs (id, mode, copies, state, printed, file, created, updated) VALUES (?, ?, ?, 'queued', 0, ?, ?, ?)",
                (job_id, mode, copies, path, now, now))
        self._wake.set()
        return self.get(job_id), True

    def cancel(self, job_id: str) -> Job | None:
        j = self.get(job_id)
        if j and j.state == "queued":
            self._set(job_id, state="cancelled")
            self._drop_file(job_id)
        return self.get(job_id)

    def status(self) -> PrinterStatus:
        """Live status when the printer is free; otherwise the last reading, marked busy."""
        if self.printer_lock.acquire(blocking=False):
            try:
                self.last_status = self.printer.status()
            finally:
                self.printer_lock.release()
            return self.last_status
        s = self.last_status or PrinterStatus(state="busy")
        return PrinterStatus(**{**s.__dict__, "state": "busy" if s.state == "ready" else s.state})

    # ------------------------------------------------------------------ worker

    def start(self) -> None:
        self._worker = threading.Thread(target=self._run, name="print-worker", daemon=True)
        self._worker.start()

    def stop(self) -> None:
        self._stop.set()
        self._wake.set()
        if self._worker:
            self._worker.join(timeout=5)

    def _next(self) -> tuple[str, str, int, int, str] | None:
        rows = self._q("SELECT id, mode, copies, printed, file FROM jobs WHERE state = 'queued' ORDER BY created LIMIT 1")
        return rows[0] if rows else None

    def _run(self) -> None:
        try:
            self._settle()
        except Exception as e:  # never let recovery kill the worker
            for (job_id,) in self._q("SELECT id FROM jobs WHERE state = 'printing'"):
                self._set(job_id, state="stopped", sheet_before=None, error=f"agent error while recovering: {e}")
        while not self._stop.is_set():
            nxt = self._next()
            if nxt is None:
                self._prune()
                self._wake.wait(timeout=30)
                self._wake.clear()
                continue
            self.run_job(*nxt)

    def run_job(self, job_id: str, mode: str, copies: int, printed: int, path: str) -> None:
        self.current = job_id
        try:
            with self.printer_lock:
                st = self.printer.status()
                self.last_status = st
                ps = page_size(mode, st.media_width)
                if ps is None:
                    self._set(job_id, state="failed",
                              error=f"loaded media ({st.media_type or 'unknown'}) can't print {mode}")
                    return
                if not os.path.exists(path):
                    self._set(job_id, state="failed", error="print file missing")
                    return
                self._set(job_id, state="printing")
                while printed < copies:
                    if st.state in ("needs_staff", "fault", "offline"):
                        self._set(job_id, state="stopped", error=st.problem or st.text)
                        return
                    self._set(job_id, sheet_before=st.remaining)
                    r = self.printer.print_sheet(path, ps)
                    if not r.printed:
                        self._set(job_id, state="stopped", sheet_before=None, error=r.error)
                        return
                    printed += 1
                    self._set(job_id, printed=printed, sheet_before=None)
                    st = self.printer.status()
                    self.last_status = st
                self._set(job_id, state="done")
        except Exception as e:  # never let one job kill the worker
            self._set(job_id, state="stopped", error=f"agent error: {e}")
        finally:
            self.current = None
            j = self.get(job_id)
            if j and j.state in FINAL:
                self._drop_file(job_id)

    def _drop_file(self, job_id: str) -> None:
        rows = self._q("SELECT file FROM jobs WHERE id = ?", (job_id,))
        if rows and rows[0][0] and os.path.exists(rows[0][0]):
            os.remove(rows[0][0])

    def _prune(self) -> None:
        cutoff = time.time() - self.keep_days * 86400
        self._q(f"DELETE FROM jobs WHERE state IN {FINAL} AND updated < ?", (cutoff,))
