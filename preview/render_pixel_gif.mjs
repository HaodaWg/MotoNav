// Pixel-art scooter GIF preview: boot animation + home (waiting) animation
// Sprite: pixel_art_scooter_240.json (240x192, transparent), animated wheels + pixel smoke on top.
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { encodeGIF, encodePNG } from './gifenc.mjs';
import { RIDER_FRAMES, RIDER_COLORS } from './rider_person.mjs';

const SIZE = 466;
const OUT = path.dirname(fileURLToPath(import.meta.url));
const SPR = JSON.parse(fs.readFileSync(path.join(OUT, 'pixel_art_scooter_240.json'), 'utf8'));
const GW = SPR.width, GH = SPR.height;
const PAL = SPR.palette; // [[r,g,b],...] in PAL order of pixelart_v2.py
// palette color lookup by rgb
function pidx(r, g, b) {
  let best = 0, bd = 1e9;
  for (let i = 0; i < PAL.length; i++) {
    const dr = PAL[i][0] - r, dg = PAL[i][1] - g, db = PAL[i][2] - b;
    const d = dr * dr + dg * dg + db * db;
    if (d < bd) { bd = d; best = i; }
  }
  return best;
}
const PI = {
  cream: pidx(241, 230, 208), creamHi: pidx(255, 251, 240), creamSh: pidx(212, 196, 170),
  creamDk: pidx(166, 148, 122), creamCool: pidx(196, 200, 196),
  burg: pidx(142, 47, 69), burgHi: pidx(180, 76, 102), burgSh: pidx(104, 34, 52), pocket: pidx(122, 36, 56),
  tan: pidx(199, 163, 122), tanHi: pidx(225, 195, 158), tanSh: pidx(150, 115, 78), tanGrey: pidx(170, 158, 140),
  chrome: pidx(216, 224, 233), chromeHi: pidx(250, 252, 255), chromeSh: pidx(136, 148, 162), chromeDk: pidx(84, 95, 110),
  tire: pidx(22, 24, 28), tireHi: pidx(52, 56, 64), dark: pidx(36, 40, 48),
  lens: pidx(255, 246, 220), cyan: pidx(127, 224, 255), glass: pidx(176, 196, 208),
  amber: pidx(245, 166, 35), grip: pidx(138, 112, 88), white: pidx(245, 245, 242),
};
// sprite pixel <-> photo coordinates (same mapping as pixelart_v2.py)
const X0 = 73, Y0 = 7, SXc = 1990 / GW, SYc = 1588 / GH;

// ---------- photo-coordinate polygons that cover the wheels (kept on top, not overwritten) ----------
const TRACED = JSON.parse(fs.readFileSync(path.join(OUT, 'traced_parts.json'), 'utf8'));
const MANUAL = JSON.parse(fs.readFileSync(path.join(OUT, 'manual_shapes.json'), 'utf8'));
const PROT = [];
for (const n of ['fender', 'cream', 'bucketFront', 'panel', 'shieldFront', 'stripe']) {
  const p = TRACED.find(q => q.name === n);
  if (p) PROT.push(p.poly);
}
for (const n of ['motorCover', 'motorInsert', 'windscreenRed']) PROT.push(MANUAL[n]);
function inPoly(px, py, poly) {
  let inside = false;
  for (let i = 0, j = poly.length - 1; i < poly.length; j = i++) {
    const xi = poly[i][0], yi = poly[i][1], xj = poly[j][0], yj = poly[j][1];
    if (((yi > py) !== (yj > py)) && (px < (xj - xi) * (py - yi) / (yj - yi) + xi)) inside = !inside;
  }
  return inside;
}
const WHEELS = [
  { c: [358, 1332], rx: 196, ry: 222, rim: 0.64, spokes: 8, tread: 26 },
  { c: [1435, 1328], rx: 172, ry: 194, rim: 0.66, spokes: 6, tread: 22 },
];
const baseRows = SPR.rows;

