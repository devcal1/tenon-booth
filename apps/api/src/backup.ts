import { execFile } from 'node:child_process';
import { existsSync } from 'node:fs';
import { mkdir, readFile, readdir, rename, rm, stat, writeFile } from 'node:fs/promises';
import { join } from 'node:path';

/*
 * Nightly encrypted backup of the database and guest photos, copied to a NAS.
 *
 *   pg_dump (checked) ─┐
 *   photo files ───────┴→ restic repository on this server (encrypted) → rsync to the NAS → compared
 *
 * Off until the owner runs infra/umbrel/backup-setup.sh, which places three files in `secretsDir`:
 * backup-key (encrypts everything: without it the backups can't be read), nas-url, nas-password.
 *
 * The repository folder is named after its own id (scooch-1a2b3c4d), here and on the NAS. A fresh
 * install makes a new repository, so it can never overwrite an older one on the NAS.
 *
 * Guest photos leave the backups 14 days after they leave the server (venue retention), so
 * "deleted" stays true. Database copies hold no photos and are kept for a year.
 */

export interface BackupOptions { dir: string; secretsDir: string; photoDir: string; databaseUrl: string; now?: () => Date }

export interface BackupRecord {
  lastAttempt?: string;
  /** Last time everything worked, NAS copy included. */
  lastSuccess?: string;
  /** Last good encrypted copy on this server, even if the NAS could not be reached. */
  lastLocal?: string;
  error?: string | null;
  /**
   * Set when the NAS refused the login or module: a stamp of the settings it refused. The NAS's
   * firewall blocks an address after a few failed logins, which would also stop other apps' copies
   * from this server, so the same settings are never tried again on their own.
   */
  refused?: string | null;
  bytes?: number;
  photos?: number;
  folder?: string;
}

const HOUR = 3600_000;
export const BACKUP_AT = { hour: 2, minute: 45 }; // server time (TZ)

/** The latest 02:45 at or before `now`. */
export function lastSlot(now: Date): Date {
  const s = new Date(now);
  s.setHours(BACKUP_AT.hour, BACKUP_AT.minute, 0, 0);
  if (s > now) s.setDate(s.getDate() - 1);
  return s;
}

/** Due when tonight's slot has passed without a success; after a failure, try again hourly (nightly once the NAS has refused us). */
export function backupDue(r: BackupRecord, now: Date): boolean {
  if (r.lastSuccess && new Date(r.lastSuccess) >= lastSlot(now)) return false;
  if (r.refused && r.lastAttempt && new Date(r.lastAttempt) >= lastSlot(now)) return false;
  return !r.lastAttempt || now.getTime() - new Date(r.lastAttempt).getTime() >= HOUR;
}

const REFUSED = 'The NAS refused the account, password or module name. It won’t be tried again by itself, so the NAS doesn’t block this server. Run the set-up again, or fix it on the NAS and click Back up now.';

export type BackupState = 'off' | 'running' | 'waiting' | 'ok' | 'late';

export class Backup {
  private o: BackupOptions;
  private running = false;
  constructor(o: BackupOptions) { this.o = o; }

  private secret = (name: string) => join(this.o.secretsDir, name);
  private get stateFile() { return join(this.o.dir, 'state.json'); }
  get configured() { return ['backup-key', 'nas-url', 'nas-password'].every((f) => existsSync(this.secret(f))); }
  private now() { return this.o.now?.() ?? new Date(); }

  async record(): Promise<BackupRecord> {
    try { return JSON.parse(await readFile(this.stateFile, 'utf8')) as BackupRecord; } catch { return {}; }
  }
  private async save(r: BackupRecord) {
    await writeFile(this.stateFile + '.tmp', JSON.stringify(r));
    await rename(this.stateFile + '.tmp', this.stateFile);
  }

  /** For the portal. 'late' = nothing has reached the NAS for two days. */
  async status(): Promise<BackupRecord & { state: BackupState }> {
    const r = await this.record();
    const age = r.lastSuccess ? this.now().getTime() - new Date(r.lastSuccess).getTime() : Infinity;
    const state: BackupState = !this.configured ? 'off' : this.running ? 'running' : age < 48 * HOUR ? 'ok' : r.lastSuccess || r.error ? 'late' : 'waiting';
    return { ...r, state };
  }

  /** Called every few minutes by the server. */
  async tick(): Promise<void> {
    if (!this.configured || this.running) return;
    const r = await this.record();
    if (r.refused && r.refused !== (await this.settingsStamp())) r.refused = null; // set up again: try now
    if (backupDue(r, this.now())) await this.run();
  }

  private async settingsStamp() {
    return (await Promise.all(['nas-url', 'nas-password'].map(async (f) => (await stat(this.secret(f))).mtimeMs))).join('/');
  }

