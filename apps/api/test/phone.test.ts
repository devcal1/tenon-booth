import { afterAll, beforeEach, describe, expect, it } from 'vitest';
import { fileURLToPath } from 'node:url';
import type { FastifyInstance } from 'fastify';
import { buildApp } from '../src/app.ts';
import { setup, type Ctx } from './helpers.ts';

let ctx: Ctx, app: FastifyInstance;
const portalDir = fileURLToPath(new URL('../portal/', import.meta.url));
// As on the Umbrel: /admin sits behind Umbrel's login, /app/* does not.
beforeEach(async () => {
  if (ctx) { await app.close(); await ctx.close(); }
  ctx = await setup();
  app = await buildApp({ sql: ctx.sql, adminToken: '', adminAuth: 'umbrel', photoDir: ctx.photoDir, portalDir });
});
afterAll(async () => { await app?.close(); await ctx?.close(); });

const device = { model: 'Pixel 9', androidVersion: '16', appVersion: '0.1.0' };
const call = (method: string, url: string, headers: Record<string, string> = {}, payload?: object) => app.inject({ method: method as 'GET', url, headers, payload });
const owner = { 'x-scooch': '1' };
async function signIn(name = 'My phone') {
  const { code } = (await call('POST', '/admin/phones/code', owner, { name })).json();
  const r = await call('POST', '/app/sign-in', {}, { code, device });
  expect(r.statusCode).toBe(200);
  const { phoneId, key } = r.json();
  return { code, phoneId: phoneId as string, auth: { authorization: `Bearer ${phoneId}.${key}` } };
}

describe('the admin phone app', () => {
  it('signs in with a one-time code that works once', async () => {
    expect((await call('GET', '/app/hello')).json()).toEqual({ scooch: true });
    const p = await signIn();
    expect((await call('POST', '/app/sign-in', {}, { code: p.code, device })).statusCode).toBe(404);
    expect((await call('GET', '/app/admin/booths', p.auth)).json()).toEqual([]);
    const [row] = (await call('GET', '/admin/phones')).json();
    expect(row).toMatchObject({ id: p.phoneId, name: 'My phone', device, revoked_at: null });
    expect(JSON.stringify(row)).not.toContain('key');
  });

  it('refuses expired codes, and locks an address out after ten wrong ones', async () => {
    const { code } = (await call('POST', '/admin/phones/code', owner, { name: 'Late' })).json();
    await ctx.sql`update phone_codes set expires_at = now() - interval '1 second'`;
    expect((await call('POST', '/app/sign-in', {}, { code, device })).statusCode).toBe(404);
    for (let i = 0; i < 9; i++) await call('POST', '/app/sign-in', {}, { code: 'AAAA-AAAA', device });
    expect((await call('POST', '/app/sign-in', {}, { code: 'AAAA-AAAA', device })).statusCode).toBe(429);
  });

  it('nothing but hello, sign-in and the page files opens without a key', async () => {
    for (const path of ['/app/admin/booths', '/app/admin/photos', '/app/admin/status', '/app/admin/orgs']) {
      expect((await call('GET', path)).statusCode, path).toBe(401);
      expect((await call('GET', path, { authorization: 'Bearer phn_0000000000.nope', 'x-scooch': '1' })).statusCode, path).toBe(401);
    }
    for (const path of ['/app/web-session', '/app/sign-out', '/app/admin/backup/run']) expect((await call('POST', path, owner)).statusCode, path).toBe(401);
    expect((await call('GET', '/app/portal/')).statusCode).toBe(200);
  });

  it('can run booths, and loses access the moment it is cut off', async () => {
    const p = await signIn();
    const b = (await call('POST', '/app/admin/booths', p.auth, { name: 'Booth 1' })).json();
    expect((await call('PATCH', `/app/admin/booths/${b.id}`, p.auth, { name: 'Booth One' })).json().name).toBe('Booth One');
    const { cookie } = (await call('POST', '/app/web-session', p.auth)).json();
    await call('POST', `/admin/phones/${p.phoneId}/revoke`, owner);
    expect((await call('GET', '/app/admin/booths', p.auth)).statusCode).toBe(401);
    expect((await call('GET', '/app/admin/booths', { cookie: cookie.split(';')[0] })).statusCode).toBe(401);
    expect((await call('POST', '/app/web-session', p.auth)).statusCode).toBe(401);
  });

  it('signs itself out, and leaves other phones alone', async () => {
    const a = await signIn('A'), b = await signIn('B');
    expect((await call('POST', '/app/sign-out', a.auth)).statusCode).toBe(200);
    expect((await call('GET', '/app/admin/booths', a.auth)).statusCode).toBe(401);
    expect((await call('GET', '/app/admin/booths', b.auth)).statusCode).toBe(200);
  });

  it('a phone can never manage phones', async () => {
    const p = await signIn();
    expect((await call('GET', '/app/admin/phones', p.auth)).statusCode).toBe(404);
    expect((await call('POST', '/app/admin/phones/code', { ...p.auth, ...owner }, { name: 'Sneaky' })).statusCode).toBe(404);
    expect((await call('POST', '/admin/phones/code', p.auth, { name: 'Sneaky' })).statusCode).toBe(403);
  });

  it('opens the portal with a cookie that other sites can’t use to make changes', async () => {
    const p = await signIn();
    const { cookie } = (await call('POST', '/app/web-session', p.auth)).json();
    expect(cookie).toMatch(/; Path=\/app\/; HttpOnly; SameSite=Strict$/);
    expect(cookie).not.toContain(p.auth.authorization.split('.')[1]);
    const c = { cookie: `other=1; ${cookie.split(';')[0]}` };
    expect((await call('GET', '/app/admin/booths', c)).statusCode).toBe(200);
    expect((await call('POST', '/app/admin/booths', c, { name: 'Booth 1' })).statusCode).toBe(403);
    expect((await call('POST', '/app/admin/booths', { ...c, ...owner }, { name: 'Booth 1' })).statusCode).toBe(200);
  });

  it('is not on the public entrance', async () => {
    const p = await signIn();
    const pub = await buildApp({ sql: ctx.sql, adminToken: '', photoDir: ctx.photoDir, portalDir, boothOnly: true });
    for (const url of ['/app/hello', '/app/portal/', '/app/admin/booths']) expect((await pub.inject({ url, headers: p.auth })).statusCode, url).toBe(404);
    expect((await pub.inject({ method: 'POST', url: '/app/sign-in', payload: { code: 'AAAA-AAAA', device } })).statusCode).toBe(404);
    await pub.close();
    expect((await call('GET', '/app/hello', { 'cf-ray': 'x' })).statusCode).toBe(403);
  });
});
