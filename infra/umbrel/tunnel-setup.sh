#!/bin/bash
# Gives the Scooch booth API a public https address through a Cloudflare Tunnel. No router ports are
# opened. The owner runs this once, in their own terminal, after the domain is active in Cloudflare:
#   ssh -t umbrel sudo bash scooch-tunnel-setup.sh
# It prints a Cloudflare link to approve in a browser, makes the tunnel and its DNS record, and
# leaves the tunnel's key in the app's data/tunnel (only that tunnel: the account-wide certificate
# from the approval is deleted). The app's `tunnel` container uses it from its next start.
set -euo pipefail
HOSTNAME_=${SCOOCH_PUBLIC_HOST:-api.scoochbooth.com.au}
NAME=${SCOOCH_TUNNEL_NAME:-scooch}
D=${SCOOCH_DATA:-/home/umbrel/umbrel/app-data/tenon-scooch/data}
# Same image as the app's docker-compose.yml.
IMAGE=cloudflare/cloudflared:2026.12.0@sha256:cfe98613e211b393c5dd7dfd7adc4d302a16d87d7601b5f193edf343cc1e0254
[ "$(id -u)" = 0 ] || { echo "Run it with sudo: sudo bash $0"; exit 1; }
[ -d "$D" ] || { echo "The Scooch app isn't installed here ($D)."; exit 1; }
if [ -f "$D/tunnel/config.yml" ]; then
  echo "The tunnel is already set up. To start again: delete the tunnel \"$NAME\" in Cloudflare"
  echo "(Zero Trust > Networks > Tunnels), delete $D/tunnel, and run this again."
  exit 1
fi

umask 077
W=$(mktemp -d); chown 1000:1000 "$W"
MADE=
finish() {
  local code=$?
  # Never leave a half-made tunnel behind, nor the account-wide certificate.
  if [ "$code" != 0 ] && [ -n "$MADE" ]; then echo "Undoing: deleting the new tunnel."; cf tunnel delete -f "$MADE" || echo "Couldn't. Delete tunnel \"$NAME\" in Cloudflare."; fi
  rm -rf "$W"
}
trap finish EXIT
cf() { docker run --rm --user 1000:1000 -e HOME=/w -v "$W:/w" "$IMAGE" "$@"; }

echo "Scooch tunnel set-up for https://$HOSTNAME_"
echo
echo "1. Open the link below on your PC, sign in to Cloudflare and choose ${HOSTNAME_#*.}"
echo
cf tunnel login
[ -f "$W/.cloudflared/cert.pem" ] || { echo "Cloudflare wasn't approved. Nothing was changed."; exit 1; }

echo
echo "2. Making the tunnel"
cf tunnel create --credentials-file /w/credentials.json "$NAME"
ID=$(sed -nE 's/.*"TunnelID":"([0-9a-f-]{36})".*/\1/p' "$W/credentials.json")
[ -n "$ID" ] || { echo "No tunnel id came back."; exit 1; }
MADE=$ID

echo "3. Pointing $HOSTNAME_ at it"
OUT=$(cf tunnel route dns "$ID" "$HOSTNAME_" 2>&1) || { echo "$OUT"; exit 1; }
echo "$OUT"
# With the wrong domain chosen in step 1, Cloudflare tacks that domain on the end instead of failing.
if grep -qF "$HOSTNAME_." <<<"$OUT"; then
  echo "That used the wrong domain. Delete the record named above in Cloudflare, run this again and choose ${HOSTNAME_#*.}."; exit 1
fi

cat > "$W/config.yml" <<C
# Made by tenon-booth's infra/umbrel/tunnel-setup.sh. Only the booth API goes through: port 8641 of
# the api container has no portal and no /admin. Never point this at 8640.
tunnel: $ID
credentials-file: /etc/cloudflared/credentials.json
ingress:
  - hostname: $HOSTNAME_
    path: ^/(v1/|health$)
    service: http://api:8641
  - service: http_status:404
C
chown 1000:1000 "$W/config.yml" "$W/credentials.json"
docker run --rm --user 1000:1000 -v "$W:/etc/cloudflared:ro" "$IMAGE" tunnel --config /etc/cloudflared/config.yml ingress validate
install -d -o 1000 -g 1000 -m 700 "$D/tunnel"
install -o 1000 -g 1000 -m 600 "$W/credentials.json" "$W/config.yml" "$D/tunnel/"
MADE=
echo
echo "DONE. https://$HOSTNAME_ works once Scooch 0.5.0 or later is installed (or restarted, if it already is)."
