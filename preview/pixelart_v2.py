# -*- coding: utf-8 -*-
# Pixel-art scooter v2: 240x192 logical grid
#  - body shading from scooter_cutout.png snapped to curated palette
#  - headlight: tilted vertical ELLIPSE (measured from photo)
#  - wheels: visibly flattened ELLIPSES (wider than tall), rear wheel enlarged
#  - Aima AA emblem redrawn crisply; fork / amber lamp redrawn
import os, json, sys, math
import numpy as np
from PIL import Image

HERE = os.path.dirname(os.path.abspath(__file__))
TMP = os.environ.get('MOTONAV_TMP', os.path.join(HERE, '_tmp'))
os.makedirs(TMP, exist_ok=True)
GW = int(sys.argv[1]) if len(sys.argv) > 1 else 240

# ---------- load cutout ----------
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

# ---------- curated palette ----------
PAL = [
    ('cream',    (241, 230, 208)), ('creamHi', (255, 251, 240)), ('creamSh', (212, 196, 170)),
    ('creamDk',  (166, 148, 122)), ('creamCool', (196, 200, 196)),
    ('burg',     (142, 47, 69)),   ('burgHi',  (180, 76, 102)),  ('burgSh',  (104, 34, 52)),
    ('pocket',   (122, 36, 56)),
    ('tan',      (199, 163, 122)), ('tanHi',   (225, 195, 158)), ('tanSh',   (150, 115, 78)),
    ('tanGrey',  (170, 158, 140)),
    ('chrome',   (216, 224, 233)), ('chromeHi',(250, 252, 255)), ('chromeSh',(136, 148, 162)),
    ('chromeDk', (84, 95, 110)),
    ('tire',     (22, 24, 28)),    ('tireHi',  (52, 56, 64)),    ('dark',    (36, 40, 48)),
    ('lens',     (255, 246, 220)), ('cyan',    (127, 224, 255)),  ('glass',   (176, 196, 208)),
    ('amber',    (245, 166, 35)),  ('grip',    (138, 112, 88)),   ('white',   (245, 245, 242)),
]
PAL_RGB = np.array([c for _, c in PAL], np.float32)
PI = {n: i for i, (n, _) in enumerate(PAL)}

# ---------- sample cell colours from cutout ----------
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
        if len(strong) >= 2:
            rgb[gy, gx] = np.median(strong[:, :3], axis=0)
mask = cov >= 0.40
for _ in range(2):
    nb = np.zeros_like(mask)
    for dy, dx in ((1, 0), (-1, 0), (0, 1), (0, -1)):
        nb |= np.roll(np.roll(mask, dy, 0), dx, 1)
    mask |= (cov >= 0.18) & nb

wts = np.array([2.0, 3.0, 2.2], np.float32)
d = ((rgb[:, :, None, :] - PAL_RGB[None, None, :, :]) ** 2 * wts).sum(3)
idx = -np.ones((GH, GW), np.int16)
opaque = mask.copy()

# region-specific palette families (prevents e.g. burgundy fender highlights turning brown/tan)
FAM = {
    'burg':  [PI['burg'], PI['burgHi'], PI['burgSh'], PI['pocket']],
    'tan':   [PI['tan'], PI['tanHi'], PI['tanSh'], PI['tanGrey'], PI['creamHi']],
    'cream': [PI['cream'], PI['creamHi'], PI['creamSh'], PI['creamDk'], PI['creamCool'], PI['chrome'], PI['chromeHi'], PI['chromeSh'], PI['chromeDk'], PI['glass']],
    'dark':  [PI['tire'], PI['tireHi'], PI['dark'], PI['chromeDk'], PI['chromeSh'], PI['amber'], PI['creamHi'], PI['burgSh']],
}

def cell_of(px, py):
    return (px - X0) / sx, (py - Y0) / sy

def point_in_poly(px, py, poly):
    inside = False
    n = len(poly)
    for i in range(n):
        x1, y1 = poly[i]; x2, y2 = poly[(i + 1) % n]
        if ((y1 > py) != (y2 > py)) and (px < (x2 - x1) * (py - y1) / (y2 - y1 + 1e-12) + x1):
            inside = not inside
    return inside

# ---------- protected regions (sampled colours kept: body panels over wheels) ----------
import cv2
traced = {p['name']: p['poly'] for p in json.load(open(os.path.join(HERE, 'traced_parts.json'), encoding='utf-8'))}
manual = json.load(open(os.path.join(HERE, 'manual_shapes.json'), encoding='utf-8'))

def raster_poly(poly):
    m = np.zeros((GH, GW), np.uint8)
    pts = np.array([[(x - X0) / sx * 16, (y - Y0) / sy * 16] for x, y in poly], np.int32)
    cv2.fillPoly(m, [pts], 1, lineType=cv2.LINE_8, shift=4)
    return m.astype(bool)

# NOTE: the protruding black mudguard tail / taillight bracket behind the rear wheel is intentionally
# NOT protected here, so it gets trimmed away in the pixel art (it looked like a black slab).
prot_polys = []
for n in ('fender', 'stripe', 'shieldFront', 'cream', 'bucketFront', 'panel', 'boxshell',
          'seatMain', 'seatRear', 'boxLid', 'pocket', 'cap'):
    if n in traced:
        prot_polys.append(traced[n])
for n in ('motorCover', 'motorInsert', 'windscreen', 'windscreenRed'):
    prot_polys.append(manual[n])

protected = np.zeros((GH, GW), bool)
for poly in prot_polys:
    protected |= raster_poly(poly)

