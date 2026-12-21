// Segment scooter parts from the reference photo, extract polygons, and render an overlay on the photo.
import fs from 'node:fs';
import path from 'node:path';
import { loadPhoto, writePNG, PW, PH } from './photo_tools.mjs';
import { drawManualOverlay } from './manual_parts.mjs';

const { W, H, rgb } = loadPhoto();
const TMP = process.env.MOTONAV_TMP || path.join(import.meta.dirname, '_tmp');
fs.mkdirSync(TMP, { recursive: true });

function px(x, y) { const i = (y * W + x) * 3; return [rgb[i], rgb[i + 1], rgb[i + 2]]; }
function isBurg(r, g, b) { return r - g > 22 && r - b > 4 && r > 40 && g < 158 && r > g * 1.24; }
function isCream(r, g, b) {
  const mx = Math.max(r, g, b), mn = Math.min(r, g, b);
  if (isBurg(r, g, b)) return false;
  if (mx < 105) return false;
  return r >= g - 6 && g >= b - 12 && r - b >= 4 && r - b <= 105 && (mx - mn) <= 100 && r - g <= 45;
}
function isTan(r, g, b) {
  if (isBurg(r, g, b)) return false;
  return r >= 80 && r <= 238 && r - g >= 2 && r - g <= 75 && g - b >= 3 && g - b <= 90 && r - b >= 13;
}
// seat leather also has bright greyish highlights on top
function isSeat(r, g, b) {
  if (isTan(r, g, b)) return true;
  if (isBurg(r, g, b)) return false;
  return r > 135 && g > 130 && b > 118 && r >= b - 2 && r - g < 22 && g - b < 28 && (r - b) < 45 && (Math.max(r, g, b) - Math.min(r, g, b)) < 48;
}
// tan leather incl. shadowed tan (which isBurg wrongly claims because it is warm dark brown)
function isLeather(r, g, b) {
  if (isSeat(r, g, b)) return true;
  return r >= 85 && r <= 245 && g >= 55 && r - g >= 10 && r - g <= 80 && g - b >= 13 && g - b <= 85 && r - b >= 34 && (r - g) < (g - b) + 50;
}
function isLightGray(r, g, b) {
  const mx = Math.max(r, g, b), mn = Math.min(r, g, b);
  return mx >= 140 && (mx - mn) < 42 && !isBurg(r, g, b) && b >= r - 22;
}
function isGray(r, g, b) {
  const mx = Math.max(r, g, b), mn = Math.min(r, g, b);
  return (mx - mn) < 36 && mx >= 65 && !isBurg(r, g, b);
}

