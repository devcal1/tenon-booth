import type { FastifyInstance } from 'fastify';
import { z } from 'zod';
import { Cents } from '@tenon/shared';
import { HttpError, parse } from '../app.ts';
import { newEnrolmentCode, newId, normaliseCode, sha256 } from '../ids.ts';
import { hashPin, validPin } from '../pin.ts';
import { portalImage } from '../images.ts';
import { readSamples, SampleFile, samplePath } from '../samples.ts';
import { readFile } from 'node:fs/promises';
import pkg from '../../package.json' with { type: 'json' };

const version = pkg.version;

const colour = z.string().regex(/^#[0-9a-fA-F]{6}$/);
const Id = z.object({ id: z.string() });

const OrgIn = z.object({ name: z.string().min(1).max(100), kind: z.enum(['operator', 'venue']) });
const VenueIn = z.object({
  orgId: z.string(), name: z.string().min(1).max(60), tagline: z.string().max(80).nullable().default(null),
  timezone: z.string().default('Australia/Sydney'), colours: z.record(z.string(), colour).default({}),
  art: z.record(z.string(), z.string()).default({}), whiteLabel: z.boolean().default(false),
  retentionDays: z.number().int().min(1).max(3650).default(30),
});
const PricesIn = z.object({
  twinCards: Cents, postcard: Cents, digitalOnly: Cents, extraCopy: Cents,
  maxExtraCopies: z.number().int().min(0).max(10).default(3),
});
const EventIn = z.object({
  venueId: z.string(), name: z.string().min(1).max(80), startsAt: z.iso.datetime({ offset: true }),
  endsAt: z.iso.datetime({ offset: true }), freeEvent: z.boolean().default(false), templateId: z.string().nullable().default(null),
});
const TemplateIn = z.object({
  orgId: z.string().nullable().default(null), family: z.string().min(1).max(30), name: z.string().min(1).max(60),
  spec: z.record(z.string(), z.unknown()),
});
const BoothIn = z.object({ name: z.string().min(1).max(60), venueId: z.string().nullable().default(null) });
const BoothPatch = z.object({
  name: z.string().min(1).max(60).optional(), venueId: z.string().nullable().optional(),
  templateId: z.string().nullable().optional(), operatorPin: z.string().nullable().optional(),
});
const PromoIn = z.object({
  venueId: z.string().nullable().default(null), code: z.string().regex(/^[A-Z0-9]{4,20}$/),
  kind: z.enum(['free', 'percent', 'cents']), value: z.number().int().min(0).default(0),
  maxUses: z.number().int().min(1).nullable().default(null), expiresAt: z.iso.datetime({ offset: true }).nullable().default(null),
});

/**
 * Admin API for us until the portal (Stage 6) adds accounts and roles. Bearer ADMIN_TOKEN.
 * A booth is "online" when its last heartbeat is within 3 heartbeat periods.
 */
export async function adminRoutes(app: FastifyInstance) {
  const { sql } = app.opts;

  app.post('/orgs', async (req) => {
    const o = parse(OrgIn, req.body);
    const [row] = await sql`insert into orgs (id, name, kind) values (${newId('org')}, ${o.name}, ${o.kind}) returning *`;
    return row;
  });

  app.post('/venues', async (req) => {
    const v = parse(VenueIn, req.body);
    const [row] = await sql`insert into venues (id, org_id, name, tagline, timezone, colours, art, white_label, retention_days)
      values (${newId('ven')}, ${v.orgId}, ${v.name}, ${v.tagline}, ${v.timezone}, ${sql.json(v.colours)}, ${sql.json(v.art)},
        ${v.whiteLabel}, ${v.retentionDays}) returning *`;
    return row;
  });

  app.patch('/venues/:id', async (req) => {
    const { id } = parse(Id, req.params);
    const v = parse(VenueIn.omit({ orgId: true }).partial(), req.body);
    const set: Record<string, unknown> = {};
    if (v.name !== undefined) set.name = v.name;
    if (v.tagline !== undefined) set.tagline = v.tagline;
    if (v.timezone !== undefined) set.timezone = v.timezone;
    if (v.colours !== undefined) set.colours = sql.json(v.colours);
    if (v.art !== undefined) set.art = sql.json(v.art);
    if (v.whiteLabel !== undefined) set.white_label = v.whiteLabel;
    if (v.retentionDays !== undefined) set.retention_days = v.retentionDays;
    if (!Object.keys(set).length) throw new HttpError(400, 'nothing_to_change');
    const [row] = await sql`update venues set ${sql(set)} where id = ${id} returning *`;
    if (!row) throw new HttpError(404, 'unknown_venue');
    return row;
  });

  app.put('/venues/:id/prices', async (req) => {
    const { id } = parse(Id, req.params);
    const p = parse(PricesIn, req.body);
    const [row] = await sql`insert into prices (venue_id, twin_cards, postcard, digital_only, extra_copy, max_extra_copies)
      values (${id}, ${p.twinCards}, ${p.postcard}, ${p.digitalOnly}, ${p.extraCopy}, ${p.maxExtraCopies})
      on conflict (venue_id) do update set twin_cards = excluded.twin_cards, postcard = excluded.postcard,
        digital_only = excluded.digital_only, extra_copy = excluded.extra_copy, max_extra_copies = excluded.max_extra_copies
      returning *`;
    return row;
  });

  app.post('/events', async (req) => {
    const e = parse(EventIn, req.body);
    const [row] = await sql`insert into events (id, venue_id, name, starts_at, ends_at, free_event, template_id)
      values (${newId('evt')}, ${e.venueId}, ${e.name}, ${e.startsAt}, ${e.endsAt}, ${e.freeEvent}, ${e.templateId}) returning *`;
    return row;
  });

  app.post('/templates', async (req) => {
    const t = parse(TemplateIn, req.body);
    const [prev] = await sql`select max(version) as v from templates where family = ${t.family} and org_id is not distinct from ${t.orgId}`;
    const [row] = await sql`insert into templates (id, org_id, family, name, version, spec)
      values (${newId('tpl')}, ${t.orgId}, ${t.family}, ${t.name}, ${(prev?.v ?? 0) + 1}, ${sql.json(t.spec as never)}) returning *`;
    return row;
  });

  app.post('/promo-codes', async (req) => {
    const p = parse(PromoIn, req.body);
    const [row] = await sql`insert into promo_codes (id, venue_id, code, kind, value, max_uses, expires_at)
      values (${newId('pro')}, ${p.venueId}, ${p.code}, ${p.kind}, ${p.value}, ${p.maxUses}, ${p.expiresAt}) returning *`;
    return row;
  });

  // ---- portal: server status and settings ----

  app.get('/status', async () => {
    const [u] = await sql`select value from settings where key = 'booth_server_url'`;
    return { version, time: new Date().toISOString(), heartbeatSeconds: app.opts.heartbeatSeconds, boothServerUrl: u?.value ?? null, backup: (await app.opts.backup?.status()) ?? { state: 'off' } };
  });

  /** Starts a backup now; the portal follows it through /status. */
  app.post('/backup/run', async () => {
    const b = app.opts.backup;
    if (!b?.configured) throw new HttpError(409, 'not_set_up', 'Backups are not set up yet.');
    if ((await b.status()).state === 'running') throw new HttpError(409, 'running', 'A backup is already running.');
    void b.run(true);
    return { started: true };
  });

  app.put('/settings/booth-server-url', async (req) => {
    const { url } = parse(z.object({ url: z.string().max(200).regex(/^https?:\/\/[A-Za-z0-9.:[\]-]+\/?$/, 'Use an address like http://192.168.1.20:8640') }), req.body);
    const value = url.replace(/\/$/, '');
    await sql`insert into settings (key, value) values ('booth_server_url', ${value}) on conflict (key) do update set value = excluded.value`;
    return { boothServerUrl: value };
  });

  /** An event that has started (or has sessions) ends now; one still to come is removed. */
  app.delete('/events/:id', async (req) => {
    const { id } = parse(Id, req.params);
    const gone = await sql`delete from events e where id = ${id} and starts_at > now()
      and not exists (select 1 from sessions s where s.event_id = e.id) returning id`;
    if (gone.length) return { removed: true };
    const ended = await sql`update events set ends_at = now() where id = ${id} and ends_at > now() and starts_at < now() returning id`;
    if (!ended.length) throw new HttpError(404, 'unknown_event', 'That event is already over or does not exist.');
    return { ended: true };
  });

  app.delete('/promo-codes/:id', async (req) => {
    const { id } = parse(Id, req.params);
    const r = await sql`delete from promo_codes where id = ${id} and uses = 0 returning id`;
    if (!r.length) throw new HttpError(409, 'in_use', 'That code has been used, so it is kept for the records.');
    return { removed: true };
  });

  // ---- lists for the portal ----

  app.get('/orgs', async () => sql`select * from orgs order by name`);

  app.get('/venues', async () => sql`
    select v.*, o.name as org_name, to_jsonb(p) - 'venue_id' as prices,
      (select count(*)::int from booths b where b.venue_id = v.id) as booths
    from venues v join orgs o on o.id = v.org_id left join prices p on p.venue_id = v.id
    order by o.name, v.name`);

  app.get('/prices/default', async () => (await sql`select * from prices where venue_id is null`)[0]);

  app.get('/events', async (req) => {
    const { venueId } = parse(z.object({ venueId: z.string().optional() }), req.query);
    return sql`select e.*, v.name as venue_name from events e join venues v on v.id = e.venue_id
      ${venueId ? sql`where e.venue_id = ${venueId}` : sql``} order by e.starts_at desc limit 200`;
  });

  app.get('/promo-codes', async () => sql`select * from promo_codes order by created_at desc`);

  app.get('/templates', async () => sql`select id, org_id, family, name, version, created_at from templates order by family, version desc`);

  // ---- guest photos (view only) ----

  /**
   * Sessions that still have photos on the server, newest first, from `since` on. `expected` is how
   * many files the booth will send once it has caught up; null when a session broke off early.
   */
  app.get('/photos', async (req) => {
    const { since } = parse(z.object({ since: z.iso.datetime({ offset: true }).default('2000-01-01T00:00:00Z') }), req.query);
    const limit = 5000;
    const sessions = await sql`
      select p.session_id as id, p.booth_id, coalesce(s.started_at, min(p.created_at)) as at, s.product,
        v.name as venue_name, v.timezone, e.name as event_name,
        case when s.outcome in ('ok', 'print_failed') then s.poses + (s.product <> 'DigitalOnly')::int end as expected,
        (count(*) filter (where p.completed_at is not null))::int as arrived,
        json_agg(json_build_object('id', p.id, 'kind', p.kind, 'pose', p.pose, 'completed_at', p.completed_at, 'delete_after', p.delete_after)
          order by array_position(array['sheet', 'pose', 'gif'], p.kind), p.pose)
          filter (where p.completed_at is not null and p.deleted_at is null) as photos
      from photos p
        left join sessions s on s.id = p.session_id and s.booth_id = p.booth_id
        left join venues v on v.id = s.venue_id left join events e on e.id = s.event_id
      where p.session_id in (select session_id from photos where deleted_at is null and completed_at is not null)
      group by p.session_id, p.booth_id, s.id, v.id, e.id
      having coalesce(s.started_at, min(p.created_at)) >= ${since}
      order by at desc, p.session_id limit ${limit + 1}`;
    const samples = await readSamples(app.opts.photoDir).catch((e) => { req.log.warn(e, 'samples.json is not usable'); return []; });
    return { sessions: sessions.slice(0, limit), more: sessions.length > limit, samples };
  });

  app.get('/samples/:file/:size', async (req, reply) => {
    const { file, size } = parse(z.object({ file: SampleFile, size: z.enum(['thumb', 'large']) }), req.params);
    const body = await portalImage(samplePath(app.opts.photoDir, file), size).catch(() => { throw new HttpError(404, 'unknown_photo'); });
    return reply.header('cache-control', 'private, max-age=3600').header('x-content-type-options', 'nosniff').type('image/webp').send(body);
  });

  app.get('/photos/:id/:size', async (req, reply) => {
    const { id, size } = parse(z.object({ id: z.string(), size: z.enum(['thumb', 'large']) }), req.params);
    const [p] = await sql`select p.*, s.product from photos p left join sessions s on s.id = p.session_id and s.booth_id = p.booth_id
      where p.id = ${id} and p.completed_at is not null and p.deleted_at is null`;
    if (!p) throw new HttpError(404, 'unknown_photo', 'That photo has been deleted.');
    const path = app.photos.final(p.booth_id, p.session_id, p.id, p.content_type);
    const moving = p.content_type === 'image/gif' && size === 'large';
    let body: Buffer;
    try {
      body = moving ? await readFile(path) : await portalImage(path, size, p.kind === 'sheet' && p.product === 'TwinCards');
    } catch (e) {
      req.log.warn(e, `photo ${id} can't be shown`);
      throw new HttpError(404, 'unreadable_photo', 'That photo can’t be shown.');
    }
    // Guest photos: this browser only, for an hour, and no other site may embed them.
    return reply.header('cache-control', 'private, max-age=3600').header('cross-origin-resource-policy', 'same-origin')
      .header('x-content-type-options', 'nosniff').type(moving ? 'image/gif' : 'image/webp').send(body);
  });

  // ---- booths ----

  app.post('/booths', async (req) => {
    const b = parse(BoothIn, req.body);
    return sql.begin(async (tx) => {
      const [row] = await tx`insert into booths (id, name, venue_id) values (${newId('bth')}, ${b.name}, ${b.venueId}) returning *`;
      await tx`insert into booth_venue_history (booth_id, venue_id, name) values (${row.id}, ${b.venueId}, ${b.name})`;
      return row;
    });
  });

  app.get('/booths', async () => {
    // `seq` is the order booths were added, so it never changes: the portal picks colours by it.
    const rows = await sql`select b.*, v.name as venue_name, (row_number() over (order by b.created_at, b.id))::int as seq,
        coalesce(b.last_seen_at > now() - make_interval(secs => ${app.opts.heartbeatSeconds * 3}), false) as online,
        (select count(*)::int from booth_keys k where k.booth_id = b.id and k.revoked_at is null) as live_keys
      from booths b left join venues v on v.id = b.venue_id order by b.name`;
    for (const r of rows) delete r.operator_pin;
    return rows;
  });

  app.get('/booths/:id', async (req) => {
    const { id } = parse(Id, req.params);
    const [b] = await sql`select b.*, v.name as venue_name, v.timezone as venue_timezone,
        coalesce(b.last_seen_at > now() - make_interval(secs => ${app.opts.heartbeatSeconds * 3}), false) as online,
        (select count(*)::int from booth_keys k where k.booth_id = b.id and k.revoked_at is null) as live_keys
      from booths b left join venues v on v.id = b.venue_id where b.id = ${id}`;
    if (!b) throw new HttpError(404, 'unknown_booth');
    b.pin_set = b.operator_pin != null;
    delete b.operator_pin;
    const history = await sql`select venue_id, name, from_at, to_at from booth_venue_history where booth_id = ${id} order by from_at`;
    const sessions = await sql`select * from sessions where booth_id = ${id} order by started_at desc limit 50`;
    return { ...b, history, sessions };
  });

  app.patch('/booths/:id', async (req) => {
    const { id } = parse(Id, req.params);
    const p = parse(BoothPatch, req.body);
    if (p.operatorPin != null && !validPin(p.operatorPin)) throw new HttpError(400, 'bad_pin', 'PIN must be 4–8 digits and not 2580.');
    return sql.begin(async (tx) => {
      const [cur] = await tx`select * from booths where id = ${id} for update`;
      if (!cur) throw new HttpError(404, 'unknown_booth');
      const set: Record<string, unknown> = {};
      if (p.name !== undefined) set.name = p.name;
      if (p.venueId !== undefined) set.venue_id = p.venueId;
      if (p.templateId !== undefined) set.template_id = p.templateId;
      if (p.operatorPin !== undefined) set.operator_pin = p.operatorPin === null ? null : hashPin(p.operatorPin);
      if (!Object.keys(set).length) throw new HttpError(400, 'nothing_to_change');
      const [row] = await tx`update booths set ${tx(set)} where id = ${id} returning *`;
      if (row.name !== cur.name || row.venue_id !== cur.venue_id) {
        await tx`update booth_venue_history set to_at = now() where booth_id = ${id} and to_at is null`;
        await tx`insert into booth_venue_history (booth_id, venue_id, name) values (${id}, ${row.venue_id}, ${row.name})`;
      }
      delete row.operator_pin;
      return row;
    });
  });

  /** One-time code for the booth's operator menu. Valid 24 h; making a new one cancels older unused ones. */
  app.post('/booths/:id/enrolment-code', async (req) => {
    const { id } = parse(Id, req.params);
    const [b] = await sql`select id from booths where id = ${id}`;
    if (!b) throw new HttpError(404, 'unknown_booth');
    const code = newEnrolmentCode();
    const expiresAt = new Date(Date.now() + 24 * 3600_000);
    await sql`delete from enrolment_codes where booth_id = ${id} and used_at is null`;
    await sql`insert into enrolment_codes (code_hash, booth_id, expires_at) values (${sha256(normaliseCode(code))}, ${id}, ${expiresAt})`;
    return { code, expiresAt: expiresAt.toISOString() };
  });

  /** Cuts the booth off at once (stolen tablet etc.). It keeps working offline but can't sync until re-enrolled. */
  app.post('/booths/:id/revoke', async (req) => {
    const { id } = parse(Id, req.params);
    const r = await sql`update booth_keys set revoked_at = now() where booth_id = ${id} and revoked_at is null returning id`;
    await sql`delete from enrolment_codes where booth_id = ${id} and used_at is null`;
    return { revoked: r.length };
  });

  app.get('/booths/:id/heartbeats', async (req) => {
    const { id } = parse(Id, req.params);
    return sql`select at, received_at, body from heartbeats where booth_id = ${id} order by received_at desc limit 100`;
  });
}