m_burg = np.zeros((GH, GW), bool)
for n in ('fender', 'stripe', 'panel', 'boxshell', 'pocket'):
    if n in traced: m_burg |= raster_poly(traced[n])
m_tan = np.zeros((GH, GW), bool)
for n in ('boxLid', 'seatMain', 'seatRear'):
    if n in traced: m_tan |= raster_poly(traced[n])
m_cream = np.zeros((GH, GW), bool)
for n in ('cream', 'bucketFront', 'shieldFront'):
    if n in traced: m_cream |= raster_poly(traced[n])
# the burgundy U-shaped pocket cut into the top-box leather cushion must stay burgundy (C-shaped cushion)
m_pocket = raster_poly(traced['pocket']) if 'pocket' in traced else np.zeros((GH, GW), bool)
family = [[None] * GW for _ in range(GH)]
for gy in range(GH):
    for gx in range(GW):
        if m_pocket[gy, gx]: family[gy][gx] = 'burg'   # pocket cavity inside the cushion
        elif m_tan[gy, gx]: family[gy][gx] = 'tan'     # leather cushion over the red box shell
        elif m_burg[gy, gx]: family[gy][gx] = 'burg'   # box shell is red overall
        elif m_cream[gy, gx]: family[gy][gx] = 'cream'

# map sampled colours to palette (full palette or family-restricted)
for gy in range(GH):
    for gx in range(GW):
        if not mask[gy, gx]: continue
        fam = family[gy][gx]
        dd = d[gy, gx]
        if fam is None:
            idx[gy, gx] = int(dd.argmin())
        else:
            allowed = FAM[fam]
            best = min(allowed, key=lambda i: dd[i])
            idx[gy, gx] = best
# dark shadow cells inside burgundy parts -> dark burgundy instead of pure black
for gy in range(GH):
    for gx in range(GW):
        if not mask[gy, gx]: continue
        px = X0 + (gx + 0.5) * sx; py = Y0 + (gy + 0.5) * sy
        blackish = idx[gy, gx] in (PI['tire'], PI['dark'], PI['tireHi'])
        in_gap = 1060 <= px <= 1390 and 1060 <= py <= 1235
        if not blackish and not (in_gap and py >= 1150 and idx[gy, gx] in (PI['pocket'], PI['burgSh'])):
            continue
        if 375 <= px <= 575 and 865 <= py <= 985:          # front-left seam
            idx[gy, gx] = PI['burgSh']
        elif in_gap:                                       # bucket underside / gap -> bucket (burgundy) colour
            idx[gy, gx] = PI['burg']
        elif 1740 <= px <= 2096 and 704 <= py <= 800:      # top box bottom strip
            idx[gy, gx] = PI['burgSh']
# front fender: brown/tan highlight on its upper rim -> red (burgundy highlight)
for gy in range(GH):
    for gx in range(GW):
        if not mask[gy, gx]: continue
        px = X0 + (gx + 0.5) * sx; py = Y0 + (gy + 0.5) * sy
        if 140 <= px <= 405 and 918 <= py <= 1120:
            if idx[gy, gx] in (PI['tan'], PI['tanHi'], PI['tanSh'], PI['tanGrey'], PI['grip'], PI['cream'], PI['creamSh'], PI['creamHi'], PI['creamCool']):
                idx[gy, gx] = PI['burgHi']
            elif idx[gy, gx] == PI['creamDk']:
                idx[gy, gx] = PI['burg']
# lower front face + footboard front-side guard: use the SAME colours as the front panel (leg shield)
# front panel in this pixel art is light cool cream -> chrome / creamCool, with creamSh in shadow.
PANEL_LIKE = set([PI['tan'], PI['tanHi'], PI['tanSh'], PI['tanGrey'], PI['grip'], PI['cream'], PI['creamHi'],
                  PI['creamSh'], PI['creamDk'], PI['creamCool'], PI['chrome'], PI['chromeHi'], PI['chromeSh'],
                  PI['chromeDk'], PI['glass'], PI['white']])
for gy in range(GH):
    for gx in range(GW):
        if not opaque[gy, gx]: continue
        px = X0 + (gx + 0.5) * sx; py = Y0 + (gy + 0.5) * sy
        if 535 <= px <= 1420 and 1012 <= py <= 1500 and px < 860 and idx[gy, gx] in PANEL_LIKE:
            m = float(rgb[gy, gx].mean())
            idx[gy, gx] = PI['chrome'] if m > 170 else (PI['creamCool'] if m > 134 else PI['creamSh'])
# footboard underside shadow: cool grey cells -> brown (rear half)
for gy in range(GH):
    for gx in range(GW):
        if not opaque[gy, gx]: continue
        px = X0 + (gx + 0.5) * sx; py = Y0 + (gy + 0.5) * sy
        if 945 <= px <= 1085 and 1292 <= py <= 1390 and idx[gy, gx] in (PI['chromeSh'], PI['chromeDk'], PI['chrome'], PI['glass'], PI['creamCool']):
            idx[gy, gx] = (PI['creamSh'] if float(rgb[gy, gx].mean()) > 142 else PI['creamDk']) if px < 860 else PI['creamDk']
# bottom rim of the footboard: no stray cool-grey pixels (front half cream shadow, rear half brown)
for gy in range(GH):
    for gx in range(GW):
        if not opaque[gy, gx]: continue
        px = X0 + (gx + 0.5) * sx; py = Y0 + (gy + 0.5) * sy
        if 560 <= px <= 1210 and 1328 <= py <= 1468 and idx[gy, gx] in (PI['chrome'], PI['chromeHi'], PI['chromeSh'], PI['chromeDk'], PI['glass'], PI['creamCool'], PI['tanGrey'], PI['grip']):
            idx[gy, gx] = PI['creamSh'] if px < 860 else PI['creamDk']