// redraw wheel cells with rotation angle theta (radians)
function drawWheelCells(rows, w, theta) {
  const [cx, cy] = w.c;
  const gx0 = Math.max(0, Math.floor((cx - w.rx - X0) / SXc) - 2), gx1 = Math.min(GW - 1, Math.ceil((cx + w.rx - X0) / SXc) + 2);
  const gy0 = Math.max(0, Math.floor((cy - w.ry - Y0) / SYc) - 2), gy1 = Math.min(GH - 1, Math.ceil((cy + w.ry - Y0) / SYc) + 2);
  for (let gy = gy0; gy <= gy1; gy++) {
    const py = Y0 + (gy + 0.5) * SYc;
    for (let gx = gx0; gx <= gx1; gx++) {
      const px = X0 + (gx + 0.5) * SXc;
      // fork tube (front wheel) kept as sprite pixel
      if (w === WHEELS[0]) {
        const ax = 452, ay = 1140, bx = 335, by = 1348, vx = bx - ax, vy = by - ay;
        let t = ((px - ax) * vx + (py - ay) * vy) / (vx * vx + vy * vy); t = Math.max(0, Math.min(1, t));
        if (Math.hypot(px - (ax + t * vx), py - (ay + t * vy)) < 12) continue;
      }
      let covered = false;
      for (const poly of PROT) { if (inPoly(px, py, poly)) { covered = true; break; } }
      if (covered) continue;
      const u = (px - cx) / w.rx, v = (py - cy) / w.ry;
      const dd = Math.hypot(u, v);
      if (dd > 1.0) continue;
      let col;
      if (dd > w.rim) {
        col = PI.tire;
        if (dd > 0.90) {
          const aa = Math.atan2(v, u) - theta;
          const fr = ((aa + Math.PI) / (2 * Math.PI) * w.tread) % 1;
          if (fr < 0.38) col = PI.tireHi;
        }
      } else if (dd > w.rim * 0.86) col = PI.chrome;
      else if (dd > w.rim * 0.72) col = PI.chromeSh;
      else {
        const ang = Math.atan2(v, u) - theta;
        const step = 2 * Math.PI / w.spokes;
        const fr = Math.abs((((ang + Math.PI) % step) + step) % step - step / 2) / (step / 2);
        if (fr < 0.26 && dd > 0.18) col = PI.chromeHi;
        else if (dd > 0.42) col = PI.dark;
        else if (dd > 0.16) col = dd > 0.28 ? PI.chromeSh : PI.chromeDk;
        else col = PI.chrome;
      }
      rows[gy * GW + gx] = col;
    }
  }
}

// pixel smoke puffs under the tires
function addSmoke(rows, tMs, strength, phaseShift = 0) {
  const emitters = [
    { ex: (1435 - X0) / SXc + 1.5, ey: (1526 - Y0) / SYc + 0.8, dir: 1 },     // rear tire bottom
    { ex: (358 - X0) / SXc - 1.5, ey: (1558 - Y0) / SYc + 0.6, dir: 1 },      // front tire bottom
  ];
  const T = 1700, N = 8;
  const BODY_BLOCK = new Set([PI.cream, PI.creamHi, PI.creamSh, PI.creamDk, PI.creamCool, PI.burg, PI.burgHi, PI.burgSh, PI.pocket,
    PI.tan, PI.tanHi, PI.tanSh, PI.tanGrey, PI.amber, PI.lens, PI.cyan, PI.grip, PI.glass]);
  for (let e = 0; e < emitters.length; e++) {
    const em = emitters[e];
    for (let i = 0; i < N; i++) {
      const p = ((tMs + phaseShift) / T + i / N + e * 0.37) % 1;
      const rise = Math.pow(p, 1.05);
      const cx = em.ex + (0.6 + 15.0 * p) * em.dir + Math.sin(tMs * 0.004 + i * 2.1) * 1.2;
      const cy = em.ey - (0.4 + 20.0 * rise);
      const rad = 1.8 + 6.5 * Math.pow(p, 1.05);
      const fade = Math.sin(Math.PI * Math.min(1, p * 1.03)) * (p < 0.1 ? p / 0.1 : 1) * strength;
      if (fade < 0.08) continue;
      const gx0 = Math.max(0, Math.floor(cx - rad - 1)), gx1 = Math.min(GW - 1, Math.ceil(cx + rad + 1));
      const gy0 = Math.max(0, Math.floor(cy - rad - 1)), gy1 = Math.min(GH - 1, Math.ceil(cy + rad + 1));
      for (let gy = gy0; gy <= gy1; gy++) {
        for (let gx = gx0; gx <= gx1; gx++) {
          const d = Math.hypot(gx + 0.5 - cx, gy + 0.5 - cy);
          if (d > rad) continue;
          const cur = rows[gy * GW + gx];
          if (cur >= 0 && BODY_BLOCK.has(cur)) continue;
          const rel = d / rad;
          // airy pixel cloud: dense core, dithered rim
          if (rel > 0.80 && ((gx + gy + i) & 1) === 1) continue;
          if (fade < 0.32 && rel > 0.5 && ((gx * 3 + gy + i) & 1) === 1) continue;
          let col;
          if (rel < 0.52) col = p < 0.5 ? PI.white : PI.creamCool;
          else if (rel < 0.8) col = p < 0.45 ? PI.creamCool : PI.glass;
          else col = PI.glass;
          rows[gy * GW + gx] = col;
        }
      }
    }
  }
}

