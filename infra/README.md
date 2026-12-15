# Infra

The Scooch server runs on the owner's Umbrel box as its own Docker Compose project (`scooch`), beside Umbrel's apps.

| What | Where |
|---|---|
| Code (copied from git HEAD) | `~/scooch/src` on the box |
| Secrets (`DATA_DIR`, `POSTGRES_PASSWORD`, `ADMIN_TOKEN`, `API_PORT`, `GALLERY_BASE_URL`) | `~/scooch/.env` on the box, mode 600, made by `deploy.sh copy`, never in git |
| Postgres data, photos | `~/scooch/data/postgres`, `~/scooch/data/photos` (Umbrel's data partition) |
| API | port 8640 on the LAN and tailnet (`/health`); Postgres has no port outside Compose |

## Deploy

Commit first: only committed code is copied.

```bash
infra/deploy.sh copy   # code → ~/scooch/src, makes .env with fresh secrets the first time
infra/deploy.sh up     # build + start; Docker on Umbrel needs sudo, so it asks for the umbrel password
```

Containers restart on their own (`restart: unless-stopped`) when the box reboots. Migrations run when the API starts.

## Local test database

`pnpm db:up` (repo root) starts Postgres 17 in WSL Docker on 127.0.0.1:55432 with data in memory; `cd apps/api && pnpm test`.

## Still to set up (Stage 4)
Public HTTPS for booths at venues (tunnel), encrypted off-site backups of Postgres + photos, UPS, uptime monitoring.
