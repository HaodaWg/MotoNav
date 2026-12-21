# -*- coding: utf-8 -*-
# Cut the scooter out of the reference photo.
# 1) Build an initial mask from traced part polygons + manual shapes.
# 2) Refine with OpenCV GrabCut (colour-model + graph cut) to snap to real pixel edges.
# 3) Output transparent RGBA cutout + preview on a contrasting background.
import json, os, sys, time
import numpy as np
import cv2
from PIL import Image

HERE = os.path.dirname(os.path.abspath(__file__))
TMP = os.environ.get('MOTONAV_TMP', os.path.join(HERE, '_tmp'))
os.makedirs(TMP, exist_ok=True)
PHOTO = os.environ.get('MOTONAV_PHOTO', os.path.join(TMP, 'crop_bike.png'))
TRACED = os.path.join(HERE, 'traced_parts.json')
MANUAL = os.path.join(HERE, 'manual_shapes.json')

img_bgr = cv2.imread(PHOTO, cv2.IMREAD_COLOR)
H, W = img_bgr.shape[:2]
print('photo', W, H)

def to_int(points):
    return np.array([[int(round(x)), int(round(y))] for x, y in points], dtype=np.int32)

mask = np.zeros((H, W), np.uint8)

# --- traced part polygons ---
parts = json.load(open(TRACED, encoding='utf-8'))
for p in parts:
    if p['name'] == 'motor':
        continue  # manual motor cover is used instead
    cv2.fillPoly(mask, [to_int(p['poly'])], 255)

# --- manual shapes ---
m = json.load(open(MANUAL, encoding='utf-8'))
def circle(c, r, val=255):
    cv2.circle(mask, (int(round(c[0])), int(round(c[1]))), int(round(r)), val, -1, cv2.LINE_AA)
def thick_line(a, b, w, val=255):
    cv2.line(mask, (int(round(a[0])), int(round(a[1]))), (int(round(b[0])), int(round(b[1]))), val, int(round(w)), cv2.LINE_AA)
def ellipse(c, rx, ry, rot, val=255):
    cv2.ellipse(mask, (int(round(c[0])), int(round(c[1]))), (int(round(rx)), int(round(ry))), np.degrees(rot), 0, 360, val, -1, cv2.LINE_AA)

circle(m['frontWheel']['c'], m['frontWheel']['R'])
ellipse(m['rearWheel']['c'], m['rearWheel']['rx'], m['rearWheel']['ry'], 0)
for key in ('rearInnerFender', 'tailBracket', 'motorCover', 'motorInsert', 'windscreenRed'):
    cv2.fillPoly(mask, [to_int(m[key])], 255)
circle(m['amber']['c'], m['amber']['r'])
for seg in m['stand']:
    for i in range(len(seg) - 1):
        thick_line(seg[i], seg[i + 1], 14)
circle(m['headlight']['c'], m['headlight']['R'])
thick_line(m['handlebar']['bar'][0], m['handlebar']['bar'][1], 30)
thick_line(m['handlebar']['grip'][0], m['handlebar']['grip'][1], 38)
for i in range(len(m['handlebar']['lever']) - 1):
    thick_line(m['handlebar']['lever'][i], m['handlebar']['lever'][i + 1], 14)
for mir in m['mirrors']:
    ellipse(mir['c'], mir['rx'], mir['ry'], mir['rot'])
    thick_line(mir['stalk'][0], mir['stalk'][1], 14)
thick_line(m['frontFork'][0], m['frontFork'][1], 26)
circle(m['emblem']['c'], m['emblem']['r'])

# windscreen is transparent glass -> keep OUT of the opaque cutout (we redraw it separately)
cv2.fillPoly(mask, [to_int(m['windscreen'])], 0)

manual_only = mask.copy()  # for keeping thin manual parts (mirrors etc.) after GrabCut

# --- carve known background leaks out of the prior (definite background seeds) ---
bg_seeds = np.zeros((H, W), np.uint8)
# (1) open step-through gap between leg shield and seat/body (water & stone wall behind)
gap_seed = [[884, 562], [950, 562], [975, 640], [982, 720], [984, 800], [972, 850], [964, 920],
            [960, 1000], [954, 1060], [936, 1085], [860, 1090], [780, 1095], [735, 1085],
            [733, 1040], [740, 975], [750, 915], [764, 865], [782, 812], [802, 762], [824, 708],
            [844, 658], [862, 610]]