// ---------- binary morphology helpers on full-res masks ----------
function boxInMask(mask, box) {
  const m = new Uint8Array(W * H);
  for (let y = box[1]; y <= box[3]; y++) for (let x = box[0]; x <= box[2]; x++) {
    const i = y * W + x;
    if (mask[i]) m[i] = 1;
  }
  return m;
}
function dilate(mask, r) {
  if (r <= 0) return mask;
  const tmp = new Uint8Array(W * H), out = new Uint8Array(W * H);
  // horizontal
  for (let y = 0; y < H; y++) {
    let cnt = 0;
    for (let x = 0; x < W + r; x++) {
      if (x < W && mask[y * W + x]) cnt++;
      if (x - 2 * r - 1 >= 0 && mask[y * W + x - 2 * r - 1]) cnt--;
      const cx = x - r;
      if (cx >= 0 && cx < W && cnt > 0) tmp[y * W + cx] = 1;
    }
  }
  // vertical
  for (let x = 0; x < W; x++) {
    let cnt = 0;
    for (let y = 0; y < H + r; y++) {
      if (y < H && tmp[y * W + x]) cnt++;
      if (y - 2 * r - 1 >= 0 && tmp[(y - 2 * r - 1) * W + x]) cnt--;
      const cy = y - r;
      if (cy >= 0 && cy < H && cnt > 0) out[cy * W + x] = 1;
    }
  }
  return out;
}
function erode(mask, r) {
  if (r <= 0) return mask;
  const inv = new Uint8Array(W * H);
  for (let i = 0; i < W * H; i++) inv[i] = mask[i] ? 0 : 1;
  const d = dilate(inv, r);
  const out = new Uint8Array(W * H);
  for (let i = 0; i < W * H; i++) out[i] = d[i] ? 0 : 1;
  return out;
}
function closeMask(mask, r) { return erode(dilate(mask, r), r); }
function openMask(mask, r) { return dilate(erode(mask, r), r); }
function fillHoles(mask, box) {
  // flood fill background from box border; any unreached 0 inside = hole
  const m = new Uint8Array(mask);
  const x0 = box[0], y0 = box[1], x1 = box[2], y1 = box[3];
  const vis = new Uint8Array(W * H);
  const q = new Int32Array(W * H); let qh = 0, qt = 0;
  const push = (x, y) => { const i = y * W + x; if (!vis[i] && !m[i]) { vis[i] = 1; q[qt++] = i; } };
  for (let x = x0; x <= x1; x++) { push(x, y0); push(x, y1); }
  for (let y = y0; y <= y1; y++) { push(x0, y); push(x1, y); }
  while (qh < qt) {
    const i = q[qh++]; const x = i % W, y = (i / W) | 0;
    if (x > x0) push(x - 1, y); if (x < x1) push(x + 1, y);
    if (y > y0) push(x, y - 1); if (y < y1) push(x, y + 1);
  }
  for (let y = y0; y <= y1; y++) for (let x = x0; x <= x1; x++) {
    const i = y * W + x;
    if (!m[i] && !vis[i]) m[i] = 1;
  }
  return m;
}
function largestComponent(mask, seed) {
  // BFS from seed over mask; also returns mask of that component
  const out = new Uint8Array(W * H);
  if (!mask[seed[1] * W + seed[0]]) return out;
  const q = new Int32Array(W * H); let qh = 0, qt = 0;
  q[qt++] = seed[1] * W + seed[0]; out[seed[1] * W + seed[0]] = 1;
  while (qh < qt) {
    const i = q[qh++]; const x = i % W, y = (i / W) | 0;
    for (const [dx, dy] of [[1, 0], [-1, 0], [0, 1], [0, -1]]) {
      const nx = x + dx, ny = y + dy;
      if (nx < 0 || ny < 0 || nx >= W || ny >= H) continue;
      const ni = ny * W + nx;
      if (mask[ni] && !out[ni]) { out[ni] = 1; q[qt++] = ni; }
    }
  }
  return out;
}
function nearestSeed(mask, hint, rad = 120) {
  let best = null, bd = 1e9;
  for (let y = Math.max(0, hint[1] - rad); y <= Math.min(H - 1, hint[1] + rad); y++)
    for (let x = Math.max(0, hint[0] - rad); x <= Math.min(W - 1, hint[0] + rad); x++) {
      if (!mask[y * W + x]) continue;
      const d = (x - hint[0]) ** 2 + (y - hint[1]) ** 2;
      if (d < bd) { bd = d; best = [x, y]; }
    }
  return best;
}

const NB = [[0, -1], [1, -1], [1, 0], [1, 1], [0, 1], [-1, 1], [-1, 0], [-1, -1]];
function traceBoundary(mask, x0, y0, x1, y1) {
  let sx = -1, sy = -1;
  outer: for (let y = y0; y <= y1; y++) for (let x = x0; x <= x1; x++) if (mask[y * W + x]) { sx = x; sy = y; break outer; }
  if (sx < 0) return [];
  const get = (x, y) => (x >= 0 && x < W && y >= 0 && y < H && mask[y * W + x]) ? 1 : 0;
  const pts = [];
  let cx = sx, cy = sy, bx = sx - 1, by = sy;
  const seen = new Set();
  const maxSteps = 8 * (x1 - x0 + 1) * (y1 - y0 + 1) + 200;
  for (let step = 0; step < maxSteps; step++) {
    pts.push([cx, cy]);
    let i0 = 6;
    for (let i = 0; i < 8; i++) if (cx + NB[i][0] === bx && cy + NB[i][1] === by) { i0 = i; break; }
    let found = -1;
    for (let k = 1; k <= 8; k++) {
      const d = (i0 + k) % 8;
      if (get(cx + NB[d][0], cy + NB[d][1])) { found = d; break; }
    }
    if (found < 0) break;
    const nx = cx + NB[found][0], ny = cy + NB[found][1];
    const pd = (found + 7) % 8;
    bx = cx + NB[pd][0]; by = cy + NB[pd][1];
    const state = (cx * 4096 + cy) * 8 + i0;
    cx = nx; cy = ny;
    if (cx === sx && cy === sy) break;
    if (seen.has(state)) break;
    seen.add(state);
  }
  const out = [];
  for (const p of pts) if (!out.length || out[out.length - 1][0] !== p[0] || out[out.length - 1][1] !== p[1]) out.push(p);
  return out;
}
function rdp(pts, eps) {
  if (pts.length < 3) return pts;
  const keep = new Uint8Array(pts.length);
  keep[0] = 1; keep[pts.length - 1] = 1;
  const stack = [[0, pts.length - 1]];
  while (stack.length) {
    const [a, b] = stack.pop();
    const ax = pts[a][0], ay = pts[a][1], bx = pts[b][0], by = pts[b][1];
    const vx = bx - ax, vy = by - ay, den = vx * vx + vy * vy;
    let md = -1, mi = -1;
    for (let i = a + 1; i < b; i++) {
      const p = pts[i];
      let t = den > 0 ? ((p[0] - ax) * vx + (p[1] - ay) * vy) / den : 0;
      t = t < 0 ? 0 : t > 1 ? 1 : t;
      const dx = p[0] - (ax + t * vx), dy = p[1] - (ay + t * vy);
      const d = dx * dx + dy * dy;
      if (d > md) { md = d; mi = i; }
    }
    if (md > eps * eps && mi > 0) { keep[mi] = 1; stack.push([a, mi], [mi, b]); }
  }
  const o = [];
  for (let i = 0; i < pts.length; i++) if (keep[i]) o.push(pts[i]);
  return o;
}

