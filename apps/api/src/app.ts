import Fastify, { type FastifyInstance, type FastifyReply, type FastifyRequest } from 'fastify';
import { z } from 'zod';
import type { Sql } from './db.ts';
import { sha256, sameHash } from './ids.ts';
import { deviceRoutes } from './routes/device.ts';
import { adminRoutes } from './routes/admin.ts';
import { phoneAdminRoutes, phoneRoutes } from './routes/phone.ts';
import { PhotoStore } from './storage.ts';
import type { Backup } from './backup.ts';
import fastifyStatic from '@fastify/static';
import { existsSync } from 'node:fs';

export interface AppOptions {
  sql: Sql;
  /** Bearer token for /admin until portal accounts exist (Stage 6). From .env, never committed. */
  adminToken: string;
  photoDir: string;
  galleryBaseUrl?: string | null;
  heartbeatSeconds?: number;
  logger?: boolean;
  /** Proxies we sit behind (the tunnel); lets rate limits see the guest's real address. */
  trustProxy?: boolean | string;
  /**
   * 'token': /admin needs `Bearer ADMIN_TOKEN` (dev, scripts).
   * 'umbrel': Umbrel's app proxy already made the user log in, and the app sits on a private network
   * only that proxy can reach, so /admin needs no token. Only for the Umbrel app (see infra/umbrel).
   */
  adminAuth?: 'token' | 'umbrel';
  /**
   * The public entrance the tunnel uses: only /v1 (booths), /app (the admin phone app) and /health
   * exist, each checking its own keys. No portal at / and no /admin, whatever the tunnel is told to
   * forward.
   */
  publicEntrance?: boolean;
  backup?: Backup | null;
  /** Folder with the admin portal's static files, served at /. */
  portalDir?: string | null;
}

declare module 'fastify' {
  interface FastifyRequest { boothId?: string }
  interface FastifyInstance { opts: Required<Omit<AppOptions, 'logger' | 'trustProxy' | 'adminAuth' | 'portalDir' | 'publicEntrance'>>; photos: PhotoStore }
}

export class HttpError extends Error {
  status: number;
  code: string;
  constructor(status: number, code: string, message?: string) { super(message ?? code); this.status = status; this.code = code; }
}

/** Parse with zod or answer 400 with the field errors. */
export function parse<T extends z.ZodType>(schema: T, value: unknown): z.infer<T> {
  const r = schema.safeParse(value);
  if (!r.success) throw new HttpError(400, 'invalid', z.prettifyError(r.error));
  return r.data;
}

export async function buildApp(o: AppOptions): Promise<FastifyInstance> {
  const adminMode = o.adminAuth ?? 'token';
  if (!o.publicEntrance && adminMode === 'token' && o.adminToken.length < 24) throw new Error('ADMIN_TOKEN must be at least 24 characters');
  const app = Fastify({ logger: o.logger ?? false, trustProxy: o.trustProxy ?? false, bodyLimit: 2 * 1024 * 1024 });
  app.decorate('opts', {
    sql: o.sql, adminToken: o.adminToken, photoDir: o.photoDir,
    backup: o.backup ?? null, galleryBaseUrl: o.galleryBaseUrl ?? null, heartbeatSeconds: o.heartbeatSeconds ?? 60,
  });
  app.decorate('photos', new PhotoStore(o.photoDir));

  app.setErrorHandler((err: Error & { statusCode?: number; code?: string }, req, reply) => {
    if (err instanceof HttpError) return reply.code(err.status).send({ error: err.code, message: err.message });
    if (err.statusCode && err.statusCode < 500) return reply.code(err.statusCode).send({ error: err.code ?? 'bad_request', message: err.message });
    // Postgres: duplicate, unknown id, broken rule (e.g. an event that ends before it starts).
    if (err.code === '23505') return reply.code(409).send({ error: 'already_exists', message: 'That already exists.' });
    if (err.code === '23503') return reply.code(400).send({ error: 'unknown_reference', message: 'That venue, organisation or template does not exist.' });
    if (err.code === '23514') return reply.code(400).send({ error: 'not_allowed', message: 'Those values are not allowed together (check the start and end times).' });
    req.log.error(err);
    return reply.code(500).send({ error: 'server_error' });
  });

  // Second lock: here /admin trusts that Umbrel's login is in front. Cloudflare stamps everything it
  // forwards with cf-ray, so a tunnel pointed at this entrance by mistake gets nothing.
  if (adminMode === 'umbrel' && !o.publicEntrance) {
    app.addHook('onRequest', async (req) => { if (req.headers['cf-ray']) throw new HttpError(403, 'wrong_entrance'); });
  }

  app.get('/health', async () => {
    await o.sql`select 1`;
    return { ok: true };
  });

  const adminHash = sha256(o.adminToken);
  const adminAuth = async (req: FastifyRequest) => {
    if (adminMode === 'umbrel') {
      // The Umbrel login is a cookie, so another website could make the owner's browser send a
      // write. A custom header can't be sent cross-site without CORS, which we never allow.
      if (req.method !== 'GET' && req.method !== 'HEAD' && req.headers['x-scooch'] !== '1') throw new HttpError(403, 'portal_only');
      return;
    }
    const token = bearer(req);
    if (!token || !sameHash(sha256(token), adminHash)) throw new HttpError(401, 'unauthorised');
  };

  const boothAuth = async (req: FastifyRequest) => {
    const token = bearer(req);
    const dot = token?.indexOf('.') ?? -1;
    if (!token || dot < 0) throw new HttpError(401, 'unauthorised');
    const boothId = token.slice(0, dot);
    const hash = sha256(token.slice(dot + 1));
    const keys = await o.sql<{ id: string; key_hash: Buffer }[]>`
      select id, key_hash from booth_keys where booth_id = ${boothId} and revoked_at is null`;
    const key = keys.find((k) => sameHash(k.key_hash, hash));
    if (!key) throw new HttpError(401, 'unauthorised');
    req.boothId = boothId;
    // Cheap "last used" stamp, at most once a minute per key.
    await o.sql`update booth_keys set last_used_at = now()
      where id = ${key.id} and (last_used_at is null or last_used_at < now() - interval '1 minute')`;
  };

  if (!o.publicEntrance) await app.register(async (r) => { r.addHook('onRequest', adminAuth); await adminRoutes(r); await phoneAdminRoutes(r); }, { prefix: '/admin' });
  await app.register(async (r) => { await deviceRoutes(r, boothAuth); }, { prefix: '/v1' });
  const portalDir = o.portalDir && existsSync(o.portalDir) ? o.portalDir : null;
  // The admin phone app: its own keys, at home and through the tunnel.
  await app.register(async (r) => { await phoneRoutes(r, { portalDir, publicEntrance: o.publicEntrance ?? false }); }, { prefix: '/app' });
  if (!o.publicEntrance && portalDir) {
    await app.register(fastifyStatic, {
      root: portalDir, prefix: '/', index: ['index.html'], cacheControl: false, setHeaders: portalHeaders,
    });
  }
  return app;
}

export function portalHeaders(res: { header(name: string, value: string): unknown }) {
  res.header('cache-control', 'no-cache');
  res.header('content-security-policy', "default-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; frame-ancestors 'none'; base-uri 'none'; form-action 'self'");
  res.header('x-content-type-options', 'nosniff');
}

export function bearer(req: FastifyRequest): string | null {
  const h = req.headers.authorization;
  return h?.startsWith('Bearer ') ? h.slice(7).trim() : null;
}

export type Reply = FastifyReply;
