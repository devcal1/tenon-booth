#!/bin/bash
# One-off: moves the data of the hand-run Compose stack (~/scooch) into the Umbrel app tenon-scooch.
# Run on the Umbrel as root: sudo bash move-from-compose.sh
# 1. stops the old API and dumps its database   2. stops the old stack (frees port 8640)
# 3. waits for the owner to click Install       4. loads the dump and photos into the app, checks counts
# The old data in ~/scooch is never changed. If anything fails, the old stack is started again
# (unless the app already holds port 8640).
set -euo pipefail
H=${UMBREL_HOME:-/home/umbrel}; OLD=$H/scooch; DUMP=$OLD/move-$(date +%Y%m%d-%H%M%S).sql
NEW=$H/umbrel/app-data/tenon-scooch/data
old() { docker compose --env-file $OLD/.env -f $OLD/src/infra/compose.yml "$@"; }
counts() { docker exec "$1" psql -U scooch -d scooch -Atc "select (select count(*) from booths)||' booths, '||(select count(*) from sessions)||' sessions, '||(select count(*) from photos)||' photos, '||(select count(*) from booth_events)||' events, '||(select count(*) from booth_keys where revoked_at is null)||' live keys'"; }
name() { docker ps --format '{{.Names}}' | grep -E "^tenon-scooch[_-]$1[_-]1$" || true; }
back() { [ $? -eq 0 ] && return; echo; echo "STOPPED: something failed."; if [ -z "$(name api)" ]; then echo "Starting the old server again."; old up -d; else echo "The app is installed, so the old server stays off. Its data is safe in $OLD."; fi; }
trap back EXIT

if [ -n "$(name api)" ]; then echo "The app is already installed, so port 8640 is taken. Uninstall it first."; exit 1; fi
old stop api
BEFORE=$(counts scooch-postgres-1)
umask 077; docker exec scooch-postgres-1 pg_dump -U scooch -d scooch --no-owner --no-privileges > "$DUMP"
tail -5 "$DUMP" | grep -q 'PostgreSQL database dump complete' || { echo "The dump is incomplete."; exit 1; }
chown 1000:1000 "$DUMP"
echo "Backed up: $BEFORE"
old down

echo; echo ">>> Now install Scooch from the Tenon store in Umbrel. Waiting up to 30 minutes..."
for i in $(seq 360); do
  API=$(name api)
  [ -n "$API" ] && [ "$(docker inspect -f '{{.State.Health.Status}}' "$API" 2>/dev/null)" = healthy ] && break
  [ "$i" -lt 360 ] || { echo "Not installed in time."; exit 1; }
  sleep 5
done
API=$(name api); DB=$(name db)
[ "$(docker exec "$DB" psql -U scooch -d scooch -Atc 'select count(*) from booths')" = 0 ] || { echo "The app already has booths in it: not overwriting."; exit 1; }

echo "Loading the data..."
docker stop "$API" >/dev/null
docker exec "$DB" psql -q -U scooch -d scooch -v ON_ERROR_STOP=1 -c 'set client_min_messages = warning' -c 'drop schema public cascade' -c 'create schema public'
docker exec -i "$DB" psql -q -U scooch -d scooch -v ON_ERROR_STOP=1 < "$DUMP" >/dev/null
cp -a $OLD/data/photos/. "$NEW/photos/"; chown -R 1000:1000 "$NEW/photos"
docker start "$API" >/dev/null
AFTER=$(counts "$DB")
echo "Before: $BEFORE"; echo "After:  $AFTER"
echo "Photo files: $(find $OLD/data/photos/photos -type f | wc -l) before, $(find "$NEW/photos/photos" -type f | wc -l) after"
# The address the portal shows for connecting tablets: this server's LAN address.
for _ in $(seq 60); do [ "$(docker inspect -f '{{.State.Health.Status}}' "$API")" = healthy ] && break; sleep 2; done
LAN=$(ip -4 route get 1.1.1.1 | grep -oP 'src \K\S+')
docker exec "$DB" psql -q -U scooch -d scooch -c "insert into settings values ('booth_server_url', 'http://$LAN:8640') on conflict do nothing"
echo "Tablets connect to http://$LAN:8640"
[ "$BEFORE" = "$AFTER" ] || { echo "The counts differ. The old data is untouched in $OLD."; exit 1; }
echo "MOVE DONE"
