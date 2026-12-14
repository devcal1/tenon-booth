import unittest
from pathlib import Path

from printagent.status import page_size, parse

IDLE = """INFO: Printer Status: Idle (0)
INFO: Media Type: 4x6 (PC)
INFO: Native Prints Remaining on Media: 144
INFO: Native Prints Available on New Media: 150
"""


FIXTURES = Path(__file__).parent / "fixtures"


class StatusTest(unittest.TestCase):
    def test_real_qw410_idle(self):
        # Captured from the QW410 (gutenprint 5.3 backend 0.123G, dnpds40 0.145), 2026-12-15.
        s = parse((FIXTURES / "qw410-idle.txt").read_text())
        self.assertEqual(("ready", 0, "Idle"), (s.state, s.code, s.text))
        self.assertEqual("4x6 (PC)", s.media_type)
        self.assertEqual(4.0, s.media_width)
        self.assertEqual((143, 150), (s.remaining, s.capacity))
        self.assertFalse(s.low)

    def test_backend_in_cups_mode_is_offline(self):
        # What the backend says when DEVICE_URI is set: it wants CUPS job arguments.
        self.assertEqual("offline", parse((FIXTURES / "qw410-cups-mode.txt").read_text()).state)

    def test_idle_with_media(self):
        s = parse(IDLE)
        self.assertEqual("ready", s.state)
        self.assertEqual((144, 150, 4.0), (s.remaining, s.capacity, s.media_width))
        self.assertFalse(s.low)

    def test_paper_end_needs_staff(self):
        s = parse("ERROR: Printer Status: Paper End (1100)\n")
        self.assertEqual(("needs_staff", "out_of_paper", 1100), (s.state, s.problem, s.code))

    def test_ribbon_end(self):
        self.assertEqual("out_of_ribbon", parse("INFO: Printer Status: Ribbon End (1200)").problem)

    def test_hardware_fault(self):
        s = parse("INFO: Printer Status: Cutter Error (2300)")
        self.assertEqual(("fault", "hardware_fault"), (s.state, s.problem))

    def test_printing_is_busy(self):
        self.assertEqual("busy", parse("INFO: Printer Status: Printing (1)").state)

    def test_no_output_is_offline(self):
        s = parse("ERROR: Printer open failure (No matching printers found!)\n")
        self.assertEqual(("offline", "offline"), (s.state, s.problem))

    def test_low_media(self):
        s = parse(IDLE.replace("144", "12"), low_at=20)
        self.assertTrue(s.low)

    def test_generic_media_level_line(self):
        s = parse("INFO: Printer Status: Idle (0)\nDNP Media Level: 87 / 300\n")
        self.assertEqual((87, 300), (s.remaining, s.capacity))

    def test_page_sizes_follow_loaded_media(self):
        self.assertEqual("w288h432-div2", page_size("4x6-div2", 4.0))
        self.assertEqual("w288h432", page_size("4x6", None))
        self.assertIsNone(page_size("4x6", 4.5))  # 4x6 can't print on 4.5" media
        self.assertEqual("w324h432", page_size("4.5x6", 4.5))


if __name__ == "__main__":
    unittest.main()
