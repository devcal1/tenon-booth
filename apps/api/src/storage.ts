import { mkdir, open, rename, rm, stat } from 'node:fs/promises';
import { createReadStream } from 'node:fs';
import { createHash } from 'node:crypto';
import { join } from 'node:path';

/**
 * Photos on local disk (the server's data volume). Partial uploads live in `incoming/<id>` and move
 * to `photos/<booth>/<session>/<id>.<ext>` once complete and checked. Swappable for MinIO later.
 */
export class PhotoStore {
  private root: string;
  constructor(root: string) { this.root = root; }

  partial(id: string) { return join(this.root, 'incoming', id); }
  final(booth: string, session: string, id: string, contentType: string) {
    const ext = { 'image/jpeg': 'jpg', 'image/png': 'png', 'image/gif': 'gif' }[contentType] ?? 'bin';
    return join(this.root, 'photos', booth, session, `${id}.${ext}`);
  }

  async size(path: string): Promise<number> {
    try { return (await stat(path)).size; } catch { return 0; }
  }

  /** Writes `chunk` at `offset` (truncating anything after it, e.g. from a broken earlier try). */
  async writeAt(path: string, offset: number, chunk: Buffer): Promise<number> {
    await mkdir(join(path, '..'), { recursive: true });
    const f = await open(path, 'a+').then(async (h) => { await h.close(); return open(path, 'r+'); });
    try {
      await f.truncate(offset);
      await f.write(chunk, 0, chunk.length, offset);
      return offset + chunk.length;
    } finally { await f.close(); }
  }

  async sha256(path: string): Promise<string> {
    const h = createHash('sha256');
    for await (const b of createReadStream(path)) h.update(b as Buffer);
    return h.digest('hex');
  }

  async promote(from: string, to: string) {
    await mkdir(join(to, '..'), { recursive: true });
    await rename(from, to);
  }

  async remove(path: string) { await rm(path, { force: true }); }
}