# ---------- top box: red overall, leather backrest = downward-opening C shape (not merged with rear seat) ----------
C_POLY = [[1625, 415], [1670, 407], [1720, 415], [1770, 436], [1800, 465], [1815, 505], [1820, 560],
          [1818, 610], [1805, 650], [1790, 695], [1770, 722], [1735, 735], [1715, 722], [1712, 690],
          [1708, 650], [1710, 615], [1697, 590], [1675, 578], [1650, 580], [1632, 594], [1620, 618],
          [1608, 642], [1596, 660], [1585, 668], [1560, 668], [1538, 655], [1531, 625], [1538, 585],
          [1555, 540], [1580, 490], [1602, 447]]
TAN_SET = (PI['tan'], PI['tanHi'], PI['tanSh'], PI['tanGrey'])
# visible part of the rear seat (in front of / below the cushion); everything else in the box ROI is box shell
SEAT_VIS = [[1400, 862], [1430, 720], [1470, 690], [1510, 658], [1548, 660], [1585, 683],
            [1620, 708], [1660, 733], [1700, 750], [1735, 764], [1760, 780], [1770, 862]]
# 1) old solid tan cushion -> red box shell (arch interior and right side become red)
for gy in range(GH):
    py = Y0 + (gy + 0.5) * sy
    if py < 375 or py > 860: continue
    for gx in range(GW):
        px = X0 + (gx + 0.5) * sx
        if px < 1495 or px > 2060: continue
        if not opaque[gy, gx]: continue
        if idx[gy, gx] in TAN_SET and not point_in_poly(px, py, SEAT_VIS):
            m = float(rgb[gy, gx].mean())
            idx[gy, gx] = PI['burgHi'] if m > 150 else (PI['burgSh'] if m < 88 else PI['burg'])
# 2) draw the C-shaped leather backrest (opening downward)
c_mask = np.zeros((GH, GW), bool)
for gy in range(GH):
    py = Y0 + (gy + 0.5) * sy
    if py < 400 or py > 745: continue
    for gx in range(GW):
        px = X0 + (gx + 0.5) * sx
        if px < 1525 or px > 1825: continue
        if point_in_poly(px, py, C_POLY):
            c_mask[gy, gx] = True
            opaque[gy, gx] = True
            m = float(rgb[gy, gx].mean())
            idx[gy, gx] = PI['tanHi'] if m > 168 else (PI['tan'] if m > 122 else PI['tanSh'])
# 3) separation outline: darken cells touching the cushion (esp. against the rear seat below)
for gy in range(GH):
    for gx in range(GW):
        if c_mask[gy, gx] or not opaque[gy, gx]: continue
        near = False
        for dy, dx in ((1, 0), (-1, 0), (0, 1), (0, -1)):
            ny, nx = gy + dy, gx + dx
            if 0 <= ny < GH and 0 <= nx < GW and c_mask[ny, nx]: near = True; break
        if near and idx[gy, gx] in (PI['tan'], PI['tanHi'], PI['tanGrey'], PI['creamHi'], PI['creamSh']):
            idx[gy, gx] = PI['tanSh']

# ---------- tail body triangle below rear seat + top box bottom cleanup ----------
TAIL_TRI = [[1442, 842], [1520, 850], [1630, 846], [1690, 842], [1722, 860], [1728, 890], [1715, 908],
            [1660, 932], [1600, 952], [1530, 972], [1470, 990], [1438, 965], [1436, 900]]
INSERT_POLY = [[1503, 872], [1530, 862], [1640, 855], [1655, 875], [1650, 900], [1570, 928], [1512, 948], [1495, 915]]
TAIL_GREY = set([PI[n] for n in ('tan', 'tanHi', 'tanSh', 'tanGrey', 'grip', 'chrome', 'chromeSh', 'chromeDk', 'glass', 'dark', 'tire', 'tireHi')])
for gy in range(GH):
    py = Y0 + (gy + 0.5) * sy
    if py < 835 or py > 995: continue
    for gx in range(GW):
        px = X0 + (gx + 0.5) * sx
        if px < 1430 or px > 1735: continue
        if point_in_poly(px, py, INSERT_POLY):
            opaque[gy, gx] = True
            m = float(rgb[gy, gx].mean())
            idx[gy, gx] = PI['cream'] if m > 110 else PI['creamSh']
        elif point_in_poly(px, py, TAIL_TRI):
            opaque[gy, gx] = True
            m = float(rgb[gy, gx].mean())
            if idx[gy, gx] not in (PI['burg'], PI['burgHi'], PI['burgSh'], PI['pocket']):
                idx[gy, gx] = PI['burgHi'] if m > 140 else (PI['burgSh'] if m < 75 else PI['burg'])