// ---------- parts ----------
const parts = [];
function polyMask(roiPoly) {
  // rasterize roi polygon (orig coords) into bbox-limited mask, return {mask,box}
  let x0 = W, y0 = H, x1 = 0, y1 = 0;
  for (const p of roiPoly) { if (p[0] < x0) x0 = p[0]; if (p[0] > x1) x1 = p[0]; if (p[1] < y0) y0 = p[1]; if (p[1] > y1) y1 = p[1]; }
  x0 = Math.max(0, Math.floor(x0)); y0 = Math.max(0, Math.floor(y0));
  x1 = Math.min(W - 1, Math.ceil(x1)); y1 = Math.min(H - 1, Math.ceil(y1));
  const mask = new Uint8Array(W * H);
  for (let y = y0; y <= y1; y++) {
    const xs = [];
    for (let i = 0; i < roiPoly.length; i++) {
      const a = roiPoly[i], b = roiPoly[(i + 1) % roiPoly.length];
      if ((a[1] <= y && b[1] > y) || (b[1] <= y && a[1] > y)) xs.push(a[0] + (y - a[1]) * (b[0] - a[0]) / (b[1] - a[1]));
    }
    xs.sort((p, q) => p - q);
    for (let i = 0; i + 1 < xs.length; i += 2) {
      const xa = Math.max(x0, Math.ceil(xs[i])), xb = Math.min(x1, Math.floor(xs[i + 1]));
      for (let x = xa; x <= xb; x++) mask[y * W + x] = 1;
    }
  }
  return { mask, box: [x0, y0, x1, y1] };
}
function addPart(name, pred, roi, opts = {}) {
  // roi: [x0,y0,x1,y1] box, or { poly: [...] } polygon ROI
  let roiBox, roiPolyMask = null;
  if (Array.isArray(roi)) roiBox = roi;
  else { const pm = polyMask(roi.poly); roiBox = pm.box; roiPolyMask = pm.mask; }
  const raw = new Uint8Array(W * H);
  for (let y = roiBox[1]; y <= roiBox[3]; y++) for (let x = roiBox[0]; x <= roiBox[2]; x++) {
    if (roiPolyMask && !roiPolyMask[y * W + x]) continue;
    const [r, g, b] = px(x, y);
    if (pred(r, g, b)) raw[y * W + x] = 1;
  }
  let m = raw;
  if (opts.open) m = openMask(m, opts.open);
  if (opts.close) m = closeMask(m, opts.close);
  if (opts.seed) {
    const s = nearestSeed(m, opts.seed, 200);
    if (s) m = largestComponent(m, s); else { console.log(name, 'seed not found'); return; }
  }
  if (opts.fill) m = fillHoles(boxInMask(m, roiBox), roiBox);
  if (roiPolyMask) { // clip back to ROI polygon to avoid dilation spill
    for (let i = 0; i < W * H; i++) if (!roiPolyMask[i]) m[i] = 0;
  }
  let x0 = W, y0 = H, x1 = 0, y1 = 0, area = 0;
  for (let y = roiBox[1]; y <= roiBox[3]; y++) for (let x = roiBox[0]; x <= roiBox[2]; x++) if (m[y * W + x]) {
    area++; if (x < x0) x0 = x; if (x > x1) x1 = x; if (y < y0) y0 = y; if (y > y1) y1 = y;
  }
  if (!area) { console.log(name, 'EMPTY'); return; }
  let poly = rdp(traceBoundary(m, x0, y0, x1, y1), opts.eps || 3.0);
  // smooth closed polygon (keeps point count), then light RDP cleanup
  poly = smoothClosed(poly, 3);
  poly = rdp(poly.concat([poly[0]]), 1.4).slice(0, -1);
  poly = smoothClosed(poly, 1);
  console.log(name.padEnd(10), 'area', String(area).padStart(7), 'bbox', [x0, y0, x1, y1].join(',').padEnd(22), 'pts', String(poly.length).padStart(3));
  parts.push({ name, color: opts.color || [255, 0, 255], poly, mask: m, bbox: [x0, y0, x1, y1] });
}
function smoothClosed(pts, passes) {
  let p = pts.map(q => [q[0], q[1]]);
  for (let k = 0; k < passes; k++) {
    const n = p.length, o = [];
    for (let i = 0; i < n; i++) {
      const a = p[(i - 1 + n) % n], b = p[i], c = p[(i + 1) % n];
      o.push([0.25 * a[0] + 0.5 * b[0] + 0.25 * c[0], 0.25 * a[1] + 0.5 * b[1] + 0.25 * c[1]]);
    }
    p = o;
  }
  return p;
}

