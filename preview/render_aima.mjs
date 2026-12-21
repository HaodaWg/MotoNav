// Aima Q5 Pro vector art renderer (preview GIF + PNG frames).
// Geometry: traced from the reference photo (traced_parts.json, PHOTO coords 2200x1750) + manual parts
// (manual_parts.mjs). Overlay check: trace_photo.mjs -> overlay.png.
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { encodeGIF, encodePNG } from './gifenc.mjs';
import { RIDER_FRAMES, RIDER_COLORS } from './rider_person.mjs';
import { MANUAL, drawManualOverlay } from './manual_parts.mjs';

const SIZE = 466;
const OUT = path.dirname(fileURLToPath(import.meta.url));
const TRACED = JSON.parse(fs.readFileSync(path.join(OUT, 'traced_parts.json'), 'utf8'));
const PARTS = {};
for (const p of TRACED) PARTS[p.name] = p.poly;
// photo bounding box of the whole scooter (for fitting into the screen)
const BB = { x0: 73, y0: 18, x1: 2055, y1: 1583 };

// ---------------- colors ----------------
const COL = {
  cream: 0xF1E6D0, creamHi: 0xFFF9EC, creamSh: 0xD6C6AB, creamDk: 0xA8957C,
  burg: 0x8E2F45, burgHi: 0xB44C66, burgSh: 0x641F30, burgDk: 0x3F1320,
  tan: 0xC7A37A, tanHi: 0xE1C39E, tanSh: 0x8E6E4C, tanDk: 0x6E5034,
  chrome: 0xD5DDE6, chromeHi: 0xFFFFFF, chromeSh: 0x8894A2, chromeDk: 0x566170,
  silver: 0xB9C3CD, tire: 0x15171B, tireHi: 0x2E343D, tread: 0x3A414B,
  dark: 0x1B1F26, darkHi: 0x333A44,
  lens: 0xFFF6DC, lensHi: 0xFFFFFF, ledCyan: 0x7FE0FF,
  smoke: 0xC9D2DA, smokeHi: 0xF2F7FB,
  accent: 0xFF3B4F, amber: 0xF5A623,
  grip: 0x8A7058, capSilver: 0xE9E6DE,
  grey: 0x7BEF,
};

function clamp(v, a, b) { return v < a ? a : v > b ? b : v; }
function frac(x) { return x - Math.floor(x); }