cv2.fillPoly(bg_seeds, [to_int(gap_seed)], 255)
# (2) pavement visible under the floorboard bottom edge
floor_seed = [[640, 1412], [700, 1430], [760, 1430], [840, 1405], [940, 1382], [1010, 1366],
              [1052, 1358], [1052, 1410], [980, 1445], [880, 1465], [780, 1480], [690, 1470],
              [618, 1442]]
cv2.fillPoly(bg_seeds, [to_int(floor_seed)], 255)
mask[bg_seeds > 0] = 0

# --- build GrabCut trimap ---
k_big = cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (25, 25))
k_small = cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (13, 13))
probable = cv2.dilate(mask, k_big)
definite = cv2.erode(mask, k_small)
gc = np.full((H, W), cv2.GC_BGD, np.uint8)
gc[probable > 0] = cv2.GC_PR_BGD
gc[mask > 0] = cv2.GC_PR_FGD
gc[definite > 0] = cv2.GC_FGD
bg_seeds_d = cv2.dilate(bg_seeds, cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (17, 17)))
gc[bg_seeds_d > 0] = cv2.GC_BGD

print('running GrabCut...')
t0 = time.time()
# work at half resolution for speed, then upscale the refined hard mask
sc = 2
img_s = cv2.resize(img_bgr, (W // sc, H // sc), interpolation=cv2.INTER_AREA)
gc_s = cv2.resize(gc, (W // sc, H // sc), interpolation=cv2.INTER_NEAREST)
bgd = np.zeros((1, 65), np.float64)
fgd = np.zeros((1, 65), np.float64)
cv2.grabCut(img_s, gc_s, None, bgd, fgd, 4, cv2.GC_INIT_WITH_MASK)
print('grabcut done %.1fs' % (time.time() - t0))
fg_s = np.where((gc_s == cv2.GC_FGD) | (gc_s == cv2.GC_PR_FGD), 255, 0).astype(np.uint8)
fg = cv2.resize(fg_s, (W, H), interpolation=cv2.INTER_NEAREST)

# --- clean up: keep main component + components belonging to manual thin parts (mirrors, stalks...) ---
n, labels, stats, _ = cv2.connectedComponentsWithStats(fg, connectivity=8)
print('components', n - 1, 'areas', sorted(stats[1:, cv2.CC_STAT_AREA], reverse=True)[:8])
if n > 1:
    biggest = 1 + int(np.argmax(stats[1:, cv2.CC_STAT_AREA]))
    keep = np.zeros_like(fg)
    for i in range(1, n):
        comp = (labels == i)
        area = int(stats[i, cv2.CC_STAT_AREA])
        overlap = int(np.count_nonzero(comp & (manual_only > 0)))
        if i == biggest or (area >= 300 and overlap >= 0.45 * area):
            keep[comp] = 255
        elif area >= 300:
            print('  drop component area', area, 'manual overlap', overlap)
    fg = keep
k3 = cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (5, 5))
fg = cv2.morphologyEx(fg, cv2.MORPH_CLOSE, k3)
# keep the transparent windscreen pane (original pixels), as requested
ws_mask = np.zeros((H, W), np.uint8)
cv2.fillPoly(ws_mask, [to_int(m['windscreen'])], 255)
ws_mask = cv2.dilate(ws_mask, cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (3, 3)))
fg[ws_mask > 0] = 255
# restore rear mudguard / taillight bracket / amber lamp / complete round rear wheel (parts GrabCut trimmed)
restore = np.zeros((H, W), np.uint8)
cv2.fillPoly(restore, [to_int(m['rearInnerFender']), to_int(m['tailBracket'])], 255)
cv2.circle(restore, (int(round(m['amber']['c'][0])), int(round(m['amber']['c'][1]))), int(round(m['amber']['r'] + 4)), 255, -1)
# only restore dark/amber pixels inside fender/bracket shapes
gray_r = img_bgr[:, :, 2].astype(np.int32); gray_g = img_bgr[:, :, 1].astype(np.int32); gray_b = img_bgr[:, :, 0].astype(np.int32)
darkish = (np.maximum(np.maximum(gray_r, gray_g), gray_b) < 115)
amberish = (gray_r > 170) & (gray_g > 110) & (gray_b < 110)
fg[(restore > 0) & (darkish | amberish)] = 255
# the rear wheel itself: keep the complete wheel ellipse (a full round tire, including bottom highlights)
wheel_mask = np.zeros((H, W), np.uint8)
cv2.ellipse(wheel_mask, (int(round(m['rearWheel']['c'][0])), int(round(m['rearWheel']['c'][1]))),
            (int(round(m['rearWheel']['rx'])), int(round(m['rearWheel']['ry']))), 0, 0, 360, 255, -1)
fg[wheel_mask > 0] = 255
# remove dry-grass fringe stuck to the taillight bracket (right of the rear mudguard)
r_i = img_bgr[:, :, 2].astype(np.int32); g_i = img_bgr[:, :, 1].astype(np.int32); b_i = img_bgr[:, :, 0].astype(np.int32)
grass_roi = np.zeros((H, W), bool); grass_roi[1040:1350, 1510:1760] = True
is_amber = (r_i > 195) & (g_i > 135) & (b_i < 90)
is_grass = (r_i > 85) & (r_i < 215) & (g_i > 55) & (g_i < 165) & (b_i > 20) & (b_i < 135) & (r_i - g_i > 12) & (g_i - b_i > 16) & (r_i - b_i > 42) & (~is_amber)
fg[grass_roi & is_grass] = 0
# refine the front-left lip edge (upper-left of the front face): remove the leftover bump / fill the dent
# using the real photo colours: cream lip is bright warm, background behind it is dark water.
lip_roi = np.zeros((H, W), bool); lip_roi[596:816, 390:576] = True
cream_edge = (r_i > 165) & (g_i > 155) & (b_i > 130) & (r_i >= g_i - 10) & (g_i >= b_i - 12) & (r_i - b_i < 90)
burg_edge = (r_i - g_i > 22) & (r_i > 55) & (r_i > b_i + 8) & (g_i < 160)
fg[lip_roi] = 0
fg[lip_roi & (cream_edge | burg_edge)] = 255

# ---------- final local fixes ----------
maxc = np.maximum(np.maximum(r_i, g_i), b_i)
minc = np.minimum(np.minimum(r_i, g_i), b_i)
darkish2 = maxc < 95
cream_warm = (r_i > 105) & (g_i > 95) & (b_i > 75) & (r_i >= g_i - 8) & (g_i >= b_i - 12) & (r_i - b_i >= 6) & (r_i - b_i < 95) & ((maxc - minc) < 85)
# (A) restore the lower-left front-face edge where it meets the fender (was over-cut)
roiA = np.zeros((H, W), bool); roiA[895:1015, 418:566] = True
polyA = np.zeros((H, W), np.uint8)
cv2.fillPoly(polyA, [to_int([[425, 895], [470, 885], [560, 900], [566, 1005], [475, 1015], [432, 975], [418, 935]])], 1)
roiA &= (polyA > 0)
burg2 = (r_i - g_i > 14) & (r_i > 45) & (g_i < 160) & (r_i > b_i + 2)
bright_neutral = (maxc > 165) & ((maxc - minc) < 30)
fg[roiA] = 0
fg[roiA & (cream_warm | burg2 | darkish2 | bright_neutral)] = 255
# (A2) restore the lower-left cream edge chunk (bright sunlit cream connected to the body)
roiA2 = np.zeros((H, W), bool); roiA2[850:975, 350:480] = True
bright_cream2 = (r_i > 192) & (g_i > 185) & (b_i > 158) & (r_i >= g_i - 14) & (g_i >= b_i - 14) & ((maxc - minc) < 60)
candA2 = roiA2 & bright_cream2
combA2 = ((fg > 0) | candA2).astype(np.uint8)
nA2, labA2 = cv2.connectedComponents(combA2, connectivity=8)
selA2 = 0
for yy in range(852, 900):
    for xx in range(430, 480):
        if fg[yy, xx] > 0:
            selA2 = int(labA2[yy, xx]); break
    if selA2: break
if selA2:
    fg[(labA2 == selA2) & candA2] = 255
# (A3) force-fill the rounded lower-left lip corner (inside the real silhouette, right of the photo edge curve)
polyA3 = np.zeros((H, W), np.uint8)
cv2.fillPoly(polyA3, [to_int([[406, 842], [392, 870], [386, 900], [388, 927], [403, 937], [452, 932], [452, 898], [444, 868], [431, 850]])], 1)
fg[polyA3 > 0] = 255
# (A4) full smooth lower-left edge strip (photo silhouette curve, y 800..942)
polyA4 = np.zeros((H, W), np.uint8)
cv2.fillPoly(polyA4, [to_int([[408, 800], [402, 818], [394, 838], [389, 858], [387, 885], [386, 910],
                              [388, 930], [398, 940], [430, 943], [455, 935], [456, 890], [451, 850],
                              [447, 820], [436, 802]])], 1)
fg[polyA4 > 0] = 255
# (E) restore shadowed footboard / lower skirt chunk (grey-cream body bottom that GrabCut over-cut)
roiE = np.zeros((H, W), bool); roiE[1296:1386, 950:1080] = True
gray_body = (maxc > 105) & (maxc < 210) & ((maxc - minc) < 46) & (r_i >= g_i - 18) & (g_i >= b_i - 10) & (r_i >= b_i - 8)
dark_under = (maxc < 80) & (np.arange(H)[:, None] <= 1366)
fg[roiE] = 0
fg[roiE & (gray_body | cream_warm | dark_under)] = 255
# (F) restore red tail body triangle below the rear seat (horizontal shell + slanted rail form a triangle)
polyF = to_int([[1442, 842], [1520, 850], [1630, 846], [1690, 842], [1722, 860], [1728, 890], [1715, 908],
                [1660, 932], [1600, 952], [1530, 972], [1470, 990], [1438, 965], [1436, 900]])
cv2.fillPoly(fg, [polyF], 255)
# (B) restore bucket side / lower beige panel junction (dark shadowed panel bottom + cream skirt)
roiB = np.zeros((H, W), bool); roiB[1060:1235, 1060:1385] = True
burg_gap = (r_i - g_i > 12) & (r_i > 40) & (r_i > g_i * 1.15) & (g_i < 150) & (r_i > b_i + 2)
fg[roiB] = 0
fg[roiB & (burg_gap | darkish2 | cream_warm)] = 255
# (C) restore the red bottom strip of the top box
roiC = np.zeros((H, W), bool); roiC[704:800, 1740:2096] = True
burg_box = (r_i - g_i > 8) & (r_i > 52) & (r_i - b_i > -4) & (r_i < 220)
fg[roiC] = 0
fg[roiC & (burg_box | (maxc < 60))] = 255
# (D) stand area: remove mud/dirt around the stand (keep only the dark stand metal)
roiD = np.zeros((H, W), bool); roiD[1368:1620, 1015:1175] = True
fg[roiD & ~(maxc < 105)] = 0
# drop tiny isolated specks created by water highlights
n3, lab3, st3, _ = cv2.connectedComponentsWithStats(fg, connectivity=8)
for i in range(1, n3):
    if st3[i, cv2.CC_STAT_AREA] < 400:
        fg[lab3 == i] = 0
# fill only tiny enclosed holes
inv = cv2.bitwise_not(fg)
n2, lab2, st2, _ = cv2.connectedComponentsWithStats(inv, connectivity=4)
for i in range(1, n2):
    if st2[i, cv2.CC_STAT_AREA] < 400:
        fg[lab2 == i] = 255

# smooth alpha edge slightly
alpha = cv2.GaussianBlur(fg, (3, 3), 0)

# compose RGBA
rgba = np.dstack([cv2.cvtColor(img_bgr, cv2.COLOR_BGR2RGB), alpha])
Image.fromarray(rgba, 'RGBA').save(os.path.join(HERE, 'scooter_cutout.png'))
print('saved scooter_cutout.png', rgba.shape)

# preview on green + on checkerboard-ish dark
def preview(bg):
    a = (alpha.astype(np.float32) / 255.0)[..., None]
    comp = img_bgr.astype(np.float32) * a + np.array(bg, np.float32)[None, None, :] * (1 - a)
    return np.clip(comp, 0, 255).astype(np.uint8)
pv = preview((40, 200, 60))  # BGR green
cv2.imwrite(os.path.join(HERE, 'scooter_cutout_preview.jpg'), pv)
# half-res preview for viewing
cv2.imwrite(os.path.join(TMP, 'cutout_preview_small.jpg'), cv2.resize(pv, (1100, 875), interpolation=cv2.INTER_AREA))
print('preview saved')
