import { randomInt, randomBytes, createHash, timingSafeEqual } from 'node:crypto';

const ALPHABET = '0123456789ABCDEFGHJKMNPQRSTVWXYZ'; // Crockford base32, same as the booth

export function crockford(length: number): string {
  let s = '';
  for (let i = 0; i < length; i++) s += ALPHABET[randomInt(32)];
  return s;
}

/** e.g. newId('ven') → "ven_7K2QX9M4TB" */
export const newId = (prefix: string) => `${prefix}_${crockford(10)}`;

/** Enrolment code as shown to the owner: "7K2Q-X9M4". */
export const newEnrolmentCode = () => `${crockford(4)}-${crockford(4)}`;
export const normaliseCode = (code: string) =>
  code.toUpperCase().replace(/-/g, '').replace(/O/g, '0').replace(/[IL]/g, '1');

export const sha256 = (s: string | Buffer) => createHash('sha256').update(s).digest();
export const newSecret = () => randomBytes(32).toString('base64url');

export function sameHash(a: Buffer, b: Buffer): boolean {
  return a.length === b.length && timingSafeEqual(a, b);
}
