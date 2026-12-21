# -*- coding: utf-8 -*-
# Turn the transparent scooter cutout into pixel art (limited palette, logical pixel grid).
# Outputs: logical RGBA PNG, upscaled preview on dark/green, palette+grid JSON.
import os, json, sys
import numpy as np
from PIL import Image

HERE = os.path.dirname(os.path.abspath(__file__))
TMP = os.environ.get('MOTONAV_TMP', os.path.join(HERE, '_tmp'))
os.makedirs(TMP, exist_ok=True)
src = Image.open(os.path.join(HERE, 'scooter_cutout.png')).convert('RGBA')
arr = np.array(src)
alpha = arr[:, :, 3]
ys, xs = np.where(alpha > 24)
x0, x1, y0, y1 = xs.min(), xs.max() + 1, ys.min(), ys.max() + 1
print('cutout bbox', x0, y0, x1, y1, 'size', x1 - x0, y1 - y0)
crop = arr[y0:y1, x0:x1].astype(np.float32)
Hc, Wc = crop.shape[:2]

TARGET_W = int(sys.argv[1]) if len(sys.argv) > 1 else 96
GW = TARGET_W
GH = int(round(Hc * GW / Wc))
print('grid', GW, 'x', GH)

# cell sampling: weighted average colour + alpha coverage
grid_rgb = np.zeros((GH, GW, 3), np.float32)
grid_cov = np.zeros((GH, GW), np.float32)
for gy in range(GH):
    sy0 = int(np.floor(gy * Hc / GH)); sy1 = max(sy0 + 1, int(np.ceil((gy + 1) * Hc / GH)))
    for gx in range(GW):
        sx0 = int(np.floor(gx * Wc / GW)); sx1 = max(sx0 + 1, int(np.ceil((gx + 1) * Wc / GW)))
        cell = crop[sy0:sy1, sx0:sx1]
        a = cell[:, :, 3] / 255.0
        cov = a.mean()
        grid_cov[gy, gx] = cov
        if cov > 0.02:
            wsum = a.sum()
            grid_rgb[gy, gx] = (cell[:, :, :3] * a[:, :, None]).sum(axis=(0, 1)) / max(wsum, 1e-6)

# binary pixel: mostly-opaque cells are solid; lower threshold keeps thin parts (mirror stalks)
mask = grid_cov >= 0.34
# keep thin structures connected: also include cells with cov>=0.18 adjacent to solid cells (1 pass)
for _ in range(2):
    nb = np.zeros_like(mask)
    for dy, dx in ((1,0),(-1,0),(0,1),(0,-1)):
        nb |= np.roll(np.roll(mask, dy, 0), dx, 1)
    mask |= (grid_cov >= 0.16) & nb

pts = grid_rgb[mask]  # (N,3)
# ---- k-means palette ----
def kmeans(data, k, iters=25, seed=7):
    rng = np.random.default_rng(seed)
    # k-means++ init
    centers = [data[rng.integers(len(data))]]
    d2 = ((data - centers[0]) ** 2).sum(1)
    for _ in range(1, k):
        probs = d2 / max(d2.sum(), 1e-9)
        c = data[rng.choice(len(data), p=probs)]
        centers.append(c)
        d2 = np.minimum(d2, ((data - c) ** 2).sum(1))
    C = np.array(centers, np.float32)
    for _ in range(iters):
        dist = ((data[:, None, :] - C[None, :, :]) ** 2).sum(2)
        lab = dist.argmin(1)
        for j in range(k):
            m = lab == j
            if m.any(): C[j] = data[m].mean(0)
    dist = ((data[:, None, :] - C[None, :, :]) ** 2).sum(2)
    return C.astype(np.uint8), dist.argmin(1)

K = 20
palette, labs = kmeans(pts, K)
print('palette', palette.tolist())
# map grid
grid_idx = -np.ones((GH, GW), np.int16)
grid_idx[mask] = labs

# ---- compose logical RGBA ----
out = np.zeros((GH, GW, 4), np.uint8)
out[mask, :3] = palette[grid_idx[mask]]
out[mask, 3] = 255
# keep a few semi-transparent edge pixels for windscreen? no: crisp pixel art
Image.fromarray(out, 'RGBA').save(os.path.join(HERE, f'pixel_art_scooter_{GW}.png'))

# ---- upscaled previews ----
SC = 8
big = np.zeros((GH * SC, GW * SC, 4), np.uint8)
big = np.repeat(np.repeat(out, SC, 0), SC, 1)
Image.fromarray(big, 'RGBA').save(os.path.join(TMP, f'pixel_art_{GW}_big.png'))
# on dark bg
bg = np.zeros((GH * SC, GW * SC, 3), np.float32); bg[:] = (16, 18, 22)
a = (big[:, :, 3:4].astype(np.float32)) / 255.0
comp = (big[:, :, :3].astype(np.float32) * a + bg * (1 - a)).astype(np.uint8)
Image.fromarray(comp).save(os.path.join(HERE, f'pixel_art_scooter_{GW}_dark.png'))
# on green bg
bg2 = np.zeros_like(bg); bg2[:] = (60, 210, 60)
comp2 = (big[:, :, :3].astype(np.float32) * a + bg2 * (1 - a)).astype(np.uint8)
Image.fromarray(comp2).save(os.path.join(TMP, f'pixel_art_{GW}_green.png'))

# small logical preview at 4x for Read
small = Image.fromarray(out, 'RGBA').resize((GW * 5, GH * 5), Image.NEAREST)
sm_dark = Image.new('RGBA', small.size, (16, 18, 22, 255)); sm_dark.alpha_composite(small)
sm_dark.convert('RGB').save(os.path.join(TMP, f'pixel_art_{GW}_view.png'))

# JSON for firmware: palette (RGB565 later), width, height, rows of indices (-1 transparent)
json.dump({
    'width': GW, 'height': GH,
    'palette': [[int(c) for c in p] for p in palette],
    'rows': grid_idx.astype(int).tolist(),
}, open(os.path.join(HERE, f'pixel_art_scooter_{GW}.json'), 'w'))
print('saved pixel_art_scooter_%d.png/.json, preview in tmp' % GW)
