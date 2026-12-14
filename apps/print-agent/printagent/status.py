"""Printer status: what the booth needs to know, parsed from the Gutenprint dnpds40 backend.

The backend prints lines like (to stderr, `BACKEND=dnpds40 gutenprint53+usb -s`):

    INFO: Printer Status: Paper End (1100)
    INFO: Native Prints Remaining on Media: 144
    INFO: Native Prints Available on New Media: 150
    INFO: Media Type: 4x6 (PC)

Exact wording is checked against the real QW410 in tests/fixtures (see docs/spikes/printer.md).
"""

from __future__ import annotations

import re
from dataclasses import asdict, dataclass, field

# DNP status codes (Gutenprint dnpds40). Anything else >= 2000 is a hardware fault.
CODES = {
    0: "Idle",
    1: "Printing",
    500: "Cooling Print Head",
    510: "Cooling Paper Motor",
    900: "Standby Mode",
    1000: "Cover Open",
    1010: "No Scrap Box",
    1100: "Paper End",
    1200: "Ribbon End",
    1300: "Paper Jam",
    1400: "Ribbon Error",
    1500: "Paper Definition Error",
    1600: "Data Error",
}
BUSY = {1, 500, 510}
READY = {0, 900}
# Problems staff can fix at the booth (open the door, load media, empty the scrap box).
STAFF_FIX = {1000: "cover_open", 1010: "no_scrap_box", 1100: "out_of_paper", 1200: "out_of_ribbon",
             1300: "paper_jam", 1400: "ribbon_error", 1500: "wrong_media"}


@dataclass
class PrinterStatus:
    # ready | busy | needs_staff | fault | offline
    state: str
    code: int | None = None
    text: str = ""
    # Machine-readable problem for alerts: out_of_paper, cover_open, ..., hardware_fault, offline.
    problem: str | None = None
    media_type: str | None = None
    # Loaded media width in inches (4.0 or 4.5), from the media type.
    media_width: float | None = None
    remaining: int | None = None
    capacity: int | None = None
    lifetime: int | None = None
    low: bool = False
    raw: list[str] = field(default_factory=list)

    def to_json(self) -> dict:
        d = asdict(self)
        d.pop("raw")
        return d


_STATUS = re.compile(r"Printer Status:\s*(.+?)\s*\((\d+)\)\s*$")
_STATUS_PLAIN = re.compile(r"Printer Status:\s*(\S.*?)\s*$")
_REMAINING = re.compile(r"(?:Native Prints Remaining on Media|Media Level):\s*(\d+)")
_LEVEL = re.compile(r"Media Level:\s*(\d+)\s*/\s*(\d+)")
_CAPACITY = re.compile(r"Native Prints Available on New Media:\s*(\d+)")
_MEDIA = re.compile(r"Media Type:\s*(.+?)\s*$")
_LIFETIME = re.compile(r"Lifetime(?: Prints)?:\s*(\d+)")


def media_width(media_type: str | None) -> float | None:
    """4.5" media types start with 4.5 or 5 (DNP names them e.g. "4.5x6", "5x7"); the rest of the QW410 range is 4"."""
    if not media_type:
        return None
    m = media_type.strip().lower()
    if m.startswith("4.5") or m.startswith("5x") or "4.5x" in m:
        return 4.5
    if m.startswith("4x") or "4x6" in m or "4x8" in m:
        return 4.0
    return None


def classify(code: int | None, text: str) -> tuple[str, str | None]:
    if code is None:
        t = text.lower()
        if t.startswith("idle") or "standby" in t:
            return "ready", None
        if "print" in t or "cooling" in t:
            return "busy", None
        return "fault", "unknown_status"
    if code in READY:
        return "ready", None
    if code in BUSY:
        return "busy", None
    if code in STAFF_FIX:
        return "needs_staff", STAFF_FIX[code]
    return "fault", "hardware_fault"


def parse(output: str, low_at: int = 20) -> PrinterStatus:
    """Parse backend status output. Unparseable output means the printer isn't answering: offline."""
    lines = [l.strip() for l in output.splitlines() if l.strip()]
    code: int | None = None
    text = ""
    media = remaining = capacity = lifetime = None
    for line in lines:
        body = re.sub(r"^(INFO|ERROR|DEBUG|WARNING):\s*", "", line)
        if (m := _STATUS.search(body)) and code is None:
            text, code = m.group(1), int(m.group(2))
        elif (m := _STATUS_PLAIN.search(body)) and not text:
            text = m.group(1)
        if (m := _LEVEL.search(body)):
            remaining, capacity = int(m.group(1)), int(m.group(2))
        elif (m := _REMAINING.search(body)):
            remaining = int(m.group(1))
        if (m := _CAPACITY.search(body)):
            capacity = int(m.group(1))
        if (m := _MEDIA.search(body)):
            media = m.group(1)
        if (m := _LIFETIME.search(body)):
            lifetime = int(m.group(1))
    if code is None and not text:
        return PrinterStatus(state="offline", problem="offline", text="no answer from printer", raw=lines)
    if code is not None and not text:
        text = CODES.get(code, str(code))
    state, problem = classify(code, text)
    return PrinterStatus(
        state=state, code=code, text=text, problem=problem,
        media_type=media, media_width=media_width(media),
        remaining=remaining, capacity=capacity, lifetime=lifetime,
        low=remaining is not None and remaining <= low_at, raw=lines,
    )


# Booth print modes -> CUPS PageSize, per loaded media width (Gutenprint dnp-qw410 names).
PAGE_SIZES = {
    4.0: {"4x6": "w288h432", "4x6-div2": "w288h432-div2", "4x6-div3": "w288h432-div3",
          "4x8": "w288h576", "4x8-div2": "w288h576-div2", "4x8-div4": "w288h576-div4"},
    4.5: {"4.5x6": "w324h432", "4.5x6-div2": "w324h432-div2", "4.5x6-div3": "w324h432-div3",
          "4.5x8": "w324h576", "4.5x8-div2": "w324h576-div2", "4.5x8-div4": "w324h576-div4"},
}


def page_size(mode: str, width: float | None) -> str | None:
    """CUPS page size for a booth print mode on the loaded media, or None if this media can't print it."""
    if width is None:
        # Unknown media: trust the mode's own width.
        width = 4.5 if mode.startswith("4.5") else 4.0
    return PAGE_SIZES.get(width, {}).get(mode)