// ---------------- RGB565 framebuffer + primitives ----------------
function rgb565(c, gain = 1) {
  const r = ((c >> 16) & 255) * gain, g = ((c >> 8) & 255) * gain, b = (c & 255) * gain;
  return (((r | 0) >> 3) << 11) | (((g | 0) >> 2) << 5) | ((b | 0) >> 3);
}
class Ctx {
  constructor() {
    this.buf = new Uint16Array(SIZE * SIZE);
    this.ox = 0; this.oy = 0; this.s = 1; this.gain = 1; this.mode = 0;
    this.rider = null; // optional traced part set (photo coords)
  }
  clear() { this.buf.fill(0); }
}
function blendPixel(buf, x, y, c565, a) {
  if (x < 0 || y < 0 || x >= SIZE || y >= SIZE || a <= 0) return;
  const i = y * SIZE + x;
  if (a >= 1) { buf[i] = c565; return; }
  const old = buf[i];
  const or = (old >> 11) & 31, og = (old >> 5) & 63, ob = old & 31;
  const nr = (c565 >> 11) & 31, ng = (c565 >> 5) & 63, nb = c565 & 31;
  const r = (or + (nr - or) * a + 0.5) | 0, g = (og + (ng - og) * a + 0.5) | 0, b = (ob + (nb - ob) * a + 0.5) | 0;
  buf[i] = (r << 11) | (g << 5) | b;
}
function lightPixel(buf, x, y, c565, a) {
  if (x < 0 || y < 0 || x >= SIZE || y >= SIZE || a <= 0) return;
  const i = y * SIZE + x;
  const old = buf[i];
  const sr = ((c565 >> 11) & 31) * a + 0.5 | 0, sg = ((c565 >> 5) & 63) * a + 0.5 | 0, sb = (c565 & 31) * a + 0.5 | 0;
  const or = (old >> 11) & 31, og = (old >> 5) & 63, ob = old & 31;
  buf[i] = ((sr > or ? sr : or) << 11) | ((sg > og ? sg : og) << 5) | (sb > ob ? sb : ob);
}
function put(ctx, x, y, c565, a) {
  if (ctx.mode === 1) lightPixel(ctx.buf, x, y, c565, a);
  else blendPixel(ctx.buf, x, y, c565, a);
}
function stroke(ctx, x0, y0, x1, y1, w, color, alpha = 1, gain = 1) {
  const c565 = rgb565(color, gain * ctx.gain);
  const r = w * 0.5;
  const minx = Math.max(0, Math.floor(Math.min(x0, x1) - r - 1)), maxx = Math.min(SIZE - 1, Math.ceil(Math.max(x0, x1) + r + 1));
  const miny = Math.max(0, Math.floor(Math.min(y0, y1) - r - 1)), maxy = Math.min(SIZE - 1, Math.ceil(Math.max(y0, y1) + r + 1));
  const vx = x1 - x0, vy = y1 - y0, den = vx * vx + vy * vy;
  for (let y = miny; y <= maxy; y++) for (let x = minx; x <= maxx; x++) {
    let t = den > 0 ? ((x - x0) * vx + (y - y0) * vy) / den : 0;
    t = t < 0 ? 0 : t > 1 ? 1 : t;
    const dx = x - x0 - t * vx, dy = y - y0 - t * vy;
    const cov = r + 0.5 - Math.sqrt(dx * dx + dy * dy);
    if (cov > 0) put(ctx, x, y, c565, (cov > 1 ? 1 : cov) * alpha);
  }
}
function fillCircle(ctx, cx, cy, r, color, alpha = 1, gain = 1) {
  const c565 = rgb565(color, gain * ctx.gain);
  const x0 = Math.max(0, Math.floor(cx - r - 1)), x1 = Math.min(SIZE - 1, Math.ceil(cx + r + 1));
  const y0 = Math.max(0, Math.floor(cy - r - 1)), y1 = Math.min(SIZE - 1, Math.ceil(cy + r + 1));
  for (let y = y0; y <= y1; y++) for (let x = x0; x <= x1; x++) {
    const dx = x - cx, dy = y - cy;
    const cov = r + 0.5 - Math.sqrt(dx * dx + dy * dy);
    if (cov > 0) put(ctx, x, y, c565, (cov > 1 ? 1 : cov) * alpha);
  }
}
function ring(ctx, cx, cy, r, w, color, alpha = 1, gain = 1) {
  const c565 = rgb565(color, gain * ctx.gain);
  const ro = r + w * 0.5, ri = r - w * 0.5;
  const x0 = Math.max(0, Math.floor(cx - ro - 1)), x1 = Math.min(SIZE - 1, Math.ceil(cx + ro + 1));
  const y0 = Math.max(0, Math.floor(cy - ro - 1)), y1 = Math.min(SIZE - 1, Math.ceil(cy + ro + 1));
  for (let y = y0; y <= y1; y++) for (let x = x0; x <= x1; x++) {
    const dx = x - cx, dy = y - cy;
    const d = Math.sqrt(dx * dx + dy * dy);
    const cov = Math.min(ro + 0.5 - d, d - ri + 0.5);
    if (cov > 0) put(ctx, x, y, c565, (cov > 1 ? 1 : cov) * alpha);
  }
}
function ringArc(ctx, cx, cy, r, w, a0deg, a1deg, color, alpha = 1, gain = 1) {
  const steps = Math.max(1, Math.ceil(Math.abs(a1deg - a0deg) / 4));
  const rad = Math.PI / 180;
  for (let i = 0; i < steps; i++) {
    const a = (a0deg + (a1deg - a0deg) * i / steps) * rad;
    const b = (a0deg + (a1deg - a0deg) * (i + 1) / steps) * rad;
    stroke(ctx, cx + Math.cos(a) * r, cy + Math.sin(a) * r, cx + Math.cos(b) * r, cy + Math.sin(b) * r, w, color, alpha, gain);
  }
}
function fillEllipse(ctx, cx, cy, rx, ry, rotRad, color, alpha = 1, gain = 1) {
  const c565 = rgb565(color, gain * ctx.gain);
  const cs = Math.cos(rotRad), sn = Math.sin(rotRad);
  const R = Math.max(rx, ry) + 1;
  const x0 = Math.max(0, Math.floor(cx - R)), x1 = Math.min(SIZE - 1, Math.ceil(cx + R));
  const y0 = Math.max(0, Math.floor(cy - R)), y1 = Math.min(SIZE - 1, Math.ceil(cy + R));
  const minr = Math.min(rx, ry);
  for (let y = y0; y <= y1; y++) for (let x = x0; x <= x1; x++) {
    const dx = x - cx, dy = y - cy;
    const u = (dx * cs + dy * sn) / rx, v = (-dx * sn + dy * cs) / ry;
    const f = Math.sqrt(u * u + v * v);
    const cov = (1 - f) * minr + 0.5;
    if (cov > 0) put(ctx, x, y, c565, (cov > 1 ? 1 : cov) * alpha);
  }
}
function softCircle(ctx, cx, cy, r, color, alpha = 1, power = 1.7, gain = 1) {
  if (r <= 0.2 || alpha <= 0) return;
  const c565 = rgb565(color, gain * ctx.gain);
  const x0 = Math.max(0, Math.floor(cx - r)), x1 = Math.min(SIZE - 1, Math.ceil(cx + r));
  const y0 = Math.max(0, Math.floor(cy - r)), y1 = Math.min(SIZE - 1, Math.ceil(cy + r));
  for (let y = y0; y <= y1; y++) for (let x = x0; x <= x1; x++) {
    const dx = x - cx, dy = y - cy;
    const d = Math.sqrt(dx * dx + dy * dy);
    if (d < r) put(ctx, x, y, c565, alpha * Math.pow(1 - d / r, power));
  }
}
function fillRect(ctx, x, y, w, h, color, alpha = 1, gain = 1) {
  const c565 = rgb565(color, gain * ctx.gain);
  const x0 = Math.max(0, Math.round(x)), x1 = Math.min(SIZE - 1, Math.round(x + w) - 1);
  const y0 = Math.max(0, Math.round(y)), y1 = Math.min(SIZE - 1, Math.round(y + h) - 1);
  for (let yy = y0; yy <= y1; yy++) for (let xx = x0; xx <= x1; xx++) put(ctx, xx, yy, c565, alpha);
}
function fillPoly(ctx, pts, color, alpha = 1, gain = 1) {
  const c565 = rgb565(color, gain * ctx.gain);
  let minY = 1e9, maxY = -1e9;
  for (const p of pts) { if (p[1] < minY) minY = p[1]; if (p[1] > maxY) maxY = p[1]; }
  const y0 = Math.max(0, Math.floor(minY)), y1 = Math.min(SIZE - 1, Math.ceil(maxY));
  const xs = [];
  for (let y = y0; y <= y1; y++) {
    xs.length = 0;
    const n = pts.length;
    for (let i = 0; i < n; i++) {
      const a = pts[i], b = pts[(i + 1) % n];
      const ay = a[1], by = b[1];
      if ((ay <= y && by > y) || (by <= y && ay > y)) xs.push(a[0] + (y - ay) * (b[0] - a[0]) / (by - ay));
    }
    xs.sort((p, q) => p - q);
    for (let i = 0; i + 1 < xs.length; i += 2) {
      const xa = Math.max(0, Math.ceil(xs[i])), xb = Math.min(SIZE - 1, Math.floor(xs[i + 1]));
      for (let x = xa; x <= xb; x++) put(ctx, x, y, c565, alpha);
    }
  }
}
function strokePoly(ctx, pts, w, color, alpha = 1, closed = false, gain = 1) {
  for (let i = 0; i + 1 < pts.length; i++) stroke(ctx, pts[i][0], pts[i][1], pts[i + 1][0], pts[i + 1][1], w, color, alpha, gain);
  if (closed && pts.length > 2) stroke(ctx, pts[pts.length - 1][0], pts[pts.length - 1][1], pts[0][0], pts[0][1], w, color, alpha, gain);
}
function qbez(p0, p1, p2, n = 10) {
  const out = [];
  for (let i = 0; i <= n; i++) {
    const t = i / n, u = 1 - t;
    out.push([u * u * p0[0] + 2 * u * t * p1[0] + t * t * p2[0], u * u * p0[1] + 2 * u * t * p1[1] + t * t * p2[1]]);
  }
  return out;
}

