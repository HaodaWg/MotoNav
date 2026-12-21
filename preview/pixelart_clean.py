# -*- coding: utf-8 -*-
# Clean pixel-art sprite of the scooter (logical grid ~120x96):
#  - shape & shading sampled from scooter_cutout.png (median per cell)
#  - colours snapped to a curated brand palette
#  - front/rear wheels and headlight redrawn as clean ELLIPSES (side-view perspective)
import os, json, sys, math
import numpy as np
from PIL import Image

HERE = os.path.dirname(os.path.abspath(__file__))
TMP = os.environ.get('MOTONAV_TMP', os.path.join(HERE, '_tmp'))
os.makedirs(TMP, exist_ok=True)

GW = int(sys.argv[1]) if len(sys.argv) > 1 else 120

src = Image.open(os.path.join(HERE, 'scooter_cutout.png')).convert('RGBA')
arr = np.array(src)
alpha = arr[:, :, 3]
ys, xs = np.where(alpha > 24)
X0, X1, Y0, Y1 = xs.min(), xs.max() + 1, ys.min(), ys.max() + 1
crop = arr[Y0:Y1, X0:X1]
Hc, Wc = crop.shape[:2]
GH = int(round(Hc * GW / Wc))
sx = Wc / GW; sy = Hc / GH
print('grid', GW, 'x', GH, 'bbox', X0, Y0, X1, Y1)

# ---------- curated palette (name, rgb) ----------
PAL = [
    ('cream',   (241, 230, 208)), ('creamHi', (255, 249, 236)), ('creamSh', (214, 198, 171)),
    ('burg',    (142, 47, 69)),    ('burgHi',  (180, 76, 102)),  ('burgDk',  (100, 31, 48)),
    ('tan',     (199, 163, 122)),  ('tanHi',   (225, 195, 158)), ('tanSh',   (150, 115, 78)),
    ('chrome',  (213, 221, 230)),  ('chromeSh',(136, 148, 162)), ('chromeDk',(86, 97, 112)),
    ('tire',    (21, 23, 27)),     ('dark',    (40, 44, 52)),    ('lens',    (255, 246, 220)),
    ('cyan',    (127, 224, 255)),  ('amber',   (245, 166, 35)),  ('grip',    (138, 112, 88)),
    ('pocket',  (122, 36, 56)),
]
PAL_RGB = np.array([c for _, c in PAL], np.float32)
PAL_IDX = {n: i for i, (n, _) in enumerate(PAL)}

# ---------- sample grid ----------
cov = np.zeros((GH, GW))
rgb = np.zeros((GH, GW, 3), np.float32)
for gy in range(GH):
    a0 = int(gy * Hc / GH); a1 = max(a0 + 1, int((gy + 1) * Hc / GH))
    for gx in range(GW):
        b0 = int(gx * Wc / GW); b1 = max(b0 + 1, int((gx + 1) * Wc / GW))
        cell = crop[a0:a1, b0:b1]
        a = cell[:, :, 3]
        cov[gy, gx] = (a > 96).mean()
        strong = cell[a > 96]
        if len(strong) >= 3:
            rgb[gy, gx] = np.median(strong[:, :3], axis=0)
mask = cov >= 0.40
for _ in range(2):
    nb = np.zeros_like(mask)
    for dy, dx in ((1, 0), (-1, 0), (0, 1), (0, -1)):
        nb |= np.roll(np.roll(mask, dy, 0), dx, 1)
    mask |= (cov >= 0.20) & nb

idx = -np.ones((GH, GW), np.int16)
# nearest curated colour (weighted rgb distance, emphasise saturation)
d = ((rgb[:, :, None, :] - PAL_RGB[None, None, :, :]) ** 2 * np.array([2.0, 3.0, 2.0])).sum(3)
idx[mask] = d.argmin(2)[mask]

def to_photo(gx, gy):
    # cell centre in cutout-photo coordinates
    return X0 + (gx + 0.5) * sx, Y0 + (gy + 0.5) * sy

def cell_of(px, py):
    return (px - X0) / sx, (py - Y0) / sy

# ---------- redraw wheels & headlight as ellipses ----------
# photo coords measured earlier
WHEELS = [
    # front: c (321,1335), R 248 -> ellipse (side-view perspective: slightly flatter)
    {'c': (321, 1335), 'rx': 248, 'ry': 218, 'rim': 0.66, 'spokes': 8},
    # rear: c (1390,1335), measured ellipse rx 150 ry 135
    {'c': (1390, 1335), 'rx': 150, 'ry': 135, 'rim': 0.64, 'spokes': 6},
]
for w in WHEELS:
    cx, cy = cell_of(*w['c'])
    rx = w['rx'] / sx; ry = w['ry'] / sy
    for gy in range(GH):
        for gx in range(GW):
            u = ((gx + 0.5 - cx) / rx); v = ((gy + 0.5 - cy) / ry)
            dd = math.hypot(u, v)
            if dd <= 1.0:
                if dd > w['rim']:
                    idx[gy][gx] = PAL_IDX['tire']
                    # subtle tread highlight near outer edge (alternating)
                    ang = math.atan2(v, u)
                    if dd > 0.9 and int((ang + math.pi) / (2 * math.pi) * 24) % 2 == 0:
                        idx[gy][gx] = PAL_IDX['dark']
                else:
                    # rim ring
                    if dd > w['rim'] * 0.86:
                        idx[gy][gx] = PAL_IDX['chrome']
                    elif dd > w['rim'] * 0.70:
                        idx[gy][gx] = PAL_IDX['chromeSh']
                    elif dd > w['rim'] * 0.42:
                        # spokes on dark disc
                        ang = math.atan2(v, u)
                        step = 2 * math.pi / w['spokes']
                        fr = abs(((ang + math.pi) % step) - step / 2) / (step / 2)  # 0 at spoke centre
                        # spoke angular width shrinks inward
                        if fr < 0.26 and dd > 0.2:
                            idx[gy][gx] = PAL_IDX['chrome']
                        else:
                            idx[gy][gx] = PAL_IDX['dark']
                    elif dd > 0.16:
                        idx[gy][gx] = PAL_IDX['chromeSh'] if dd > 0.3 else PAL_IDX['chromeDk']
                    else:
                        idx[gy][gx] = PAL_IDX['chrome']
            elif dd <= 1.12 and (gy, gx) in [None]:
                pass

