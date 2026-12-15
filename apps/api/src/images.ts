import sharp from 'sharp';

/**
 * Smaller copies of guest photos for the admin portal, made on request and never written to disk,
 * so there is no second copy to forget when a photo reaches its delete date.
 */
export const IMAGE_SIZES = { thumb: { height: 216, quality: 72 }, large: { height: 1400, quality: 84 } };

sharp.cache(false); // it would keep open the files that retention deletes
const MAX_PIXELS = 50_000_000; // a booth sends 2 MP; refuse anything built to exhaust memory

/** `oneCard`: a Twin Cards sheet holds two identical cards, one above the other; show the top one. */
export async function portalImage(path: string, size: keyof typeof IMAGE_SIZES, oneCard = false): Promise<Buffer> {
  const { height, quality } = IMAGE_SIZES[size];
  const img = sharp(path, { limitInputPixels: MAX_PIXELS }).rotate();
  if (oneCard) {
    const m = await sharp(path, { limitInputPixels: MAX_PIXELS }).metadata();
    if (m.height > m.width) img.extract({ left: 0, top: 0, width: m.width, height: Math.floor(m.height / 2) });
  }
  return img.resize({ height, withoutEnlargement: true }).webp({ quality }).toBuffer();
}
