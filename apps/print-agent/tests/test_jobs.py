import os
import tempfile
import time
import unittest
import unittest.mock

from printagent.jobs import JobQueue
from printagent.printer import CupsPrinter, FakePrinter

PNG = b"\x89PNG\r\n\x1a\n" + b"0" * 100


class JobsTest(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.mkdtemp()
        self.printer = FakePrinter(remaining=10)
        self.q = JobQueue(self.printer, self.dir)

    def run_next(self):
        self.q.run_job(*self.q._next())

    def test_prints_every_copy(self):
        self.q.submit("s1-a1", "4x6-div2", 2, PNG)
        self.run_next()
        j = self.q.get("s1-a1")
        self.assertEqual(("done", 2), (j.state, j.printed))
        self.assertEqual(["w288h432-div2"] * 2, [p for _, p in self.printer.printed])
        self.assertEqual(8, self.q.status().remaining)
        self.assertFalse(os.path.exists(os.path.join(self.dir, "s1-a1.png")), "spool file removed")

    def test_same_id_never_prints_twice(self):
        _, created = self.q.submit("s1-a1", "4x6", 1, PNG)
        self.assertTrue(created)
        self.run_next()
        j, created = self.q.submit("s1-a1", "4x6", 1, PNG)
        self.assertFalse(created)
        self.assertEqual("done", j.state)
        self.assertIsNone(self.q._next())
        self.assertEqual(1, len(self.printer.printed))

    def test_stops_when_paper_runs_out(self):
        self.printer.remaining = 1
        self.q.submit("s2", "4x6", 3, PNG)
        self.run_next()
        j = self.q.get("s2")
        self.assertEqual(("stopped", 1, "out_of_paper"), (j.state, j.printed, j.error))

    def test_door_open_before_start(self):
        self.printer.code = 1000
        self.q.submit("s3", "4x6", 1, PNG)
        self.run_next()
        self.assertEqual(("stopped", 0, "cover_open"), (self.q.get("s3").state, 0, self.q.get("s3").error))

    def test_wrong_media_fails_without_printing(self):
        self.printer.media_type = "4.5x6 (PC)"
        self.q.submit("s4", "4x6", 1, PNG)
        self.run_next()
        j = self.q.get("s4")
        self.assertEqual("failed", j.state)
        self.assertIn("can't print 4x6", j.error)
        self.assertEqual([], self.printer.printed)

    def test_cancel_queued(self):
        self.q.submit("s5", "4x6", 1, PNG)
        self.assertEqual("cancelled", self.q.cancel("s5").state)
        self.assertIsNone(self.q._next())

    def test_restart_mid_job_stops_it_and_keeps_queued_jobs(self):
        self.q.submit("s6", "4x6", 2, PNG)
        self.q.submit("s7", "4x6", 1, PNG)
        self.q._set("s6", state="printing", printed=1)
        q2 = JobQueue(self.printer, self.dir)  # power cut, agent restarts
        self.assertEqual(("stopped", 1), (q2.get("s6").state, q2.get("s6").printed))
        self.assertEqual("s7", q2._next()[0])

    def test_restart_counts_the_sheet_cups_finished(self):
        # Agent restarts while CUPS is printing sheet 1 of 2; CUPS finishes it (counter 10 -> 9).
        self.q.submit("r1", "4x6", 2, PNG)
        self.q._set("r1", state="printing", printed=0, sheet_before=10)
        self.printer.remaining = 9
        q2 = JobQueue(self.printer, self.dir, settle_grace=0.2)
        self.assertEqual("printing", q2.get("r1").state, "left for the worker to settle")
        q2._settle()
        j = q2.get("r1")
        self.assertEqual(("stopped", 1), (j.state, j.printed))

    def test_restart_counts_last_sheet_as_done(self):
        self.q.submit("r2", "4x6", 1, PNG)
        self.q._set("r2", state="printing", printed=0, sheet_before=10)
        self.printer.remaining = 9
        q2 = JobQueue(self.printer, self.dir, settle_grace=0.2)
        q2._settle()
        self.assertEqual(("done", 1), (q2.get("r2").state, q2.get("r2").printed))

    def test_restart_sheet_that_never_came_out_is_not_counted(self):
        self.q.submit("r3", "4x6", 1, PNG)
        self.q._set("r3", state="printing", printed=0, sheet_before=10)
        q2 = JobQueue(self.printer, self.dir, settle_grace=0.2)
        q2._settle()
        j = q2.get("r3")
        self.assertEqual(("stopped", 0, "print agent restarted mid-job"), (j.state, j.printed, j.error))

    def test_settle_waits_for_cups_to_empty(self):
        self.q.submit("r4", "4x6", 1, PNG)
        self.q._set("r4", state="printing", printed=0, sheet_before=10)
        held = [3]

        def queue_length():
            held[0] -= 1
            if held[0] == 0:
                self.printer.remaining = 9  # sheet comes out as CUPS lets go
            return max(held[0], 0)
        self.printer.queue_length = queue_length
        q2 = JobQueue(self.printer, self.dir, settle_grace=0.2)
        with unittest.mock.patch("printagent.jobs.time.sleep"):
            q2._settle()
        self.assertEqual(("done", 1), (q2.get("r4").state, q2.get("r4").printed))

    def test_sheet_in_flight_is_recorded_then_cleared(self):
        self.q.submit("r5", "4x6", 1, PNG)
        seen = []
        orig = self.printer.print_sheet

        def spy(path, ps):
            seen.append(self.q._q("SELECT sheet_before FROM jobs WHERE id = 'r5'")[0][0])
            return orig(path, ps)
        self.printer.print_sheet = spy
        self.run_next()
        self.assertEqual([10], seen)
        self.assertIsNone(self.q._q("SELECT sheet_before FROM jobs WHERE id = 'r5'")[0][0])

    def test_bad_copies_rejected(self):
        with self.assertRaises(ValueError):
            self.q.submit("s8", "4x6", 0, PNG)

    def test_worker_thread_runs_jobs(self):
        self.q.start()
        try:
            self.q.submit("s9", "4x6", 1, PNG)
            deadline = time.time() + 5
            while self.q.get("s9").state != "done" and time.time() < deadline:
                time.sleep(0.02)
            self.assertEqual("done", self.q.get("s9").state)
        finally:
            self.q.stop()


class CupsPrinterTest(unittest.TestCase):
    """The real driver against scripted lp/lpstat/backend output."""

    def test_sheet_counts_when_media_counter_drops(self):
        p = CupsPrinter(poll=0)
        remaining = [150]
        queued = [2]
        calls = []

        def run(args, env=None, timeout=30):
            calls.append(args[0])
            if args[:2] == ["lpstat", "-v"]:
                return "device for qw410: gutenprint53+usb://dnp-qw410/QW4C65033102\n"
            if args[0] == "lp":
                return "request id is qw410-12 (1 file(s))\n"
            if args[:2] == ["lpstat", "-o"]:
                queued[0] -= 1
                return "qw410-12  root  1024  Mon\n" if queued[0] > 0 else ""
            if args[0].endswith("gutenprint53+usb"):
                if "lp" in calls and queued[0] <= 0 and remaining[0] == 150 and calls.count(args[0]) > 2:
                    remaining[0] = 149
                return f"INFO: Printer Status: Idle (0)\nINFO: Media Type: 4x6 (PC)\nINFO: Native Prints Remaining on Media: {remaining[0]}\n"
            return ""

        p._run = run
        r = p.print_sheet("/tmp/x.png", "w288h432")
        self.assertTrue(r.printed, r.error)
        self.assertEqual(149, remaining[0])

    def test_status_runs_backend_standalone(self):
        p = CupsPrinter()
        seen = {}

        def run(args, env=None, timeout=30):
            if args[:2] == ["lpstat", "-v"]:
                return "device for qw410: gutenprint53+usb://dnp-qw410/QW4C65033102\n"
            seen.update(env or {})
            return "INFO: Printer Status: Idle (0)\n"

        p._run = run
        with unittest.mock.patch.dict("os.environ", {"DEVICE_URI": "usb://leftover"}):
            self.assertEqual("ready", p.status().state)
        self.assertNotIn("DEVICE_URI", seen)
        self.assertEqual("dnpds40", seen["BACKEND"])

    def test_brief_offline_after_cups_is_tolerated(self):
        p = CupsPrinter(poll=0, offline_grace=5)
        answers = iter(["150", None, None, "149"])

        def run(args, env=None, timeout=30):
            if args[:2] == ["lpstat", "-v"]:
                return "device for qw410: gutenprint53+usb://dnp-qw410/QW4C65033102\n"
            if args[0] == "lp":
                return "request id is qw410-3 (1 file(s))\n"
            if args[:2] == ["lpstat", "-o"]:
                return ""
            n = next(answers)
            return "" if n is None else f"INFO: Printer Status: Idle (0)\nINFO: Native Prints Remaining on Media: {n}\n"

        p._run = run
        self.assertTrue(p.print_sheet("/tmp/x.png", "w288h432").printed)

    def test_lasting_offline_fails_the_sheet(self):
        p = CupsPrinter(poll=0, offline_grace=0)

        def run(args, env=None, timeout=30):
            if args[:2] == ["lpstat", "-v"]:
                return "device for qw410: gutenprint53+usb://dnp-qw410/QW4C65033102\n"
            if args[0] == "lp":
                return "request id is qw410-4 (1 file(s))\n"
            if args[:2] == ["lpstat", "-o"]:
                return ""
            return "INFO: Printer Status: Idle (0)\nINFO: Native Prints Remaining on Media: 150\n" if not run.sent else ""

        run.sent = False
        orig = run

        def wrapped(args, env=None, timeout=30):
            out = orig(args, env, timeout)
            if args[0] == "lp":
                run.sent = True
            return out

        p._run = wrapped
        r = p.print_sheet("/tmp/x.png", "w288h432")
        self.assertFalse(r.printed)
        self.assertEqual("offline", r.error)

    def test_lp_refusal(self):
        p = CupsPrinter(poll=0)
        p._run = lambda args, env=None, timeout=30: (
            "device for qw410: usb://x\n" if args[:2] == ["lpstat", "-v"] else
            "lp: The printer or class does not exist.\n" if args[0] == "lp" else
            "INFO: Printer Status: Idle (0)\nINFO: Native Prints Remaining on Media: 5\n")
        r = p.print_sheet("/tmp/x.png", "w288h432")
        self.assertFalse(r.printed)
        self.assertIn("lp refused", r.error)


if __name__ == "__main__":
    unittest.main()