# headlight: ellipse (slightly wider than tall, small tilt feel)
HC = (642, 512)
# measured outer R 82; draw ellipse rx 84, ry 70 (side-view perspective)
hl_cx, hl_cy = cell_of(*HC)
hl_rx = 84 / sx; hl_ry = 68 / sy
for gy in range(GH):
    for gx in range(GW):
        u = (gx + 0.5 - hl_cx) / hl_rx; v = (gy + 0.5 - hl_cy) / hl_ry
        dd = math.hypot(u, v)
        if dd <= 1.0:
            if dd > 0.80:
                idx[gy][gx] = PAL_IDX['chrome']
            elif dd > 0.66:
                idx[gy][gx] = PAL_IDX['chromeSh']
            elif dd > 0.50:
                idx[gy][gx] = PAL_IDX['cyan']
            elif dd > 0.20:
                idx[gy][gx] = PAL_IDX['lens']
            else:
                idx[gy][gx] = PAL_IDX['creamHi'] if (u + v) < 0.2 else PAL_IDX['lens']

# amber lamp as small ellipse (photo 1608,1154 r~18)
ax, ay = cell_of(1608, 1154)
for gy in range(GH):
    for gx in range(GW):
        u = (gx + 0.5 - ax) / (16 / sx); v = (gy + 0.5 - ay) / (14 / sy)
        if u * u + v * v <= 1.0:
            idx[gy][gx] = PAL_IDX['amber']

# ---------- compose RGBA ----------
out = np.zeros((GH, GW, 4), np.uint8)
out[:, :, :3] = PAL_RGB.astype(np.uint8)[np.clip(idx, 0, len(PAL) - 1)]
out[mask | (idx >= 0), 3] = 255
# make sure wheels/headlight cells are opaque even if outside mask
vis = (idx >= 0)
out[vis, 3] = 255
# transparent cells must not show palette colour
out[~vis & ~mask, :3] = 0
out[~vis & ~mask, 3] = 0
out[vis] = 0
out = np.zeros((GH, GW, 4), np.uint8)
opaque = mask.copy()
for w in WHEELS:
    cx, cy = cell_of(*w['c']); rx = w['rx'] / sx; ry = w['ry'] / sy
    for gy in range(GH):
        for gx in range(GW):
            if math.hypot((gx + 0.5 - cx) / rx, (gy + 0.5 - cy) / ry) <= 1.0: opaque[gy][gx] = True
for gy in range(GH):
    for gx in range(GW):
        if math.hypot((gx + 0.5 - hl_cx) / hl_rx, (gy + 0.5 - hl_cy) / hl_ry) <= 1.0: opaque[gy][gx] = True
if math.hypot((0.5 - 0), (0.5 - 0)) >= 0:
    pass
# amber opaque
for gy in range(GH):
    for gx in range(GW):
        u = (gx + 0.5 - ax) / (16 / sx); v = (gy + 0.5 - ay) / (14 / sy)
        if u * u + v * v <= 1.0: opaque[gy][gx] = True
out[opaque, :3] = PAL_RGB.astype(np.uint8)[np.clip(idx, 0, len(PAL) - 1)][opaque]
out[opaque, 3] = 255

Image.fromarray(out, 'RGBA').save(os.path.join(HERE, f'pixel_art_scooter_{GW}.png'))
SC = 6
big = np.repeat(np.repeat(out, SC, 0), SC, 1)
a = big[:, :, 3:4].astype(np.float32) / 255
bg = np.zeros((GH * SC, GW * SC, 3), np.float32); bg[:] = (14, 16, 20)
comp = (big[:, :, :3] * a + bg * (1 - a)).astype(np.uint8)
Image.fromarray(comp).save(os.path.join(TMP, f'pixel_art_{GW}_view.png'))
Image.fromarray(comp).save(os.path.join(HERE, f'pixel_art_scooter_{GW}_preview.png'))
bg2 = np.zeros_like(bg); bg2[:] = (60, 210, 60)
Image.fromarray((big[:, :, :3] * a + bg2 * (1 - a)).astype(np.uint8)).save(os.path.join(TMP, f'pixel_art_{GW}_green.png'))
# view at 4x
small = Image.fromarray(out, 'RGBA').resize((GW * 4, GH * 4), Image.NEAREST)
b = Image.new('RGBA', small.size, (14, 16, 20, 255)); b.alpha_composite(small)
b.convert('RGB').save(os.path.join(TMP, f'pixel_art_{GW}_view4.png'))

json.dump({
    'width': GW, 'height': GH,
    'palette': [[int(c) for c in p] for _, p in PAL],
    'rows': idx.astype(int).tolist(),
}, open(os.path.join(HERE, f'pixel_art_scooter_{GW}.json'), 'w'))
print('saved pixel_art_scooter_%d.png/.json' % GW)