// ---------------- 5x7 font ----------------
const FONT = {
  A: [0x7E, 0x11, 0x11, 0x11, 0x7E], B: [0x7F, 0x49, 0x49, 0x49, 0x36], C: [0x3E, 0x41, 0x41, 0x41, 0x22],
  D: [0x7F, 0x41, 0x41, 0x22, 0x1C], E: [0x7F, 0x49, 0x49, 0x49, 0x41], F: [0x7F, 0x09, 0x09, 0x09, 0x01],
  G: [0x3E, 0x41, 0x49, 0x49, 0x7A], H: [0x7F, 0x08, 0x08, 0x08, 0x7F], I: [0x41, 0x41, 0x7F, 0x41, 0x41],
  J: [0x20, 0x40, 0x41, 0x3F, 0x01], K: [0x7F, 0x08, 0x14, 0x22, 0x41], L: [0x7F, 0x40, 0x40, 0x40, 0x40],
  M: [0x7F, 0x02, 0x0C, 0x02, 0x7F], N: [0x7F, 0x04, 0x08, 0x10, 0x7F], O: [0x3E, 0x41, 0x41, 0x41, 0x3E],
  P: [0x7F, 0x09, 0x09, 0x09, 0x06], Q: [0x3E, 0x41, 0x51, 0x21, 0x5E], R: [0x7F, 0x09, 0x19, 0x29, 0x46],
  S: [0x46, 0x49, 0x49, 0x49, 0x31], T: [0x01, 0x01, 0x7F, 0x01, 0x01], U: [0x3F, 0x40, 0x40, 0x40, 0x3F],
  V: [0x1F, 0x20, 0x40, 0x20, 0x1F], W: [0x3F, 0x40, 0x38, 0x40, 0x3F], X: [0x63, 0x14, 0x08, 0x14, 0x63],
  Y: [0x07, 0x08, 0x70, 0x08, 0x07], Z: [0x61, 0x51, 0x49, 0x45, 0x43],
  '0': [0x3E, 0x51, 0x49, 0x45, 0x3E], '1': [0x00, 0x42, 0x7F, 0x40, 0x00], '2': [0x42, 0x61, 0x51, 0x49, 0x46],
  '3': [0x21, 0x41, 0x45, 0x4B, 0x31], '4': [0x18, 0x14, 0x12, 0x7F, 0x10], '5': [0x27, 0x45, 0x45, 0x45, 0x39],
  '6': [0x3C, 0x4A, 0x49, 0x49, 0x30], '7': [0x01, 0x71, 0x09, 0x05, 0x03], '8': [0x36, 0x49, 0x49, 0x49, 0x36],
  '9': [0x06, 0x49, 0x49, 0x29, 0x1E], '-': [0x08, 0x08, 0x08, 0x08, 0x08], '.': [0x00, 0x60, 0x60, 0x00, 0x00],
  a: [0x20, 0x54, 0x54, 0x54, 0x78], d: [0x38, 0x44, 0x44, 0x48, 0x7C], e: [0x38, 0x54, 0x54, 0x54, 0x18],
  i: [0x00, 0x44, 0x7D, 0x40, 0x00], k: [0x7C, 0x10, 0x28, 0x44, 0x00], l: [0x00, 0x41, 0x7F, 0x40, 0x00],
  n: [0x7C, 0x08, 0x04, 0x04, 0x78], o: [0x38, 0x44, 0x44, 0x44, 0x38], r: [0x7C, 0x08, 0x04, 0x04, 0x08],
  t: [0x04, 0x3F, 0x44, 0x40, 0x20], v: [0x1C, 0x20, 0x40, 0x20, 0x1C], y: [0x0C, 0x50, 0x50, 0x50, 0x3C],
  x: [0x44, 0x28, 0x10, 0x28, 0x44], w: [0x3C, 0x40, 0x20, 0x40, 0x3C], s: [0x48, 0x54, 0x54, 0x54, 0x20],
  f: [0x04, 0x3E, 0x45, 0x01, 0x02], z: [0x44, 0x64, 0x54, 0x4C, 0x44],
};
function textWidth(str, scale, spacing) { return str.length * (5 * scale + spacing) - spacing; }
function drawText(ctx, str, x, y, scale, color, alpha = 1, spacing = 1, gain = 1) {
  let cx = x;
  for (const ch of str) {
    const g = FONT[ch];
    if (g) for (let col = 0; col < 5; col++) {
      const bits = g[col];
      for (let row = 0; row < 7; row++) if (bits & (1 << row)) fillRect(ctx, cx + col * scale, y + row * scale, scale, scale, color, alpha, gain);
    }
    cx += 5 * scale + spacing;
  }
}
function drawTextCentered(ctx, str, y, scale, color, alpha = 1, spacing = 1, gain = 1) {
  drawText(ctx, str, Math.round((SIZE - textWidth(str, scale, spacing)) / 2), y, scale, color, alpha, spacing, gain);
}
function drawTextCenteredAt(ctx, str, cx, y, scale, color, alpha = 1, spacing = 1, gain = 1) {
  drawText(ctx, str, Math.round(cx - textWidth(str, scale, spacing) / 2), y, scale, color, alpha, spacing, gain);
}

