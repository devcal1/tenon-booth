#!/usr/bin/env bash
# Releases the committed HEAD as the Umbrel app `tenon-scooch` (run from Git Bash on the dev PC).
#   1. bump "version" in apps/api/package.json (and releaseNotes in the store) and commit
#   2. infra/umbrel/release.sh
#   3. review, commit and push the tenon-umbrel-store clone it edited, then click Update in Umbrel
# The image is built in WSL Docker and pushed through an SSH tunnel to the registry that the Joinr
# Registry app serves on the Umbrel's loopback (127.0.0.1:4930). No sudo needed on the Umbrel.
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"
export MSYS_NO_PATHCONV=1
HOST=${SCOOCH_HOST:-umbrel}; TUNNEL=14930; DISTRO=Ubuntu-24.04
STORE=${TENON_STORE:-../tenon-umbrel-store}/tenon-scooch
VERSION=$(node -p "require('./apps/api/package.json').version")
REF=127.0.0.1:$TUNNEL/scooch:$VERSION
[ -f "$STORE/docker-compose.yml" ] || { echo "No app folder at $STORE"; exit 1; }
[ -z "$(git status --porcelain -- apps/api packages/shared package.json pnpm-lock.yaml pnpm-workspace.yaml tsconfig.base.json .dockerignore)" ] || { echo "Commit the server code first."; exit 1; }

ssh -N -o ExitOnForwardFailure=yes -o BatchMode=yes -L 127.0.0.1:$TUNNEL:127.0.0.1:4930 "$HOST" & SSH_PID=$!
trap 'kill $SSH_PID 2>/dev/null || true' EXIT
for _ in 1 2 3 4 5 6 7 8 9 10; do curl -fs -m 3 "http://127.0.0.1:$TUNNEL/v2/" >/dev/null && break; sleep 1; done
CODE=$(curl -s -m 5 -o /dev/null -w '%{http_code}' -H 'Accept: application/vnd.oci.image.index.v1+json, application/vnd.oci.image.manifest.v1+json, application/vnd.docker.distribution.manifest.v2+json' "http://127.0.0.1:$TUNNEL/v2/scooch/manifests/$VERSION" || true)
case "$CODE" in
  404) ;;
  200) echo "Version $VERSION is already released: bump it in apps/api/package.json."; exit 1 ;;
  *) echo "The Umbrel's registry didn't answer (HTTP $CODE). Is the Joinr Registry app running?"; exit 1 ;;
esac

git archive --format=tar HEAD package.json pnpm-lock.yaml pnpm-workspace.yaml tsconfig.base.json .dockerignore packages/shared apps/api |
  wsl -d $DISTRO -- sudo docker build -q --label "org.opencontainers.image.revision=$(git rev-parse HEAD)" -t "$REF" -f apps/api/Dockerfile -
wsl -d $DISTRO -- sudo docker push -q "$REF"
DIGEST=$(wsl -d $DISTRO -- sudo docker image inspect -f '{{index .RepoDigests 0}}' "$REF" | tr -d '\r' | sed 's/.*@//')
[[ "$DIGEST" =~ ^sha256:[0-9a-f]{64}$ ]] || { echo "No digest after the push: $DIGEST"; exit 1; }

sed -i -E "s#^(    image: 127\.0\.0\.1:4930/scooch:).*#\1$VERSION@$DIGEST#" "$STORE/docker-compose.yml"
sed -i -E "s#^version: .*#version: '$VERSION'#" "$STORE/umbrel-app.yml"
grep -q "$DIGEST" "$STORE/docker-compose.yml" && echo "Released $VERSION@$DIGEST. Now commit and push the store."