  /**
   * One full backup. Never throws: the result is in the record. False when one is already running.
   * `byHand` also tries settings the NAS has refused before.
   */
  async run(byHand = false): Promise<boolean> {
    if (this.running || !this.configured) return false;
    this.running = true;
    const rec = await this.record();
    rec.lastAttempt = this.now().toISOString();
    try {
      await mkdir(this.o.dir, { recursive: true });
      await this.save(rec);
      const started = this.now().toISOString();
      const repo = await this.localBackup();
      rec.folder = repo;
      rec.lastLocal = started;
      const stats = JSON.parse(await this.restic(repo, ['stats', '--mode', 'raw-data', '--json'])) as { total_size: number };
      rec.bytes = stats.total_size;
      rec.photos = await countFiles(join(this.o.photoDir, 'photos'));
      const stamp = await this.settingsStamp();
      if (!byHand && rec.refused === stamp) throw new Error(REFUSED);
      try { await this.copyToNas(repo); } catch (e) {
        if (!/auth failed|unknown module/i.test((e as Error).message)) throw e;
        rec.refused = stamp;
        throw new Error(REFUSED);
      }
      rec.refused = null;
      rec.lastSuccess = started;
      rec.error = null;
    } catch (e) {
      rec.error = (e as Error).message.slice(0, 400);
    } finally {
      await this.save(rec).catch(() => {});
      this.running = false;
    }
    return true;
  }

  private async localBackup(): Promise<string> {
    const staging = join(this.o.dir, 'staging'), photos = join(this.o.photoDir, 'photos');
    await rm(staging, { recursive: true, force: true });
    await mkdir(staging, { recursive: true });
    await mkdir(photos, { recursive: true });
    const repo = (await this.findRepo()) ?? (await this.createRepo());
    await this.restic(repo, ['unlock']); // a lock left by a restart; nothing else uses this repository
    const dump = join(staging, 'scooch.dump');
    await this.pg('pg_dump', ['--format=custom', '--no-owner', '--no-privileges', `--file=${dump}`]);
    if (!(await this.pg('pg_restore', ['--list', dump])).includes('TABLE DATA public booths')) throw new Error('The database copy is incomplete.');
    await this.restic(repo, ['backup', '--quiet', '--host', 'scooch', '--tag', 'db', dump]);
    await this.restic(repo, ['backup', '--quiet', '--host', 'scooch', '--tag', 'photos', photos]);
    await rm(staging, { recursive: true, force: true });
    const keep = (tag: string, ...k: string[]) => this.restic(repo, ['forget', '--quiet', '--host', 'scooch', '--group-by', 'host,tags', '--tag', tag, ...k]);
    await keep('db', '--keep-daily', '14', '--keep-weekly', '8', '--keep-monthly', '12');
    await keep('photos', '--keep-within', '14d');
    await this.restic(repo, ['prune', '--quiet', '--max-unused', '0']);
    // Read it all back while it is small; a random tenth a night once it is over 5 GB.
    const { total_size } = JSON.parse(await this.restic(repo, ['stats', '--mode', 'raw-data', '--json'])) as { total_size: number };
    await this.restic(repo, ['check', '--quiet', total_size < 5e9 ? '--read-data' : '--read-data-subset=10%'])
      .catch((e: Error) => { throw new Error(`The copy on this server is damaged, so it was not sent to the NAS. ${e.message}`); });
    return repo;
  }

  private async findRepo(): Promise<string | null> {
    const all = (await readdir(this.o.dir).catch(() => [])).filter((n) => /^scooch-[0-9a-f]{8}$/.test(n));
    if (all.length > 1) throw new Error('More than one backup folder on this server. Keep only the right one.');
    return all[0] ?? null;
  }

  private async createRepo(): Promise<string> {
    await rm(join(this.o.dir, 'new'), { recursive: true, force: true });
    await this.restic('new', ['init', '--quiet']);
    const { id } = JSON.parse(await this.restic('new', ['cat', 'config'])) as { id: string };
    const name = `scooch-${id.slice(0, 8)}`;
    await rename(join(this.o.dir, 'new'), join(this.o.dir, name));
    return name;
  }

  private async nas() {
    const url = (await readFile(this.secret('nas-url'), 'utf8')).trim().replace(/\/+$/, '');
    if (!/^rsync:\/\/[^/@\s]+@[^/\s]+\/\S+$/.test(url)) throw new Error('The NAS address should look like rsync://account@100.64.0.9/module.');
    return { url, env: { RSYNC_PASSWORD: (await readFile(this.secret('nas-password'), 'utf8')).replace(/\r?\n$/, '') } };
  }