// ---------------- Aima emblem (double-A monogram in ring), screen coords ----------------
function drawAimaEmblem(ctx, cx, cy, r, opts = {}) {
  const metal = opts.metal !== undefined ? opts.metal : COL.chromeHi;
  const a = opts.alpha !== undefined ? opts.alpha : 1;
  ring(ctx, cx, cy, r * 0.92, r * 0.16, metal, a, 1);
  ring(ctx, cx, cy, r * 0.78, r * 0.05, COL.chromeSh, a * 0.7, 1);
  const sw = r * 0.15;
  const c = opts.monogram !== undefined ? opts.monogram : metal;
  const bx = cx, by = cy;
  stroke(ctx, bx - r * 0.30, by - r * 0.42, bx - r * 0.62, by + r * 0.42, sw, c, a, 1);
  stroke(ctx, bx - r * 0.30, by - r * 0.42, bx + r * 0.06, by + r * 0.42, sw, c, a, 1);
  stroke(ctx, bx - r * 0.47, by + r * 0.10, bx - r * 0.12, by + r * 0.10, sw * 0.85, c, a, 1);
  stroke(ctx, bx + r * 0.30, by - r * 0.42, bx - r * 0.02, by + r * 0.42, sw, c, a, 1);
  stroke(ctx, bx + r * 0.30, by - r * 0.42, bx + r * 0.64, by + r * 0.42, sw, c, a, 1);
  stroke(ctx, bx + r * 0.04, by + r * 0.10, bx + r * 0.46, by + r * 0.10, sw * 0.85, c, a, 1);
}

// ---------------- smoke ----------------
function smokePuffs(ctx, ex, ey, tMs, unit, strength = 1) {
  const N = 6, T = 1500;
  for (let i = 0; i < N; i++) {
    const p = frac(tMs / T + i / N);
    const rise = Math.pow(p, 1.15);
    const wob = Math.sin(tMs * 0.004 + i * 2.1) * (2 + 3 * p);
    const x = ex + (5 + 44 * p) * unit + wob * unit;
    const y = ey - (2 + 30 * rise) * unit;
    const r = (4.5 + 16 * Math.pow(p, 1.05)) * unit;
    const a = 0.45 * strength * Math.sin(Math.PI * clamp(p * 1.02, 0, 1)) * (p < 0.1 ? p / 0.1 : 1);
    const col = p < 0.35 ? COL.smokeHi : COL.smoke;
    softCircle(ctx, x, y, r, col, a, 1.7);
    softCircle(ctx, x - r * 0.18, y - r * 0.18, r * 0.55, COL.smokeHi, a * 0.5, 1.9);
  }
}

// ---------------- scooter drawing (photo coordinate system 2200x1750) ----------------
function wheelPhoto(ctx, cx, cy, R, ang, opts = {}) {
  const rimF = opts.rimFrac || 0.645, spokes = opts.spokes || 8;
  fillCircle(ctx, cx, cy, R, COL.tire);
  ring(ctx, cx, cy, R - 0.012 * R * 3, 0.02 * R * 3, COL.tireHi, 0.8);
  const treadN = opts.tread || 18;
  for (let i = 0; i < treadN; i++) {
    const a = ang + i * Math.PI * 2 / treadN;
    stroke(ctx, cx + Math.cos(a) * (R - 0.01 * R), cy + Math.sin(a) * (R - 0.01 * R),
      cx + Math.cos(a) * (R - 0.055 * R * 2), cy + Math.sin(a) * (R - 0.055 * R * 2), R * 0.028, COL.tread, 0.9);
  }
  const rimR = R * rimF;
  fillCircle(ctx, cx, cy, rimR, 0x8C97A3);
  ring(ctx, cx, cy, rimR * 0.96, rimR * 0.10, COL.chrome, 1);
  ring(ctx, cx, cy, rimR * 0.76, rimR * 0.06, COL.chromeSh, 0.85);
  fillCircle(ctx, cx, cy, rimR * 0.70, 0x30363F);
  // brake disc ring
  ring(ctx, cx, cy, rimR * 0.52, rimR * 0.10, 0x9BA6B2, 0.9);
  for (let i = 0; i < 10; i++) {
    const a = ang * 0.15 + i * Math.PI * 2 / 10;
    fillCircle(ctx, cx + Math.cos(a) * rimR * 0.52, cy + Math.sin(a) * rimR * 0.52, Math.max(0.6, rimR * 0.022), 0x40474F, 0.85);
  }
  // spokes
  for (let i = 0; i < spokes; i++) {
    const a = ang + i * Math.PI * 2 / spokes;
    const r0 = rimR * 0.16, r1 = rimR * 0.72;
    stroke(ctx, cx + Math.cos(a) * r0, cy + Math.sin(a) * r0, cx + Math.cos(a) * r1, cy + Math.sin(a) * r1, rimR * 0.13, 0xE6EBF1, 1);
    stroke(ctx, cx + Math.cos(a) * r0, cy + Math.sin(a) * r0, cx + Math.cos(a) * r1, cy + Math.sin(a) * r1, rimR * 0.035, COL.chromeHi, 0.9);
    const a2 = a + Math.PI / spokes;
    stroke(ctx, cx + Math.cos(a2) * rimR * 0.24, cy + Math.sin(a2) * rimR * 0.24, cx + Math.cos(a2) * rimR * 0.68, cy + Math.sin(a2) * rimR * 0.68, rimR * 0.075, 0x9AA5B2, 0.9);
  }
  const ad = ang + 0.7;
  fillCircle(ctx, cx + Math.cos(ad) * rimR * 0.85, cy + Math.sin(ad) * rimR * 0.85, Math.max(1, rimR * 0.08), COL.accent, 0.95);
  fillCircle(ctx, cx, cy, rimR * 0.16, COL.chrome);
  ring(ctx, cx, cy, rimR * 0.16, rimR * 0.05, COL.chromeSh, 0.9);
  fillCircle(ctx, cx, cy, rimR * 0.055, 0x3A424C, 1);
}

