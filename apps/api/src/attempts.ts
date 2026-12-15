import { isIPv6 } from 'node:net';
import { HttpError } from './app.ts';

/** One home or phone gets a whole IPv6 /64, so count those together or the lockout means nothing. */
export function network(ip: string): string {
  if (!isIPv6(ip) || /^::ffff:\d+\./i.test(ip)) return ip;
  const [head, tail] = ip.split('%')[0].split('::');
  const h = head ? head.split(':') : [], t = tail ? tail.split(':') : [];
  const all = tail === undefined ? h : [...h, ...Array(Math.max(0, 8 - h.length - t.length)).fill('0'), ...t];
  return all.slice(0, 4).map((x) => parseInt(x, 16).toString(16)).join(':');
}

/** Locks an address out for ten minutes after ten wrong one-time codes. Kept in memory. */
export class Attempts {
  private failed = new Map<string, { n: number; until: number }>();

  check(ip: string) {
    const f = this.failed.get(network(ip));
    if (f && f.n >= 10 && f.until > Date.now()) throw new HttpError(429, 'too_many_attempts', 'Too many wrong codes. Wait ten minutes.');
  }

  fail(address: string): never {
    const ip = network(address);
    const f = this.failed.get(ip);
    const cur = f && f.until > Date.now() ? f : { n: 0, until: Date.now() + 10 * 60_000 };
    if (this.failed.size > 5000) for (const [k, v] of this.failed) if (v.until <= Date.now()) this.failed.delete(k);
    this.failed.set(ip, { ...cur, n: cur.n + 1 });
    throw new HttpError(404, 'unknown_code', 'That code is wrong, used or expired. Make a new one.');
  }
}