// build animated frame rows
function spriteRows(tMs, revsPerSec, smokeStrength, phaseShift = 0) {
  const rows = Int16Array.from(baseRows.flat());
  const theta = (tMs / 1000) * revsPerSec * Math.PI * 2;
  drawWheelCells(rows, WHEELS[0], theta);
  drawWheelCells(rows, WHEELS[1], theta * 1.08);
  return rows;
}

// ---------------- lower-resolution home sprite (60x48, 4x fewer pixels) ----------------
const HW = 60, HH = 48, HSC = 3; // displayed at 3 screen px per pixel -> 180x144
const homeBase = new Int16Array(HW * HH).fill(-1);
for (let by = 0; by < HH; by++) {
  for (let bx = 0; bx < HW; bx++) {
    let opaqueN = 0;
    const cnt = new Map();
    for (let dy = 0; dy < 4; dy++) for (let dx = 0; dx < 4; dx++) {
      const v = SPR.rows[by * 4 + dy][bx * 4 + dx];
      if (v >= 0) { opaqueN++; cnt.set(v, (cnt.get(v) || 0) + 1); }
    }
    if (opaqueN >= 5) {
      let best = -1, bc = -1;
      for (const [k, c] of cnt) if (c > bc) { bc = c; best = k; }
      homeBase[by * HW + bx] = best;
    }
  }
}
const SXh = 1990 / HW, SYh = 1588 / HH;
const WHEELS_H = [
  { c: [358, 1332], rx: 196, ry: 222, rim: 0.60, spokes: 6, tread: 14 },
  { c: [1435, 1328], rx: 172, ry: 194, rim: 0.62, spokes: 5, tread: 12 },
];
function drawHomeWheelCells(rows, w, theta) {
  const [cx, cy] = w.c;
  const gx0 = Math.max(0, Math.floor((cx - w.rx - X0) / SXh) - 1), gx1 = Math.min(HW - 1, Math.ceil((cx + w.rx - X0) / SXh) + 1);
  const gy0 = Math.max(0, Math.floor((cy - w.ry - Y0) / SYh) - 1), gy1 = Math.min(HH - 1, Math.ceil((cy + w.ry - Y0) / SYh) + 1);
  for (let gy = gy0; gy <= gy1; gy++) {
    const py = Y0 + (gy + 0.5) * SYh;
    for (let gx = gx0; gx <= gx1; gx++) {
      const px = X0 + (gx + 0.5) * SXh;
      if (w === WHEELS_H[0]) {
        const ax = 452, ay = 1140, bx = 335, by = 1348, vx = bx - ax, vy = by - ay;
        let t = ((px - ax) * vx + (py - ay) * vy) / (vx * vx + vy * vy); t = Math.max(0, Math.min(1, t));
        if (Math.hypot(px - (ax + t * vx), py - (ay + t * vy)) < 22) continue;
      }
      let covered = false;
      for (const poly of PROT) { if (inPoly(px, py, poly)) { covered = true; break; } }
      if (covered) continue;
      const u = (px - cx) / w.rx, v = (py - cy) / w.ry;
      const dd = Math.hypot(u, v);
      if (dd > 1.0) continue;
      let col;
      if (dd > w.rim) {
        col = PI.tire;
        if (dd > 0.88) {
          const aa = Math.atan2(v, u) - theta;
          const fr = ((aa + Math.PI) / (2 * Math.PI) * w.tread) % 1;
          if (fr < 0.42) col = PI.tireHi;
        }
      } else if (dd > w.rim * 0.80) col = PI.chrome;
      else {
        const ang = Math.atan2(v, u) - theta;
        const step = 2 * Math.PI / w.spokes;
        const fr = Math.abs((((ang + Math.PI) % step) + step) % step - step / 2) / (step / 2);
        if (fr < 0.34 && dd > 0.16) col = PI.chromeHi;
        else if (dd > 0.14) col = PI.dark;
        else col = PI.chrome;
      }
      rows[gy * HW + gx] = col;
    }
  }
}
function homeSpriteRows(tMs, revsPerSec) {
  const rows = Int16Array.from(homeBase);
  const theta = (tMs / 1000) * revsPerSec * Math.PI * 2;
  drawHomeWheelCells(rows, WHEELS_H[0], theta);
  drawHomeWheelCells(rows, WHEELS_H[1], theta * 1.08);
  return rows;
}

