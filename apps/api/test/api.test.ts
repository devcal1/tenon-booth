import { afterAll, beforeEach, describe, expect, it } from 'vitest';
import { createHash } from 'node:crypto';
import sharp from 'sharp';
import { existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { BoothConfig } from '@tenon/shared';
import { checkPin } from '../src/pin.ts';
import { housekeeping } from '../src/housekeeping.ts';
import { ADMIN, device, enrolledBooth, setup, type Ctx } from './helpers.ts';
import { buildApp } from '../src/app.ts';

let ctx: Ctx;
beforeEach(async () => { if (ctx) await ctx.close(); ctx = await setup(); });
afterAll(async () => { await ctx?.close(); });

const hb = (over: Record<string, unknown> = {}) => ({
  at: new Date().toISOString(), appVersion: '0.4.0', configVersion: null,
  printer: { state: 'ready', problem: null, mediaLeft: 112, mediaTotal: 150 },
  mode: 'Normal', kiosk: true, freeDiskMb: 20_000, batteryPct: 100, pendingUploads: 0, ...over,
});

describe('enrolment and auth', () => {
  it('enrols with a one-time code; the code works once', async () => {
    const org = await ctx.admin('POST', '/orgs', { name: 'Us', kind: 'operator' });
    const booth = await ctx.admin('POST', '/booths', { name: 'Booth 1' });
    expect(booth.id).toMatch(/^bth_[0-9A-Z]{10}$/);
    const { code } = await ctx.admin('POST', `/booths/${booth.id}/enrolment-code`);
    expect(code).toMatch(/^[0-9A-Z]{4}-[0-9A-Z]{4}$/);
    // Typed in lower case without the dash still works.
    const r = await ctx.app.inject({ method: 'POST', url: '/v1/enrol', payload: { code: code.replace('-', '').toLowerCase(), device: device() } });
    expect(r.statusCode).toBe(200);
    expect(r.json()).toMatchObject({ boothId: booth.id, name: 'Booth 1' });
    const again = await ctx.app.inject({ method: 'POST', url: '/v1/enrol', payload: { code, device: device() } });
    expect(again.statusCode).toBe(404);
    expect(org.kind).toBe('operator');
  });

  it('rejects missing, wrong and revoked keys', async () => {
    const b = await enrolledBooth(ctx);
    const ok = await ctx.app.inject({ method: 'GET', url: '/v1/booth/config', headers: b.auth });
    expect(ok.statusCode).toBe(200);
    expect((await ctx.app.inject({ method: 'GET', url: '/v1/booth/config' })).statusCode).toBe(401);
    const wrong = { authorization: `Bearer ${b.boothId}.not-the-key` };
    expect((await ctx.app.inject({ method: 'GET', url: '/v1/booth/config', headers: wrong })).statusCode).toBe(401);
    await ctx.admin('POST', `/booths/${b.boothId}/revoke`);
    expect((await ctx.app.inject({ method: 'GET', url: '/v1/booth/config', headers: b.auth })).statusCode).toBe(401);
  });

  it('re-enrolling (replacement tablet) cuts off the old key', async () => {
    const b = await enrolledBooth(ctx);
    const { code } = await ctx.admin('POST', `/booths/${b.boothId}/enrolment-code`);
    const r = await ctx.app.inject({ method: 'POST', url: '/v1/enrol', payload: { code, device: device() } });
    const fresh = { authorization: `Bearer ${b.boothId}.${r.json().key}` };
    expect((await ctx.app.inject({ method: 'GET', url: '/v1/booth/config', headers: b.auth })).statusCode).toBe(401);
    expect((await ctx.app.inject({ method: 'GET', url: '/v1/booth/config', headers: fresh })).statusCode).toBe(200);
  });

  it('locks out an address after 10 wrong codes', async () => {
    for (let i = 0; i < 10; i++) {
      const r = await ctx.app.inject({ method: 'POST', url: '/v1/enrol', payload: { code: 'AAAA-AAAA', device: device() } });
      expect(r.statusCode).toBe(404);
    }
    const r = await ctx.app.inject({ method: 'POST', url: '/v1/enrol', payload: { code: 'AAAA-AAAA', device: device() } });
    expect(r.statusCode).toBe(429);
  });

  it('admin API needs the admin token', async () => {
    expect((await ctx.app.inject({ method: 'GET', url: '/admin/booths' })).statusCode).toBe(401);
    expect((await ctx.app.inject({ method: 'GET', url: '/admin/booths', headers: { authorization: 'Bearer nope' } })).statusCode).toBe(401);
  });
});

describe('booth name and config sync', () => {
  it('config carries the booth name, venue theme and prices, and matches the shared schema', async () => {
    const b = await enrolledBooth(ctx);
    await ctx.admin('PUT', `/venues/${b.venue.id}/prices`, { twinCards: 600, postcard: 800, digitalOnly: 300, extraCopy: 250 });
    const r = await ctx.app.inject({ method: 'GET', url: '/v1/booth/config', headers: b.auth });
    const cfg = BoothConfig.parse(r.json());
    expect(cfg.booth).toEqual({ id: b.boothId, name: 'Booth 2 · Holey Moley Sydney' });
    expect(cfg.venue?.theme.name).toBe('Holey Moley Sydney');
    expect(cfg.prices).toEqual({ twinCards: 600, postcard: 800, digitalOnly: 300, extraCopy: 250 });
    expect(cfg.operatorPin).toBeNull();
  });

  it('unchanged config answers 304; a rename changes the version and the heartbeat reply says so', async () => {
    const b = await enrolledBooth(ctx);
    const first = await ctx.app.inject({ method: 'GET', url: '/v1/booth/config', headers: b.auth });
    const etag = first.headers.etag as string;
    const same = await ctx.app.inject({ method: 'GET', url: '/v1/booth/config', headers: { ...b.auth, 'if-none-match': etag } });
    expect(same.statusCode).toBe(304);

    await ctx.admin('PATCH', `/booths/${b.boothId}`, { name: 'Booth 2 · Holey Moley Melbourne' });
    const beat = await ctx.app.inject({ method: 'POST', url: '/v1/booth/heartbeat', headers: b.auth, payload: hb({ configVersion: first.json().version }) });
    expect(beat.json().configVersion).not.toBe(first.json().version);
    const next = await ctx.app.inject({ method: 'GET', url: '/v1/booth/config', headers: { ...b.auth, 'if-none-match': etag } });
    expect(next.statusCode).toBe(200);
    expect(next.json().booth.name).toBe('Booth 2 · Holey Moley Melbourne');
  });

  it('name and venue changes keep history with the fixed id', async () => {
    const b = await enrolledBooth(ctx);
    const v2 = await ctx.admin('POST', '/venues', { orgId: b.org.id, name: 'Cinema Paradiso' });
    await ctx.admin('PATCH', `/booths/${b.boothId}`, { name: 'Booth 2 · Cinema Paradiso', venueId: v2.id });
    const detail = await ctx.admin('GET', `/booths/${b.boothId}`);
    expect(detail.id).toBe(b.boothId);
    expect(detail.history.map((h: { name: string }) => h.name)).toEqual(['Booth 2 · Holey Moley Sydney', 'Booth 2 · Cinema Paradiso']);
    expect(detail.history[0].to_at).not.toBeNull();
  });

  it('staff PIN is sent hashed and the booth can check it', async () => {
    const b = await enrolledBooth(ctx);
    const bad = await ctx.app.inject({ method: 'PATCH', url: `/admin/booths/${b.boothId}`, payload: { operatorPin: '2580' }, headers: { authorization: 'Bearer test-admin-token-0123456789abcdef' } });
    expect(bad.statusCode).toBe(400);
    await ctx.admin('PATCH', `/booths/${b.boothId}`, { operatorPin: '418203' });
    const cfg = (await ctx.app.inject({ method: 'GET', url: '/v1/booth/config', headers: b.auth })).json();
    expect(cfg.operatorPin).toMatch(/^pbkdf2\$\d+\$/);
    expect(cfg.operatorPin).not.toContain('418203');
    expect(checkPin('418203', cfg.operatorPin)).toBe(true);
    expect(checkPin('418204', cfg.operatorPin)).toBe(false);
  });

  it('a running host-paid event shows up in config', async () => {
    const b = await enrolledBooth(ctx);
    const now = Date.now();
    await ctx.admin('POST', '/events', { venueId: b.venue.id, name: 'Sam & Alex wedding', startsAt: new Date(now - 3600_000).toISOString(), endsAt: new Date(now + 3600_000).toISOString(), freeEvent: true });
    const cfg = (await ctx.app.inject({ method: 'GET', url: '/v1/booth/config', headers: b.auth })).json();
    expect(cfg.event).toMatchObject({ name: 'Sam & Alex wedding', freeEvent: true });
  });
});

describe('telemetry', () => {
  it('heartbeat updates fleet health; booth shows online', async () => {
    const b = await enrolledBooth(ctx);
    const r = await ctx.app.inject({ method: 'POST', url: '/v1/booth/heartbeat', headers: b.auth, payload: hb({ printer: { state: 'needs_staff', problem: 'out_of_paper', mediaLeft: 0, mediaTotal: 150 } }) });
    expect(r.statusCode).toBe(200);
    const [booth] = await ctx.admin('GET', '/booths');
    expect(booth).toMatchObject({ id: b.boothId, online: true, printer_state: 'needs_staff', printer_problem: 'out_of_paper', media_left: 0, app_version: '0.4.0', live_keys: 1 });
  });

  it('rejects a malformed heartbeat with field errors', async () => {
    const b = await enrolledBooth(ctx);
    const r = await ctx.app.inject({ method: 'POST', url: '/v1/booth/heartbeat', headers: b.auth, payload: hb({ printer: { state: 'on_fire' } }) });
    expect(r.statusCode).toBe(400);
    expect(r.json().message).toContain('printer');
  });

  it('crash reports are stored once', async () => {
    const b = await enrolledBooth(ctx);
    const crash = { id: 'crash-0001', at: new Date().toISOString(), appVersion: '0.4.0', thread: 'main', stack: 'java.lang.IllegalStateException: boom' };
    for (let i = 0; i < 2; i++) {
      expect((await ctx.app.inject({ method: 'POST', url: '/v1/booth/crashes', headers: b.auth, payload: crash })).statusCode).toBe(204);
    }
    expect((await ctx.sql`select count(*)::int as n from crash_reports`)[0].n).toBe(1);
  });
});

describe('sessions and events', () => {
  const session = (venueId: string, over: Record<string, unknown> = {}) => ({
    id: 'KQEDQNEHCK', venueId, eventId: null, product: 'TwinCards', templateId: 'door', look: 2, poses: 3, retakes: 1,
    paidCents: 500, extraCopies: 1, extrasPaidCents: 300, refundedCents: 0, sheetsPrinted: 0, freeEvent: false,
    startedAt: new Date().toISOString(), closedAt: null, outcome: null, ...over,
  });

  it('session PUT is an upsert, stamped with the booth name', async () => {
    const b = await enrolledBooth(ctx);
    const put = (body: unknown) => ctx.app.inject({ method: 'PUT', url: '/v1/booth/sessions/KQEDQNEHCK', headers: b.auth, payload: body as object });
    expect((await put(session(b.venue.id))).statusCode).toBe(200);
    expect((await put(session(b.venue.id, { sheetsPrinted: 2, closedAt: new Date().toISOString(), outcome: 'ok' }))).statusCode).toBe(200);
    const rows = await ctx.sql`select * from sessions`;
    expect(rows).toHaveLength(1);
    expect(rows[0]).toMatchObject({ booth_id: b.boothId, booth_name: 'Booth 2 · Holey Moley Sydney', venue_id: b.venue.id, sheets_printed: 2, outcome: 'ok', look: 2 });
  });

  it("a booth can't overwrite another booth's session", async () => {
    const a = await enrolledBooth(ctx, 'Booth A');
    const b = await enrolledBooth(ctx, 'Booth B');
    await ctx.app.inject({ method: 'PUT', url: '/v1/booth/sessions/KQEDQNEHCK', headers: a.auth, payload: session(a.venue.id) });
    const r = await ctx.app.inject({ method: 'PUT', url: '/v1/booth/sessions/KQEDQNEHCK', headers: b.auth, payload: session(b.venue.id) });
    expect(r.statusCode).toBe(409);
  });

  it('event batches are idempotent', async () => {
    const b = await enrolledBooth(ctx);
    const at = new Date().toISOString();
    const events = [
      { id: 'ev-000000001', sessionId: 'KQEDQNEHCK', type: 'session.product_chosen', at, data: { product: 'TwinCards' } },
      { id: 'ev-000000002', sessionId: 'KQEDQNEHCK', type: 'session.look_chosen', at, data: { look: 2 } },
    ];
    const one = await ctx.app.inject({ method: 'POST', url: '/v1/booth/events', headers: b.auth, payload: { events } });
    expect(one.json()).toEqual({ accepted: 2, duplicates: 0 });
    const two = await ctx.app.inject({ method: 'POST', url: '/v1/booth/events', headers: b.auth, payload: { events: [...events, { ...events[0], id: 'ev-000000003', type: 'printer.alert' }] } });
    expect(two.json()).toEqual({ accepted: 1, duplicates: 2 });
  });
});

describe('photo upload (resumable) and retention', () => {
  const file = Buffer.from(Array.from({ length: 300_000 }, (_, i) => i % 251));
  const sha = createHash('sha256').update(file).digest('hex');
  const start = (auth: Record<string, string>, over: Record<string, unknown> = {}) =>
    ctx.app.inject({ method: 'POST', url: '/v1/booth/uploads', headers: auth, payload: { sessionId: 'KQEDQNEHCK', kind: 'pose', pose: 1, contentType: 'image/jpeg', bytes: file.length, sha256: sha, ...over } });
  const patch = (auth: Record<string, string>, id: string, offset: number, chunk: Buffer) =>
    ctx.app.inject({ method: 'PATCH', url: `/v1/booth/uploads/${id}`, headers: { ...auth, 'content-type': 'application/offset+octet-stream', 'upload-offset': String(offset) }, payload: chunk });

  it('uploads in chunks, resumes after a drop, and checks the hash', async () => {
    const b = await enrolledBooth(ctx);
    const s1 = (await start(b.auth)).json();
    expect(s1).toMatchObject({ offset: 0, complete: false });
    expect((await patch(b.auth, s1.uploadId, 0, file.subarray(0, 100_000))).json().offset).toBe(100_000);

    // Connection dropped; booth asks again for the same slot and gets the same upload at 100k.
    const s2 = (await start(b.auth)).json();
    expect(s2).toMatchObject({ uploadId: s1.uploadId, offset: 100_000 });
    // A stale offset is refused with the right one.
    expect((await patch(b.auth, s1.uploadId, 0, file.subarray(0, 10))).statusCode).toBe(409);

    // The last chunk as POST, the way the booth app sends it.
    const done = (await ctx.app.inject({ method: 'POST', url: `/v1/booth/uploads/${s1.uploadId}`, headers: { ...b.auth, 'content-type': 'application/offset+octet-stream', 'upload-offset': '100000' }, payload: file.subarray(100_000) })).json();
    expect(done).toMatchObject({ offset: file.length, complete: true });
    const [row] = await ctx.sql`select * from photos`;
    const path = join(ctx.photoDir, 'photos', b.boothId, 'KQEDQNEHCK', `${row.id}.jpg`);
    expect(readFileSync(path).equals(file)).toBe(true);
    // Venue keeps photos 7 days.
    const days = (row.delete_after.getTime() - row.completed_at.getTime()) / 86400_000;
    expect(Math.round(days)).toBe(7);
    // Starting again after completion just says it's done.
    expect((await start(b.auth)).json()).toMatchObject({ complete: true });
  });

  it('a corrupt file is refused and starts again from 0', async () => {
    const b = await enrolledBooth(ctx);
    const s = (await start(b.auth)).json();
    const bad = Buffer.from(file); bad[5] ^= 0xff;
    const r = await patch(b.auth, s.uploadId, 0, bad);
    expect(r.statusCode).toBe(422);
    expect((await start(b.auth)).json()).toMatchObject({ offset: 0, complete: false });
  });

  it("another booth can't see or write the upload", async () => {
    const a = await enrolledBooth(ctx, 'Booth A');
    const b = await enrolledBooth(ctx, 'Booth B');
    const s = (await start(a.auth)).json();
    expect((await patch(b.auth, s.uploadId, 0, file)).statusCode).toBe(404);
    expect((await start(b.auth)).statusCode).toBe(409);
  });

  it('housekeeping deletes photos past retention', async () => {
    const b = await enrolledBooth(ctx);
    const s = (await start(b.auth)).json();
    await patch(b.auth, s.uploadId, 0, file);
    const [row] = await ctx.sql`select * from photos`;
    const path = join(ctx.photoDir, 'photos', b.boothId, 'KQEDQNEHCK', `${row.id}.jpg`);
    expect((await housekeeping(ctx.sql, ctx.app.photos)).photosDeleted).toBe(0);
    expect(existsSync(path)).toBe(true);
    const later = new Date(Date.now() + 8 * 86400_000);
    expect((await housekeeping(ctx.sql, ctx.app.photos, later)).photosDeleted).toBe(1);
    expect(existsSync(path)).toBe(false);
    expect((await ctx.sql`select deleted_at from photos`)[0].deleted_at).not.toBeNull();
  });
});

describe('photos in the portal', () => {
  const image = (width: number, height: number, colour: string) => sharp({ create: { width, height, channels: 3, background: colour } });
  const send = async (b: { auth: Record<string, string> }, sessionId: string, kind: string, pose: number | null, body: Buffer, contentType = 'image/jpeg') => {
    const r = await ctx.app.inject({ method: 'POST', url: '/v1/booth/uploads', headers: b.auth, payload: { sessionId, kind, pose, contentType, bytes: body.length, sha256: createHash('sha256').update(body).digest('hex') } });
    const { uploadId } = r.json();
    await ctx.app.inject({ method: 'PATCH', url: `/v1/booth/uploads/${uploadId}`, headers: { ...b.auth, 'content-type': 'application/offset+octet-stream', 'upload-offset': '0' }, payload: body });
    return uploadId as string;
  };
  const session = (b: { auth: Record<string, string>; venue: { id: string } }, id: string, startedAt: string, over: object = {}) => ctx.app.inject({ method: 'PUT', url: `/v1/booth/sessions/${id}`, headers: b.auth, payload: {
    id, venueId: b.venue.id, eventId: null, product: 'TwinCards', templateId: null, look: 0, poses: 2, retakes: 0, paidCents: 500, extraCopies: 0, extrasPaidCents: 0, refundedCents: 0, sheetsPrinted: 1, freeEvent: false, startedAt, closedAt: startedAt, outcome: 'ok', ...over } });
  const get = (url: string, headers: Record<string, string> = { authorization: `Bearer ${ADMIN}` }) => ctx.app.inject({ method: 'GET', url: `/admin${url}`, headers });

  it('lists sessions from every booth, newest first, and says what is still to come', async () => {
    const a = await enrolledBooth(ctx, 'Booth 1'), b = await enrolledBooth(ctx, 'Booth 2');
    const jpg = await image(160, 120, '#c33').jpeg().toBuffer();
    await session(a, 'AAAAAAAAAA', '2026-12-14T01:00:00Z');
    await session(b, 'BBBBBBBBBB', '2026-12-15T01:00:00Z', { product: 'DigitalOnly' });
    await session(a, 'CCCCCCCCCC', '2026-12-15T02:00:00Z', { outcome: 'abandoned' });
    await session(a, 'DDDDDDDDDD', '2026-12-15T03:00:00Z'); // nothing uploaded: not listed
    await send(a, 'AAAAAAAAAA', 'pose', 2, jpg); await send(a, 'AAAAAAAAAA', 'sheet', null, jpg);
    for (const p of [1, 2]) await send(b, 'BBBBBBBBBB', 'pose', p, jpg);
    await send(a, 'CCCCCCCCCC', 'pose', 1, jpg);
    const { sessions, more } = await ctx.admin('GET', '/photos');
    expect(more).toBe(false);
    expect(sessions.map((s: { id: string; expected: number; arrived: number }) => [s.id[0], s.expected, s.arrived])).toEqual([['C', null, 1], ['B', 2, 2], ['A', 3, 2]]);
    expect(sessions[2]).toMatchObject({ booth_id: a.boothId, venue_name: 'Holey Moley Sydney', product: 'TwinCards' });
    expect(sessions[2].photos.map((p: { kind: string }) => p.kind)).toEqual(['sheet', 'pose']);
    expect((await ctx.admin('GET', '/photos?since=2026-12-15T00:00:00Z')).sessions).toHaveLength(2);
  });

  it('serves small copies, one card of a Twin Cards sheet, and nothing once deleted', async () => {
    const b = await enrolledBooth(ctx);
    await session(b, 'AAAAAAAAAA', '2026-12-15T01:00:00Z');
    const pose = await send(b, 'AAAAAAAAAA', 'pose', 1, await image(1600, 1200, '#c33').jpeg().toBuffer());
    const sheet = await send(b, 'AAAAAAAAAA', 'sheet', null, await image(1200, 1800, '#36c').png().toBuffer(), 'image/png');
    const broken = await send(b, 'AAAAAAAAAA', 'pose', 2, Buffer.from('not a picture'));
    const thumb = await get(`/photos/${pose}/thumb`);
    expect(thumb.headers).toMatchObject({ 'content-type': 'image/webp', 'cache-control': 'private, max-age=3600', 'cross-origin-resource-policy': 'same-origin' });
    expect(await sharp(thumb.rawPayload).metadata()).toMatchObject({ width: 288, height: 216 });
    expect(await sharp((await get(`/photos/${sheet}/large`)).rawPayload).metadata()).toMatchObject({ width: 1200, height: 900 });
    expect((await get(`/photos/${broken}/thumb`)).statusCode).toBe(404);
    expect((await get(`/photos/${pose}/original`)).statusCode).toBe(400);
    expect((await get(`/photos/${pose}/thumb`, {})).statusCode).toBe(401);
    expect((await get(`/photos/${pose}/thumb`, b.auth)).statusCode).toBe(401); // a booth key is not enough
    await housekeeping(ctx.sql, ctx.app.photos, new Date(Date.now() + 8 * 86400_000));
    expect((await get(`/photos/${pose}/thumb`)).statusCode).toBe(404);
    expect((await ctx.admin('GET', '/photos')).sessions).toEqual([]);
  });

  it('shows sample shoots beside the real ones without storing them', async () => {
    expect((await ctx.admin('GET', '/photos')).samples).toEqual([]);
    mkdirSync(join(ctx.photoDir, 'samples'));
    const write = (v: unknown) => writeFileSync(join(ctx.photoDir, 'samples', 'samples.json'), JSON.stringify(v));
    const one = { id: 'sample-1', booth: { id: 'sample-1', name: 'Sample 1', seq: 6 }, at: '2026-12-15T09:00:00Z', product: 'TwinCards', venue_name: 'Scooch', event_name: null, photos: [{ id: 'sample-1-pose1.jpg', kind: 'pose', pose: 1 }] };
    write([one]);
    writeFileSync(join(ctx.photoDir, 'samples', 'sample-1-pose1.jpg'), await image(1152, 864, '#c33').jpeg().toBuffer());
    expect(await ctx.admin('GET', '/photos')).toMatchObject({ sessions: [], samples: [one] });
    expect((await ctx.sql`select count(*)::int as n from sessions`)[0].n).toBe(0);
    expect((await get('/samples/sample-1-pose1.jpg/thumb')).headers['content-type']).toBe('image/webp');
    expect((await get('/samples/sample-1-pose9.jpg/thumb')).statusCode).toBe(404);
    for (const bad of ['samples.json', '..%2Fphotos%2Fx.jpg', '..%5Cx.jpg']) expect((await get(`/samples/${bad}/thumb`)).statusCode).toBe(400);
    expect((await get('/samples/sample-1-pose1.jpg/thumb', {})).statusCode).toBe(401);
    write([{ nonsense: true }]); // a broken list must not take the tab down
    expect((await ctx.admin('GET', '/photos')).samples).toEqual([]);
  });

  it('a booth keeps its place in the colour order when others are added or renamed', async () => {
    const z = await ctx.admin('POST', '/booths', { name: 'Zed' });
    await ctx.admin('POST', '/booths', { name: 'Alpha' });
    await ctx.admin('PATCH', `/booths/${z.id}`, { name: 'Middle' });
    expect((await ctx.admin('GET', '/booths')).map((b: { name: string; seq: number }) => [b.name, b.seq])).toEqual([['Alpha', 2], ['Middle', 1]]);
  });
});

describe('Umbrel mode and the portal', () => {
  it('admin needs no token behind the Umbrel proxy, and lists venues with prices', async () => {
    const { buildApp } = await import('../src/app.ts');
    const { mkdtempSync, writeFileSync } = await import('node:fs');
    const { tmpdir } = await import('node:os');
    const portal = mkdtempSync(join(tmpdir(), 'portal-'));
    writeFileSync(join(portal, 'index.html'), '<!doctype html><title>Scooch admin</title>');
    const app = await buildApp({ sql: ctx.sql, adminToken: '', adminAuth: 'umbrel', photoDir: ctx.photoDir, portalDir: portal });
    const headers = { 'x-scooch': '1' };
    // A write without the portal's own header (another website using the Umbrel cookie) is refused.
    expect((await app.inject({ method: 'POST', url: '/admin/orgs', payload: { name: 'Us', kind: 'operator' } })).statusCode).toBe(403);
    const org = (await app.inject({ method: 'POST', url: '/admin/orgs', headers, payload: { name: 'Us', kind: 'operator' } })).json();
    const v = (await app.inject({ method: 'POST', url: '/admin/venues', headers, payload: { orgId: org.id, name: 'Scooch HQ' } })).json();
    await app.inject({ method: 'PUT', url: `/admin/venues/${v.id}/prices`, headers, payload: { twinCards: 600, postcard: 800, digitalOnly: 300, extraCopy: 250 } });
    const venues = (await app.inject({ method: 'GET', url: '/admin/venues' })).json();
    expect(venues[0]).toMatchObject({ name: 'Scooch HQ', org_name: 'Us', booths: 0, prices: { twin_cards: 600 } });
    const iso = (h: number) => new Date(Date.now() + h * 3600_000).toISOString();
    const event = async (from: number, to: number) => app.inject({ method: 'POST', url: '/admin/events', headers, payload: { venueId: v.id, name: 'Party', startsAt: iso(from), endsAt: iso(to) } });
    expect((await event(2, 1)).statusCode).toBe(400);
    const future = (await event(1, 2)).json(), running = (await event(-1, 2)).json();
    expect((await app.inject({ method: 'DELETE', url: `/admin/events/${future.id}`, headers })).json()).toEqual({ removed: true });
    expect((await app.inject({ method: 'DELETE', url: `/admin/events/${running.id}`, headers })).json()).toEqual({ ended: true });
    const promo = () => app.inject({ method: 'POST', url: '/admin/promo-codes', headers, payload: { code: 'MATES', kind: 'free' } });
    expect((await promo()).statusCode).toBe(200);
    expect((await promo()).statusCode).toBe(409);
    const put = (url: string) => app.inject({ method: 'PUT', url: '/admin/settings/booth-server-url', headers, payload: { url } });
    expect((await put('not an address')).statusCode).toBe(400);
    expect((await put('http://192.168.1.20:8640/')).statusCode).toBe(200);
    expect((await app.inject({ method: 'GET', url: '/admin/status' })).json()).toMatchObject({ boothServerUrl: 'http://192.168.1.20:8640' });
    const page = await app.inject({ method: 'GET', url: '/' });
    expect(page.statusCode).toBe(200);
    expect(page.body).toContain('Scooch admin');
    // Booth API still needs a booth key.
    expect((await app.inject({ method: 'GET', url: '/v1/booth/config' })).statusCode).toBe(401);
    await app.close();
  });
});

describe('the public entrance the tunnel uses', () => {
  it('has no portal and no /admin', async () => {
    const { auth } = await enrolledBooth(ctx);
    const pub = await buildApp({
      sql: ctx.sql, adminToken: '', photoDir: ctx.photoDir, publicEntrance: true, trustProxy: 'loopback,uniquelocal',
      portalDir: new URL('../portal/', import.meta.url).pathname.replace(/^\/([A-Za-z]:)/, '$1'),
    });
    const code = async (url: string, headers = {}) => (await pub.inject({ method: 'GET', url, headers })).statusCode;
    expect(await code('/health')).toBe(200);
    expect(await code('/v1/booth/config')).toBe(401);
    expect(await code('/v1/booth/config', { ...auth, 'cf-ray': 'x' })).toBe(200);
    for (const url of ['/', '/index.html', '/admin/booths', '/admin/photos', '/v1/../admin/booths', '/v1/%2e%2e/admin/booths', '//admin/booths']) {
      expect(await code(url, { 'x-scooch': '1', authorization: 'Bearer ' }), url).toBe(404);
    }
    // Wrong codes lock out the guesser's own address, even if they invent X-Forwarded-For entries.
    const enrol = (xff: string) => pub.inject({ method: 'POST', url: '/v1/enrol', headers: { 'x-forwarded-for': xff }, payload: { code: 'AAAA-AAAA', device: device() } });
    for (let i = 0; i < 10; i++) expect((await enrol(`10.9.9.${i}, 203.0.113.7`)).statusCode).toBe(404);
    expect((await enrol('198.51.100.1, 203.0.113.7')).statusCode).toBe(429);
    expect((await enrol('203.0.113.8')).statusCode).toBe(404);
    await pub.close();
  });

  it('tells the outside watcher only whether things are ok', async () => {
    const at = async (backup: object | null) => {
      const pub = await buildApp({ sql: ctx.sql, adminToken: '', photoDir: ctx.photoDir, publicEntrance: true, backup: backup && ({ status: async () => backup }) as never });
      const r = await pub.inject({ method: 'GET', url: '/v1/status' });
      await pub.close();
      expect(r.statusCode).toBe(200);
      return r;
    };
    const ago = (h: number) => new Date(Date.now() - h * 3600_000).toISOString();
    const good = await at({ state: 'ok', lastSuccess: ago(20), folder: 'scooch-1a2b3c4d', photos: 30 });
    expect(good.body).toBe('{"server":"ok","backup":"ok","disk":"ok"}');
    expect(good.headers['cache-control']).toBe('no-store');
    expect((await at({ state: 'late', lastSuccess: ago(49), error: 'The NAS copy failed' })).json().backup).toBe('late');
    expect((await at({ state: 'running', lastSuccess: ago(72) })).json().backup).toBe('late');
    expect((await at({ state: 'running', lastSuccess: ago(24) })).json().backup).toBe('ok');
    expect((await at({ state: 'off' })).json().backup).toBe('off');
    expect((await at(null)).json().backup).toBe('off');
  });

  it('the portal entrance refuses anything that came through Cloudflare', async () => {
    const app = await buildApp({ sql: ctx.sql, adminToken: '', adminAuth: 'umbrel', photoDir: ctx.photoDir });
    expect((await app.inject({ method: 'GET', url: '/admin/booths' })).statusCode).toBe(200);
    expect((await app.inject({ method: 'GET', url: '/admin/booths', headers: { 'cf-ray': '8a-SYD' } })).statusCode).toBe(403);
    await app.close();
  });
});
