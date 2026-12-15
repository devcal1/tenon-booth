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

## Backups

Nightly at 02:45 Sydney time (hourly retries unless the NAS refuses the login, catch-up after downtime), inside the app (`apps/api/src/backup.ts`): checked `pg_dump` + photo files → encrypted restic repository in `data/backup` → rsync over Tailscale to the NAS → compared. Status and **Back up now** are in the portal under Backups.

- **Kept:** database daily 14, weekly 8, monthly 12. Photos: 14 days after they are deleted on the server.
- **NAS folder:** `scooch-<id>`, one per repository. A fresh install gets a new id, so it can't overwrite older backups. Files already on the NAS are never overwritten.
- **The backup key** is in the owner's password manager. Without it and without this server, the backups can't be opened.

**Set-up (owner, once):**

1. On the NAS: a new private shared folder for Scooch only; the rsync server (port 873) on; a new rsync account that can write only to that module. If the NAS offers snapshots or versioning, turn them on for the folder: they protect it if someone takes over the Umbrel.
2. `ssh -t umbrel bash scooch-backup-setup.sh` (`umbrel/backup-setup.sh`). It asks for the address (`rsync://account@<NAS Tailscale IP>/<module>`) and the password, tests them, and makes the key.

### Restore

`RUN="sudo docker exec tenon-scooch_api_1 node src/backup-cli.ts"` (or `tenon-scooch-api-1`; see `sudo docker ps`).

- **Same server, bad data:** `$RUN list`, then `$RUN restore <id> --yes` (a `db` snapshot id, or leave it out for the latest), then restart Scooch in Umbrel. The replaced database is kept in `data/backup`.
- **New server:** install Joinr Registry, release the image to it, install Scooch. Run the set-up and paste the saved key. Then `$RUN nas`, `$RUN fetch scooch-<id>`, `$RUN restore --yes`, restart the app. If the first automatic backup already made a new folder, move that `data/backup/scooch-*` away before `fetch`.
- Then check Booths in the portal: a booth cut off after that backup was made has its key back, so cut it off again. If the server's address changed, each tablet needs a new code.

Rehearsed in WSL on 2026-12-15 (wrong password, NAS off, damaged and missing files, total loss, fresh install).

**Test it now and then** (it only reads the live app; the owner types the sudo password): copy `umbrel/restore-test.sh` to the Umbrel as `scooch-restore-test.sh` and run `ssh -t umbrel sudo bash scooch-restore-test.sh`. It restores the real NAS copy into a throw-away database, compares it with the live one and deletes it. Passed 2026-12-15.

## Sample shoots

`infra/umbrel/samples.sh` copies three invented shoots into the portal's Photos tab; `infra/umbrel/samples.sh remove` deletes them. It needs the mockup photos and soak-test prints, which exist only on the dev PC. Run it again after a reinstall: samples are not backed up.

## Local

`pnpm db:up` (repo root) starts Postgres 17 in WSL Docker on 127.0.0.1:55432, data in memory. Then `pnpm test` in `apps/api`, or `pnpm --filter @tenon/api portal:dev` for the portal with sample data on http://localhost:8641.

## History

Until 2026-12-15 the server was a hand-run Compose stack in `~/scooch` on the box. `umbrel/move-from-compose.sh` moved its data into the app. `~/scooch` (old data, `.env`, the database dump) is kept as a fallback until off-site backups exist, then delete it: it holds guest photos.

## Still to set up (Stage 4)

Public HTTPS for booths at venues (tunnel), UPS, uptime monitoring (nothing outside the portal warns about a late backup yet).