# top box bottom: wipe grey noise (red shell instead), draw clean silver chrome strip
BOX_BOT_GREY = set([PI[n] for n in ('chrome', 'chromeHi', 'chromeSh', 'chromeDk', 'glass', 'creamCool', 'tanGrey', 'grip', 'creamDk', 'creamSh', 'cream', 'tan', 'tanSh', 'dark', 'tire', 'tireHi')])
SA, SB = (1852.0, 734.0), (2042.0, 697.0)
svx, svy = SB[0] - SA[0], SB[1] - SA[1]; slen2 = svx * svx + svy * svy
for gy in range(GH):
    py = Y0 + (gy + 0.5) * sy
    if py < 660 or py > 808: continue
    for gx in range(GW):
        px = X0 + (gx + 0.5) * sx
        if px < 1760 or px > 2060: continue
        t = max(0.0, min(1.0, ((px - SA[0]) * svx + (py - SA[1]) * svy) / slen2))
        d = math.hypot(px - (SA[0] + t * svx), py - (SA[1] + t * svy))
        if t > 0.001 and t < 0.999 and d <= 8.0:
            opaque[gy, gx] = True
            idx[gy, gx] = PI['chromeHi'] if d <= 3.0 else (PI['chrome'] if d <= 5.8 else PI['chromeSh'])
        elif opaque[gy, gx] and idx[gy, gx] in BOX_BOT_GREY:
            m = float(rgb[gy, gx].mean())
            idx[gy, gx] = PI['burgHi'] if m > 145 else (PI['burgSh'] if m < 75 else PI['burg'])

# ---------- front fender: snap to the smooth traced polygon outline, keep the silver pyramid highlight ----------
if 'fender' in traced:
    m_fender = raster_poly(traced['fender'])
    other_prot = np.zeros((GH, GW), bool)
    for poly in prot_polys:
        if poly is traced['fender']: continue
        other_prot |= raster_poly(poly)
    BURG_SET = (PI['burg'], PI['burgHi'], PI['burgSh'], PI['pocket'])
    for gy in range(GH):
        py = Y0 + (gy + 0.5) * sy
        if py < 895 or py > 1345: continue
        for gx in range(GW):
            px = X0 + (gx + 0.5) * sx
            if px < 125 or px > 615: continue
            if m_fender[gy, gx]:
                opaque[gy, gx] = True
                if idx[gy, gx] not in BURG_SET:
                    sm = float(rgb[gy, gx].mean())
                    if py < 1010 or sm > 150: idx[gy, gx] = PI['burgHi']
                    elif sm < 70: idx[gy, gx] = PI['burgSh']
                    else: idx[gy, gx] = PI['burg']
            else:
                # remove any stray pixels outside the smooth fender silhouette (jagged rim, leftover highlight dots)
                if (not other_prot[gy, gx]) and opaque[gy, gx]:
                    opaque[gy, gx] = False; idx[gy, gx] = -1
    # silver pyramid-shaped highlight on the FRONT-top of the fender (moved forward along the front curve)
    triA, triB, triC = (214.0, 1058.0), (276.0, 1024.0), (276.0, 1066.0)
    def in_tri(px, py):
        def sgn(p, q, r): return (p[0] - r[0]) * (q[1] - r[1]) - (q[0] - r[0]) * (p[1] - r[1])
        d1 = sgn((px, py), triA, triB); d2 = sgn((px, py), triB, triC); d3 = sgn((px, py), triC, triA)
        neg = (d1 < 0) or (d2 < 0) or (d3 < 0); pos = (d1 > 0) or (d2 > 0) or (d3 > 0)
        return not (neg and pos)
    for gy in range(GH):
        py = Y0 + (gy + 0.5) * sy
        if py < 1014 or py > 1076: continue
        for gx in range(GW):
            px = X0 + (gx + 0.5) * sx
            if px < 200 or px > 288: continue
            if in_tri(px, py):
                opaque[gy, gx] = True
                # silver gradient: bright white near the top/right, chrome silver below
                idx[gy, gx] = PI['white'] if (py < 1044 or px > 264) else PI['chromeHi']

# ---------- wheels as mild vertical ellipses (左右扁, low eccentricity) ----------
# front & rear sizes brought closer together; front tucked under fender, rear under body+motor cover.
WHEELS = [
    {'c': (358, 1332), 'rx': 196, 'ry': 222, 'rim': 0.64, 'spokes': 8, 'bbox': (60, 1075, 610, 1600)},
    {'c': (1435, 1328), 'rx': 172, 'ry': 194, 'rim': 0.66, 'spokes': 6, 'bbox': (1150, 1010, 1780, 1580)},
]
wheel_cells = np.zeros((GH, GW), bool)

def paint_wheel(w):
    cx, cy = cell_of(*w['c'])
    rx = w['rx'] / sx; ry = w['ry'] / sy
    x0c, y0c = w['bbox'][0], w['bbox'][1]
    for gy in range(GH):
        py = Y0 + (gy + 0.5) * sy
        if py < w['bbox'][1] or py > w['bbox'][3]: continue
        for gx in range(GW):
            px = X0 + (gx + 0.5) * sx
            if px < w['bbox'][0] or px > w['bbox'][2]: continue
            if protected[gy, gx]:
                continue
            u = (gx + 0.5 - cx) / rx; v = (gy + 0.5 - cy) / ry
            dd = math.hypot(u, v)
            wheel_cells[gy, gx] = True
            if dd > 1.0:
                # keep sampled body-shadow pixels in the bucket-underside gap (not part of the wheel)
                if 1060 <= px <= 1390 and 1060 <= py <= 1235:
                    wheel_cells[gy, gx] = False
                    continue
                opaque[gy, gx] = False; idx[gy, gx] = -1
                continue
            opaque[gy, gx] = True
            if dd > w['rim']:
                # tyre
                col = PI['tire']
                if dd > 0.90:
                    ang = math.atan2(v, u)
                    if int((ang + math.pi) / (2 * math.pi) * 28) % 2 == 0:
                        col = PI['tireHi']
                idx[gy, gx] = col
            elif dd > w['rim'] * 0.86:
                idx[gy, gx] = PI['chrome']
            elif dd > w['rim'] * 0.72:
                idx[gy, gx] = PI['chromeSh']
            else:
                ang = math.atan2(v, u)
                step = 2 * math.pi / w['spokes']
                fr = abs(((ang + math.pi) % step) - step / 2) / (step / 2)
                if fr < 0.24 and dd > 0.18:
                    idx[gy, gx] = PI['chrome']
                elif dd > 0.42:
                    idx[gy, gx] = PI['dark']
                elif dd > 0.16:
                    idx[gy, gx] = PI['chromeSh'] if dd > 0.28 else PI['chromeDk']
                else:
                    idx[gy, gx] = PI['chrome']
