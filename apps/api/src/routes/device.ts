import type { FastifyInstance, FastifyRequest } from 'fastify';
import {
  EnrolRequest, Heartbeat, CrashReport, SessionRecord, SessionId, EventBatch, UploadStart, type UploadState,
} from '@tenon/shared';
import { statfs } from 'node:fs/promises';
import { HttpError, parse } from '../app.ts';
import { boothConfig } from '../config.ts';
import { newId, newSecret, normaliseCode, sha256 } from '../ids.ts';

const CHUNK_LIMIT = 8 * 1024 * 1024;
const BACKUP_LATE_MS = 48 * 3600_000; // the same two days as the portal's Backups page
const DISK_LOW_BYTES = 20e9;

/** Booth-facing API. Everything except /enrol needs `Bearer <boothId>.<key>`. */
export async function deviceRoutes(app: FastifyInstance, boothAuth: (req: FastifyRequest) => Promise<void>) {
  const { sql } = app.opts;
  const failedEnrols = new Map<string, { n: number; until: number }>();

  /**
   * For the outside watcher (infra/README.md, Monitoring), which looks for the words "server":"ok",
   * "backup":"ok" and "disk":"ok". Open to anyone, so it says only that: no dates, names or counts.
   */
  app.get('/status', async (_req, reply) => {
    await sql`select 1`;
    const b = await app.opts.backup?.status();
    // Judged by the last good copy, not by 'running': a backup that hangs must still count as late.
    const fresh = b?.lastSuccess && Date.now() - new Date(b.lastSuccess).getTime() < BACKUP_LATE_MS;
    const d = await statfs(app.opts.photoDir).catch(() => null);
    reply.header('cache-control', 'no-store');
    return {
      server: 'ok',
      backup: !b || b.state === 'off' ? 'off' : fresh ? 'ok' : 'late',
      disk: !d ? 'unknown' : d.bavail * d.bsize >= DISK_LOW_BYTES ? 'ok' : 'low',
    };
  });

  app.post('/enrol', async (req) => {
    const ip = req.ip;
    const f = failedEnrols.get(ip);
    if (f && f.n >= 10 && f.until > Date.now()) throw new HttpError(429, 'too_many_attempts');
    const body = parse(EnrolRequest, req.body);
    const hash = sha256(normaliseCode(body.code));
    const result = await sql.begin(async (tx) => {
      const [c] = await tx`
        update enrolment_codes set used_at = now()
        where code_hash = ${hash} and used_at is null and expires_at > now()
        returning booth_id`;
      if (!c) return null;
      const key = newSecret();
      // A booth has one live key: enrolling a replacement tablet cuts the old one off.
      await tx`update booth_keys set revoked_at = now() where booth_id = ${c.booth_id} and revoked_at is null`;
      await tx`insert into booth_keys (id, booth_id, key_hash) values (${newId('key')}, ${c.booth_id}, ${sha256(key)})`;
      const [b] = await tx`update booths set device = ${tx.json(body.device)} where id = ${c.booth_id} returning id, name`;
      return { boothId: b.id as string, key, name: b.name as string };
    });
    if (!result) {
      const cur = f && f.until > Date.now() ? f : { n: 0, until: Date.now() + 10 * 60_000 };
      if (failedEnrols.size > 5000) for (const [k, v] of failedEnrols) if (v.until <= Date.now()) failedEnrols.delete(k);
      failedEnrols.set(ip, { ...cur, n: cur.n + 1 });
      throw new HttpError(404, 'unknown_code', 'That code is wrong, used or expired. Make a new one.');
    }
    return result;
  });

  await app.register(async (r) => {
    r.addHook('onRequest', boothAuth);
    r.addContentTypeParser(['application/offset+octet-stream', 'application/octet-stream'],
      { parseAs: 'buffer', bodyLimit: CHUNK_LIMIT }, (_req, body, done) => done(null, body));

    r.get('/booth/config', async (req, reply) => {
      const cfg = await boothConfig(sql, req.boothId!, app.opts);
      const etag = `"${cfg.version}"`;
      reply.header('etag', etag);
      if (req.headers['if-none-match'] === etag) return reply.code(304).send();
      return cfg;
    });

    r.post('/booth/heartbeat', async (req) => {
      const hb = parse(Heartbeat, req.body);
      await sql`insert into heartbeats (booth_id, at, body) values (${req.boothId!}, ${hb.at}, ${sql.json(hb)})`;
      await sql`update booths set last_seen_at = now(), app_version = ${hb.appVersion}, config_version = ${hb.configVersion},
        printer_state = ${hb.printer.state}, printer_problem = ${hb.printer.problem}, media_left = ${hb.printer.mediaLeft},
        media_total = ${hb.printer.mediaTotal}, mode = ${hb.mode}, kiosk = ${hb.kiosk}, free_disk_mb = ${hb.freeDiskMb},
        battery_pct = ${hb.batteryPct}, pending_uploads = ${hb.pendingUploads}
        where id = ${req.boothId!}`;
      const cfg = await boothConfig(sql, req.boothId!, app.opts);
      return { configVersion: cfg.version, serverTime: new Date().toISOString() };
    });

    r.post('/booth/crashes', async (req, reply) => {
      const c = parse(CrashReport, req.body);
      await sql`insert into crash_reports (id, booth_id, at, app_version, thread, stack)
        values (${c.id}, ${req.boothId!}, ${c.at}, ${c.appVersion}, ${c.thread}, ${c.stack})
        on conflict do nothing`;
      return reply.code(204).send();
    });

    r.put('/booth/sessions/:id', async (req) => {
      const s = parse(SessionRecord, req.body);
      if (s.id !== (req.params as { id: string }).id) throw new HttpError(400, 'id_mismatch');
      const [owner] = await sql`select booth_id from sessions where id = ${s.id}`;
      if (owner && owner.booth_id !== req.boothId) throw new HttpError(409, 'session_belongs_to_another_booth');
      const [booth] = await sql`select name from booths where id = ${req.boothId!}`;
      // Venue/event ids come from the booth's config at the time; drop ones we don't know.
      const [v] = s.venueId ? await sql`select id from venues where id = ${s.venueId}` : [];
      const [e] = s.eventId ? await sql`select id from events where id = ${s.eventId}` : [];
      await sql`
        insert into sessions (id, booth_id, venue_id, event_id, booth_name, product, template_id, look, poses, retakes,
          paid_cents, extra_copies, extras_paid_cents, refunded_cents, sheets_printed, free_event, started_at, closed_at, outcome)
        values (${s.id}, ${req.boothId!}, ${v?.id ?? null}, ${e?.id ?? null}, ${booth.name}, ${s.product}, ${s.templateId}, ${s.look},
          ${s.poses}, ${s.retakes}, ${s.paidCents}, ${s.extraCopies}, ${s.extrasPaidCents}, ${s.refundedCents}, ${s.sheetsPrinted},
          ${s.freeEvent}, ${s.startedAt}, ${s.closedAt}, ${s.outcome})
        on conflict (id) do update set product = excluded.product, template_id = excluded.template_id, look = excluded.look,
          poses = excluded.poses, retakes = excluded.retakes, paid_cents = excluded.paid_cents, extra_copies = excluded.extra_copies,
          extras_paid_cents = excluded.extras_paid_cents, refunded_cents = excluded.refunded_cents,
          sheets_printed = excluded.sheets_printed, closed_at = excluded.closed_at, outcome = excluded.outcome, updated_at = now()`;
      return { ok: true };
    });

    r.post('/booth/events', async (req) => {
      const { events } = parse(EventBatch, req.body);
      const rows = events.map((e) => ({
        booth_id: req.boothId!, id: e.id, session_id: e.sessionId, type: e.type, at: e.at, data: e.data,
      }));
      const inserted = await sql`insert into booth_events ${sql(rows)} on conflict do nothing returning id`;
      return { accepted: inserted.length, duplicates: events.length - inserted.length };
    });

    // ---- resumable photo upload ----

    r.post('/booth/uploads', async (req) => {
      const u = parse(UploadStart, req.body);
      const id = newId('pho');
      const [row] = await sql`
        insert into photos (id, booth_id, session_id, kind, pose, content_type, bytes, sha256)
        values (${id}, ${req.boothId!}, ${u.sessionId}, ${u.kind}, ${u.pose}, ${u.contentType}, ${u.bytes}, ${u.sha256})
        on conflict (session_id, kind, coalesce(pose, 0)) do update set id = photos.id
        returning *`;
      if (row.booth_id !== req.boothId) throw new HttpError(409, 'session_belongs_to_another_booth');
      if (row.sha256 !== u.sha256 || Number(row.bytes) !== u.bytes) {
        if (row.completed_at) throw new HttpError(409, 'already_uploaded_with_different_content');
        // The booth re-rendered the file before it finished uploading: start this slot again.
        await app.photos.remove(app.photos.partial(row.id));
        const [again] = await sql`update photos set content_type = ${u.contentType}, bytes = ${u.bytes}, sha256 = ${u.sha256},
          received = 0 where id = ${row.id} returning *`;
        return state(again);
      }
      return state(row);
    });

    const uploadState = async (req: FastifyRequest) => {
      const [row] = await sql`select * from photos where id = ${(req.params as { id: string }).id} and booth_id = ${req.boothId!}`;
      if (!row) throw new HttpError(404, 'unknown_upload');
      return row;
    };
    // GET (and the HEAD Fastify adds for it) also answers in tus-style headers.
    r.get('/booth/uploads/:id', async (req, reply) => {
      const row = await uploadState(req);
      reply.header('upload-offset', String(row.received)).header('upload-length', String(row.bytes));
      return state(row);
    });

    // PATCH (tus style) or POST: Android's HttpURLConnection can't send PATCH.
    r.route({ method: ['PATCH', 'POST'], url: '/booth/uploads/:id', handler: async (req, reply) => {
      const chunk = req.body;
      if (!Buffer.isBuffer(chunk)) throw new HttpError(415, 'send_octet_stream');
      const offset = Number(req.headers['upload-offset']);
      if (!Number.isInteger(offset) || offset < 0) throw new HttpError(400, 'upload_offset_required');
      const out = await sql.begin(async (tx) => {
        const [row] = await tx`select * from photos where id = ${(req.params as { id: string }).id} and booth_id = ${req.boothId!} for update`;
        if (!row) throw new HttpError(404, 'unknown_upload');
        if (row.completed_at) return row;
        if (offset !== Number(row.received)) {
          throw new HttpError(409, 'offset_mismatch', `Server has ${row.received} bytes; resume from there.`);
        }
        if (offset + chunk.length > Number(row.bytes)) throw new HttpError(400, 'too_many_bytes');
        const path = app.photos.partial(row.id);
        const received = await app.photos.writeAt(path, offset, chunk);
        if (received < Number(row.bytes)) {
          const [r2] = await tx`update photos set received = ${received} where id = ${row.id} returning *`;
          return r2;
        }
        if ((await app.photos.sha256(path)) !== row.sha256) {
          await app.photos.remove(path);
          await tx`update photos set received = 0 where id = ${row.id}`;
          throw new HttpError(422, 'checksum_mismatch', 'File did not match its sha256; upload it again from 0.');
        }
        await app.photos.promote(path, app.photos.final(row.booth_id, row.session_id, row.id, row.content_type));
        const [r2] = await tx`
          update photos p set received = ${received}, completed_at = now(),
            delete_after = now() + make_interval(days => coalesce(
              (select v.retention_days from sessions s join venues v on v.id = s.venue_id where s.id = p.session_id),
              (select v.retention_days from booths b join venues v on v.id = b.venue_id where b.id = p.booth_id),
              30))
          where id = ${row.id} returning *`;
        return r2;
      });
      reply.header('upload-offset', String(out.received));
      return state(out);
    } });

    r.get('/booth/sessions/:id/uploads', async (req) => {
      const id = parse(SessionId, (req.params as { id: string }).id);
      const rows = await sql`select * from photos where session_id = ${id} and booth_id = ${req.boothId!} order by kind, pose`;
      return rows.map(state);
    });
  });
}

function state(row: Record<string, unknown>): UploadState {
  return { uploadId: row.id as string, offset: Number(row.received), bytes: Number(row.bytes), complete: row.completed_at != null };
}
