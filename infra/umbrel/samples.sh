#!/usr/bin/env bash
# Puts the three sample shoots (invented people) into the live portal's Photos tab, or takes them
# out again. Run from Git Bash on the dev PC:  infra/umbrel/samples.sh [remove]
# Only ever touches data/photos/samples, which holds no guest photos.
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"
HOST=${SCOOCH_HOST:-umbrel}; DIR=umbrel/app-data/tenon-scooch/data/photos
if [ "${1:-}" = remove ]; then ssh "$HOST" "rm -rf ~/$DIR/samples"; echo "Samples removed."; exit; fi
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
node apps/api/test/make-samples.ts "$(cygpath -m "$T" 2>/dev/null || echo "$T")"
tar -C "$T" -cf - samples | ssh "$HOST" "cd ~/$DIR && rm -rf samples samples.new && mkdir samples.new && tar -C samples.new -xf - && mv samples.new/samples samples && rmdir samples.new && ls samples | wc -l"
echo "Samples are in place."
