/**
 * Booth ↔ server API (v1). The booth app (Kotlin) follows the JSON Schemas generated from these
 * (`schema/*.json`, `pnpm --filter @tenon/shared gen`). Times are ISO-8601 UTC strings, money is
 * integer cents (AUD), ids from the booth are Crockford base32 (see SessionIds.kt).
 */
import { z } from 'zod';

const crockford = /^[0-9A-HJKMNP-TV-Z]+$/;
export const BoothId = z.string().regex(/^bth_[0-9A-HJKMNP-TV-Z]{10}$/);
export const SessionId = z.string().min(8).max(16).regex(crockford);
export const Iso = z.iso.datetime({ offset: true });
export const Cents = z.number().int().min(0).max(1_000_000);

export const Product = z.enum(['TwinCards', 'Postcard', 'DigitalOnly']);

// ---- Enrolment -------------------------------------------------------------------------------

/** Typed into the booth's operator menu, with the server URL. Codes are single-use, 24 h. */
export const EnrolRequest = z.object({
  code: z.string().regex(/^[0-9A-HJKMNP-TV-Z]{4}-?[0-9A-HJKMNP-TV-Z]{4}$/i),
  device: z.object({
    model: z.string().max(100),
    androidVersion: z.string().max(20),
    appVersion: z.string().max(40),
  }),
});
/** `key` is shown once; the booth keeps it in encrypted storage and sends `Bearer <boothId>.<key>`. */
export const EnrolResponse = z.object({ boothId: BoothId, key: z.string(), name: z.string() });

// ---- Config sync -----------------------------------------------------------------------------

export const Prices = z.object({
  twinCards: Cents, postcard: Cents, digitalOnly: Cents, extraCopy: Cents,
});

export const VenueTheme = z.object({
  name: z.string(),
  tagline: z.string().nullable(),
  colours: z.record(z.string(), z.string().regex(/^#[0-9a-fA-F]{6}$/)),
  /** Server-relative URLs of venue artwork (logo, pattern, overlay), fetched with the booth key. */
  art: z.record(z.string(), z.string()),
  whiteLabel: z.boolean(),
});

export const TemplateRef = z.object({
  id: z.string(), family: z.string(), version: z.number().int(),
  /** The template JSON itself (same format as the booth's bundled templates). */
  spec: z.record(z.string(), z.unknown()),
});

/**
 * Everything a booth needs to run, as one document. The booth keeps the last copy and runs from
 * it offline; it re-fetches when a heartbeat reply carries a different `version`
 * (GET with If-None-Match → 304 when unchanged).
 */
export const BoothConfig = z.object({
  version: z.string(),
  booth: z.object({ id: BoothId, name: z.string() }),
  venue: z.object({ id: z.string(), theme: VenueTheme, timezone: z.string() }).nullable(),
  event: z.object({ id: z.string(), name: z.string(), freeEvent: z.boolean() }).nullable(),
  prices: Prices,
  maxExtraCopies: z.number().int().min(0).max(10),
  templates: z.array(TemplateRef),
  defaultTemplate: z.string().nullable(),
  /** Staff PIN as PBKDF2-HMAC-SHA256 "pbkdf2$<iter>$<salt b64>$<hash b64>"; null = keep the local PIN. */
  operatorPin: z.string().nullable(),
  galleryBaseUrl: z.string().nullable(),
  heartbeatSeconds: z.number().int().min(15).max(3600),
});

// ---- Telemetry -------------------------------------------------------------------------------

export const PrinterState = z.enum(['ready', 'busy', 'needs_staff', 'fault', 'offline', 'unknown']);

export const Heartbeat = z.object({
  at: Iso,
  appVersion: z.string().max(40),
  configVersion: z.string().nullable(),
  printer: z.object({
    state: PrinterState,
    problem: z.string().max(60).nullable(),
    mediaLeft: z.number().int().min(0).nullable(),
    mediaTotal: z.number().int().min(0).nullable(),
  }),
  mode: z.enum(['Normal', 'DigitalOnlyToday', 'BackSoon']),
  kiosk: z.boolean(),
  freeDiskMb: z.number().int().min(0).nullable(),
  batteryPct: z.number().int().min(0).max(100).nullable(),
  /** Uploads still waiting on the booth, so the portal can show a backlog. */
  pendingUploads: z.number().int().min(0),
});
export const HeartbeatReply = z.object({ configVersion: z.string(), serverTime: Iso });

export const CrashReport = z.object({
  id: z.string().min(8).max(40),
  at: Iso,
  appVersion: z.string().max(40),
  thread: z.string().max(100),
  stack: z.string().max(64_000),
});

// ---- Sessions and usage ----------------------------------------------------------------------

/** The booth's session record (Room `sessions` table). PUT is an upsert: send it again on change. */
export const SessionRecord = z.object({
  id: SessionId,
  venueId: z.string().nullable(),
  eventId: z.string().nullable(),
  product: Product,
  templateId: z.string().nullable(),
  look: z.number().int().min(0).max(20),
  poses: z.number().int().min(1).max(8),
  retakes: z.number().int().min(0).max(8),
  paidCents: Cents,
  extraCopies: z.number().int().min(0).max(10),
  extrasPaidCents: Cents,
  refundedCents: Cents,
  sheetsPrinted: z.number().int().min(0).max(20),
  freeEvent: z.boolean(),
  startedAt: Iso,
  closedAt: Iso.nullable(),
  outcome: z.string().max(40).nullable(),
});

/** One step in a session (or a booth-level event like a printer alert). Ids make retries safe. */
export const BoothEvent = z.object({
  id: z.string().min(8).max(40),
  sessionId: SessionId.nullable(),
  type: z.string().regex(/^[a-z]+(\.[a-z_]+)+$/).max(60),
  at: Iso,
  data: z.record(z.string(), z.unknown()).default({}),
});
export const EventBatch = z.object({ events: z.array(BoothEvent).min(1).max(500) });
export const EventBatchReply = z.object({ accepted: z.number().int(), duplicates: z.number().int() });

// ---- Photo upload (resumable) ----------------------------------------------------------------

export const PhotoKind = z.enum(['pose', 'sheet', 'gif']);

/** Start (or find) the upload for one file. Same session+kind+pose → same upload. */
export const UploadStart = z.object({
  sessionId: SessionId,
  kind: PhotoKind,
  pose: z.number().int().min(1).max(8).nullable(),
  contentType: z.enum(['image/jpeg', 'image/png', 'image/gif']),
  bytes: z.number().int().min(1).max(30_000_000),
  sha256: z.string().regex(/^[0-9a-f]{64}$/),
});
/** Send the rest with PATCH /uploads/:id, `Upload-Offset: <offset>`, body = bytes from there. */
export const UploadState = z.object({
  uploadId: z.string(),
  offset: z.number().int(),
  bytes: z.number().int(),
  complete: z.boolean(),
});

export type EnrolRequest = z.infer<typeof EnrolRequest>;
export type BoothConfig = z.infer<typeof BoothConfig>;
export type Heartbeat = z.infer<typeof Heartbeat>;
export type SessionRecord = z.infer<typeof SessionRecord>;
export type BoothEvent = z.infer<typeof BoothEvent>;
export type UploadStart = z.infer<typeof UploadStart>;
export type UploadState = z.infer<typeof UploadState>;
