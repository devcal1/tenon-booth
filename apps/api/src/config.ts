import type { BoothConfig } from '@tenon/shared';
import type { Sql } from './db.ts';
import { sha256 } from './ids.ts';

/** Builds the config document for one booth. `version` is a hash of the rest, so it only changes when content does. */
export async function boothConfig(sql: Sql, boothId: string, opts: { galleryBaseUrl: string | null; heartbeatSeconds: number }): Promise<BoothConfig> {
  const [b] = await sql`select id, name, venue_id, template_id, operator_pin from booths where id = ${boothId}`;
  const venue = b.venue_id ? (await sql`select * from venues where id = ${b.venue_id}`)[0] : null;
  const [event] = b.venue_id ? await sql`
    select id, name, free_event, template_id from events
    where venue_id = ${b.venue_id} and now() between starts_at and ends_at
    order by starts_at desc limit 1` : [];
  const [p] = await sql`
    select * from prices where venue_id = ${b.venue_id} or venue_id is null
    order by venue_id nulls last limit 1`;
  const templates = await sql`
    select distinct on (family) id, family, version, spec from templates
    where org_id is null or org_id = ${venue?.org_id ?? null}
    order by family, (org_id is null), created_at desc`;

  const body: Omit<BoothConfig, 'version'> = {
    booth: { id: b.id, name: b.name },
    venue: venue ? {
      id: venue.id, timezone: venue.timezone,
      theme: { name: venue.name, tagline: venue.tagline, colours: venue.colours, art: venue.art, whiteLabel: venue.white_label },
    } : null,
    event: event ? { id: event.id, name: event.name, freeEvent: event.free_event } : null,
    prices: { twinCards: p.twin_cards, postcard: p.postcard, digitalOnly: p.digital_only, extraCopy: p.extra_copy },
    maxExtraCopies: p.max_extra_copies,
    templates: templates.map((t) => ({ id: t.id, family: t.family, version: t.version, spec: t.spec })),
    defaultTemplate: event?.template_id ?? b.template_id ?? null,
    operatorPin: b.operator_pin,
    galleryBaseUrl: opts.galleryBaseUrl,
    heartbeatSeconds: opts.heartbeatSeconds,
  };
  return { version: sha256(stableJson(body)).toString('hex').slice(0, 16), ...body };
}

function stableJson(v: unknown): string {
  if (Array.isArray(v)) return `[${v.map(stableJson).join(',')}]`;
  if (v && typeof v === 'object') {
    return `{${Object.keys(v).sort().map((k) => `${JSON.stringify(k)}:${stableJson((v as Record<string, unknown>)[k])}`).join(',')}}`;
  }
  return JSON.stringify(v);
}
