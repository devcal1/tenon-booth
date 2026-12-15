import { HttpError } from './app.ts';

/** Locks an address out for ten minutes after ten wrong one-time codes. Kept in memory. */
export class Attempts {
  private failed = new Map<string, { n: number; until: number }>();

  check(ip: string) {
    const f = this.failed.get(ip);
    if (f && f.n >= 10 && f.until > Date.now()) throw new HttpError(429, 'too_many_attempts', 'Too many wrong codes. Wait ten minutes.');
  }

  fail(ip: string): never {
    const f = this.failed.get(ip);
    const cur = f && f.until > Date.now() ? f : { n: 0, until: Date.now() + 10 * 60_000 };
    if (this.failed.size > 5000) for (const [k, v] of this.failed) if (v.until <= Date.now()) this.failed.delete(k);
    this.failed.set(ip, { ...cur, n: cur.n + 1 });
    throw new HttpError(404, 'unknown_code', 'That code is wrong, used or expired. Make a new one.');
  }
}