function drawScooter(ctx, tMs, wheelRevsPerSec = 1.0, smokeStrength = 1, smokeOn = true) {
  const S = ctx.s, ox = ctx.ox, oy = ctx.oy;
  const X = (px) => ox + px * S, Y = (py) => oy + py * S, Wd = (w) => w * S;
  const sft = (poly) => poly.map(p => [X(p[0]), Y(p[1])]);
  const lineP = (a, b, wPhoto, color, alpha = 1, gain = 1) => stroke(ctx, X(a[0]), Y(a[1]), X(b[0]), Y(b[1]), Math.max(0.8, Wd(wPhoto)), color, alpha, gain);
  const polylineP = (pts, wPhoto, color, alpha = 1) => { for (let i = 0; i + 1 < pts.length; i++) lineP(pts[i], pts[i + 1], wPhoto, color, alpha); };
  const part = (name, fill, edge, edgeA = 0.6) => {
    const sp = sft(PARTS[name]);
    fillPoly(ctx, sp, fill, 1);
    if (edge) strokePoly(ctx, sp, 1.2, edge, edgeA, true);
    // same-colour AA fringe to soften fill edge
    strokePoly(ctx, sp, 1.5, fill, 0.75, true);
    if (edge) strokePoly(ctx, sp, 1.0, edge, edgeA, true);
  };
  const OUT = 1.1; // screen-px outline width
  const angF = -(tMs / 1000) * wheelRevsPerSec * Math.PI * 2;
  const angR = angF * 1.08;

  // 1) rear wheel (behind body)
  wheelPhoto(ctx, X(MANUAL.rearWheel.c[0]), Y(MANUAL.rearWheel.c[1]), Wd(MANUAL.rearWheel.R), angR, { rimFrac: 0.62, spokes: 6, tread: 16 });
  // 2) rear inner fender + taillight bracket + amber lamp
  fillPoly(ctx, sft(MANUAL.rearInnerFender), COL.dark, 1);
  strokePoly(ctx, sft(MANUAL.rearInnerFender), OUT, 0x0D1014, 0.8, true);
  fillPoly(ctx, sft(MANUAL.tailBracket), COL.dark, 1);
  strokePoly(ctx, sft(MANUAL.tailBracket), OUT, 0x0D1014, 0.8, true);
  fillCircle(ctx, X(MANUAL.amber.c[0]), Y(MANUAL.amber.c[1]), Wd(MANUAL.amber.r), COL.amber, 1);
  fillCircle(ctx, X(MANUAL.amber.c[0] - 5), Y(MANUAL.amber.c[1] - 5), Wd(MANUAL.amber.r) * 0.35, COL.creamHi, 0.8);
  // 3) front wheel + fork
  wheelPhoto(ctx, X(MANUAL.frontWheel.c[0]), Y(MANUAL.frontWheel.c[1]), Wd(MANUAL.frontWheel.R), angF, { rimFrac: 0.645, spokes: 8, tread: 20 });
  {
    const a = MANUAL.frontFork[0], b = MANUAL.frontFork[1];
    // fork tube (chrome) with highlight
    stroke(ctx, X(a[0]), Y(a[1]), X(b[0]), Y(b[1]), Wd(22), COL.chromeSh, 1);
    stroke(ctx, X(a[0]), Y(a[1]), X(b[0]), Y(b[1]), Wd(14), COL.chrome, 1);
    stroke(ctx, X(a[0]) - Wd(3), Y(a[1]) - Wd(2), X(b[0]) - Wd(3), Y(b[1]) - Wd(2), Wd(4), COL.chromeHi, 0.8);
  }

  // 4) windscreen + mirrors + handlebar (behind body cowl)
  fillPoly(ctx, sft(MANUAL.windscreen), 0xA9C8DC, 0.22);
  strokePoly(ctx, sft(MANUAL.windscreen), OUT, 0xC8E0F0, 0.6, true);
  polylineP([[800, 380], [855, 260], [920, 185]], 6, COL.chromeHi, 0.4);
  fillPoly(ctx, sft(MANUAL.windscreenRed), COL.burg, 1);
  strokePoly(ctx, sft(MANUAL.windscreenRed), OUT * (2 / Math.max(1, Wd(1))), COL.burgDk, 0.0, true); // no-op width guard
  for (const m of MANUAL.mirrors) {
    // stalk
    lineP(m.stalk[0], m.stalk[1], 12, COL.chromeSh);
    lineP(m.stalk[0], m.stalk[1], 6, COL.chrome);
    lineP([m.stalk[0][0] - 2, m.stalk[0][1]], [m.stalk[1][0] - 2, m.stalk[1][1]], 2.5, COL.chromeHi, 0.75);
    // head
    fillEllipse(ctx, X(m.c[0]), Y(m.c[1]), Wd(m.rx), Wd(m.ry), m.rot, COL.chromeSh, 1);
    fillEllipse(ctx, X(m.c[0]), Y(m.c[1]), Wd(m.rx - 4), Wd(m.ry - 4), m.rot, COL.chrome, 1);
    fillEllipse(ctx, X(m.c[0] - m.rx * 0.22), Y(m.c[1] - m.ry * 0.25), Wd(m.rx * 0.5), Wd(m.ry * 0.52), m.rot, COL.chromeHi, 0.65);
  }
  // handlebar bar + grip + brake lever
  lineP(MANUAL.handlebar.bar[0], MANUAL.handlebar.bar[1], 28, COL.chromeSh);
  lineP(MANUAL.handlebar.bar[0], MANUAL.handlebar.bar[1], 20, COL.chrome);
  lineP([MANUAL.handlebar.bar[0][0], MANUAL.handlebar.bar[0][1] - 6], [MANUAL.handlebar.bar[1][0], MANUAL.handlebar.bar[1][1] - 6], 5, COL.chromeHi, 0.8);
  lineP(MANUAL.handlebar.grip[0], MANUAL.handlebar.grip[1], 36, COL.grip);
  lineP([MANUAL.handlebar.grip[0][0], MANUAL.handlebar.grip[0][1] - 8], [MANUAL.handlebar.grip[1][0], MANUAL.handlebar.grip[1][1] - 8], 8, 0xB09376, 0.8);
  fillCircle(ctx, X(MANUAL.handlebar.grip[1][0] + 4), Y(MANUAL.handlebar.grip[1][1] + 2), Wd(17), COL.chrome, 1);
  fillCircle(ctx, X(MANUAL.handlebar.grip[1][0] + 4), Y(MANUAL.handlebar.grip[1][1] + 2), Wd(12), 0xE8DCC8, 1);
  polylineP(MANUAL.handlebar.lever, 10, COL.chromeSh, 0.95);

  // 5) cream body
  part('cream', COL.cream, COL.creamDk, 0.55);
  polylineP([[600, 470], [520, 640], [470, 800]], 18, COL.creamHi, 0.75);
  polylineP([[800, 640], [815, 760], [770, 900], [700, 1080], [640, 1240]], 12, COL.creamSh, 0.4);
  polylineP([[632, 1330], [840, 1340]], 10, COL.tanSh, 0.35);
  // 6) fender
  part('fender', COL.burg, COL.burgDk, 0.8);
  polylineP([[190, 1050], [300, 988], [420, 952]], 16, COL.burgHi, 0.85);
  polylineP([[480, 1180], [560, 1260], [590, 1300]], 12, COL.burgSh, 0.7);
  // 7) leg shield stripe
  part('stripe', COL.burg, COL.burgDk, 0.7);
  polylineP([[588, 660], [540, 760], [470, 880]], 10, COL.burgHi, 0.8);
  // 8) side panel
  part('panel', COL.burg, COL.burgDk, 0.85);
  polylineP([[1095, 880], [1090, 1000], [1110, 1120]], 14, COL.burgHi, 0.7);
  polylineP([[1180, 1120], [1400, 1140], [1600, 1110]], 8, COL.burgSh, 0.7);
  // 9) top box: shell -> lid -> pocket -> silver cap
  part('boxshell', COL.burg, COL.burgDk, 0.85);
  part('boxLid', COL.tanHi, COL.tanSh, 0.45);
  part('pocket', 0x7A2438, COL.burgDk, 0.7);
  part('cap', COL.capSilver, 0xA8A39A, 0.7);
  polylineP([[1880, 732], [2040, 700]], 16, COL.chrome, 0.95);
  polylineP([[1900, 520], [1960, 640]], 10, COL.burgHi, 0.5);
  // 10) seats
  part('seatRear', COL.tanHi, COL.tanSh, 0.75);
  polylineP([[1500, 690], [1650, 685]], 14, COL.creamHi, 0.55);
  part('seatMain', COL.tan, COL.tanSh, 0.8);
  polylineP([[1030, 690], [1120, 650], [1250, 640]], 22, COL.tanHi, 0.8);
  polylineP([[1180, 655], [1340, 845]], 5, COL.tanSh, 0.35);
  polylineP([[1280, 650], [1420, 820]], 5, COL.tanSh, 0.35);
  polylineP([[1380, 660], [1470, 780]], 5, COL.tanSh, 0.35);
  polylineP([[1150, 840], [1420, 845]], 8, COL.tanSh, 0.45);
  // 11) motor cover + insert
  {
    const mc = sft(MANUAL.motorCover);
    fillPoly(ctx, mc, COL.silver, 1);
    strokePoly(ctx, mc, OUT, 0x7C8894, 0.85, true);
    polylineP([[1300, 1225], [1360, 1195], [1430, 1200]], 14, COL.chromeHi, 0.6);
    const mi = sft(MANUAL.motorInsert);
    fillPoly(ctx, mi, COL.burg, 1);
    strokePoly(ctx, mi, OUT, COL.burgDk, 0.7, true);
    polylineP([[1360, 1240], [1410, 1242]], 10, COL.burgHi, 0.8);
    fillCircle(ctx, X(1310), Y(1290), Wd(6), 0x7C8894, 0.9);
    fillCircle(ctx, X(1440), Y(1302), Wd(6), 0x7C8894, 0.9);
  }
  // 12) panel emblem + script
  {
    const ecx = X(MANUAL.emblem.c[0]), ecy = Y(MANUAL.emblem.c[1]), er = Wd(MANUAL.emblem.r);
    fillCircle(ctx, ecx, ecy, er, 0x52182A, 1);
    ring(ctx, ecx, ecy, er * 0.90, Math.max(1.2, Wd(9)), COL.chrome, 0.98);
    const sw = Math.max(1.0, Wd(7.5)), c = COL.chromeHi;
    stroke(ctx, ecx - er * 0.30, ecy - er * 0.44, ecx - er * 0.64, ecy + er * 0.44, sw, c, 0.95);
    stroke(ctx, ecx - er * 0.30, ecy - er * 0.44, ecx + er * 0.06, ecy + er * 0.44, sw, c, 0.95);
    stroke(ctx, ecx - er * 0.48, ecy + er * 0.10, ecx - er * 0.12, ecy + er * 0.10, sw * 0.8, c, 0.95);
    stroke(ctx, ecx + er * 0.30, ecy - er * 0.44, ecx - er * 0.02, ecy + er * 0.44, sw, c, 0.95);
    stroke(ctx, ecx + er * 0.30, ecy - er * 0.44, ecx + er * 0.66, ecy + er * 0.44, sw, c, 0.95);
    stroke(ctx, ecx + er * 0.02, ecy + er * 0.10, ecx + er * 0.46, ecy + er * 0.10, sw * 0.8, c, 0.95);
    polylineP([[1265, 1095], [1290, 1078], [1315, 1105], [1340, 1082], [1365, 1105], [1390, 1085], [1412, 1098]], 8, 0xF2E7EA, 0.85);
  }
  // 13) headlight
  {
    const hc = MANUAL.headlight;
    const cx = X(hc.c[0]), cy = Y(hc.c[1]);
    fillCircle(ctx, cx, cy, Wd(hc.R), COL.chrome, 1);
    ring(ctx, cx, cy, Wd(hc.R) * 0.93, Math.max(1.2, Wd(12)), COL.chromeSh, 0.8);
    fillCircle(ctx, cx, cy, Wd(hc.R * 0.70), 0x232A33, 1);
    fillCircle(ctx, cx, cy, Wd(hc.lensR), COL.lens, 1);
    ring(ctx, cx, cy, Wd(hc.ledR), Math.max(1.2, Wd(9)), COL.ledCyan, 0.95);
    fillCircle(ctx, X(hc.c[0] - 16), Y(hc.c[1] - 18), Wd(17), COL.lensHi, 0.95);
    softCircle(ctx, cx, cy, Wd(hc.R * 1.6), 0xFFEFC0, 0.2, 2.0);
    polylineP([[hc.c[0] - 52, hc.c[1]], [hc.c[0] + 52, hc.c[1]]], 4, 0xE8D9B8, 0.55);
    polylineP([[hc.c[0], hc.c[1] - 52], [hc.c[0], hc.c[1] + 52]], 4, 0xE8D9B8, 0.55);
  }
  // 14) center stand
  for (const seg of MANUAL.stand) polylineP(seg, 12, 0x111419, 0.95);

  // 15) smoke under tires
  if (smokeOn) {
    const unit = S * 9;
    smokePuffs(ctx, X(MANUAL.rearWheel.c[0] + 10), Y(MANUAL.rearWheel.c[1] + MANUAL.rearWheel.R - 4), tMs, unit, smokeStrength);
    smokePuffs(ctx, X(MANUAL.frontWheel.c[0]), Y(MANUAL.frontWheel.c[1] + MANUAL.frontWheel.R + 4), tMs + 700, unit * 0.96, smokeStrength * 0.9);
  }
}

