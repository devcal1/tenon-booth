import { mkdtempSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { buildApp } from '../src/app.ts';
import { connect, migrate, type Sql } from '../src/db.ts';

/** Local test Postgres from infra/compose.dev.yml (`pnpm db:up` at the repo root). */
export const TEST_DB = process.env.TEST_DATABASE_URL ?? 'postgres://tenon:tenon-dev-only@127.0.0.1:55432/tenon_test';
export const ADMIN = 'test-admin-token-0123456789abcdef';

export async function setup() {
  const sql = connect(TEST_DB, 4);
  await sql`drop schema public cascade`;
  await sql`create schema public`;
  await migrate(sql);
  const photoDir = mkdtempSync(join(tmpdir(), 'tenon-photos-'));
  const app = await buildApp({ sql, adminToken: ADMIN, photoDir, heartbeatSeconds: 60, galleryBaseUrl: 'https://g.example/s/' });
  const admin = async (method: string, url: string, payload?: unknown) => {
    const r = await app.inject({ method: method as 'GET', url: `/admin${url}`, payload: payload as object, headers: { authorization: `Bearer ${ADMIN}` } });
    if (r.statusCode >= 300) throw new Error(`${method} ${url} → ${r.statusCode} ${r.body}`);
    return r.json();
  };
  return { sql, app, admin, photoDir, close: async () => { await app.close(); await sql.end(); } };
}

export type Ctx = Awaited<ReturnType<typeof setup>>;

/** Creates org → venue → booth and enrols it; returns the booth's bearer header. */
export async function enrolledBooth(ctx: Ctx, name = 'Booth 2 · Holey Moley Sydney') {
  const org = await ctx.admin('POST', '/orgs', { name: 'Test venue group', kind: 'venue' });
  const venue = await ctx.admin('POST', '/venues', {
    orgId: org.id, name: 'Holey Moley Sydney', tagline: 'Mini golf, maxi fun', colours: { flood: '#15121f', plaque: '#c8f542' }, retentionDays: 7,
  });
  const booth = await ctx.admin('POST', '/booths', { name, venueId: venue.id });
  const { code } = await ctx.admin('POST', `/booths/${booth.id}/enrolment-code`);
  const r = await ctx.app.inject({ method: 'POST', url: '/v1/enrol', payload: { code, device: device() } });
  const { boothId, key } = r.json();
  return { org, venue, booth, boothId: boothId as string, auth: { authorization: `Bearer ${boothId}.${key}` } };
}

export const device = () => ({ model: 'PRITOM M10_R04', androidVersion: '15', appVersion: '0.4.0' });
