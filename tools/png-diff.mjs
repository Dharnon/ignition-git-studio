/**
 * Pure Node.js 22+ zero-dependency PNG encoder, decoder, and visual pixel diff utility.
 * Supports 8-bit non-interlaced RGB (colorType 2) and RGBA (colorType 6) PNGs.
 */
import zlib from 'node:zlib';

const PNG_SIGNATURE = Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]);

const CRC_TABLE = new Uint32Array(256);
for (let i = 0; i < 256; i++) {
  let c = i;
  for (let k = 0; k < 8; k++) {
    c = (c & 1) ? (0xedb88320 ^ (c >>> 1)) : (c >>> 1);
  }
  CRC_TABLE[i] = c >>> 0;
}

export function crc32(buf, start = 0, end = buf.length) {
  let crc = 0xffffffff;
  for (let i = start; i < end; i++) {
    crc = CRC_TABLE[(crc ^ buf[i]) & 0xff] ^ (crc >>> 8);
  }
  return (crc ^ 0xffffffff) >>> 0;
}

function paethPredictor(a, b, c) {
  const p = a + b - c;
  const pa = Math.abs(p - a);
  const pb = Math.abs(p - b);
  const pc = Math.abs(p - c);
  if (pa <= pb && pa <= pc) return a;
  if (pb <= pc) return b;
  return c;
}

function makeChunk(type, data) {
  const typeBuf = Buffer.from(type, 'ascii');
  const chunk = Buffer.allocUnsafe(4 + 4 + data.length + 4);
  chunk.writeUInt32BE(data.length, 0);
  typeBuf.copy(chunk, 4);
  data.copy(chunk, 8);
  const crc = crc32(chunk, 4, 8 + data.length);
  chunk.writeUInt32BE(crc, 8 + data.length);
  return chunk;
}

function toBuffer(input) {
  if (Buffer.isBuffer(input)) return input;
  if (input instanceof Uint8Array) return Buffer.from(input.buffer, input.byteOffset, input.byteLength);
  throw new TypeError('Expected Buffer or Uint8Array');
}

/**
 * Decode an 8-bit non-interlaced RGB or RGBA PNG into normalized RGBA pixels.
 * @param {Buffer|Uint8Array} input
 * @returns {{ width: number, height: number, data: Buffer }}
 */