// ---------------- RGB565 screen buffer + primitives ----------------
function rgb565(r, g, b) { return ((r >> 3) << 11) | ((g >> 2) << 5) | (b >> 3); }
const PAL565 = PAL.map(c => rgb565(c[0], c[1], c[2]));
const f32 = (v) => v;

function blendPixel(buf, x, y, c565, a) {
  if (x < 0 || y < 0 || x >= SIZE || y >= SIZE || a <= 0) return;
  const i = y * SIZE + x;
  if (a >= 1) { buf[i] = c565; return; }
  const old = buf[i];
  const or = (old >> 11) & 31, og = (old >> 5) & 63, ob = old & 31;
  const nr = (c565 >> 11) & 31, ng = (c565 >> 5) & 63, nb = c565 & 31;
  buf[i] = (((or + (nr - or) * a + 0.5) | 0) << 11) | (((og + (ng - og) * a + 0.5) | 0) << 5) | ((ob + (nb - ob) * a + 0.5) | 0);
}
function lightPixel(buf, x, y, c565, a) {
  if (x < 0 || y < 0 || x >= SIZE || y >= SIZE || a <= 0) return;
  const i = y * SIZE + x;
  const old = buf[i];
  const sr = ((c565 >> 11) & 31) * a + 0.5 | 0, sg = ((c565 >> 5) & 63) * a + 0.5 | 0, sb = (c565 & 31) * a + 0.5 | 0;
  const or = (old >> 11) & 31, og = (old >> 5) & 63, ob = old & 31;
  buf[i] = ((sr > or ? sr : or) << 11) | ((sg > og ? sg : og) << 5) | (sb > ob ? sb : ob);
}
function stroke(buf, x0, y0, x1, y1, w, color, alpha = 1, mode = 0) {
  const c565 = rgb565((color >> 16) & 255, (color >> 8) & 255, color & 255);
  const r = w * 0.5;
  const minx = Math.max(0, Math.floor(Math.min(x0, x1) - r - 1)), maxx = Math.min(SIZE - 1, Math.ceil(Math.max(x0, x1) + r + 1));
  const miny = Math.max(0, Math.floor(Math.min(y0, y1) - r - 1)), maxy = Math.min(SIZE - 1, Math.ceil(Math.max(y0, y1) + r + 1));
  const vx = x1 - x0, vy = y1 - y0, den = vx * vx + vy * vy;
  for (let y = miny; y <= maxy; y++) for (let x = minx; x <= maxx; x++) {
    let t = den > 0 ? ((x - x0) * vx + (y - y0) * vy) / den : 0;
    t = t < 0 ? 0 : t > 1 ? 1 : t;
    const dx = x - x0 - t * vx, dy = y - y0 - t * vy;
    const cov = r + 0.5 - Math.sqrt(dx * dx + dy * dy);
    if (cov > 0) (mode === 1 ? lightPixel : blendPixel)(buf, x, y, c565, (cov > 1 ? 1 : cov) * alpha);
  }
}
function ringArc(buf, cx, cy, r, w, a0, a1, color, alpha = 1, mode = 0) {
  const steps = Math.max(1, Math.ceil(Math.abs(a1 - a0) / 4));
  const rad = Math.PI / 180;
  for (let i = 0; i < steps; i++) {
    const a = (a0 + (a1 - a0) * i / steps) * rad, b = (a0 + (a1 - a0) * (i + 1) / steps) * rad;
    stroke(buf, cx + Math.cos(a) * r, cy + Math.sin(a) * r, cx + Math.cos(b) * r, cy + Math.sin(b) * r, w, color, alpha, mode);
  }
}
function fillCircle(buf, cx, cy, r, c565, alpha = 1, mode = 0) {
  const x0 = Math.max(0, Math.floor(cx - r - 1)), x1 = Math.min(SIZE - 1, Math.ceil(cx + r + 1));
  const y0 = Math.max(0, Math.floor(cy - r - 1)), y1 = Math.min(SIZE - 1, Math.ceil(cy + r + 1));
  for (let y = y0; y <= y1; y++) for (let x = x0; x <= x1; x++) {
    const cov = r + 0.5 - Math.hypot(x - cx, y - cy);
    if (cov > 0) (mode === 1 ? lightPixel : blendPixel)(buf, x, y, c565, (cov > 1 ? 1 : cov) * alpha);
  }
}
function fillRect(buf, x, y, w, h, c565, alpha = 1, mode = 0) {
  const x0 = Math.max(0, Math.round(x)), x1 = Math.min(SIZE - 1, Math.round(x + w) - 1);
  const y0 = Math.max(0, Math.round(y)), y1 = Math.min(SIZE - 1, Math.round(y + h) - 1);
  for (let yy = y0; yy <= y1; yy++) for (let xx = x0; xx <= x1; xx++) (mode === 1 ? lightPixel : blendPixel)(buf, xx, yy, c565, alpha);
}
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
  f: [0x04, 0x3E, 0x45, 0x01, 0x02], z: [0x44, 0x64, 0x54, 0x4C, 0x44], ' ': null,
};
function textW(str, sc, sp) { return str.length * (5 * sc + sp) - sp; }
function drawText(buf, str, x, y, sc, color, alpha = 1, sp = 1, mode = 1) {
  const c565 = rgb565((color >> 16) & 255, (color >> 8) & 255, color & 255);
  let cx = x;
  for (const ch of str) {
    const g = FONT[ch];
    if (g) for (let col = 0; col < 5; col++) {
      const bits = g[col];
      for (let row = 0; row < 7; row++) if (bits & (1 << row)) fillRect(buf, cx + col * sc, y + row * sc, sc, sc, c565, alpha, mode);
    }
    cx += 5 * sc + sp;
  }
}
function textCenter(buf, str, y, sc, color, alpha = 1, sp = 1, mode = 1, cx = 233) {
  drawText(buf, str, Math.round(cx - textW(str, sc, sp) / 2), y, sc, color, alpha, sp, mode);
}
function drawEmblem(buf, cx, cy, r, alpha = 1) {
  const c = rgb565(213, 221, 230), cs = rgb565(136, 148, 162);
  ringArc(buf, cx, cy, r * 0.92, r * 0.16, 0, 360, 0xD5DDE6, alpha, 1);
  ringArc(buf, cx, cy, r * 0.78, r * 0.05, 0, 360, 0x8894A2, alpha * 0.7, 1);
  const sw = r * 0.15, bx = cx, by = cy;
  const ln = (x0, y0, x1, y1, w) => stroke(buf, bx + x0 * r, by + y0 * r, bx + x1 * r, by + y1 * r, w, 0xFFFFFF, alpha, 1);
  ln(-0.30, -0.42, -0.62, 0.42, sw); ln(-0.30, -0.42, 0.06, 0.42, sw); ln(-0.47, 0.10, -0.12, 0.10, sw * 0.85);
  ln(0.30, -0.42, -0.02, 0.42, sw); ln(0.30, -0.42, 0.64, 0.42, sw); ln(0.04, 0.10, 0.46, 0.10, sw * 0.85);
}

