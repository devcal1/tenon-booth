import type { Sql } from './db.ts';
import type { PhotoStore } from './storage.ts';

/**
 * Retention: deletes photo files whose `delete_after` has passed (venue's retention_days after
 * upload) and marks them deleted; drops stale partial uploads and old heartbeats.
 * Session and sales records are kept (they hold no photos or personal data).
 */
export async function housekeeping(sql: Sql, photos: PhotoStore, now = new Date()) {
  const due = await sql`select id, booth_id, session_id, content_type from photos
    where deleted_at is null and delete_after <= ${now} limit 1000`;
  for (const p of due) {
    await photos.remove(photos.final(p.booth_id, p.session_id, p.id, p.content_type));
    await sql`update photos set deleted_at = ${now} where id = ${p.id}`;
  }
  // Uploads that never finished within 14 days: the booth gave up or was wiped.
  const stale = await sql`select id from photos where completed_at is null and deleted_at is null
    and created_at < ${now}::timestamptz - interval '14 days'`;
  for (const p of stale) {
    await photos.remove(photos.partial(p.id));
    await sql`update photos set deleted_at = ${now} where id = ${p.id}`;
  }
  const hb = await sql`delete from heartbeats where received_at < ${now}::timestamptz - interval '30 days'`;
  return { photosDeleted: due.length, staleUploads: stale.length, heartbeatsPruned: hb.count };
}