for w in WHEELS:
    paint_wheel(w)

# ---------- rear mudguard / fender: clean dark arc hugging the top of the rear wheel ----------
if True:
    rw = WHEELS[1]
    fcx, fcy = cell_of(*rw['c'])
    frx = rw['rx'] / sx; fry = rw['ry'] / sy
    for gy in range(GH):
        py = Y0 + (gy + 0.5) * sy
        if py < rw['c'][1] - rw['ry'] - 40 or py > rw['c'][1] + 30: continue
        for gx in range(GW):
            px = X0 + (gx + 0.5) * sx
            if px < rw['c'][0] - rw['rx'] - 40 or px > rw['c'][0] + rw['rx'] + 40: continue
            if protected[gy, gx]: continue
            u = (gx + 0.5 - fcx) / frx; v = (gy + 0.5 - fcy) / fry
            dd = math.hypot(u, v)
            ang = math.atan2(v, u)  # upper half: -pi..0
            if 1.0 <= dd <= 1.16 and -3.05 <= ang <= -0.10:
                opaque[gy, gx] = True
                if dd > 1.125:
                    idx[gy, gx] = PI['chromeDk']   # outer edge for definition
                elif dd > 1.085 and -2.45 <= ang <= -0.65:
                    idx[gy, gx] = PI['chromeSh']   # glossy top highlight
                elif dd > 1.045:
                    idx[gy, gx] = PI['tireHi']     # fender body (dark grey, distinct from tyre)
                else:
                    idx[gy, gx] = PI['dark']       # inner lip

# front fork (chrome tube) over the front wheel
for gy in range(GH):
    py = Y0 + (gy + 0.5) * sy
    for gx in range(GW):
        px = X0 + (gx + 0.5) * sx
        ax, ay, bx, by = 452, 1140, 335, 1348
        vx, vy = bx - ax, by - ay
        t = max(0, min(1, ((px - ax) * vx + (py - ay) * vy) / (vx * vx + vy * vy)))
        dist = math.hypot(px - (ax + t * vx), py - (ay + t * vy))
        if dist < 11 and not protected[gy, gx] and wheel_cells[gy, gx]:
            opaque[gy, gx] = True
            idx[gy, gx] = PI['chrome'] if dist < 5 else PI['chromeSh']

# ---------- headlight: tilted vertical ellipse (top leans right), bright lens + glow ----------
HC = (630, 512)
hl_cx, hl_cy = cell_of(*HC)
hl_rx = 64 / sx; hl_ry = 86 / sy
HL_ROT = math.radians(9.0)  # top to the right
cs, sn = math.cos(HL_ROT), math.sin(HL_ROT)
LIGHTEN = {
    PI['glass']: PI['white'], PI['cyan']: PI['white'], PI['chrome']: PI['chromeHi'],
    PI['chromeSh']: PI['chrome'], PI['chromeDk']: PI['chromeSh'], PI['cream']: PI['creamHi'],
    PI['creamSh']: PI['cream'], PI['creamDk']: PI['creamSh'], PI['dark']: PI['chromeSh'],
}
hl_dd = np.full((GH, GW), 9.0)
for gy in range(GH):
    for gx in range(GW):
        dx = gx + 0.5 - hl_cx; dy = gy + 0.5 - hl_cy
        u = (dx * cs + dy * sn) / hl_rx
        v = (-dx * sn + dy * cs) / hl_ry
        dd = math.hypot(u, v)
        hl_dd[gy, gx] = dd
        if dd <= 1.0:
            opaque[gy, gx] = True
            if dd > 0.82:
                idx[gy, gx] = PI['chromeHi'] if (u + v) < 0.35 else PI['chrome']
            elif dd > 0.66:
                idx[gy, gx] = PI['chromeSh']
            elif dd > 0.56:
                idx[gy, gx] = PI['white']
            elif dd > 0.44:
                idx[gy, gx] = PI['cyan']
            elif dd > 0.22:
                idx[gy, gx] = PI['lens'] if (u - v) > 0.15 else PI['creamHi']
            else:
                idx[gy, gx] = PI['white']
        elif dd <= 1.42:
            # glow halo: brighten surrounding opaque cells, add sparse glow pixels on dark background
            if opaque[gy, gx] and idx[gy, gx] >= 0:
                cur = int(idx[gy, gx])
                if cur in LIGHTEN:
                    idx[gy, gx] = LIGHTEN[cur]
            elif (not opaque[gy, gx]) and dd <= 1.22 and ((gx + gy) % 2 == 0):
                opaque[gy, gx] = True
                idx[gy, gx] = PI['glass'] if dd > 1.1 else PI['creamHi']
# bright star highlight on the lens (upper-left of ellipse)
for (du, dv, col) in [(-0.18, -0.26, 'white'), (-0.10, -0.30, 'creamHi'), (-0.24, -0.18, 'creamHi')]:
    gx = int(round(hl_cx + du * hl_rx)); gy = int(round(hl_cy + dv * hl_ry))
    if 0 <= gy < GH and 0 <= gx < GW:
        idx[gy, gx] = PI[col]; opaque[gy, gx] = True