export function decodePng(input) {
  const buf = toBuffer(input);
  if (buf.length < 8 || !buf.subarray(0, 8).equals(PNG_SIGNATURE)) {
    throw new Error('Invalid PNG signature');
  }

  let offset = 8;
  let width = 0;
  let height = 0;
  let bitDepth = 0;
  let colorType = 0;
  let ihdrSeen = false;
  let iendSeen = false;
  const idatChunks = [];

  while (offset + 8 <= buf.length) {
    const length = buf.readUInt32BE(offset);
    const type = buf.subarray(offset + 4, offset + 8).toString('ascii');
    const dataStart = offset + 8;
    const dataEnd = dataStart + length;
    const crcEnd = dataEnd + 4;
    if (crcEnd > buf.length) {
      throw new Error(`Truncated PNG chunk: ${type}`);
    }

    const expectedCrc = buf.readUInt32BE(dataEnd);
    const actualCrc = crc32(buf, offset + 4, dataEnd);
    if (actualCrc !== expectedCrc) {
      throw new Error(`CRC mismatch in PNG chunk: ${type}`);
    }

    const chunkData = buf.subarray(dataStart, dataEnd);
    if (type === 'IHDR') {
      if (length !== 13) throw new Error('Invalid IHDR chunk length');
      width = chunkData.readUInt32BE(0);
      height = chunkData.readUInt32BE(4);
      bitDepth = chunkData[8];
      colorType = chunkData[9];
      const compression = chunkData[10];
      const filter = chunkData[11];
      const interlace = chunkData[12];
      if (width === 0 || height === 0) throw new Error('Invalid PNG dimensions');
      if (bitDepth !== 8) throw new Error(`Unsupported PNG bit depth: ${bitDepth}`);
      if (colorType !== 2 && colorType !== 6) {
        throw new Error(`Unsupported PNG color type: ${colorType} (expected 2=RGB or 6=RGBA)`);
      }
      if (compression !== 0) throw new Error(`Unsupported PNG compression method: ${compression}`);
      if (filter !== 0) throw new Error(`Unsupported PNG filter method: ${filter}`);
      if (interlace !== 0) throw new Error('Interlaced PNGs are not supported');
      ihdrSeen = true;
    } else if (type === 'IDAT') {
      if (!ihdrSeen) throw new Error('IDAT chunk encountered before IHDR');
      idatChunks.push(chunkData);
    } else if (type === 'IEND') {
      iendSeen = true;
      break;
    }

    offset = crcEnd;
  }

  if (!ihdrSeen || !iendSeen || idatChunks.length === 0) {
    throw new Error('Incomplete PNG stream');
  }

  const bpp = colorType === 6 ? 4 : 3;
  const stride = width * bpp;
  const inflated = zlib.inflateSync(Buffer.concat(idatChunks));
  const expectedLen = height * (1 + stride);
  if (inflated.length !== expectedLen) {
    throw new Error(`Unexpected inflated PNG data length: got ${inflated.length}, expected ${expectedLen}`);
  }

  const raw = Buffer.allocUnsafe(height * stride);
  let srcOff = 0;

  for (let y = 0; y < height; y++) {
    const filterType = inflated[srcOff++];
    const rowStart = y * stride;
    const prevRowStart = (y - 1) * stride;

    switch (filterType) {
      case 0: // None
        inflated.copy(raw, rowStart, srcOff, srcOff + stride);
        break;
      case 1: // Sub
        for (let i = 0; i < stride; i++) {
          const left = i >= bpp ? raw[rowStart + i - bpp] : 0;
          raw[rowStart + i] = (inflated[srcOff + i] + left) & 0xff;
        }
        break;
      case 2: // Up
        for (let i = 0; i < stride; i++) {
          const up = y > 0 ? raw[prevRowStart + i] : 0;
          raw[rowStart + i] = (inflated[srcOff + i] + up) & 0xff;
        }
        break;
      case 3: // Average
        for (let i = 0; i < stride; i++) {
          const left = i >= bpp ? raw[rowStart + i - bpp] : 0;
          const up = y > 0 ? raw[prevRowStart + i] : 0;
          raw[rowStart + i] = (inflated[srcOff + i] + ((left + up) >> 1)) & 0xff;
        }
        break;
      case 4: // Paeth
        for (let i = 0; i < stride; i++) {
          const left = i >= bpp ? raw[rowStart + i - bpp] : 0;
          const up = y > 0 ? raw[prevRowStart + i] : 0;
          const upLeft = (y > 0 && i >= bpp) ? raw[prevRowStart + i - bpp] : 0;
          raw[rowStart + i] = (inflated[srcOff + i] + paethPredictor(left, up, upLeft)) & 0xff;
        }
        break;
      default:
        throw new Error(`Unsupported PNG scanline filter type: ${filterType}`);
    }

    srcOff += stride;
  }

  let data;
  if (colorType === 6) {
    data = raw;
  } else {
    data = Buffer.allocUnsafe(width * height * 4);
    let p = 0;
    let d = 0;
    for (let i = 0; i < width * height; i++) {
      data[d++] = raw[p++];
      data[d++] = raw[p++];
      data[d++] = raw[p++];
      data[d++] = 255;
    }
  }

  return { width, height, data };
}

/**
 * Encode RGBA pixel buffer into a valid 8-bit non-interlaced RGBA PNG.
 * @param {number} width
 * @param {number} height
 * @param {Buffer|Uint8Array} rgba
 * @returns {Buffer}
 */