// soft translucent smoke (smooth clouds, matching the realistic sprite shading)
function softCircleBlend(buf, cx, cy, r, col, alpha, power = 1.7) {
  if (r <= 0.3 || alpha <= 0.004) return;
  const c565 = rgb565(col[0], col[1], col[2]);
  const x0 = Math.max(0, Math.floor(cx - r)), x1 = Math.min(SIZE - 1, Math.ceil(cx + r));
  const y0 = Math.max(0, Math.floor(cy - r)), y1 = Math.min(SIZE - 1, Math.ceil(cy + r));
  for (let y = y0; y <= y1; y++) for (let x = x0; x <= x1; x++) {
    const d = Math.hypot(x - cx, y - cy);
    if (d < r) blendPixel(buf, x, y, c565, alpha * Math.pow(1 - d / r, power));
  }
}
function drawSoftSmoke(buf, tMs, emitters, strength, phaseShift = 0) {
  const T = 1500, N = 6;
  for (let e = 0; e < emitters.length; e++) {
    const em = emitters[e];
    for (let i = 0; i < N; i++) {
      const p = ((tMs + phaseShift) / T + i / N + e * 0.37) % 1;
      const rise = Math.pow(p, 1.15);
      const unit = em.unit || 1.0;
      const wob = Math.sin(tMs * 0.004 + i * 2.1) * (2 + 3 * p);
      const x = em.x + (4 + 36 * p) * unit + wob * unit;
      const y = em.y - (2 + 26 * rise) * unit;
      const r = (4.2 + 14 * Math.pow(p, 1.05)) * unit;
      const a = 0.46 * strength * Math.sin(Math.PI * Math.min(1, p * 1.02)) * (p < 0.1 ? p / 0.1 : 1);
      const col = p < 0.35 ? [242, 247, 251] : [201, 210, 218];
      softCircleBlend(buf, x, y, r, col, a, 1.7);
      softCircleBlend(buf, x - r * 0.18, y - r * 0.18, r * 0.55, [242, 247, 251], a * 0.5, 1.9);
    }
  }
}