// auto-traced parts
addPart('fender', isBurg, [20, 860, 720, 1420], { close: 3, open: 2, seed: [300, 1085], color: [190, 40, 75] });
addPart('stripe', isBurg, [360, 500, 700, 950], { close: 3, open: 2, seed: [450, 800], color: [210, 60, 95] });
// white lip on the left/front side of the burgundy stripe (separated from the main cream body by the stripe)
addPart('shieldFront', isCream, { poly: [[520, 555], [606, 555], [604, 598], [596, 618], [560, 678], [522, 738], [492, 798], [456, 850], [446, 900], [438, 934], [398, 942], [382, 880], [404, 830], [438, 790], [468, 745], [503, 690], [528, 640]] }, { close: 5, open: 2, fill: 1, color: [246, 238, 215] });
addPart('cream', isCream, { poly: [[548, 430], [690, 392], [940, 405], [990, 455], [985, 600], [930, 640], [895, 700], [875, 800], [858, 900], [850, 1000], [900, 1120], [1060, 1160], [1290, 1185], [1315, 1250], [1300, 1335], [1100, 1385], [950, 1425], [920, 1475], [690, 1495], [600, 1475], [575, 1400], [545, 1290], [505, 1170], [455, 1060], [425, 950], [418, 880], [470, 720], [535, 560]] }, { close: 6, open: 4, seed: [792, 1175], fill: 1, color: [240, 228, 195] });
addPart('bucketFront', isCream, [958, 838, 1165, 1195], { close: 8, open: 3, fill: 1, color: [242, 230, 198] });
addPart('panel', isBurg, [900, 760, 1760, 1350], { close: 4, open: 3, seed: [1200, 1000], fill: 1, color: [150, 45, 75] });
addPart('boxshell', isBurg, [1450, 330, 2140, 900], { close: 4, open: 3, seed: [1948, 588], fill: 1, color: [170, 55, 85] });
addPart('seatMain', isSeat, { poly: [[972, 800], [990, 715], [1030, 692], [1080, 670], [1130, 658], [1200, 648], [1300, 646], [1380, 654], [1440, 670], [1486, 696], [1500, 760], [1490, 820], [1450, 855], [1350, 880], [1200, 890], [1080, 890], [1010, 870], [975, 840]] }, { close: 7, open: 3, fill: 1, color: [205, 160, 105] });
addPart('seatRear', isLeather, { poly: [[1455, 740], [1462, 690], [1490, 655], [1525, 632], [1585, 615], [1645, 618], [1695, 640], [1730, 675], [1746, 715], [1745, 765], [1728, 798], [1695, 820], [1620, 838], [1540, 845], [1482, 835], [1462, 800], [1455, 760]] }, { close: 8, open: 3, fill: 1, color: [225, 185, 125] });
addPart('boxLid', isLeather, { poly: [[1515, 655], [1530, 545], [1570, 450], [1630, 398], [1740, 390], [1815, 415], [1850, 475], [1860, 560], [1840, 630], [1790, 690], [1740, 735], [1700, 755], [1640, 755], [1580, 730], [1540, 700]] }, { close: 12, open: 4, fill: 1, color: [240, 205, 145] });
addPart('pocket', isBurg, { poly: [[1590, 660], [1605, 600], [1645, 570], [1695, 580], [1725, 605], [1715, 660], [1700, 720], [1660, 748], [1610, 745], [1588, 710]] }, { close: 4, open: 2, fill: 1, color: [140, 40, 65] });
addPart('cap', isLightGray, [1790, 380, 2120, 580], { close: 3, open: 2, seed: [1960, 470], fill: 1, color: [225, 230, 235] });
addPart('motor', isGray, [1140, 1140, 1560, 1410], { close: 3, open: 2, seed: [1320, 1260], fill: 1, color: [150, 170, 195] });

