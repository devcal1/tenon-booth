// Entry point. Config from environment (see .env.example); never hard-code secrets.
import { buildApp } from './app.ts';
import { connect, migrate } from './db.ts';
import { housekeeping } from './housekeeping.ts';
import { Backup } from './backup.ts';

const env = (k: string, d?: string) => {
  const v = process.env[k] ?? d;
  if (v === undefined) throw new Error(`${k} is not set`);
  return v;
};

const sql = connect(env('DATABASE_URL'));
const ran = await migrate(sql);
const photoDir = env('PHOTO_DIR', '/data/photos');
const backup = new Backup({
  dir: env('BACKUP_DIR', '/data/backup'), secretsDir: env('SECRETS_DIR', '/data/secrets'), photoDir, databaseUrl: env('DATABASE_URL'),
});
const adminAuth = env('ADMIN_AUTH', 'token') as 'token' | 'umbrel';
const portalDir = process.env.PORTAL_DIR ?? new URL('../portal/', import.meta.url).pathname.replace(/^\/([A-Za-z]:)/, '$1');
const app = await buildApp({
  sql,
  adminAuth,
  adminToken: adminAuth === 'umbrel' ? '' : env('ADMIN_TOKEN'),
  portalDir,
  photoDir,
  backup,
  galleryBaseUrl: process.env.GALLERY_BASE_URL || null,
  heartbeatSeconds: Number(env('HEARTBEAT_SECONDS', '60')),
  logger: true,
  trustProxy: env('TRUST_PROXY', 'loopback,uniquelocal'),
});
if (ran.length) app.log.info({ ran }, 'migrations applied');

const tidy = async () => {
  try { app.log.info(await housekeeping(sql, app.photos), 'housekeeping'); } catch (e) { app.log.error(e, 'housekeeping failed'); }
};
setInterval(tidy, 3600_000).unref();
void tidy();

setInterval(() => { backup.tick().catch((e) => app.log.error(e, 'backup failed')); }, 5 * 60_000).unref();

await app.listen({ host: '0.0.0.0', port: Number(env('PORT', '8640')) });
// The tunnel's entrance (see infra/README.md): the booth API and the phone app, never /admin.
const publicApp = process.env.PUBLIC_PORT ? await buildApp({
  sql, adminToken: '', photoDir, backup, publicEntrance: true, portalDir, logger: true,
  galleryBaseUrl: process.env.GALLERY_BASE_URL || null,
  heartbeatSeconds: Number(env('HEARTBEAT_SECONDS', '60')),
  trustProxy: env('TRUST_PROXY', 'loopback,uniquelocal'),
}) : null;
await publicApp?.listen({ host: '0.0.0.0', port: Number(process.env.PUBLIC_PORT) });
for (const sig of ['SIGTERM', 'SIGINT'] as const) {
  process.on(sig, async () => { await Promise.all([app.close(), publicApp?.close()]); await sql.end({ timeout: 5 }); process.exit(0); });
}