// ---------------- original pixel person (from MotoNav RIDER sprite) ----------------
function drawPixelPerson(ctx, frame, zph) {
  const S = 5, X0 = 133, Y0 = 60;
  const rows = RIDER_FRAMES[frame];
  for (let y = 0; y < rows.length; y++) {
    const row = rows[y];
    for (let x = 0; x < row.length; x++) {
      const ch = row[x];
      if (ch === '.') continue;
      const col = RIDER_COLORS[ch];
      if (col === undefined) continue;
      const c565 = parseInt(col, 16);
      for (let dy = 0; dy < S; dy++) for (let dx = 0; dx < S; dx++) {
        const px = X0 + x * S + dx, py = Y0 + y * S + dy;
        if (px >= 0 && py >= 0 && px < SIZE && py < SIZE) ctx.buf[py * SIZE + px] = c565;
      }
    }
  }
  if (zph >= 0) {
    for (let k = 0; k <= zph; k++) {
      const zs = 2 + (k > 0 ? 1 : 0);
      drawTextCenteredAt(ctx, 'z', 233 + 4 + k * 13, Y0 + 2 - k * 13, zs, k === zph ? 0x07FF : 0x7BEF, 1, 1);
    }
  }
}

// ---------------- Boot animation ----------------
const BOOT_DURATION = 1900;
function setScooterTransform(ctx, mode) {
  if (mode === 'boot') {
    const s = 0.108;
    ctx.s = s;
    ctx.ox = Math.round((SIZE - (BB.x1 - BB.x0) * s) / 2 - BB.x0 * s);
    ctx.oy = 270 - BB.y1 * s;
  } else {
    const s = 0.078;
    ctx.s = s;
    ctx.ox = 390 - BB.x1 * s;
    ctx.oy = 190 - BB.y1 * s;
  }
}
function renderBootFrame(tMs) {
  const ctx = new Ctx();
  ctx.clear();
  const accent = 0xE8334A;
  const ease = (n) => { n = clamp(n, 0, 1); return n * n * (3 - 2 * n); };
  const intro = ease(tMs / 420), fade = 1 - ease((tMs - 1670) / 230);
  const gain = intro * fade;
  const progress = ease(tMs / 1300);
  ctx.mode = 1;
  ringArc(ctx, 233, 233, 211, 1, -90, 270, 0x32414E, 0.7 * gain, 1);
  ringArc(ctx, 233, 233, 211, 3, -90, -90 + 360 * progress, accent, 0.85 * gain, 1);
  const head = -90 + 360 * progress;
  ringArc(ctx, 233, 233, 203, 2, head - 22, head, 0xF3FAFF, 0.8 * gain, 1);
  const rad = Math.PI / 180;
  for (let a = 0; a < 360; a += 15) {
    const r = a * rad;
    const inner = (a % 45 === 0) ? 191 : 196;
    stroke(ctx, 233 + Math.cos(r) * inner, 233 + Math.sin(r) * inner,
      233 + Math.cos(r) * 199, 233 + Math.sin(r) * 199, 1, 0x667583, 0.65 * gain);
  }
  ctx.mode = 0;
  const topA = ease((tMs - 80) / 420) * fade;
  drawAimaEmblem(ctx, 196, 74, 14, { metal: COL.chrome, alpha: 0.95 * topA });
  drawText(ctx, 'AIMA', 219, 64, 3, COL.chromeHi, 0.92 * topA, 2);

  const bike = ease((tMs - 120) / 500) * fade;
  if (bike > 0.01) {
    setScooterTransform(ctx, 'boot');
    ctx.gain = bike;
    drawScooter(ctx, tMs, 1.05, 1.0, true);
    ctx.gain = 1; ctx.ox = 0; ctx.oy = 0; ctx.s = 1;
  }
  const title = ease((tMs - 320) / 500) * fade;
  const ty = 278 + Math.round((1 - title) * 9);
  drawTextCentered(ctx, 'AIMA', ty, 6, 0xF4F8FC, title, 2);
  stroke(ctx, 188, 324, 278, 324, 2, accent, title);
  drawTextCentered(ctx, 'Q5 PRO · RIDE YOUR WAY', 344, 1, 0x9DB0BF, title, 2);
  return ctx.buf;
}

