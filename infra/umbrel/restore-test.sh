#!/bin/bash
# Proves the NAS backup can be restored: fetches it from the NAS, restores it into a throw-away
# database and folder, compares that with the live app, then deletes the throw-away copy.
# Run on the Umbrel (the owner types the sudo password):
#   scp infra/umbrel/restore-test.sh umbrel:scooch-restore-test.sh
#   ssh -t umbrel sudo bash scooch-restore-test.sh
# The live app is only read. It keeps running throughout.
set -euo pipefail
[ "$(id -u)" = 0 ] || { echo "Run this with sudo."; exit 1; }
D=/home/umbrel/umbrel/app-data/tenon-scooch/data
find_one() { docker ps --format '{{.Names}}' | grep -E "^tenon-scooch[-_]$1[-_]1$" || { echo "The live $1 container isn't running." >&2; exit 1; }; }
API=$(find_one api); DB=$(find_one db)
IMG=$(docker inspect -f '{{.Config.Image}}' "$API"); PGIMG=$(docker inspect -f '{{.Config.Image}}' "$DB")
N=scooch-restore-test; PW=$(openssl rand -hex 16)
T=$(mktemp -d /home/umbrel/.scooch-restore-test.XXXXXX)
clean() { docker rm -fv $N-db >/dev/null 2>&1 || true; docker network rm $N >/dev/null 2>&1 || true; rm -rf "$T"; echo "Temporary copy deleted."; }
trap clean EXIT
mkdir "$T/backup" "$T/photos"; chown -R 1000:1000 "$T"; chmod 700 "$T"

docker network create $N >/dev/null
docker run -d --name $N-db --network $N -e POSTGRES_USER=scooch -e POSTGRES_DB=scooch -e POSTGRES_PASSWORD="$PW" "$PGIMG" >/dev/null
for _ in $(seq 60); do docker exec $N-db pg_isready -q -h 127.0.0.1 -U scooch && break; sleep 1; done
cli() { docker run --rm --network $N --user 1000:1000 -e TZ=Australia/Sydney -e DATABASE_URL="postgres://scooch:$PW@$N-db:5432/scooch" \
  -v "$T/backup:/data/backup" -v "$T/photos:/data/photos" -v "$D/secrets:/data/secrets:ro" "$IMG" node src/backup-cli.ts "$@"; }

echo "1. Looking on the NAS"
F=$(cli nas | grep -E '^scooch-[0-9a-f]{8}$' || true)
LIVE=$(basename "$(ls -d "$D"/backup/scooch-*)")
grep -qx "$LIVE" <<<"$F" || { echo "The NAS doesn't have this server's backup ($LIVE). It has: ${F:-nothing}"; exit 1; }
echo "   found $LIVE"
echo "2. Fetching it and reading every byte back"; cli fetch "$LIVE" | sed 's/^/   /'
echo "3. Restoring into the temporary database"; cli restore --yes >/dev/null; echo "   restored"

echo "4. Comparing with the live app"
q() { docker exec "$1" sh -c 'psql -qAt -U "$POSTGRES_USER" -d "${POSTGRES_DB:-$POSTGRES_USER}" -c "$0"' "$2"; }
BAD=0
# Rows in the backup that are missing from, or different in, the live database. Newer live rows are fine.
for t in orgs venues prices events templates promo_codes booths booth_venue_history sessions booth_events photos; do
  # Health figures on booths change every minute, so compare the parts that don't.
  case $t in booths) cols="id||'|'||name||'|'||coalesce(venue_id,'')||'|'||created_at" ;; *) cols="$t::text" ;; esac
  q $N-db "select md5($cols) from $t" | sort > "$T/r"; q "$DB" "select md5($cols) from $t" | sort > "$T/l"
  miss=$(comm -23 "$T/r" "$T/l" | wc -l)
  printf '   %-20s backup %5s   live %5s   %s\n' $t "$(wc -l < "$T/r")" "$(wc -l < "$T/l")" "$([ "$miss" = 0 ] && echo same || echo "$miss DIFFERENT")"
  [ "$miss" = 0 ] || BAD=1
done
files() { (cd "$1" && find . -type f -exec sha256sum {} + | sort); }
files "$T/photos/photos" > "$T/r"; files "$D/photos/photos" > "$T/l"
miss=$(comm -23 "$T/r" "$T/l" | wc -l)
printf '   %-20s backup %5s   live %5s   %s\n' "photo files" "$(wc -l < "$T/r")" "$(wc -l < "$T/l")" "$([ "$miss" = 0 ] && echo identical || echo "$miss DIFFERENT")"
[ "$miss" = 0 ] && [ -s "$T/r" ] || BAD=1
[ $BAD = 0 ] && echo "RESTORE TEST PASSED" || { echo "RESTORE TEST FOUND DIFFERENCES (see above)"; exit 1; }
