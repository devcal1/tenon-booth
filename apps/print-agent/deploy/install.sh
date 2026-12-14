#!/usr/bin/env bash
# Install or update the print agent on the print box (Raspberry Pi OS / Debian / WSL Ubuntu). Run as root
# from apps/print-agent:  sudo deploy/install.sh
# First install makes /etc/tenon/print-agent.json with a random token (root-only). The token is not
# printed, so it stays out of terminal logs: read it with  sudo cat /etc/tenon/print-agent.json  and
# enter it in the booth's operator menu. Updates keep the existing config.
set -euo pipefail
cd "$(dirname "$0")/.."

apt-get install -y --no-install-recommends cups printer-driver-gutenprint python3 >/dev/null
install -d /opt/tenon-print-agent /var/lib/tenon-print-agent /etc/tenon
rm -rf /opt/tenon-print-agent/printagent
cp -r printagent /opt/tenon-print-agent/

if [ ! -f /etc/tenon/print-agent.json ]; then
  token=$(python3 -c 'import secrets; print(secrets.token_urlsafe(24))')
  umask 077
  cat > /etc/tenon/print-agent.json <<JSON
{"token": "$token", "port": 8631, "queue": "qw410", "spool": "/var/lib/tenon-print-agent", "lowAt": 20}
JSON
  echo "New print agent token saved in /etc/tenon/print-agent.json (root only). Read it with: sudo cat /etc/tenon/print-agent.json"
fi
chmod 600 /etc/tenon/print-agent.json

# CUPS queue for the QW410 (needs the printer plugged in and on).
lpstat -p qw410 >/dev/null 2>&1 || spike/qw410.sh setup

if pidof systemd >/dev/null; then
  install -m 644 deploy/tenon-print-agent.service /etc/systemd/system/
  systemctl daemon-reload
  systemctl enable --now tenon-print-agent
  systemctl restart tenon-print-agent
  systemctl --no-pager status tenon-print-agent | head -5
else
  echo "No systemd: run it with  cd /opt/tenon-print-agent && python3 -m printagent --config /etc/tenon/print-agent.json"
fi
