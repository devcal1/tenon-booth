import { pbkdf2Sync, randomBytes } from 'node:crypto';

/**
 * Staff PIN, hashed so the booth can check it offline without the server knowing or storing it
 * in clear: "pbkdf2$<iterations>$<salt b64>$<hash b64>" (HMAC-SHA256, 32-byte hash).
 * The booth app verifies with javax.crypto PBKDF2WithHmacSHA256.
 */
export const PIN_ITERATIONS = 120_000;

export function validPin(pin: string): boolean {
  return /^\d{4,8}$/.test(pin) && pin !== '2580'; // same rule as the booth's operator menu
}

export function hashPin(pin: string, iterations = PIN_ITERATIONS): string {
  const salt = randomBytes(16);
  const hash = pbkdf2Sync(pin, salt, iterations, 32, 'sha256');
  return `pbkdf2$${iterations}$${salt.toString('base64')}$${hash.toString('base64')}`;
}

export function checkPin(pin: string, stored: string): boolean {
  const [scheme, iter, salt, hash] = stored.split('$');
  if (scheme !== 'pbkdf2') return false;
  const got = pbkdf2Sync(pin, Buffer.from(salt, 'base64'), Number(iter), 32, 'sha256');
  return got.equals(Buffer.from(hash, 'base64'));
}
