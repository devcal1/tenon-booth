#!/usr/bin/env bash
# Deploys the committed HEAD to the Umbrel box (ssh host "umbrel").
#   infra/deploy.sh copy   – copy code to ~/scooch/src, make ~/scooch/.env with fresh secrets if missing
#   infra/deploy.sh up     – (re)build and start; runs sudo on the box, so it asks for the password
set -euo pipefail
HOST=${SCOOCH_HOST:-umbrel}
case "${1:-}" in
  copy)
    git archive --format=tar HEAD package.json pnpm-lock.yaml pnpm-workspace.yaml tsconfig.base.json .dockerignore packages/shared apps/api infra |
      ssh "$HOST" 'set -e; rm -rf ~/scooch/src.new; mkdir -p ~/scooch/src.new ~/scooch/data/photos; tar -x -m -C ~/scooch/src.new;
        rm -rf ~/scooch/src; mv ~/scooch/src.new ~/scooch/src;
        if [ ! -f ~/scooch/.env ]; then (umask 077; {
          echo "DATA_DIR=$HOME/scooch/data"
          echo "POSTGRES_PASSWORD=$(openssl rand -hex 24)"
          echo "ADMIN_TOKEN=$(openssl rand -hex 32)"
          echo "API_PORT=8640"
          echo "GALLERY_BASE_URL="
        } > ~/scooch/.env); echo "made ~/scooch/.env"; fi
        echo "code at ~/scooch/src ($(date))"'
    ;;
  up)
    ssh -t "$HOST" 'cd ~/scooch/src && sudo docker compose --env-file ~/scooch/.env -f infra/compose.yml up -d --build --wait && sudo docker compose --env-file ~/scooch/.env -f infra/compose.yml ps'
    ;;
  *) echo "usage: $0 copy|up"; exit 1 ;;
esac
