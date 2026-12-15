# Infra

The Scooch server (Postgres, booth API, admin portal, guest photos) runs on the owner's Umbrel box as the Umbrel app **`tenon-scooch`**, from the `tenon` community store ([tenon-umbrel-store](https://github.com/devcal1/tenon-umbrel-store)).

| What | Where |
|---|---|
| Admin portal | Umbrel dashboard → Scooch, or port 8640. Umbrel's login guards it: keep **Require Umbrel login** on |
| Booth API | port 8640, `/v1/*`, each booth's own key. `/health` is open too |
| Data | `~/umbrel/app-data/tenon-scooch/data/` (`postgres`, `photos`). **Uninstalling the app deletes it** |
| Image | Joinr Registry app on the Umbrel (`127.0.0.1:4930/scooch`), pinned by digest. That app must be running to install or update |

## Release

1. Bump `version` in `apps/api/package.json` and commit.
2. `infra/umbrel/release.sh` (Git Bash on the dev PC; needs WSL Docker). Builds, pushes through SSH, and writes the version and digest into the `../tenon-umbrel-store` clone.
3. Write `releaseNotes` in `tenon-scooch/umbrel-app.yml`, commit and push the store, then click Update in Umbrel (it looks for changes about every five minutes). Migrations run when the API starts.

Never reuse a version or change the app id or port.

## Local

`pnpm db:up` (repo root) starts Postgres 17 in WSL Docker on 127.0.0.1:55432, data in memory. Then `pnpm test` in `apps/api`, or `pnpm --filter @tenon/api portal:dev` for the portal with sample data on http://localhost:8641.

## History

Until 2026-12-15 the server was a hand-run Compose stack in `~/scooch` on the box. `umbrel/move-from-compose.sh` moved its data into the app. `~/scooch` (old data, `.env`, the database dump) is kept as a fallback until off-site backups exist, then delete it: it holds guest photos.

## Still to set up (Stage 4)

Public HTTPS for booths at venues (tunnel), encrypted off-site backups of Postgres + photos, UPS, uptime monitoring.