# ---------- Aima AA emblem (clear pixel logo: chrome ring, dark field, bright AA) ----------
EC = (1316, 962)
ex, ey = cell_of(*EC)
EM_R = 7.0  # cells
for gy in range(GH):
    for gx in range(GW):
        dx = gx + 0.5 - ex; dy = gy + 0.5 - ey
        d = math.hypot(dx, dy)
        if d <= EM_R + 0.7:
            opaque[gy, gx] = True
            if d > EM_R - 0.6:
                idx[gy, gx] = PI['chrome']
            elif d > EM_R - 1.3:
                idx[gy, gx] = PI['chromeSh']
            else:
                idx[gy, gx] = PI['pocket']   # dark burgundy field

# double-A monogram in bright silver/white on the dark field
def seg_cells(p, q, thick, out):
    n = 24
    for i in range(n + 1):
        t = i / n
        px = p[0] + (q[0] - p[0]) * t; py = p[1] + (q[1] - p[1]) * t
        gy0 = max(0, int(ey + py - thick - 2)); gy1 = min(GH - 1, int(ey + py + thick + 2))
        gx0 = max(0, int(ex + px - thick - 2)); gx1 = min(GW - 1, int(ex + px + thick + 2))
        for gy in range(gy0, gy1 + 1):
            for gx in range(gx0, gx1 + 1):
                if math.hypot(gx + 0.5 - ex - px, gy + 0.5 - ey - py) <= thick:
                    out.add((gy, gx))
aa = set()
sw = 0.58
# left A
seg_cells((-3.1, -3.4), (-5.1, 3.2), sw, aa)
seg_cells((-3.1, -3.4), (-1.1, 3.2), sw, aa)
seg_cells((-4.6, 1.0), (-1.6, 1.0), sw, aa)
# right A (shares the middle stroke visually, like the Aima double-A monogram)
seg_cells((3.1, -3.4), (1.1, 3.2), sw, aa)
seg_cells((3.1, -3.4), (5.1, 3.2), sw, aa)
seg_cells((1.6, 1.0), (4.6, 1.0), sw, aa)
for (gy, gx) in aa:
    d = math.hypot(gx + 0.5 - ex, gy + 0.5 - ey)
    if d < EM_R - 1.5:
        idx[gy, gx] = PI['creamHi']
        opaque[gy, gx] = True

# ("Classical" script hint removed: it read as unexplained white lines at this pixel size)

# amber lamp omitted: the taillight bracket behind the rear wheel was trimmed away

# ---------- straighten the bumpy bottom edge of the footboard / lower body ----------
# straight line in cell space from (gx 78, gy 170) to (gx 134, gy 163)
BODY_WARM = set([PI[n] for n in ('cream', 'creamHi', 'creamSh', 'creamDk', 'creamCool', 'tan', 'tanHi', 'tanSh', 'tanGrey')])
GREYISH = set([PI[n] for n in ('chrome', 'chromeHi', 'chromeSh', 'chromeDk', 'glass', 'creamCool', 'tanGrey', 'grip', 'dark', 'tire', 'tireHi')])
for gx in range(78, 135):
    yb = int(round(170.0 - (gx - 78) * (7.0 / 57.0)))
    px_c = X0 + (gx + 0.5) * sx
    # clear downward bumps below the line (keep dark stand pixels; stand is redrawn later)
    for gy in range(yb + 1, min(GH, yb + 8)):
        if opaque[gy, gx] and idx[gy, gx] in BODY_WARM:
            opaque[gy, gx] = False; idx[gy, gx] = -1
    # fill the bottom row if it's missing (copy colour from the nearest opaque cell above)
    if not opaque[yb, gx]:
        src = None
        for gy in range(yb - 1, max(-1, yb - 4), -1):
            if opaque[gy, gx] and idx[gy, gx] >= 0:
                src = idx[gy, gx]; break
        opaque[yb, gx] = True
        idx[yb, gx] = src if src is not None else PI['creamDk']
    # remove any greyish pixels on/near the bottom rim (they read as dirty specks)
    for gy in range(yb - 2, min(GH, yb + 3)):
        if opaque[gy, gx] and idx[gy, gx] in GREYISH:
            idx[gy, gx] = PI['creamSh'] if px_c < 860 else PI['creamDk']

# ---------- center stand: cleared and redrawn in SILVER (no dirt) ----------
for gy in range(GH):
    py = Y0 + (gy + 0.5) * sy
    if py < 1366 or py > 1622: continue
    for gx in range(GW):
        px = X0 + (gx + 0.5) * sx
        if 1022 <= px <= 1178:
            opaque[gy, gx] = False; idx[gy, gx] = -1

def draw_seg_px(p, q, thick, col_idx):
    x0p, y0p = p; x1p, y1p = q
    vx, vy = x1p - x0p, y1p - y0p
    for gy in range(GH):
        py = Y0 + (gy + 0.5) * sy
        if py < min(y0p, y1p) - thick - 10 or py > max(y0p, y1p) + thick + 10: continue
        for gx in range(GW):
            px = X0 + (gx + 0.5) * sx
            if px < min(x0p, x1p) - thick - 10 or px > max(x0p, x1p) + thick + 10: continue
            t = max(0, min(1, ((px - x0p) * vx + (py - y0p) * vy) / (vx * vx + vy * vy + 1e-9)))
            if math.hypot(px - (x0p + t * vx), py - (y0p + t * vy)) <= thick:
                opaque[gy, gx] = True; idx[gy, gx] = col_idx