// blit animated sprite rows to screen (nearest-neighbour pixel scaling, fade & optional dim)
function blitSprite(buf, rows, ox, oy, gain = 1, dim = 1, scale = 1, gw = GW, gh = GH) {
  for (let gy = 0; gy < gh; gy++) {
    for (let gx = 0; gx < gw; gx++) {
      const v = rows[gy * gw + gx];
      if (v < 0) continue;
      const c = PAL[v];
      const k = gain * dim;
      const c565 = rgb565(Math.round(c[0] * k), Math.round(c[1] * k), Math.round(c[2] * k));
      const x0 = Math.round(ox + gx * scale), x1 = Math.round(ox + (gx + 1) * scale);
      const y0 = Math.round(oy + gy * scale), y1 = Math.round(oy + (gy + 1) * scale);
      for (let yy = y0; yy < y1; yy++) {
        if (yy < 0 || yy >= SIZE) continue;
        for (let xx = x0; xx < x1; xx++) {
          if (xx < 0 || xx >= SIZE) continue;
          buf[yy * SIZE + xx] = c565;
        }
      }
    }
  }
}
function drawPixelPerson(buf, frame, x0, y0, zph = -1) {
  const rows = RIDER_FRAMES[frame];
  for (let y = 0; y < rows.length; y++) {
    const row = rows[y];
    for (let x = 0; x < row.length; x++) {
      const ch = row[x];
      if (ch === '.') continue;
      const col = RIDER_COLORS[ch];
      if (col === undefined) continue;
      const c565 = parseInt(col, 16);
      fillRect(buf, x0 + x * 5, y0 + y * 5, 5, 5, c565, 1, 0);
    }
  }
  if (zph >= 0) {
    for (let k = 0; k <= zph; k++) {
      const zs = 2 + (k > 0 ? 1 : 0);
      textCenter(buf, 'z', y0 + 2 - k * 13, zs, k === zph ? 0x07FF : 0x7BEF, 1, 1, 1, x0 + 88 + k * 13);
    }
  }
}

