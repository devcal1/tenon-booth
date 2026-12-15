// The admin portal with invented sample data, on this PC only: pnpm --filter @tenon/api portal:dev
// Uses its own database (tenon_portal) on the test Postgres (pnpm db:up), wiped at each start.
import { createHash } from 'node:crypto';
import { existsSync, mkdtempSync, readFileSync } from 'node:fs';
import sharp from 'sharp';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { buildApp } from '../src/app.ts';
import type { Backup } from '../src/backup.ts';
import { connect, migrate } from '../src/db.ts';
import { makeSamples } from './make-samples.ts';

const base = 'postgres://tenon:tenon-dev-only@127.0.0.1:55432/';
const root = connect(base + 'tenon_test', 1);
await root`drop database if exists tenon_portal with (force)`;
await root`create database tenon_portal`;
await root.end();
const sql = connect(base + 'tenon_portal');
await migrate(sql);
// A pretend backup, so the Backups page has something to show. BACKUP=off|ok|late
const hoursAgo = (h: number) => new Date(Date.now() - h * 3600_000).toISOString();
const samples = {
  off: { state: 'off' },
  ok: { state: 'ok', lastSuccess: hoursAgo(9), lastLocal: hoursAgo(9), error: null, bytes: 14_200_000, photos: 25, folder: 'scooch-1a2b3c4d' },
  late: { state: 'late', lastSuccess: hoursAgo(75), lastLocal: hoursAgo(3), error: 'The NAS copy failed: rsync: connection timed out', bytes: 14_200_000, photos: 25, folder: 'scooch-1a2b3c4d' },
};
const backup = { configured: true, status: async () => samples[(process.env.BACKUP ?? 'late') as 'ok'], run: async () => true } as unknown as Backup;
const photoDir = mkdtempSync(join(tmpdir(), 'portal-dev-'));
await makeSamples(photoDir);
const app = await buildApp({
  backup,
  sql, adminToken: '', adminAuth: 'umbrel', photoDir,
  portalDir: fileURLToPath(new URL('../portal/', import.meta.url)),
});
const call = async (method: string, url: string, payload?: object, headers: Record<string, string> = { 'x-scooch': '1' }) => {
  const r = await app.inject({ method: method as 'POST', url, payload, headers });
  if (r.statusCode >= 300) throw new Error(`${url} ${r.statusCode} ${r.body}`);
  return r.body ? r.json() : null;
};
const iso = (min: number) => new Date(Date.now() + min * 60_000).toISOString();

const org = await call('POST', '/admin/orgs', { name: 'Scooch', kind: 'operator' });
const venue = (name: string, tagline: string, timezone: string) => call('POST', '/admin/venues', { orgId: org.id, name, tagline, timezone, colours: { flood: '#1b2a6b', plaque: '#ffd23f' } });
const hq = await venue('Scooch HQ', 'Room for one more', 'Australia/Sydney');
const golf = await venue('Harbour Putt Club', 'Putt. Sip. Pose.', 'Australia/Sydney');
const cinema = await venue('Starlight Cinema Leederville', 'Now showing: you.', 'Australia/Perth');
await call('PUT', `/admin/venues/${golf.id}/prices`, { twinCards: 600, postcard: 800, digitalOnly: 300, extraCopy: 300 });
await call('POST', '/admin/events', { venueId: golf.id, name: 'End-of-year party', startsAt: iso(-30), endsAt: iso(240), freeEvent: true });
await call('POST', '/admin/events', { venueId: golf.id, name: 'New Year’s Eve', startsAt: iso(20_000), endsAt: iso(20_400) });
await call('POST', '/admin/promo-codes', { code: 'MATES', kind: 'free', maxUses: 20 });