# short simple silver leg + foot pad only (no spring bar, no side loop)
draw_seg_px((1110, 1376), (1098, 1492), 8.0, PI['chromeSh'])
draw_seg_px((1107, 1378), (1095, 1490), 5.0, PI['chrome'])
draw_seg_px((1104, 1380), (1092, 1484), 1.8, PI['chromeHi'])
draw_seg_px((1072, 1498), (1122, 1498), 7.5, PI['chromeSh'])
draw_seg_px((1074, 1495), (1120, 1495), 2.8, PI['chromeHi'])

# ---------- final footboard bottom-edge cleanup (after stand is drawn) ----------
GREY2 = set([PI[n] for n in ('chrome', 'chromeHi', 'chromeSh', 'chromeDk', 'glass', 'creamCool', 'tanGrey', 'grip', 'dark', 'tire', 'tireHi')])
STAND_SET = (PI['chrome'], PI['chromeHi'], PI['chromeSh'])
for gx in range(78, 135):
    yb = int(round(170.0 - (gx - 78) * (7.0 / 57.0)))
    px_c = X0 + (gx + 0.5) * sx
    # make the bottom 4 rows solid (fill holes with the colour of the nearest opaque cell above)
    for gy in range(yb - 3, yb + 1):
        if 0 <= gy < GH and not opaque[gy, gx]:
            src = None
            for gy2 in range(gy - 1, max(-1, gy - 5), -1):
                if opaque[gy2, gx] and idx[gy2, gx] >= 0:
                    src = idx[gy2, gx]; break
            opaque[gy, gx] = True
            idx[gy, gx] = src if src is not None else (PI['creamSh'] if px_c < 860 else PI['creamDk'])
    # rear half only: remove cool-grey / dark specks in the bottom band (leave the silver stand alone)
    if px_c >= 860:
        for gy in range(max(0, yb - 6), min(GH, yb + 1)):
            if opaque[gy, gx] and idx[gy, gx] in GREY2 and idx[gy, gx] not in STAND_SET:
                idx[gy, gx] = PI['creamDk']
    # clear bumps below the line except silver stand pixels
    for gy in range(yb + 1, min(GH, yb + 8)):
        if opaque[gy, gx] and idx[gy, gx] not in STAND_SET:
            opaque[gy, gx] = False; idx[gy, gx] = -1
# rear-half stray grey specks (keep the grey fastener circle at ~1122..1147, 1277..1301)
for gy in range(GH):
    for gx in range(GW):
        if not opaque[gy, gx]: continue
        px = X0 + (gx + 0.5) * sx; py = Y0 + (gy + 0.5) * sy
        if not (860 <= px <= 1255 and 1150 <= py <= 1470): continue
        if 1100 <= px <= 1170 and 1262 <= py <= 1315: continue       # keep grey circle
        if 1080 <= px <= 1135 and py >= 1360: continue               # keep silver stand
        if idx[gy, gx] in GREY2:
            idx[gy, gx] = PI['creamDk']

# ---------- smooth natural colour transition: front panel + side guard share one continuous cream ramp ----------
ZONE_LIKE = set([PI[n] for n in ('cream', 'creamHi', 'creamSh', 'creamDk', 'creamCool', 'chrome', 'chromeHi', 'chromeSh', 'chromeDk', 'glass', 'tanGrey', 'white', 'tan', 'tanHi', 'tanSh', 'grip')])
zone_cells = []
mbase = np.zeros((GH, GW), np.float32)
for gy in range(GH):
    py = Y0 + (gy + 0.5) * sy
    for gx in range(GW):
        px = X0 + (gx + 0.5) * sx
        mbase[gy, gx] = float(rgb[gy, gx].mean()) if mask[gy, gx] else 0.0
        if opaque[gy, gx] and idx[gy, gx] in ZONE_LIKE and 430 <= px <= 860 and 545 <= py <= 1465:
            zone_cells.append((gy, gx))
# smooth luminance (3x3 average) so colour bands follow lighting smoothly instead of noisy patches
vals = []
for gy, gx in zone_cells:
    s = 0.0; n = 0
    for dy in (-1, 0, 1):
        for dx in (-1, 0, 1):
            ny, nx = gy + dy, gx + dx
            if 0 <= ny < GH and 0 <= nx < GW and mbase[ny, nx] > 0:
                s += mbase[ny, nx]; n += 1
    vals.append(s / max(n, 1))
vals = np.array(vals)
q1, q2, q3, q4 = np.quantile(vals, [0.16, 0.36, 0.60, 0.84])
for (gy, gx), v in zip(zone_cells, vals):
    if v > q4: idx[gy, gx] = PI['chromeHi']    # cool bright white
    elif v > q3: idx[gy, gx] = PI['chrome']    # cool white
    elif v > q2: idx[gy, gx] = PI['creamCool'] # neutral cool light grey
    elif v > q1: idx[gy, gx] = PI['glass']     # cool pale grey-blue shadow
    else: idx[gy, gx] = PI['chromeSh']         # deeper cool shadow

# ---------- "Classical" cursive script + ribbon swash on the leg shield (engraved dark grey) ----------
def _sx(x):
    return 622 + (x - 619) * 0.78   # horizontally compressed
def draw_script(pts, thick, col, closed_dot=False):
    pts = [(_sx(x), y) for x, y in pts]
    for gy in range(GH):
        py = Y0 + (gy + 0.5) * sy
        if py < 670 or py > 750: continue
        for gx in range(GW):
            px = X0 + (gx + 0.5) * sx
            if px < 608 or px > 748: continue
            for i in range(len(pts) - 1):
                ax, ay = pts[i]; bx, by = pts[i + 1]
                vx, vy = bx - ax, by - ay
                t = max(0.0, min(1.0, ((px - ax) * vx + (py - ay) * vy) / (vx * vx + vy * vy + 1e-9)))
                if math.hypot(px - (ax + t * vx), py - (ay + t * vy)) <= thick:
                    opaque[gy, gx] = True; idx[gy, gx] = col
                    break
