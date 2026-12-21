// Manual (procedural/chrome) parts of the scooter in PHOTO coordinates (2200x1750).
// Used by both the overlay checker and the final renderer.
export function catmullPts(pts, segs = 8, closed = true) {
  const n = pts.length, out = [];
  const get = (i) => closed ? pts[(i % n + n) % n] : pts[Math.max(0, Math.min(n - 1, i))];
  const last = closed ? n : n - 1;
  for (let i = 0; i < last; i++) {
    const p0 = get(i - 1), p1 = get(i), p2 = get(i + 1), p3 = get(i + 2);
    for (let k = 0; k < segs; k++) {
      const t = k / segs, t2 = t * t, t3 = t2 * t;
      out.push([
        0.5 * ((2 * p1[0]) + (-p0[0] + p2[0]) * t + (2 * p0[0] - 5 * p1[0] + 4 * p2[0] - p3[0]) * t2 + (-p0[0] + 3 * p1[0] - 3 * p2[0] + p3[0]) * t3),
        0.5 * ((2 * p1[1]) + (-p0[1] + p2[1]) * t + (2 * p0[1] - 5 * p1[1] + 4 * p2[1] - p3[1]) * t2 + (-p0[1] + 3 * p1[1] - 3 * p2[1] + p3[1]) * t3),
      ]);
    }
  }
  if (!closed) out.push(pts[n - 1]);
  return out;
}

export const MANUAL = {
  frontWheel: { c: [321, 1335], R: 248, rimR: 160, discR: 116, hubR: 24 },
  rearWheel: { c: [1390, 1335], rx: 150, ry: 135, R: 135, rimR: 82 },
  rearInnerFender: [[1400, 1050], [1470, 1040], [1530, 1048], [1580, 1075], [1612, 1120], [1612, 1180], [1590, 1225], [1550, 1245], [1500, 1235], [1450, 1195], [1410, 1140], [1390, 1090]],
  tailBracket: [[1545, 1125], [1600, 1100], [1670, 1105], [1698, 1140], [1692, 1215], [1670, 1250], [1610, 1240], [1560, 1200], [1535, 1165]],
  amber: { c: [1608, 1154], r: 20 },
  motorCover: catmullPts([[1282, 1262], [1296, 1218], [1338, 1190], [1400, 1178], [1452, 1192], [1474, 1232], [1472, 1290], [1442, 1332], [1384, 1352], [1322, 1346], [1290, 1312]], 6, true),
  motorInsert: catmullPts([[1340, 1245], [1378, 1222], [1430, 1232], [1444, 1268], [1414, 1302], [1358, 1302], [1332, 1276]], 6, true),
  stand: [[[1090, 1390], [1060, 1520], [1075, 1560]], [[1045, 1558], [1105, 1560]]],
  headlight: { c: [642, 512], R: 82, lensR: 52, ledR: 57 },
  handlebar: { bar: [[875, 450], [1015, 405]], grip: [[1020, 400], [1150, 425]], lever: [[930, 425], [1000, 450], [1050, 495]] },
  windscreen: [[748, 455], [733, 415], [750, 345], [790, 265], [845, 192], [895, 158], [932, 152], [956, 185], [974, 260], [986, 340], [972, 402], [918, 472], [845, 502], [772, 497]],
  windscreenRed: [[733, 420], [800, 442], [790, 488], [748, 472]],
  mirrors: [
    { c: [807, 70], rx: 30, ry: 52, rot: -0.06, stalk: [[818, 120], [828, 310]] },
    { c: [1062, 112], rx: 52, ry: 72, rot: 0.24, stalk: [[1040, 178], [1008, 330]] },
  ],
  frontFork: [[452, 1140], [335, 1348]],
  emblem: { c: [1316, 962], r: 45 },
};