// Invented people (gitignored; see docs/DECISIONS.md). Without them, plain colours.
const people = (g: string, n: number) => {
  const f = fileURLToPath(new URL(`../../../review/stage1/photos/${g}${n}.jpg`, import.meta.url));
  return existsSync(f) ? Promise.resolve(readFileSync(f)) : sharp({ create: { width: 1152, height: 864, channels: 3, background: `hsl(${(g.charCodeAt(0) * 47 + n * 12) % 360} 50% 60%)` } }).jpeg().toBuffer();
};
/** Like the booth's sheet.png: 1200x1800, two identical cards or one postcard. */
const sheet = async (g: string, product: string) => {
  const [a, b, c] = await Promise.all([1, 2, 3].map((n) => people(g, n)));
  const fit = (x: Buffer, width: number, height: number) => sharp(x).resize({ width, height }).toBuffer();
  const page = (height: number) => sharp({ create: { width: 1200, height, channels: 3, background: '#1b2a6b' } });
  if (product === 'Postcard') return page(1800).composite([{ input: await fit(a, 1120, 780), left: 40, top: 40 }, { input: await fit(b, 1120, 780), left: 40, top: 850 }]).png().toBuffer();
  const card = await page(900).composite([{ input: await fit(a, 720, 720), left: 30, top: 30 }, { input: await fit(b, 390, 345), left: 780, top: 30 }, { input: await fit(c, 390, 345), left: 780, top: 405 }]).png().toBuffer();
  return page(1800).composite([{ input: card, left: 0, top: 0 }, { input: card, left: 0, top: 900 }]).png().toBuffer();
};
let group = 0;
const upload = async (auth: Record<string, string>, sessionId: string, product: string, poses: number, stopAfter = 99) => {
  const g = 'abcdfg'[group++ % 6], files: [string, number | null, string, Buffer][] = [];
  for (let n = 1; n <= poses; n++) files.push(['pose', n, 'image/jpeg', await people(g, n)]);
  if (product !== 'DigitalOnly') files.push(['sheet', null, 'image/png', await sheet(g, product)]);
  for (const [kind, pose, contentType, body] of files.slice(0, stopAfter)) {
    const { uploadId } = await call('POST', '/v1/booth/uploads', { sessionId, kind, pose, contentType, bytes: body.length, sha256: createHash('sha256').update(body).digest('hex') }, auth);
    for (let o = 0; o < body.length; o += 1_000_000) await call('PATCH', `/v1/booth/uploads/${uploadId}`, body.subarray(o, o + 1_000_000), { ...auth, 'content-type': 'application/offset+octet-stream', 'upload-offset': String(o) });
  }
};

const booth = async (name: string, v: { id: string }, hb: object | null, agoMin = 0) => {
  const b = await call('POST', '/admin/booths', { name, venueId: v.id });
  if (!hb) return;
  const { code } = await call('POST', `/admin/booths/${b.id}/enrolment-code`);
  const e = await call('POST', '/v1/enrol', { code, device: { model: 'M10_R04', androidVersion: '15', appVersion: '0.3.0' } });
  const auth = { authorization: `Bearer ${e.boothId}.${e.key}` };
  await call('POST', '/v1/booth/heartbeat', { at: iso(-agoMin), appVersion: '0.3.0', configVersion: null, mode: 'Normal', kiosk: true, freeDiskMb: 40_397, batteryPct: 96, pendingUploads: 0, ...hb }, auth);
  if (agoMin) await sql`update booths set last_seen_at = now() - make_interval(mins => ${agoMin}) where id = ${b.id}`;
  for (const [i, s] of [['TwinCards', 2, 500, 1, 'ok', 0], ['Postcard', 1, 700, 1, 'ok', 0], ['TwinCards', 4, 500, 0, 'print_failed', 500], ['DigitalOnly', 0, 300, 0, 'ok', 0]].entries()) {
    const id = `${b.id.slice(4, 12)}${i}A`;
    await call('PUT', `/v1/booth/sessions/${id}`, { id, venueId: v.id, eventId: null, product: s[0], templateId: null, look: s[1], poses: 3, retakes: 0, paidCents: s[2], extraCopies: 0, extrasPaidCents: 0, refundedCents: s[5], sheetsPrinted: s[3], freeEvent: false, startedAt: iso(-agoMin - 20 * (i + 1)), closedAt: iso(-agoMin - 20 * (i + 1) + 3), outcome: s[4] }, auth);
    // Spread back over three days; the offline booth got halfway through its newest session.
    if (i) await sql`update sessions set started_at = started_at - make_interval(days => ${i === 3 ? 2 : i - 1}) where id = ${id}`;
    await upload(auth, id, s[0] as string, 3, agoMin && !i ? 2 : 99);
  }
};
const pr = (state: string, problem: string | null, mediaLeft: number) => ({ printer: { state, problem, mediaLeft, mediaTotal: 150 } });
await booth('Booth 1 · Scooch HQ', hq, pr('ready', null, 114));
await booth('Booth 2 · Harbour Putt Club', golf, { ...pr('needs_staff', 'out_of_paper', 0), mode: 'DigitalOnlyToday' });
await booth('Booth 3 · Starlight Cinema', cinema, { ...pr('ready', null, 18), pendingUploads: 3 });
await booth('Booth 4 · Harbour Putt Club bar', golf, { ...pr('ready', null, 67), batteryPct: 23, pendingUploads: 12 }, 124);
await booth('Booth 5 · <b>not connected</b>', cinema, null);

// No login in this mode, so never listen beyond this PC.
await app.listen({ host: '127.0.0.1', port: 8641 });
console.log('portal on http://localhost:8641');