// ---------------- Boot animation ----------------
const BOOT_DURATION = 4500;
function renderBootFrame(tMs) {
  const buf = new Uint16Array(SIZE * SIZE);
  const accent = 0xE8334A;
  const ease = (n) => { n = Math.max(0, Math.min(1, n)); return n * n * (3 - 2 * n); };
  const intro = ease(tMs / 650), fade = 1 - ease((tMs - 4150) / 320);
  const gain = intro * fade;
  const progress = ease(tMs / 2800);
  ringArc(buf, 233, 233, 211, 1, -90, 270, 0x32414E, 0.7 * gain, 1);
  ringArc(buf, 233, 233, 211, 3, -90, -90 + 360 * progress, accent, 0.85 * gain, 1);
  const head = -90 + 360 * progress;
  ringArc(buf, 233, 233, 203, 2, head - 22, head, 0xF3FAFF, 0.8 * gain, 1);
  for (let a = 0; a < 360; a += 15) {
    const r = a * Math.PI / 180, inner = (a % 45 === 0) ? 191 : 196;
    stroke(buf, 233 + Math.cos(r) * inner, 233 + Math.sin(r) * inner, 233 + Math.cos(r) * 199, 233 + Math.sin(r) * 199, 1, 0x667583, 0.65 * gain, 1);
  }
  // top lockup: Aima emblem + AIMA
  const topA = ease((tMs - 150) / 650) * fade;
  drawEmblem(buf, 196, 58, 13, 0.95 * topA);
  drawText(buf, 'AIMA', 219, 48, 3, 0xE8EEF4, 0.92 * topA, 2, 1);
  // scooter pixel sprite (240x192) centered
  const bike = ease((tMs - 300) / 850) * fade;
  if (bike > 0.01) {
    const rows = spriteRows(tMs, 1.05);
    const ox = 108, oy = 74, sc = 1;
    blitSprite(buf, rows, ox, oy, bike, 1, sc);
    drawSoftSmoke(buf, tMs, [
      { x: ox + 165 * sc, y: oy + 185 * sc, unit: 1.0 },
      { x: ox + 34 * sc, y: oy + 187 * sc, unit: 0.95 },
    ], 1.0 * fade, 0);
  }
  // bottom title + tagline
  const title = ease((tMs - 900) / 850) * fade;
  const ty = 270 + Math.round((1 - title) * 9);
  textCenter(buf, 'AIMA', ty, 5, 0xF4F8FC, title, 2, 1);
  stroke(buf, 195, 314, 271, 314, 2, accent, title, 0);
  textCenter(buf, 'Q5 PRO · RIDE YOUR WAY', 332, 1, 0x9DB0BF, title, 2, 1);
  return buf;
}