def draw_ribbon(center, halfw, col):
    """tapered brush-ribbon: pointed ends, thick in the middle, sweeping up at the right"""
    center = [(_sx(x), y) for x, y in center]
    for gy in range(GH):
        py = Y0 + (gy + 0.5) * sy
        if py < 705 or py > 750: continue
        for gx in range(GW):
            px = X0 + (gx + 0.5) * sx
            if px < 608 or px > 748: continue
            hit = False
            for i in range(len(center) - 1):
                ax, ay = center[i]; bx, by = center[i + 1]
                vx, vy = bx - ax, by - ay
                t = max(0.0, min(1.0, ((px - ax) * vx + (py - ay) * vy) / (vx * vx + vy * vy + 1e-9)))
                d = math.hypot(px - (ax + t * vx), py - (ay + t * vy))
                hw = halfw[i] + (halfw[i + 1] - halfw[i]) * t
                if d <= hw:
                    hit = True; break
            if hit:
                opaque[gy, gx] = True; idx[gy, gx] = col
SC_COL = PI['chromeDk']
# cursive letters: C l a s s i c a l (compressed width, y 683..712)
draw_script([(637, 686), (627, 687), (619, 694), (619, 704), (627, 711), (639, 712)], 3.1, SC_COL)   # C
draw_script([(654, 683), (648, 696), (647, 706), (654, 712)], 3.0, SC_COL)                             # l
draw_script([(660, 700), (667, 696), (673, 702), (670, 710), (660, 712)], 3.0, SC_COL)                 # a
draw_script([(684, 697), (677, 699), (674, 705), (680, 710), (689, 711), (695, 707)], 3.0, SC_COL)     # s
draw_script([(701, 698), (694, 700), (692, 706), (698, 711), (706, 712), (711, 708)], 3.0, SC_COL)     # s
draw_script([(717, 700), (712, 705), (712, 711), (719, 712)], 3.0, SC_COL)                             # i
draw_script([(733, 700), (726, 701), (721, 707), (725, 712), (734, 711)], 3.0, SC_COL)                 # c
draw_script([(739, 700), (746, 696), (752, 702), (749, 710), (739, 712)], 3.0, SC_COL)                 # a
draw_script([(765, 683), (758, 697), (757, 707), (765, 712)], 3.0, SC_COL)                             # l
draw_script([(718, 690)], 3.0, SC_COL)                                                                 # i dot
# ribbon swash: wavy tapered band (pointed left start, fat middle, upward curl at right end)
draw_ribbon([(632, 722), (645, 729), (662, 734), (682, 736), (704, 735), (724, 730), (740, 722), (752, 712), (758, 702)],
            [0.6, 2.6, 4.4, 5.0, 4.6, 3.8, 3.0, 1.8, 0.5], SC_COL)

# ---------- footboard recess (sunken footwell tray): restore warm cream-yellow colour ----------
RECESS = [[752, 1188], [764, 1150], [800, 1128], [880, 1114], [960, 1120], [1006, 1146],
          [1024, 1190], [1022, 1250], [1000, 1290], [952, 1310], [880, 1314], [800, 1300], [760, 1262]]
for gy in range(GH):
    for gx in range(GW):
        if not opaque[gy, gx]: continue
        px = X0 + (gx + 0.5) * sx; py = Y0 + (gy + 0.5) * sy
        if 740 <= px <= 1035 and 1105 <= py <= 1325 and point_in_poly(px, py, RECESS):
            m = float(rgb[gy, gx].mean())
            idx[gy, gx] = PI['creamHi'] if m > 207 else (PI['cream'] if m > 140 else PI['creamSh'])

# ---------- compose & save ----------
out = np.zeros((GH, GW, 4), np.uint8)
out[opaque, :3] = PAL_RGB.astype(np.uint8)[np.clip(idx, 0, len(PAL) - 1)][opaque]
out[opaque, 3] = 255
Image.fromarray(out, 'RGBA').save(os.path.join(HERE, f'pixel_art_scooter_{GW}.png'))
SC = 4
big = np.repeat(np.repeat(out, SC, 0), SC, 1)
a = big[:, :, 3:4].astype(np.float32) / 255
bg = np.zeros((GH * SC, GW * SC, 3), np.float32); bg[:] = (14, 16, 20)
comp = (big[:, :, :3] * a + bg * (1 - a)).astype(np.uint8)
Image.fromarray(comp).save(os.path.join(HERE, f'pixel_art_scooter_{GW}_preview.png'))
Image.fromarray(comp).save(os.path.join(TMP, f'pixel_art_{GW}_view.png'))
bg2 = np.zeros_like(bg); bg2[:] = (60, 210, 60)
Image.fromarray((big[:, :, :3] * a + bg2 * (1 - a)).astype(np.uint8)).save(os.path.join(HERE, f'pixel_art_scooter_{GW}_green.png'))
json.dump({
    'width': GW, 'height': GH,
    'palette': [[int(c) for c in p] for _, p in PAL],
    'rows': np.where(opaque, idx, -1).astype(int).tolist(),
}, open(os.path.join(HERE, f'pixel_art_scooter_{GW}.json'), 'w'))
print('saved pixel_art_scooter_%d.png/.json, preview' % GW)
