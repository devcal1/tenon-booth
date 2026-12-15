#!/bin/bash
# Turns on Scooch's nightly backup. The owner runs this, in their own terminal:
#   ssh -t umbrel bash scooch-backup-setup.sh
# It asks for the NAS address and password, and makes (or takes) the backup key. They are stored
# only on this server, readable only by this user. Nothing is sent anywhere until the app's backup runs.
set -euo pipefail
D=${SCOOCH_DATA:-$HOME/umbrel/app-data/tenon-scooch/data}
[ -d "$D" ] || { echo "The Scooch app isn't installed here ($D)."; exit 1; }
umask 077
mkdir -p "$D/secrets" "$D/backup"

echo "Scooch backup set-up"
echo
echo "1. NAS address, like  rsync://scooch@100.64.0.9/scooch"
echo "   (the NAS's Tailscale IP, and a module used only for Scooch)"
while :; do
  read -rp "   Address: " URL
  [[ "$URL" =~ ^rsync://[^/@[:space:]]+@[^/[:space:]]+/[^[:space:]]+$ ]] && break
  echo "   That doesn't look right. It needs rsync://, the account, @, the IP, / and the module."
done
read -rsp "   Password for that account (hidden): " PW; echo
[ -n "$PW" ] || { echo "No password typed. Nothing was changed."; exit 1; }

echo "   Trying the NAS..."
T=.scooch-setup-test; W=$(mktemp -d); trap 'rm -rf "$W"' EXIT; mkdir "$W/$T" "$W/empty"; echo ok > "$W/$T/ok"
export RSYNC_PASSWORD=$PW
if ! rsync -rt --contimeout=20 --timeout=30 "$W/$T" "${URL%/}/" || ! rsync -r --contimeout=20 --timeout=30 --delete --include="/$T/***" --exclude='*' "$W/empty/" "${URL%/}/"; then
  echo "   The NAS refused a test file (message above). Nothing was changed."; exit 1
fi
echo "   The NAS works: a test file was written and removed."
echo

if [ -f "$D/secrets/backup-key" ]; then
  echo "2. This server already has a backup key. Keeping it."
else
  echo "2. Backup key"
  read -rp "   Press Enter to make a new key. (Replacing a lost server? Paste the old key.) " KEY
  NEW=; [ -n "$KEY" ] || { KEY=$(openssl rand -hex 24 | sed 's/.\{8\}/&-/g; s/-$//'); NEW=1; }
  if [ -n "$NEW" ]; then
    echo
    echo "   $KEY"
    echo
    echo "   SAVE THIS IN YOUR PASSWORD MANAGER NOW. If this server is lost, the backups"
    echo "   cannot be opened without it. Don't paste it into a chat or an email."
    while :; do read -rp "   Saved it? Type its last 4 characters: " L; [ "$L" = "${KEY: -4}" ] && break; echo "   Not a match."; done
  fi
  printf '%s\n' "$KEY" > "$D/secrets/backup-key"
fi
printf '%s\n' "$URL" > "$D/secrets/nas-url"
printf '%s\n' "$PW" > "$D/secrets/nas-password"
echo
echo "DONE. Scooch makes its first backup within 10 minutes. See it in the portal under Backups."