// ---------- overlay preview rasterizer (half-res) ----------
export function drawManualOverlay(out, w2, h2, S) {
  const setPx = (x, y, col, a = 1) => {
    const ix = Math.round(x / S), iy = Math.round(y / S);
    if (ix < 0 || iy < 0 || ix >= w2 || iy >= h2) return;
    const o = (iy * w2 + ix) * 3;
    out[o] = out[o] * (1 - a) + col[0] * a; out[o + 1] = out[o + 1] * (1 - a) + col[1] * a; out[o + 2] = out[o + 2] * (1 - a) + col[2] * a;
  };
  const line = (a, b, col, w = 4) => {
    const n = Math.ceil(Math.hypot(b[0] - a[0], b[1] - a[1]) / (S * 0.7));
    for (let k = 0; k <= n; k++) {
      const x = a[0] + (b[0] - a[0]) * k / n, y = a[1] + (b[1] - a[1]) * k / n;
      for (let dy = -w / 2; dy <= w / 2; dy += S * 0.7) for (let dx = -w / 2; dx <= w / 2; dx += S * 0.7) setPx(x + dx, y + dy, col, 0.8);
    }
  };
  const polyOut = (pts, col) => { for (let i = 0; i < pts.length; i++) line(pts[i], pts[(i + 1) % pts.length], col, 4); };
  const polyFill = (pts, col, a = 0.35) => {
    let minY = 1e9, maxY = -1e9;
    for (const p of pts) { minY = Math.min(minY, p[1]); maxY = Math.max(maxY, p[1]); }
    const xs = [];
    for (let y = Math.floor(minY / S); y <= Math.ceil(maxY / S); y++) {
      const py = y * S; xs.length = 0;
      for (let i = 0; i < pts.length; i++) {
        const p = pts[i], q = pts[(i + 1) % pts.length];
        if ((p[1] <= py && q[1] > py) || (q[1] <= py && p[1] > py)) xs.push(p[0] + (py - p[1]) * (q[0] - p[0]) / (q[1] - p[1]));
      }
      xs.sort((a, b) => a - b);
      for (let i = 0; i + 1 < xs.length; i += 2) for (let x = Math.ceil(xs[i] / S); x <= Math.floor(xs[i + 1] / S); x++) setPx(x * S, py, col, a);
    }
  };
  const circle = (c, r, col, fill = false, a = 0.35) => {
    if (fill) { for (let y = -r; y <= r; y += S * 0.7) for (let x = -r; x <= r; x += S * 0.7) if (x * x + y * y <= r * r) setPx(c[0] + x, c[1] + y, col, a); }
    const n = Math.ceil(2 * Math.PI * r / (S * 0.7));
    for (let k = 0; k < n; k++) setPx(c[0] + Math.cos(k / n * 6.2831853) * r, c[1] + Math.sin(k / n * 6.2831853) * r, col, 0.9);
  };
  const ellipse = (c, rx, ry, rot, col) => {
    const n = Math.ceil(2 * Math.PI * Math.max(rx, ry) / (S * 0.7));
    const cs = Math.cos(rot), sn = Math.sin(rot);
    for (let k = 0; k < n; k++) {
      const t = k / n * 6.2831853, ex = Math.cos(t) * rx, ey = Math.sin(t) * ry;
      setPx(c[0] + ex * cs - ey * sn, c[1] + ex * sn + ey * cs, col, 0.9);
    }
  };
  const Y = [255, 230, 0];
  const C = [0, 220, 255];
  // wheels
  circle(MANUAL.frontWheel.c, MANUAL.frontWheel.R, Y);
  circle(MANUAL.frontWheel.c, MANUAL.frontWheel.rimR, C);
  circle(MANUAL.rearWheel.c, MANUAL.rearWheel.R, Y);
  circle(MANUAL.rearWheel.c, MANUAL.rearWheel.rimR, C);
  // polygons
  polyFill(MANUAL.rearInnerFender, C); polyOut(MANUAL.rearInnerFender, Y);
  polyFill(MANUAL.tailBracket, C); polyOut(MANUAL.tailBracket, Y);
  circle(MANUAL.amber.c, MANUAL.amber.r, Y, true, 0.5); circle(MANUAL.amber.c, MANUAL.amber.r, C);
  polyFill(MANUAL.motorCover, C); polyOut(MANUAL.motorCover, Y);
  polyFill(MANUAL.motorInsert, [255, 0, 255], 0.4); polyOut(MANUAL.motorInsert, Y);
  for (const seg of MANUAL.stand) for (let i = 0; i + 1 < seg.length; i++) line(seg[i], seg[i + 1], Y, 8);
  circle(MANUAL.headlight.c, MANUAL.headlight.R, Y);
  circle(MANUAL.headlight.c, MANUAL.headlight.ledR, C);
  circle(MANUAL.headlight.c, MANUAL.headlight.lensR, Y);
  line(MANUAL.handlebar.bar[0], MANUAL.handlebar.bar[1], Y, 12);
  line(MANUAL.handlebar.grip[0], MANUAL.handlebar.grip[1], Y, 16);
  for (let i = 0; i + 1 < MANUAL.handlebar.lever.length; i++) line(MANUAL.handlebar.lever[i], MANUAL.handlebar.lever[i + 1], C, 6);
  polyFill(MANUAL.windscreen, C, 0.25); polyOut(MANUAL.windscreen, Y);
  polyFill(MANUAL.windscreenRed, [255, 0, 255], 0.4); polyOut(MANUAL.windscreenRed, Y);
  for (const m of MANUAL.mirrors) {
    ellipse(m.c, m.rx, m.ry, m.rot, Y);
    line(m.stalk[0], m.stalk[1], Y, 8);
  }
  line(MANUAL.frontFork[0], MANUAL.frontFork[1], Y, 12);
  circle(MANUAL.emblem.c, MANUAL.emblem.r, Y);
}
