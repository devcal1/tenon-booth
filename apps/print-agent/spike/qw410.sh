#!/usr/bin/env bash
# QW410 printer spike helper. Runs as root on the print box (WSL Ubuntu now, Pi 5 later).
#   qw410.sh setup            create the CUPS queue on the USB-attached QW410
#   qw410.sh status           printer status + media remaining (Gutenprint dyesub backend)
#   qw410.sh print <png> <size> [extra lp -o options]
#       size: 4.5x8 4.5x8-div2 4.5x8-div4 4.5x6 4.5x6-div2 4.5x6-div3 (4.5" media)
#             4x8 4x8-div2 4x8-div4 4x6 4x6-div2 4x6-div3 (4" media)
set -euo pipefail

QUEUE=qw410
BACKEND=/usr/lib/cups/backend/gutenprint53+usb
MODEL=gutenprint.5.3://dnp-qw410/expert

pagesize() {
  case "$1" in
    4.5x8) echo w324h576 ;;      4.5x8-div2) echo w324h576-div2 ;;  4.5x8-div4) echo w324h576-div4 ;;
    4.5x6) echo w324h432 ;;      4.5x6-div2) echo w324h432-div2 ;;  4.5x6-div3) echo w324h432-div3 ;;
    4x8) echo w288h576 ;;        4x8-div2) echo w288h576-div2 ;;    4x8-div4) echo w288h576-div4 ;;
    4x6) echo w288h432 ;;        4x6-div2) echo w288h432-div2 ;;    4x6-div3) echo w288h432-div3 ;;
    *) echo "unknown size $1" >&2; exit 2 ;;
  esac
}

uri() { "$BACKEND" 2>/dev/null | awk '/QW410|qw410/ {print $2; exit}'; }

case "${1:-}" in
  setup)
    service cups start >/dev/null 2>&1 || true
    u=$(uri); [ -n "$u" ] || { echo "QW410 not found on USB (is it attached to WSL with usbipd?)"; lsusb; exit 1; }
    lpadmin -p "$QUEUE" -v "$u" -m "$MODEL" -E
    lpadmin -p "$QUEUE" -o StpLaminate=Glossy -o StpDeCurl=True
    echo "queue $QUEUE -> $u"
    ;;
  status)
    DEVICE_URI=$(lpstat -v "$QUEUE" | awk '{print $NF}') "$BACKEND" -s 2>&1 || true
    lpstat -p "$QUEUE" -l
    ;;
  print)
    f=${2:?png}; ps=$(pagesize "${3:?size}"); shift 3
    start=$(date +%s.%N)
    job=$(lp -d "$QUEUE" -o PageSize="$ps" -o StpiShrinkOutput=Expand -o fit-to-page "$@" "$f" | awk '{print $4}')
    echo "submitted $job ($ps)"
    while lpstat -o "$QUEUE" | grep -q "^$job "; do sleep 0.5; done
    end=$(date +%s.%N)
    printf 'job %s finished in %.1fs (submit to CUPS-complete)\n' "$job" "$(echo "$end - $start" | bc)"
    ;;
  *) sed -n '2,7p' "$0"; exit 2 ;;
esac