// ---------------- Home (waiting) animation ----------------
function renderHomeFrame(tMs, state = 'ready') {
  const buf = new Uint16Array(SIZE * SIZE);
  const connected = state === 'ready';
  const PX0 = 78, PY0 = 58;
  let f, zph = -1;
  const t2 = Math.floor((tMs / 400) % 2);
  if (state === 'nolink') { f = 6; zph = Math.floor((tMs / 700) % 3); }
  else if (connected && (tMs % 5000) < 1500) { f = 4 + Math.floor((tMs / 250) % 2); }
  else if ((tMs % 3600) < 160) { f = 2 + t2; }
  else { f = t2; }
  drawPixelPerson(buf, f, PX0, PY0, zph);
  const rows = homeSpriteRows(tMs, connected ? 1.15 : 0.45);
  const ox = 196, oy = 46, sc = HSC;
  blitSprite(buf, rows, ox, oy, 1, connected ? 1 : 0.86, sc, HW, HH);
  drawSoftSmoke(buf, tMs, [
    { x: ox + 41.2 * sc, y: oy + 45.9 * sc, unit: 0.80 },
    { x: ox + 8.6 * sc, y: oy + 46.8 * sc, unit: 0.74 },
  ], (connected ? 1.0 : 0.72), 300);
  textCenter(buf, 'MotoNav', 200, 6, connected ? 0x07FF : 0x7BEF, 1, 3);
  textCenter(buf, connected ? 'ready' : 'no link', 275, 3, connected ? 0x07E0 : 0x7BEF, 1, 2);
  textCenter(buf, 'MotoNav-3A7F', 332, 2, 0x7BEF, 1, 1);
  textCenter(buf, 'fw 7.8.11  40MHz', 360, 2, 0x7BEF, 1, 1);
  fillCircle(buf, 213, 444, 4, 0x4208); fillCircle(buf, 233, 444, 4, 0xFFFF); fillCircle(buf, 253, 444, 4, 0x4208);
  return buf;
}

// ---------------- export / CLI ----------------
const mode = process.argv[2] || 'frames';
const framesDir = path.join(OUT, 'frames');
fs.mkdirSync(framesDir, { recursive: true });
if (mode === 'frames' || mode === 'all') {
  for (const t of [600, 1600, 3600]) fs.writeFileSync(path.join(framesDir, `pix_boot_${t}.png`), encodePNG(renderBootFrame(t), SIZE, SIZE));
  for (const st of ['ready', 'nolink']) for (const t of [500, 1000, 1700]) {
    fs.writeFileSync(path.join(framesDir, `pix_home_${st}_${t}.png`), encodePNG(renderHomeFrame(t, st), SIZE, SIZE));
  }
  console.log('frames written');
}
if (mode === 'gif' || mode === 'all') {
  const STEP = 50; // 20 fps
  {
    const frames = [];
    for (let t = 0; t < BOOT_DURATION; t += STEP) frames.push(renderBootFrame(t));
    for (let i = 0; i < 5; i++) frames.push(new Uint16Array(SIZE * SIZE));
    const gif = encodeGIF(frames, SIZE, SIZE, 5);
    fs.writeFileSync(path.join(OUT, 'pixel_art_boot_preview.gif'), gif);
    console.log('pixel_art_boot_preview.gif', (gif.length / 1024 / 1024).toFixed(2), 'MB', frames.length, 'frames');
  }
  {
    const frames = [];
    for (let t = 0; t < 1300; t += STEP) frames.push(renderHomeFrame(t, 'nolink'));
    for (let t = 0; t < 3600; t += STEP) frames.push(renderHomeFrame(1300 + t, 'ready'));
    const gif = encodeGIF(frames, SIZE, SIZE, 5);
    fs.writeFileSync(path.join(OUT, 'pixel_art_home_preview.gif'), gif);
    console.log('pixel_art_home_preview.gif', (gif.length / 1024 / 1024).toFixed(2), 'MB', frames.length, 'frames');
  }
  {
    const frames = [];
    for (let t = 0; t < BOOT_DURATION; t += STEP) frames.push(renderBootFrame(t));
    for (let t = 0; t < 600; t += STEP) frames.push(renderHomeFrame(t, 'nolink'));
    for (let t = 0; t < 3200; t += STEP) frames.push(renderHomeFrame(1300 + t, 'ready'));
    const gif = encodeGIF(frames, SIZE, SIZE, 5);
    fs.writeFileSync(path.join(OUT, 'pixel_art_preview.gif'), gif);
    console.log('pixel_art_preview.gif', (gif.length / 1024 / 1024).toFixed(2), 'MB', frames.length, 'frames');
  }
}
