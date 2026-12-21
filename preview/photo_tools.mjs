// Tools for tracing the reference photo: raw BGR loader, PNG writer, color classification helpers.
import fs from 'node:fs';
import path from 'node:path';
import zlib from 'node:zlib';

const TMP = process.env.MOTONAV_TMP || path.join(import.meta.dirname, '_tmp');
export const PHOTO_RAW = process.env.MOTONAV_PHOTO_RAW || path.join(TMP, 'crop_bike.bgr');
export const PW = 2200, PH = 1750;

export function loadPhoto() {
  const raw = fs.readFileSync(PHOTO_RAW);
  const stride = PW * 3;
  // GDI+ Bitmap loaded from PNG gives top-down rows (BGR order)
  const rgb = new Uint8Array(PW * PH * 3);
  for (let y = 0; y < PH; y++) {
    const srcRow = y * stride;
    const dstRow = y * PW * 3;
    for (let x = 0; x < PW; x++) {
      const s = srcRow + x * 3, d = dstRow + x * 3;
      rgb[d] = raw[s + 2]; rgb[d + 1] = raw[s + 1]; rgb[d + 2] = raw[s];
    }
  }
  return { W: PW, H: PH, rgb };
}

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
// rgb: Uint8Array w*h*3 (or w*h*4 RGBA if hasAlpha)
export function writePNG(file, rgb, w, h, hasAlpha = false) {
  const bpp = hasAlpha ? 4 : 3;
  const raw = Buffer.alloc((w * bpp + 1) * h);
  let o = 0;
  for (let y = 0; y < h; y++) {
    raw[o++] = 0;
    for (let x = 0; x < w; x++) {
      const i = (y * w + x) * bpp;
      raw[o++] = rgb[i]; raw[o++] = rgb[i + 1]; raw[o++] = rgb[i + 2];
      if (hasAlpha) raw[o++] = rgb[i + 3];
    }
  }
  const ihdr = Buffer.alloc(13);
  ihdr.writeUInt32BE(w, 0); ihdr.writeUInt32BE(h, 4);
  ihdr[8] = 8; ihdr[9] = hasAlpha ? 6 : 2; ihdr[10] = 0; ihdr[11] = 0; ihdr[12] = 0;
  fs.writeFileSync(file, Buffer.concat([
    Buffer.from([0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A]),
    pngChunk('IHDR', ihdr),
    pngChunk('IDAT', zlib.deflateSync(raw, { level: 6 })),
    pngChunk('IEND', Buffer.alloc(0)),
  ]));
}

export function classify(r, g, b) {
  const mx = Math.max(r, g, b), mn = Math.min(r, g, b), sat = mx - mn;
  // burgundy / maroon: red dominant, low green
  if (r - g > 26 && r - b > 10 && r > 38 && r < 230 && g < 150 && r > g * 1.32) return 'burg';
  // cream: bright warm
  if (r > 150 && g > 138 && b > 108 && r >= g - 4 && g >= b - 8 && r - b >= 8 && r - b < 90 && sat < 80) return 'cream';
  // tan: mid warm brown
  if (r >= 100 && r <= 220 && r - g >= 10 && r - g <= 75 && g - b >= 12 && g - b <= 80 && g >= 72 && b >= 42 && r > b + 22) return 'tan';
  // dark
  if (mx < 80) return 'dark';
  // gray / chrome
  if (sat < 26 && mx >= 80) return 'gray';
  return 'other';
}

// preview classification map at 1/scale
export function classifyPreview(scale = 4) {
  const { W, H, rgb } = loadPhoto();
  const w = Math.floor(W / scale), h = Math.floor(H / scale);
  const out = new Uint8Array(w * h * 3);
  const PAL = {
    burg: [170, 40, 70], cream: [245, 235, 205], tan: [200, 160, 110],
    dark: [35, 35, 40], gray: [140, 150, 160], other: [10, 15, 25],
  };
  for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) {
    const i = ((y * scale) * W + x * scale) * 3;
    const c = classify(rgb[i], rgb[i + 1], rgb[i + 2]);
    const p = PAL[c];
    const o = (y * w + x) * 3;
    out[o] = p[0]; out[o + 1] = p[1]; out[o + 2] = p[2];
  }
  return { rgb: out, w, h };
}

if (process.argv[1] && process.argv[1].endsWith('photo_tools.mjs')) {
  const { W, H, rgb } = loadPhoto();
  const pts = [
    [760, 900, 'cream_leg'], [900, 1320, 'cream_floor'], [250, 1030, 'burg_fender'], [1200, 1000, 'burg_panel'],
    [1132, 761, 'tan_seat'], [1644, 504, 'box_lid'], [1948, 588, 'box_shell'], [164, 1286, 'tire'],
    [330, 1240, 'rim'], [100, 700, 'water'], [1200, 200, 'snow'], [600, 1650, 'pave'],
  ];
  for (const [x, y, name] of pts) {
    const i = (y * W + x) * 3;
    const r = rgb[i], g = rgb[i + 1], b = rgb[i + 2];
    console.log(name.padEnd(12), `(${x},${y})`, `RGB ${r} ${g} ${b}`.padEnd(20), '->', classify(r, g, b));
  }
  const prev = classifyPreview(4);
  fs.mkdirSync(TMP, { recursive: true });
  writePNG(path.join(TMP, 'class_map.png'), prev.rgb, prev.w, prev.h);
  console.log('class_map written', prev.w, prev.h);
}