export function encodePng(width, height, rgba) {
  if (!Number.isInteger(width) || width <= 0 || !Number.isInteger(height) || height <= 0) {
    throw new Error('PNG width and height must be positive integers');
  }
  const pixels = toBuffer(rgba);
  const stride = width * 4;
  if (pixels.length !== height * stride) {
    throw new Error(`Expected ${height * stride} RGBA bytes, got ${pixels.length}`);
  }

  const ihdr = Buffer.allocUnsafe(13);
  ihdr.writeUInt32BE(width, 0);
  ihdr.writeUInt32BE(height, 4);
  ihdr[8] = 8; // bit depth
  ihdr[9] = 6; // color type RGBA
  ihdr[10] = 0; // compression
  ihdr[11] = 0; // filter
  ihdr[12] = 0; // interlace

  const scanlines = Buffer.allocUnsafe(height * (1 + stride));
  for (let y = 0; y < height; y++) {
    const outOff = y * (1 + stride);
    const inOff = y * stride;
    scanlines[outOff] = 0; // filter type None
    pixels.copy(scanlines, outOff + 1, inOff, inOff + stride);
  }

  const idat = zlib.deflateSync(scanlines);
  return Buffer.concat([
    PNG_SIGNATURE,
    makeChunk('IHDR', ihdr),
    makeChunk('IDAT', idat),
    makeChunk('IEND', Buffer.alloc(0)),
  ]);
}

/**
 * Compute a visual pixel diff PNG comparing two PNG buffers.
 * - Unchanged pixels: dim grayscale (35% luminance, alpha 255)
 * - Changed pixels: magenta #F43F5E (244, 63, 94, 255)
 * - Out-of-bounds pixels (dimension mismatch): cyan #38BDF8 (56, 189, 248, 255)
 *
 * @param {Buffer|Uint8Array} beforeBuf
 * @param {Buffer|Uint8Array} afterBuf
 * @param {{ threshold?: number }} [options]
 * @returns {{ diffPng: Buffer, width: number, height: number, changedPixels: number, totalPixels: number, pixelDiffPercent: number }}
 */
export function diffPngBuffers(beforeBuf, afterBuf, { threshold = 12 } = {}) {
  const before = decodePng(beforeBuf);
  const after = decodePng(afterBuf);
  const width = Math.max(before.width, after.width);
  const height = Math.max(before.height, after.height);
  const totalPixels = width * height;
  const out = Buffer.allocUnsafe(totalPixels * 4);

  let changedPixels = 0;
  for (let y = 0; y < height; y++) {
    const inBeforeY = y < before.height;
    const inAfterY = y < after.height;
    for (let x = 0; x < width; x++) {
      const o = (y * width + x) * 4;
      const inBefore = inBeforeY && x < before.width;
      const inAfter = inAfterY && x < after.width;

      if (!inBefore || !inAfter) {
        // Dimension mismatch area: cyan #38BDF8
        out[o] = 56;
        out[o + 1] = 189;
        out[o + 2] = 248;
        out[o + 3] = 255;
        changedPixels++;
        continue;
      }

      const bIdx = (y * before.width + x) * 4;
      const aIdx = (y * after.width + x) * 4;
      const dr = Math.abs(after.data[aIdx] - before.data[bIdx]);
      const dg = Math.abs(after.data[aIdx + 1] - before.data[bIdx + 1]);
      const db = Math.abs(after.data[aIdx + 2] - before.data[bIdx + 2]);
      const da = Math.abs(after.data[aIdx + 3] - before.data[bIdx + 3]);

      if (Math.max(dr, dg, db, da) > threshold) {
        // Changed pixel: magenta #F43F5E
        out[o] = 244;
        out[o + 1] = 63;
        out[o + 2] = 94;
        out[o + 3] = 255;
        changedPixels++;
      } else {
        // Unchanged pixel: dim grayscale (35% luminance)
        const lum = Math.round(
          (0.299 * after.data[aIdx] + 0.587 * after.data[aIdx + 1] + 0.114 * after.data[aIdx + 2]) * 0.35,
        );
        out[o] = lum;
        out[o + 1] = lum;
        out[o + 2] = lum;
        out[o + 3] = 255;
      }
    }
  }

  const pixelDiffPercent = totalPixels === 0
    ? 0
    : Math.round((changedPixels / totalPixels) * 10000) / 100;

  return {
    diffPng: encodePng(width, height, out),
    width,
    height,
    changedPixels,
    totalPixels,
    pixelDiffPercent,
  };
}
