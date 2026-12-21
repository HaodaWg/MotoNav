// Minimal GIF89a encoder (global palette via median cut, LZW).
// Input frames: Uint16Array RGB565 (466x466 etc).
const MAXCOLORS = 256;

function r5(c) { return (c >> 11) & 31; }
function g6(c) { return (c >> 5) & 63; }
function b5(c) { return c & 31; }

export function buildPalette(frames) {
  // histogram over 15-bit quantized colors (5-5-5), weighted by occurrence
  const hist = new Uint32Array(32768);
  const step = frames.length > 40 ? 2 : 1;
  for (let fi = 0; fi < frames.length; fi += step) {
    const f = frames[fi];
    for (let i = 0; i < f.length; i += 2) {
      const c = f[i];
      if (c === 0) continue; // pure black is always palette[0]
      const key = ((r5(c) << 10) | (((g6(c) >> 1) & 31) << 5) | b5(c));
      hist[key] += 1;
    }
  }
  const pts = [];
  for (let k = 0; k < 32768; k++) if (hist[k]) pts.push({ r: (k >> 10) & 31, g: (k >> 5) & 31, b: k & 31, n: hist[k] });
  function makeBox(list) {
    let count = 0, rs = 0, gs = 0, bs = 0;
    let rmin = 31, rmax = 0, gmin = 31, gmax = 0, bmin = 31, bmax = 0;
    for (const p of list) {
      count += p.n; rs += p.r * p.n; gs += p.g * p.n; bs += p.b * p.n;
      if (p.r < rmin) rmin = p.r; if (p.r > rmax) rmax = p.r;
      if (p.g < gmin) gmin = p.g; if (p.g > gmax) gmax = p.g;
      if (p.b < bmin) bmin = p.b; if (p.b > bmax) bmax = p.b;
    }
    const dr = rmax - rmin, dg = gmax - gmin, db = bmax - bmin;
    const range = Math.max(dr, dg, db);
    const chan = (dr >= dg && dr >= db) ? 0 : (dg >= db ? 1 : 2);
    return { list, count, r: rs / count, g: gs / count, b: bs / count, range, chan };
  }
  const boxes = [makeBox(pts)];
  while (boxes.length < MAXCOLORS - 1) {
    let bi = -1, best = 0;
    for (let i = 0; i < boxes.length; i++) {
      const b = boxes[i];
      if (b.range > 0 && b.list.length > 1) {
        const score = b.count * b.range;
        if (score > best) { best = score; bi = i; }
      }
    }
    if (bi < 0) break;
    const b = boxes[bi];
    const ch = b.chan;
    const sorted = b.list.slice().sort((p, q) => ch === 0 ? p.r - q.r : ch === 1 ? p.g - q.g : p.b - q.b);
    const half = b.count / 2;
    let acc = 0, idx = 0;
    for (; idx < sorted.length - 1; idx++) { acc += sorted[idx].n; if (acc >= half) break; }
    if (idx < 1) idx = 1;
    if (idx > sorted.length - 1) idx = sorted.length - 1;
    boxes.splice(bi, 1, makeBox(sorted.slice(0, idx)), makeBox(sorted.slice(idx)));
  }
  const pal = new Uint8Array(256 * 3);
  pal[0] = 0; pal[1] = 0; pal[2] = 0;
  for (let i = 0; i < boxes.length && i < 255; i++) {
    const b = boxes[i];
    pal[(i + 1) * 3] = Math.round(b.r * 255 / 31);
    pal[(i + 1) * 3 + 1] = Math.round(b.g * 255 / 31);
    pal[(i + 1) * 3 + 2] = Math.round(b.b * 255 / 31);
  }
  return { pal, count: Math.min(boxes.length + 1, 256) };
}

export function buildMapper(pal, count) {
  // nearest palette lookup cache per rgb565 value
  const cache = new Int16Array(65536).fill(-1);
  const n = Math.min(count, 256);
  const pr = new Uint8Array(n), pg = new Uint8Array(n), pb = new Uint8Array(n);
  for (let i = 0; i < n; i++) { pr[i] = pal[i * 3]; pg[i] = pal[i * 3 + 1]; pb[i] = pal[i * 3 + 2]; }
  return function map(c) {
    let idx = cache[c];
    if (idx >= 0) return idx;
    if (c === 0) { cache[c] = 0; return 0; }
    const r = Math.round(r5(c) * 255 / 31), g = Math.round(g6(c) * 255 / 63), b = Math.round(b5(c) * 255 / 31);
    let best = 0, bd = 1e9;
    for (let i = 0; i < n; i++) {
      const dr = r - pr[i], dg = g - pg[i], db = b - pb[i];
      const d = dr * dr * 3 + dg * dg * 4 + db * db * 2;
      if (d < bd) { bd = d; best = i; if (d === 0) break; }
    }
    cache[c] = best;
    return best;
  };
}

