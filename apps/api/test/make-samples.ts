// Makes the three sample shoots for the Photos tab from pictures that exist only on the dev PC:
// the AI-made people (review/stage1/photos) and the soak-test prints, drawn by the booth's own
// print code (apps/booth-android: SOAK=1, SoakSheets.kt).
//   node apps/api/test/make-samples.ts <photo folder>
import { existsSync } from 'node:fs';
import { mkdir, rm, writeFile } from 'node:fs/promises';
import { fileURLToPath } from 'node:url';
import sharp, { type Sharp } from 'sharp';
import { samplePath, Samples } from '../src/samples.ts';

const repo = (p: string) => fileURLToPath(new URL(`../../../${p}`, import.meta.url));
const shoots = [
  { people: 'a', poses: 3, print: '01-a-door-twin-straight up', product: 'TwinCards', booth: 'Sample 1 · Scooch', seq: 6, venue: 'Scooch', event: null, at: '2026-12-15T09:42:00Z' },
  { people: 'b', poses: 4, print: '02-b-door-postcard-pop', product: 'Postcard', booth: 'Sample 2 · The Lark Wine Bar', seq: 7, venue: 'The Lark Wine Bar', event: 'Mia’s 21st', at: '2026-12-15T09:15:00Z' },
  { people: 'd', poses: 4, print: null, product: 'DigitalOnly', booth: 'Sample 3 · Glow Mini Golf', seq: 8, venue: 'Glow Mini Golf', event: null, at: '2026-12-15T08:30:00Z' },
] as const;

/** False when this PC doesn't have the pictures. */
export async function makeSamples(photoDir: string): Promise<boolean> {
  const pose = (g: string, n: number) => repo(`review/stage1/photos/${g}${n}.jpg`);
  const print = (f: string) => repo(`apps/booth-android/app/build/soak/${f}.png`);
  if (!shoots.every((s) => existsSync(pose(s.people, 1)) && (!s.print || existsSync(print(s.print))))) return false;
  await rm(samplePath(photoDir, ''), { recursive: true, force: true });
  await mkdir(samplePath(photoDir, ''), { recursive: true });
  const list: Samples = [];
  for (const [i, s] of shoots.entries()) {
    const photos: Samples[number]['photos'] = [];
    const save = async (img: Sharp, name: string, kind: 'pose' | 'sheet', n: number | null) => {
      const id = `sample-${i + 1}-${name}.jpg`;
      await img.jpeg({ quality: 88 }).toFile(samplePath(photoDir, id));
      photos.push({ id, kind, pose: n });
    };
    if (s.print) await save(s.product === 'TwinCards' ? sharp(print(s.print)).extract({ left: 0, top: 0, width: 1200, height: 900 }) : sharp(print(s.print)), 'print', 'sheet', null);
    for (let n = 1; n <= s.poses; n++) await save(sharp(pose(s.people, n)), `pose${n}`, 'pose', n);
    list.push({ id: `sample-${i + 1}`, booth: { id: `sample-${i + 1}`, name: s.booth, seq: s.seq }, at: s.at, product: s.product, venue_name: s.venue, event_name: s.event, photos });
  }
  await writeFile(samplePath(photoDir), JSON.stringify(Samples.parse(list), null, 1));
  return true;
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  if (!process.argv[2]) { console.error('Name the photo folder.'); process.exit(1); }
  if (!(await makeSamples(process.argv[2]))) { console.error('The sample pictures are not on this PC (see the top of this file).'); process.exit(1); }
  console.log('Made 3 sample shoots.');
}