// ---------------- Home (post-boot waiting) animation ----------------
function renderHomeFrame(tMs, state = 'ready') {
  const ctx = new Ctx();
  ctx.clear();
  ctx.mode = 0;
  const connected = state === 'ready';
  const nodim = connected ? 1 : 0.84;
  let f, zph = -1;
  const t2 = Math.floor((tMs / 400) % 2);
  if (state === 'nolink') {
    f = 6; zph = Math.floor((tMs / 700) % 3);
  } else if (connected && (tMs % 5000) < 1500) {
    f = 4 + Math.floor((tMs / 250) % 2);
  } else if ((tMs % 3600) < 160) {
    f = 2 + t2;
  } else {
    f = t2;
  }
  drawPixelPerson(ctx, f, zph);
  setScooterTransform(ctx, 'home');
  ctx.gain = nodim;
  drawScooter(ctx, tMs, connected ? 1.25 : 0.5, connected ? 1.0 : 0.75, true);
  ctx.gain = 1; ctx.ox = 0; ctx.oy = 0; ctx.s = 1;

  ctx.mode = 1;
  drawTextCentered(ctx, 'MotoNav', 200, 6, connected ? 0x07FF : 0x7BEF, 1, 3);
  drawTextCentered(ctx, connected ? 'ready' : 'no link', 275, 3, connected ? 0x07E0 : 0x7BEF, 1, 2);
  drawTextCentered(ctx, 'MotoNav-3A7F', 332, 2, 0x7BEF, 1, 1);
  drawTextCentered(ctx, 'fw 7.8.11  40MHz', 360, 2, 0x7BEF, 1, 1);
  fillCircle(ctx, 213, 444, 4, 0x4208, 1);
  fillCircle(ctx, 233, 444, 4, 0xFFFF, 1);
  fillCircle(ctx, 253, 444, 4, 0x4208, 1);
  ctx.mode = 0;
  return ctx.buf;
}