export function lzwEncode(indices) {
  const minCodeSize = 8;
  const clear = 1 << minCodeSize, eoi = clear + 1;
  let codeSize = minCodeSize + 1;
  let next = eoi + 1;
  const dict = new Map();
  const out = [];
  let bitBuf = 0, bitCnt = 0;
  const pushBits = (code) => {
    bitBuf |= code << bitCnt; bitCnt += codeSize;
    while (bitCnt >= 8) { out.push(bitBuf & 255); bitBuf >>>= 8; bitCnt -= 8; }
  };
  pushBits(clear);
  let prefix = indices[0];
  for (let i = 1; i < indices.length; i++) {
    const k = indices[i];
    const key = (prefix << 8) | k;
    const hit = dict.get(key);
    if (hit !== undefined) { prefix = hit; continue; }
    pushBits(prefix);
    if (next >= 4096) {
      pushBits(clear);
      dict.clear();
      next = eoi + 1;
      codeSize = minCodeSize + 1;
      prefix = k;
      continue;
    }
    if (next > (1 << codeSize) - 1 && codeSize < 12) codeSize++;
    dict.set(key, next++);
    prefix = k;
  }
  pushBits(prefix);
  pushBits(eoi);
  if (bitCnt > 0) out.push(bitBuf & 255);
  const blocks = [minCodeSize];
  for (let i = 0; i < out.length; i += 255) {
    const len = Math.min(255, out.length - i);
    blocks.push(len);
    for (let j = 0; j < len; j++) blocks.push(out[i + j]);
  }
  blocks.push(0);
  return Buffer.from(blocks);
}

export function encodeGIF(frames, w, h, delayCs = 5) {
  const { pal, count } = buildPalette(frames);
  const map = buildMapper(pal, count);
  const chunks = [];
  const hdr = Buffer.alloc(13 + 768);
  hdr.write('GIF89a', 0, 'ascii');
  hdr.writeUInt16LE(w, 6); hdr.writeUInt16LE(h, 8);
  hdr[10] = 0xF7; hdr[11] = 0; hdr[12] = 0;
  hdr.set(pal, 13);
  chunks.push(hdr);
  // NETSCAPE loop
  chunks.push(Buffer.from([0x21, 0xFF, 0x0B, ...Buffer.from('NETSCAPE2.0', 'ascii'), 0x03, 0x01, 0x00, 0x00, 0x00]));
  for (const f of frames) {
    const idx = new Uint8Array(w * h);
    for (let i = 0; i < idx.length; i++) idx[i] = map(f[i]);
    const gce = Buffer.from([0x21, 0xF9, 0x04, 0x00, delayCs & 255, (delayCs >> 8) & 255, 0x00, 0x00]);
    const desc = Buffer.alloc(10);
    desc[0] = 0x2C; desc.writeUInt16LE(0, 1); desc.writeUInt16LE(0, 3);
    desc.writeUInt16LE(w, 5); desc.writeUInt16LE(h, 7); desc[9] = 0;
    chunks.push(gce, desc, lzwEncode(idx));
  }
  chunks.push(Buffer.from([0x3B]));
  return Buffer.concat(chunks);
}

// ---- PNG writer (RGB from RGB565) ----
import zlib from 'node:zlib';
function crc32(buf) {
  let c, crc = 0xFFFFFFFF;
  for (let n = 0; n < buf.length; n++) {
    c = (crc ^ buf[n]) & 0xFF;
    for (let k = 0; k < 8; k++) c = c & 1 ? 0xEDB88320 ^ (c >>> 1) : c >>> 1;
    crc = (crc >>> 8) ^ c;
  }
  return (crc ^ 0xFFFFFFFF) >>> 0;
}
function pngChunk(type, data) {
  const len = Buffer.alloc(4); len.writeUInt32BE(data.length);
  const td = Buffer.concat([Buffer.from(type, 'ascii'), data]);
  const crc = Buffer.alloc(4); crc.writeUInt32BE(crc32(td));
  return Buffer.concat([len, td, crc]);
}
export function encodePNG(frame565, w, h) {
  const raw = Buffer.alloc((w * 3 + 1) * h);
  let o = 0;
  for (let y = 0; y < h; y++) {
    raw[o++] = 0;
    for (let x = 0; x < w; x++) {
      const c = frame565[y * w + x];
      raw[o++] = Math.round(r5(c) * 255 / 31);
      raw[o++] = Math.round(g6(c) * 255 / 63);
      raw[o++] = Math.round(b5(c) * 255 / 31);
    }
  }
  const ihdr = Buffer.alloc(13);
  ihdr.writeUInt32BE(w, 0); ihdr.writeUInt32BE(h, 4);
  ihdr[8] = 8; ihdr[9] = 2; ihdr[10] = 0; ihdr[11] = 0; ihdr[12] = 0;
  return Buffer.concat([
    Buffer.from([0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A]),
    pngChunk('IHDR', ihdr),
    pngChunk('IDAT', zlib.deflateSync(raw, { level: 6 })),
    pngChunk('IEND', Buffer.alloc(0)),
  ]);
}