const exportJson = JSON.stringify(parts.map(p => ({ name: p.name, color: p.color, bbox: p.bbox, poly: p.poly.map(q => [Math.round(q[0] * 10) / 10, Math.round(q[1] * 10) / 10]) })));
fs.writeFileSync(path.join(TMP, 'traced_parts.json'), exportJson);
fs.writeFileSync(new URL('./traced_parts.json', import.meta.url), exportJson);

// overlay: photo at half res blended with part fills + bright outline
const S = 2, w2 = Math.floor(W / S), h2 = Math.floor(H / S);
const out = new Uint8Array(w2 * h2 * 3);
for (let y = 0; y < h2; y++) for (let x = 0; x < w2; x++) {
  const i = ((y * S) * W + x * S) * 3, o = (y * w2 + x) * 3;
  out[o] = rgb[i] * 0.55; out[o + 1] = rgb[i + 1] * 0.55; out[o + 2] = rgb[i + 2] * 0.55;
}
// rasterize polygons (even-odd) into overlay
function drawPolyFill(poly, color, alpha) {
  let minY = 1e9, maxY = -1e9;
  for (const p of poly) { if (p[1] < minY) minY = p[1]; if (p[1] > maxY) maxY = p[1]; }
  const y0 = Math.max(0, Math.floor(minY / S)), y1 = Math.min(h2 - 1, Math.ceil(maxY / S));
  const xs = [];
  for (let yy = y0; yy <= y1; yy++) {
    const py = yy * S + 0.5;
    xs.length = 0;
    for (let i = 0; i < poly.length; i++) {
      const a = poly[i], b = poly[(i + 1) % poly.length];
      if ((a[1] <= py && b[1] > py) || (b[1] <= py && a[1] > py)) xs.push(a[0] + (py - a[1]) * (b[0] - a[0]) / (b[1] - a[1]));
    }
    xs.sort((p, q) => p - q);
    for (let i = 0; i + 1 < xs.length; i += 2) {
      const xa = Math.max(0, Math.ceil(xs[i] / S)), xb = Math.min(w2 - 1, Math.floor(xs[i + 1] / S));
      for (let xx = xa; xx <= xb; xx++) {
        const o = (yy * w2 + xx) * 3;
        out[o] = out[o] * (1 - alpha) + color[0] * alpha;
        out[o + 1] = out[o + 1] * (1 - alpha) + color[1] * alpha;
        out[o + 2] = out[o + 2] * (1 - alpha) + color[2] * alpha;
      }
    }
  }
}
function drawPolyLine(poly, color) {
  for (let i = 0; i < poly.length; i++) {
    const a = poly[i], b = poly[(i + 1) % poly.length];
    const steps = Math.max(1, Math.ceil(Math.hypot(b[0] - a[0], b[1] - a[1]) / 1.5));
    for (let k = 0; k <= steps; k++) {
      const x = Math.round((a[0] + (b[0] - a[0]) * k / steps) / S), y = Math.round((a[1] + (b[1] - a[1]) * k / steps) / S);
      if (x < 0 || y < 0 || x >= w2 || y >= h2) continue;
      const o = (y * w2 + x) * 3;
      out[o] = color[0]; out[o + 1] = color[1]; out[o + 2] = color[2];
    }
  }
}
for (const p of parts) { drawPolyFill(p.poly, p.color, 0.42); }
drawManualOverlay(out, w2, h2, S);
for (const p of parts) drawPolyLine(p.poly, [0, 255, 80]);
// grid every 100 px original
for (let x = 0; x < W; x += 100) for (let y = 0; y < h2; y++) { const o = (y * w2 + (x / S | 0)) * 3; out[o] = 0; out[o + 1] = 160; out[o + 2] = 200; }
for (let y = 0; y < H; y += 100) for (let x = 0; x < w2; x++) { const o = ((y / S | 0) * w2 + x) * 3; out[o] = 0; out[o + 1] = 160; out[o + 2] = 200; }
writePNG(path.join(TMP, 'overlay.png'), out, w2, h2);
console.log('overlay written');
