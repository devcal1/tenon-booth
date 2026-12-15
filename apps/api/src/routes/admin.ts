import type { FastifyInstance } from 'fastify';
import { z } from 'zod';
import { Cents } from '@tenon/shared';
import { HttpError, parse } from '../app.ts';
import { newEnrolmentCode, newId, normaliseCode, sha256 } from '../ids.ts';
import { hashPin, validPin } from '../pin.ts';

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
    return sql`select b.*, v.name as venue_name,
        coalesce(b.last_seen_at > now() - make_interval(secs => ${app.opts.heartbeatSeconds * 3}), false) as online,
        (select count(*)::int from booth_keys k where k.booth_id = b.id and k.revoked_at is null) as live_keys
      from booths b left join venues v on v.id = b.venue_id order by b.name`;
  });

  app.get('/booths/:id', async (req) => {
    const { id } = parse(Id, req.params);
    const [b] = await sql`select * from booths where id = ${id}`;
    if (!b) throw new HttpError(404, 'unknown_booth');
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