// ---------------- export / CLI ----------------
const mode = process.argv[2] || 'frames';
const framesDir = path.join(OUT, 'frames');
fs.mkdirSync(framesDir, { recursive: true });

if (mode === 'frames' || mode === 'all') {
  for (const t of [400, 900, 1500]) fs.writeFileSync(path.join(framesDir, `boot_${t}.png`), encodePNG(renderBootFrame(t), SIZE, SIZE));
  for (const st of ['ready', 'nolink']) for (const t of [400, 800, 1200, 2400]) {
    fs.writeFileSync(path.join(framesDir, `home_${st}_${t}.png`), encodePNG(renderHomeFrame(t, st), SIZE, SIZE));
  }
  console.log('frames written');
}
if (mode === 'gif' || mode === 'all') {
  const FPS = 20, STEP = 1000 / FPS;
  {
    const frames = [];
    for (let t = 0; t < BOOT_DURATION; t += STEP) frames.push(renderBootFrame(t));
    for (let i = 0; i < 5; i++) frames.push(new Uint16Array(SIZE * SIZE));
    const gif = encodeGIF(frames, SIZE, SIZE, Math.round(STEP / 10));
    fs.writeFileSync(path.join(OUT, 'aima_boot_preview.gif'), gif);
    console.log('aima_boot_preview.gif', (gif.length / 1024 / 1024).toFixed(2), 'MB', frames.length, 'frames');
  }
  {
    const frames = [];
    for (let t = 0; t < 1300; t += STEP) frames.push(renderHomeFrame(t, 'nolink'));
    for (let t = 0; t < 3600; t += STEP) frames.push(renderHomeFrame(1300 + t, 'ready'));
    const gif = encodeGIF(frames, SIZE, SIZE, Math.round(STEP / 10));
    fs.writeFileSync(path.join(OUT, 'aima_home_preview.gif'), gif);
    console.log('aima_home_preview.gif', (gif.length / 1024 / 1024).toFixed(2), 'MB', frames.length, 'frames');
  }
  {
    const frames = [];
    for (let t = 0; t < BOOT_DURATION; t += STEP) frames.push(renderBootFrame(t));
    for (let t = 0; t < 500; t += STEP) frames.push(renderHomeFrame(t, 'nolink'));
    for (let t = 0; t < 3000; t += STEP) frames.push(renderHomeFrame(1300 + t, 'ready'));
    const gif = encodeGIF(frames, SIZE, SIZE, Math.round(STEP / 10));
    fs.writeFileSync(path.join(OUT, 'aima_preview.gif'), gif);
    console.log('aima_preview.gif', (gif.length / 1024 / 1024).toFixed(2), 'MB', frames.length, 'frames');
  }
}
