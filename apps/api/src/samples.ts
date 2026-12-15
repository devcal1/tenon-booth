import { readFile } from 'node:fs/promises';
import { join } from 'node:path';
import { z } from 'zod';

/**
 * Sample shoots for the Photos tab: `samples/samples.json` plus its pictures in the photo folder,
 * put there by infra/umbrel/samples.sh. They are files only, never database rows, so they can't
 * reach sales, session counts, retention or backups. Delete the folder and they are gone.
 */
export const SampleFile = z.string().regex(/^[a-z0-9-]{1,40}\.jpg$/);
export const Samples = z.array(z.object({
  id: z.string().regex(/^sample-\d+$/),
  /** `seq` picks the colour, as for a real booth. */
  booth: z.object({ id: z.string(), name: z.string(), seq: z.number().int().min(1) }),
  at: z.iso.datetime({ offset: true }), product: z.enum(['TwinCards', 'Postcard', 'DigitalOnly']),
  venue_name: z.string(), event_name: z.string().nullable(),
  photos: z.array(z.object({ id: SampleFile, kind: z.enum(['pose', 'sheet']), pose: z.number().int().nullable() })).min(1),
})).max(12);
export type Samples = z.infer<typeof Samples>;

export const samplePath = (photoDir: string, file = 'samples.json') => join(photoDir, 'samples', file);

export async function readSamples(photoDir: string): Promise<Samples> {
  let text: string;
  try { text = await readFile(samplePath(photoDir), 'utf8'); } catch { return []; }
  return Samples.parse(JSON.parse(text));
}
