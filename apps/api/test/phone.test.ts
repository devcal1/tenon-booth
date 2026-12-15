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

  it('nothing but hello and sign-in opens without a key', async () => {
    for (const path of ['/app/admin/booths', '/app/admin/photos', '/app/admin/status', '/app/admin/orgs']) {
      expect((await call('GET', path)).statusCode, path).toBe(401);
      expect((await call('GET', path, { authorization: 'Bearer phn_0000000000.nope', 'x-scooch': '1' })).statusCode, path).toBe(401);
    }
    for (const path of ['/app/web-session', '/app/sign-out', '/app/admin/backup/run']) expect((await call('POST', path, owner)).statusCode, path).toBe(401);
    for (const path of ['/app/portal/', '/app/portal/index.html', '/app/portal/app.js', '/app/portal/nope']) expect((await call('GET', path)).statusCode, path).toBe(401);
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
    expect((await call('GET', '/app/portal/', c)).body).toContain('Scooch admin');
    expect((await call('POST', '/app/admin/booths', c, { name: 'Booth 1' })).statusCode).toBe(403);
    expect((await call('POST', '/app/admin/booths', { ...c, ...owner }, { name: 'Booth 1' })).statusCode).toBe(200);
  });

  it('works through the public entrance, which still has no /admin', async () => {
    const pub = await buildApp({ sql: ctx.sql, adminToken: '', photoDir: ctx.photoDir, portalDir, publicEntrance: true, trustProxy: 'loopback,uniquelocal' });
    const at = (method: string, url: string, headers: Record<string, string> = {}, payload?: object) =>
      pub.inject({ method: method as 'GET', url, headers: { 'cf-ray': 'x', ...headers }, payload });
    const { code } = (await call('POST', '/admin/phones/code', owner, { name: 'Away' })).json();
    const { phoneId, key } = (await at('POST', '/app/sign-in', {}, { code, device })).json();
    const auth = { authorization: `Bearer ${phoneId}.${key}` };
    const booths = await at('GET', '/app/admin/booths', auth);
    expect(booths.statusCode).toBe(200);
    expect(booths.headers['cdn-cache-control']).toBe('no-store');

    const { cookie } = (await at('POST', '/app/web-session', auth)).json();
    expect(cookie).toMatch(/; Path=\/app\/; HttpOnly; SameSite=Strict; Secure$/);
    const c = { cookie: cookie.split(';')[0] };
    const js = await at('GET', '/app/portal/app.js', c);
    expect([js.statusCode, js.headers['cdn-cache-control']]).toEqual([200, 'no-store']);
    expect((await at('POST', '/app/admin/booths', c, { name: 'X' })).statusCode).toBe(403);

    for (const url of ['/app/admin/booths', '/app/admin/photos', '/app/portal/', '/app/portal/app.js']) expect((await at('GET', url, owner)).statusCode, url).toBe(401);
    for (const url of ['/', '/app.js', '/admin/booths', '/admin/phones', '/app/admin/phones', '/app/../admin/booths', '/app/%2e%2e/admin/booths', '/app/..%2fadmin/booths', '/app/portal/..%2f..%2fpackage.json']) {
      expect((await at('GET', url, { ...auth, ...owner, ...c })).statusCode, url).toBe(404);
    }
    expect((await at('POST', '/admin/phones/code', { ...auth, ...owner }, { name: 'Sneaky' })).statusCode).toBe(404);

    await call('POST', `/admin/phones/${phoneId}/revoke`, owner);
    for (const h of [auth, c] as Record<string, string>[]) expect((await at('GET', '/app/admin/booths', h)).statusCode).toBe(401);

    // Guessing locks out the guesser's network only: an invented address or a new one in the same IPv6 /64 doesn't help.
    const guess = (xff: string) => at('POST', '/app/sign-in', { 'x-forwarded-for': xff }, { code: 'AAAA-AAAA', device });
    for (let i = 0; i < 10; i++) expect((await guess(`10.9.9.${i}, 2001:db8:1:2::${i + 1}`)).statusCode).toBe(404);
    expect((await guess('2001:db8:1:2:ffff::9')).statusCode).toBe(429);
    expect((await guess('2001:db8:1:3::1')).statusCode).toBe(404);
    await pub.close();
    // The portal's own entrance still refuses Cloudflare, phone app included.
    expect((await call('GET', '/app/hello', { 'cf-ray': 'x' })).statusCode).toBe(403);
  });
});
