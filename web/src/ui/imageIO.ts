// Reading image files into RGBA pixels (browser only).

export interface DecodedImage { rgba: Uint8ClampedArray; w: number; h: number; url: string }

/** Decode an image file. Anything larger than `maxSide` on its long edge is scaled down first. */
export async function decodeImage(file: File, maxSide = 2048): Promise<DecodedImage> {
  const bmp = await createImageBitmap(file);
  const k = Math.min(1, maxSide / Math.max(bmp.width, bmp.height));
  const w = Math.max(1, Math.round(bmp.width * k)), h = Math.max(1, Math.round(bmp.height * k));
  const c = document.createElement('canvas');
  c.width = w; c.height = h;
  const g = c.getContext('2d', { willReadFrequently: true })!;
  g.drawImage(bmp, 0, 0, w, h);
  bmp.close();
  const data = g.getImageData(0, 0, w, h);
  return { rgba: data.data, w, h, url: URL.createObjectURL(file) };
}
