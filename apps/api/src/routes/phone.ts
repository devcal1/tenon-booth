import type { FastifyInstance, FastifyRequest } from 'fastify';
import fastifyStatic from '@fastify/static';
import { z } from 'zod';
import { HttpError, bearer, parse, portalHeaders } from '../app.ts';
import { Attempts } from '../attempts.ts';
import { newEnrolmentCode, newId, newSecret, normaliseCode, sameHash, sha256 } from '../ids.ts';
import { adminRoutes } from './admin.ts';

const CODE_MS = 24 * 3600_000;
const WEB_MS = 12 * 3600_000;
const COOKIE = 'scooch_phone';

const SignIn = z.object({
  code: z.string().min(8).max(12),
  device: z.object({ model: z.string().max(80), androidVersion: z.string().max(20), appVersion: z.string().max(20) }),
});

/** Managing phones. Only behind Umbrel's login: a phone must never be able to let another one in. */
export async function phoneAdminRoutes(app: FastifyInstance) {
  const { sql } = app.opts;

  app.get('/phones', async () => sql`select id, name, device, created_at, last_used_at, revoked_at from phones
    order by revoked_at is not null, created_at desc limit 100`);

  /** One-time code for the app's sign-in. Valid 24 h; making a new one cancels older unused ones. */
  app.post('/phones/code', async (req) => {
    const { name } = parse(z.object({ name: z.string().trim().min(1).max(40) }), req.body);
    const code = newEnrolmentCode(), expiresAt = new Date(Date.now() + CODE_MS);
    await sql.begin(async (tx) => {
      await tx`delete from phone_codes where used_at is null`;
      await tx`insert into phone_codes (code_hash, name, expires_at) values (${sha256(normaliseCode(code))}, ${name}, ${expiresAt})`;
    });
    return { code, expiresAt: expiresAt.toISOString() };
  });

  app.post('/phones/:id/revoke', async (req) => {
    const { id } = parse(z.object({ id: z.string() }), req.params);
    const r = await sql`update phones set revoked_at = now() where id = ${id} and revoked_at is null returning id`;
    return { revoked: r.length };
  });
}

/**
 * The admin phone app, under /app. Umbrel's login lets /app/* through and so does the public tunnel,
 * so everything here except /hello and /sign-in checks the phone's key itself:
 *  - the app sends `Bearer <phoneId>.<key>`;
 *  - the portal opened inside the app uses a short-lived cookie from /web-session, so the key itself
 *    never enters a web page.
 */
export async function phoneRoutes(app: FastifyInstance, o: { portalDir: string | null; publicEntrance: boolean }) {
  const { sql } = app.opts;
  const attempts = new Attempts();
  const web = new Map<string, { phoneId: string; until: number }>(); // hash of the cookie → phone

  // Cloudflare keeps copies of files by their ending (.js, .css, .jpg): never of anything here.
  if (o.publicEntrance) app.addHook('onSend', async (_req, reply) => { reply.header('cdn-cache-control', 'no-store'); });

  /** Throws unless the phone exists, isn't cut off and, if given, the secret matches. */
  const livePhone = async (id: string, secret: string | null) => {
    const [p] = await sql<{ id: string; key_hash: Buffer }[]>`select id, key_hash from phones where id = ${id} and revoked_at is null`;
    if (!p || (secret !== null && !sameHash(p.key_hash, sha256(secret)))) throw new HttpError(401, 'signed_out', 'This phone is no longer signed in.');
    await sql`update phones set last_used_at = now()
      where id = ${id} and (last_used_at is null or last_used_at < now() - interval '1 minute')`;
    return id;
  };
  const byKey = async (req: FastifyRequest) => {
    const token = bearer(req), dot = token?.indexOf('.') ?? -1;
    if (!token || dot < 0) throw new HttpError(401, 'signed_out', 'This phone is no longer signed in.');
    return livePhone(token.slice(0, dot), token.slice(dot + 1));
  };
  const byKeyOrCookie = async (req: FastifyRequest) => {
    if (bearer(req)) { await byKey(req); return; }
    const value = req.headers.cookie?.split(/;\s*/).find((c) => c.startsWith(`${COOKIE}=`))?.slice(COOKIE.length + 1);
    const s = value ? web.get(sha256(value).toString('hex')) : undefined;
    if (!s || s.until < Date.now()) throw new HttpError(401, 'signed_out', 'Close this page and open it again from the app.');
    // A cookie is sent by itself, so writes also need the header another website can't add (see app.ts).
    if (req.method !== 'GET' && req.method !== 'HEAD' && req.headers['x-scooch'] !== '1') throw new HttpError(403, 'portal_only');
    await livePhone(s.phoneId, null);
  };

  /** Step one of sign-in: is there a Scooch server at this address? */
  app.get('/hello', async () => ({ scooch: true }));

  app.post('/sign-in', async (req) => {
    attempts.check(req.ip);
    const body = parse(SignIn, req.body);
    const result = await sql.begin(async (tx) => {
      const [c] = await tx`update phone_codes set used_at = now()
        where code_hash = ${sha256(normaliseCode(body.code))} and used_at is null and expires_at > now() returning name`;
      if (!c) return null;
      const key = newSecret(), phoneId = newId('phn');
      await tx`insert into phones (id, name, device, key_hash, last_used_at) values (${phoneId}, ${c.name}, ${tx.json(body.device)}, ${sha256(key)}, now())`;
      return { phoneId, key, name: c.name as string };
    });
    return result ?? attempts.fail(req.ip);
  });

  app.post('/sign-out', async (req) => {
    const id = await byKey(req);
    await sql`update phones set revoked_at = now() where id = ${id}`;
    return { signedOut: true };
  });

  app.post('/web-session', async (req, reply) => {
    const phoneId = await byKey(req);
    for (const [k, v] of web) if (v.until < Date.now() || v.phoneId === phoneId) web.delete(k);
    const value = newSecret();
    web.set(sha256(value).toString('hex'), { phoneId, until: Date.now() + WEB_MS });
    reply.header('cache-control', 'no-store');
    return { cookie: `${COOKIE}=${value}; Path=/app/; HttpOnly; SameSite=Strict${o.publicEntrance ? '; Secure' : ''}` };
  });

  await app.register(async (r) => { r.addHook('onRequest', byKeyOrCookie); await adminRoutes(r); }, { prefix: '/admin' });
  if (o.portalDir) {
    const root = o.portalDir;
    await app.register(async (r) => {
      r.addHook('onRequest', byKeyOrCookie);
      await r.register(fastifyStatic, { root, prefix: '/portal/', index: ['index.html'], cacheControl: false, decorateReply: false, setHeaders: portalHeaders });
    });
  }
}