  /**
   * Adds what the NAS lacks and removes what has expired, in our folder only, then compares the two.
   * Repository files never change once written, so one that is already on the NAS is never
   * overwritten: a file damaged here shows up in the comparison instead of replacing the good one.
   */
  private async copyToNas(repo: string) {
    const { url, env } = await this.nas();
    const args = ['-rt', '--omit-dir-times', '--delete-after', '--exclude=/*/locks/*', '--timeout=120', '--contimeout=20'];
    const src = join(this.o.dir, repo);
    await run('rsync', [...args, '--ignore-existing', src, `${url}/`], env).catch((e: Error) => { throw new Error(`The NAS copy failed: ${e.message}`); });
    const left = await run('rsync', [...args, '--dry-run', '--itemize-changes', src, `${url}/`], env);
    if (left.trim()) throw new Error('The NAS copy does not match this server’s copy.');
  }

  // ---- restore (src/backup-cli.ts) ----

  async list(): Promise<string> {
    const repo = await this.findRepo();
    return repo ? this.restic(repo, ['snapshots', '--compact']) : 'No backups on this server. Use "nas" to see the NAS.';
  }
  async listNas(): Promise<string[]> {
    const { url, env } = await this.nas();
    return (await run('rsync', ['--contimeout=20', `${url}/`], env)).split('\n').map((l) => l.trim().split(/\s+/).pop() ?? '').filter((n) => /^scooch-[0-9a-f]{8}$/.test(n));
  }
  /** Fetches a backup folder from the NAS on a server that has none of its own (a replacement). */
  async fetch(folder: string) {
    if (!/^scooch-[0-9a-f]{8}$/.test(folder)) throw new Error('Name a folder that "nas" lists.');
    const have = await this.findRepo();
    if (have && have !== folder) throw new Error(`This server already has ${have}. Move it away first.`);
    const { url, env } = await this.nas();
    await mkdir(this.o.dir, { recursive: true });
    await run('rsync', ['-rt', '--contimeout=20', '--timeout=120', `${url}/${folder}`, this.o.dir], env);
    await this.restic(folder, ['check', '--quiet', '--read-data']);
  }
  /** Replaces the database and puts back missing photos. Keeps the replaced database beside it. */
  async restore(snapshot = 'latest') {
    const repo = await this.findRepo();
    if (!repo) throw new Error('No backups on this server: fetch them from the NAS first.');
    const before = join(this.o.dir, `before-restore-${this.now().toISOString().replace(/[:.]/g, '-')}.dump`);
    const work = join(this.o.dir, 'restore');
    await rm(work, { recursive: true, force: true });
    await this.restic(repo, ['restore', snapshot, '--tag', 'db', '--host', 'scooch', '--target', work]);
    const dump = join(work, this.o.dir, 'staging', 'scooch.dump');
    await stat(dump);
    await this.pg('pg_dump', ['--format=custom', '--no-owner', `--file=${before}`]);
    await this.pg('psql', ['-q', '-v', 'ON_ERROR_STOP=1', '-c', 'set client_min_messages = warning', '-c', 'drop schema public cascade', '-c', 'create schema public']);
    await this.pg('pg_restore', ['--no-owner', '--exit-on-error', '--single-transaction', '--dbname', this.pgEnv().PGDATABASE, dump]);
    const photos = join(this.o.photoDir, 'photos');
    await this.restic(repo, ['restore', `latest:${photos}`, '--tag', 'photos', '--host', 'scooch', '--target', photos]);
    await rm(work, { recursive: true, force: true });
    return before;
  }

  // ---- tools ----

  private restic(repo: string, args: string[]) {
    return run('restic', args, {
      RESTIC_REPOSITORY: join(this.o.dir, repo), RESTIC_PASSWORD_FILE: this.secret('backup-key'), RESTIC_CACHE_DIR: join(this.o.dir, 'cache'),
    });
  }
  private pgEnv() {
    const u = new URL(this.o.databaseUrl);
    return { PGHOST: u.hostname, PGPORT: u.port || '5432', PGUSER: decodeURIComponent(u.username), PGPASSWORD: decodeURIComponent(u.password), PGDATABASE: u.pathname.slice(1) };
  }
  private pg(tool: string, args: string[]) { return run(tool, args, this.pgEnv()); }
}

async function countFiles(dir: string): Promise<number> {
  return (await readdir(dir, { recursive: true, withFileTypes: true })).filter((f) => f.isFile()).length;
}

/** Secrets go in the environment or files, never in arguments (other processes can read those). */
function run(cmd: string, args: string[], env: Record<string, string>): Promise<string> {
  return new Promise((resolve, reject) => {
    execFile(cmd, args, { env: { PATH: process.env.PATH, HOME: '/tmp', TZ: process.env.TZ, ...env }, maxBuffer: 64 * 1024 * 1024, timeout: 3 * HOUR }, (err, stdout, stderr) => {
      if (!err) return resolve(stdout);
      const why = stderr.trim().split('\n').filter(Boolean)[0] ?? err.message;
      reject(new Error(`${cmd}: ${why}`));
    });
  });
}
