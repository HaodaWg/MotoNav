#pragma once
// Aima Q5 Pro pixel-art boot animation (new brand id 11, placed after APRILIA).
// Draws into the existing 466x466 RGB565 canvas. No heap allocation.
#include <stdint.h>
#include <math.h>
#include "AimaSprite.h"

namespace AimaAnimation {
static const int Size = 466;
static const uint32_t Duration = 4500;
// palette indices inside AimaSprite::Palette
static const int PI_CHROME = 13, PI_CHROMEHI = 14, PI_CHROMESH = 15, PI_CHROMEDK = 16;
static const int PI_TIRE = 17, PI_TIREHI = 18, PI_DARK = 19;

inline float clamp01(float v) { return v < 0 ? 0 : v > 1 ? 1 : v; }
inline float ease(float n) { n = clamp01(n); return n * n * (3 - 2 * n); }
inline uint16_t rgb565(uint32_t c) {
  int r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
  return (uint16_t)(((r >> 3) << 11) | ((g >> 2) << 5) | (b >> 3));
}
inline uint16_t dim565(uint16_t c, float g) {
  int r = (int)(((c >> 11) & 31) * g + 0.5f);
  int gg = (int)(((c >> 5) & 63) * g + 0.5f);
  int b = (int)((c & 31) * g + 0.5f);
  if (r > 31) r = 31; if (gg > 63) gg = 63; if (b > 31) b = 31;
  return (uint16_t)((r << 11) | (gg << 5) | b);
}
inline void setPx(uint16_t *fb, int x, int y, uint16_t c) {
  if ((unsigned)x < (unsigned)Size && (unsigned)y < (unsigned)Size) fb[y * Size + x] = c;
}
inline void blendPx(uint16_t *fb, int x, int y, uint16_t c, float a) {
  if ((unsigned)x >= (unsigned)Size || (unsigned)y >= (unsigned)Size || a <= 0) return;
  if (a >= 1) { fb[y * Size + x] = c; return; }
  uint16_t old = fb[y * Size + x];
  int orr = (old >> 11) & 31, og = (old >> 5) & 63, ob = old & 31;
  int nr = (c >> 11) & 31, ng = (c >> 5) & 63, nb = c & 31;
  int r = (int)(orr + (nr - orr) * a + 0.5f);
  int g = (int)(og + (ng - og) * a + 0.5f);
  int b = (int)(ob + (nb - ob) * a + 0.5f);
  fb[y * Size + x] = (uint16_t)((r << 11) | (g << 5) | b);
}
inline void lightPx(uint16_t *fb, int x, int y, uint16_t c, float a) {
  if ((unsigned)x >= (unsigned)Size || (unsigned)y >= (unsigned)Size || a <= 0) return;
  uint16_t old = fb[y * Size + x];
  int sr = (int)(((c >> 11) & 31) * a + 0.5f);
  int sg = (int)(((c >> 5) & 63) * a + 0.5f);
  int sb = (int)((c & 31) * a + 0.5f);
  int orr = (old >> 11) & 31, og = (old >> 5) & 63, ob = old & 31;
  fb[y * Size + x] = (uint16_t)(((sr > orr ? sr : orr) << 11) | ((sg > og ? sg : og) << 5) | (sb > ob ? sb : ob));
}
// mode: false = alpha blend over, true = light (max channel) like BootAnimation::Painter
inline void stroke(uint16_t *fb, float x0, float y0, float x1, float y1, float w, uint16_t c, float alpha, bool light) {
  float r = w * 0.5f;
  int minx = (int)floorf(fminf(x0, x1) - r - 1), maxx = (int)ceilf(fmaxf(x0, x1) + r + 1);
  int miny = (int)floorf(fminf(y0, y1) - r - 1), maxy = (int)ceilf(fmaxf(y0, y1) + r + 1);
  if (minx < 0) minx = 0; if (miny < 0) miny = 0;
  if (maxx > Size - 1) maxx = Size - 1; if (maxy > Size - 1) maxy = Size - 1;
  float vx = x1 - x0, vy = y1 - y0, den = vx * vx + vy * vy;
  for (int y = miny; y <= maxy; ++y) for (int x = minx; x <= maxx; ++x) {
    float t = den > 0 ? ((x - x0) * vx + (y - y0) * vy) / den : 0;
    t = t < 0 ? 0 : t > 1 ? 1 : t;
    float dx = x - x0 - t * vx, dy = y - y0 - t * vy;
    float cov = r + 0.5f - sqrtf(dx * dx + dy * dy);
    if (cov > 0) {
      float a = (cov > 1 ? 1 : cov) * alpha;
      if (light) lightPx(fb, x, y, c, a); else blendPx(fb, x, y, c, a);
    }
  }
}
inline void ringArc(uint16_t *fb, float cx, float cy, float r, float w, float a0, float a1, uint16_t c, float alpha, bool light) {
  int steps = (int)ceilf(fabsf(a1 - a0) / 4.0f);
  if (steps < 1) steps = 1;
  const float rad = 0.01745329252f;
  for (int i = 0; i < steps; ++i) {
    float a = (a0 + (a1 - a0) * i / steps) * rad;
    float b = (a0 + (a1 - a0) * (i + 1) / steps) * rad;
    stroke(fb, cx + cosf(a) * r, cy + sinf(a) * r, cx + cosf(b) * r, cy + sinf(b) * r, w, c, alpha, light);
  }
}
inline void fillRect(uint16_t *fb, int x, int y, int w, int h, uint16_t c, float alpha, bool light) {
  int x0 = x < 0 ? 0 : x, x1 = x + w - 1; if (x1 > Size - 1) x1 = Size - 1;
  int y0 = y < 0 ? 0 : y, y1 = y + h - 1; if (y1 > Size - 1) y1 = Size - 1;
  for (int yy = y0; yy <= y1; ++yy) for (int xx = x0; xx <= x1; ++xx) {
    if (light) lightPx(fb, xx, yy, c, alpha); else blendPx(fb, xx, yy, c, alpha);
  }
}
inline void softCircle(uint16_t *fb, float cx, float cy, float r, uint16_t c, float alpha, float power) {
  if (r <= 0.3f || alpha <= 0.004f) return;
  int x0 = (int)floorf(cx - r), x1 = (int)ceilf(cx + r);
  int y0 = (int)floorf(cy - r), y1 = (int)ceilf(cy + r);
  if (x0 < 0) x0 = 0; if (y0 < 0) y0 = 0;
  if (x1 > Size - 1) x1 = Size - 1; if (y1 > Size - 1) y1 = Size - 1;
  for (int y = y0; y <= y1; ++y) for (int x = x0; x <= x1; ++x) {
    float d = sqrtf((x - cx) * (x - cx) + (y - cy) * (y - cy));
    if (d < r) blendPx(fb, x, y, c, alpha * powf(1 - d / r, power));
  }
}

// 5x7 font for the texts used on the boot screen (A-Z, 0-9, hyphen, dot, space)
inline const uint8_t *glyph(char ch) {
  static const uint8_t f[45][5] = {
    {0x7E,0x11,0x11,0x11,0x7E},{0x7F,0x49,0x49,0x49,0x36},{0x3E,0x41,0x41,0x41,0x22},{0x7F,0x41,0x41,0x41,0x22},{0x7F,0x49,0x49,0x49,0x41},
    {0x7F,0x09,0x09,0x09,0x01},{0x3E,0x41,0x49,0x49,0x7A},{0x7F,0x08,0x08,0x08,0x7F},{0x41,0x41,0x7F,0x41,0x41},{0x20,0x40,0x41,0x3F,0x01},
    {0x7F,0x08,0x14,0x22,0x41},{0x7F,0x40,0x40,0x40,0x40},{0x7F,0x02,0x0C,0x02,0x7F},{0x7F,0x04,0x08,0x10,0x7F},{0x3E,0x41,0x41,0x41,0x3E},
    {0x7F,0x09,0x09,0x09,0x06},{0x3E,0x41,0x51,0x21,0x5E},{0x7F,0x09,0x19,0x29,0x46},{0x46,0x49,0x49,0x49,0x31},{0x01,0x01,0x7F,0x01,0x01},
    {0x3F,0x40,0x40,0x40,0x3F},{0x1F,0x20,0x40,0x20,0x1F},{0x3F,0x40,0x38,0x40,0x3F},{0x63,0x14,0x08,0x14,0x63},{0x07,0x08,0x70,0x08,0x07},
    {0x61,0x51,0x49,0x45,0x43},
    {0x3E,0x51,0x49,0x45,0x3E},{0x00,0x42,0x7F,0x40,0x00},{0x42,0x61,0x51,0x49,0x46},{0x21,0x41,0x45,0x4B,0x31},{0x18,0x14,0x12,0x7F,0x10},
    {0x27,0x45,0x45,0x45,0x39},{0x3C,0x4A,0x49,0x49,0x30},{0x01,0x71,0x09,0x05,0x03},{0x36,0x49,0x49,0x49,0x36},{0x06,0x49,0x49,0x29,0x1E},
    {0x08,0x08,0x08,0x08,0x08},{0x00,0x60,0x60,0x00,0x00},
    {0,0,0,0,0},{0,0,0,0,0},{0,0,0,0,0} // space and middle dot = blank
  };
  if (ch >= 'A' && ch <= 'Z') return f[ch - 'A'];
  if (ch >= '0' && ch <= '9') return f[26 + ch - '0'];
  if (ch == '-') return f[36];
  if (ch == '.') return f[37];
  return f[38]; // space / middle dot / unknown
}
inline int textWidth(const char *s, int sc, int sp) {
  int n = 0; while (s[n]) ++n;
  return n * (5 * sc + sp) - sp;
}
inline void drawText(uint16_t *fb, const char *s, int x, int y, int sc, uint16_t c, float alpha, int sp) {
  int cx = x;
  for (int i = 0; s[i]; ++i) {
    const uint8_t *g = glyph(s[i]);
    for (int col = 0; col < 5; ++col) for (int row = 0; row < 7; ++row)
      if (g[col] & (1 << row)) fillRect(fb, cx + col * sc, y + row * sc, sc, sc, c, alpha, true);
    cx += 5 * sc + sp;
  }
}
inline void drawTextCentered(uint16_t *fb, const char *s, int y, int sc, uint16_t c, float alpha, int sp) {
  drawText(fb, s, (Size - textWidth(s, sc, sp)) / 2, y, sc, c, alpha, sp);
}
inline void drawEmblem(uint16_t *fb, float cx, float cy, float r, float alpha) {
  uint16_t chrome = rgb565(0xD5DDE6), chromeSh = rgb565(0x8894A2), white = rgb565(0xFFFFFF);
  ringArc(fb, cx, cy, r * 0.92f, r * 0.16f, 0, 360, chrome, alpha, true);
  ringArc(fb, cx, cy, r * 0.78f, r * 0.05f, 0, 360, chromeSh, alpha * 0.7f, true);
  float sw = r * 0.15f;
  stroke(fb, cx - 0.30f * r, cy - 0.42f * r, cx - 0.62f * r, cy + 0.42f * r, sw, white, alpha, true);
  stroke(fb, cx - 0.30f * r, cy - 0.42f * r, cx + 0.06f * r, cy + 0.42f * r, sw, white, alpha, true);
  stroke(fb, cx - 0.47f * r, cy + 0.10f * r, cx - 0.12f * r, cy + 0.10f * r, sw * 0.85f, white, alpha, true);
  stroke(fb, cx + 0.30f * r, cy - 0.42f * r, cx - 0.02f * r, cy + 0.42f * r, sw, white, alpha, true);
  stroke(fb, cx + 0.30f * r, cy - 0.42f * r, cx + 0.64f * r, cy + 0.42f * r, sw, white, alpha, true);
  stroke(fb, cx + 0.04f * r, cy + 0.10f * r, cx + 0.46f * r, cy + 0.10f * r, sw * 0.85f, white, alpha, true);
}

// sprite placement & photo-coordinate mapping
static const int OX = 108, OY = 74;
static const float X0 = 73.0f, Y0 = 7.0f;
static const float SXc = 1990.0f / AimaSprite::W, SYc = 1588.0f / AimaSprite::H;
struct Wheel { float cx, cy, rx, ry, rim; int spokes, tread; };
static const Wheel Wheels[2] = {
  {358, 1332, 196, 222, 0.64f, 8, 26},
  {1435, 1328, 172, 194, 0.66f, 6, 22}
};
inline bool maskBit(const uint8_t *mask, int idx) { return (mask[idx >> 3] >> (idx & 7)) & 1; }
inline float frac(float x) { return x - floorf(x); }
inline uint16_t wheelColor(int gy, int gx, const Wheel &w, float theta) {
  float px = X0 + (gx + 0.5f) * SXc, py = Y0 + (gy + 0.5f) * SYc;
  float u = (px - w.cx) / w.rx, v = (py - w.cy) / w.ry;
  float dd = sqrtf(u * u + v * v);
  uint8_t idx;
  if (dd > w.rim) {
    idx = (uint8_t)(PI_TIRE);
    if (dd > 0.90f) {
      float aa = atan2f(v, u) - theta;
      float fr = frac((aa + 3.14159265f) / 6.2831853f * w.tread);
      if (fr < 0.38f) idx = (uint8_t)(PI_TIREHI);
    }
  } else if (dd > w.rim * 0.86f) idx = (uint8_t)(PI_CHROME);
  else if (dd > w.rim * 0.72f) idx = (uint8_t)(PI_CHROMESH);
  else {
    float ang = atan2f(v, u) - theta;
    float step = 6.2831853f / w.spokes;
    float m = ang + 3.14159265f;
    float mm = m - step * floorf(m / step);
    float fr = fabsf(mm - step * 0.5f) / (step * 0.5f);
    if (fr < 0.26f && dd > 0.18f) idx = (uint8_t)(PI_CHROMEHI);
    else if (dd > 0.42f) idx = (uint8_t)(PI_DARK);
    else if (dd > 0.16f) idx = (uint8_t)(dd > 0.28f ? PI_CHROMESH : PI_CHROMEDK);
    else idx = (uint8_t)(PI_CHROME);
  }
  return AimaSprite::Palette[idx];
}

inline void softSmoke(uint16_t *fb, uint32_t ms, float strength) {
  struct Em { float x, y, unit; };
  const Em ems[2] = { {OX + 165.0f, OY + 185.0f, 1.0f}, {OX + 34.0f, OY + 187.0f, 0.95f} };
  const uint16_t colHi = rgb565(0xF2F7FB), colLo = rgb565(0xC9D2DA);
  const uint32_t T = 1500; const int N = 6;
  for (int e = 0; e < 2; ++e) {
    for (int i = 0; i < N; ++i) {
      float p = frac((float)ms / T + (float)i / N + e * 0.37f);
      float rise = powf(p, 1.15f);
      float unit = ems[e].unit;
      float wob = sinf(ms * 0.004f + i * 2.1f) * (2 + 3 * p);
      float x = ems[e].x + (4 + 36 * p) * unit + wob * unit;
      float y = ems[e].y - (2 + 26 * rise) * unit;
      float r = (4.2f + 14.0f * powf(p, 1.05f)) * unit;
      float a = 0.46f * strength * sinf(3.14159265f * fminf(1.0f, p * 1.02f)) * (p < 0.1f ? p / 0.1f : 1);
      uint16_t col = p < 0.35f ? colHi : colLo;
      softCircle(fb, x, y, r, col, a, 1.7f);
      softCircle(fb, x - r * 0.18f, y - r * 0.18f, r * 0.55f, colHi, a * 0.5f, 1.9f);
    }
  }
}

inline void render(uint16_t *fb, uint32_t ms) {
  float tInt = ease(ms / 650.0f), fade = 1 - ease(((float)ms - 4150.0f) / 320.0f);
  float gain = tInt * fade;
  float progress = ease(ms / 2800.0f);
  uint16_t accent = rgb565(0xE8334A);
  ringArc(fb, 233, 233, 211, 1, -90, 270, rgb565(0x32414E), 0.7f * gain, true);
  ringArc(fb, 233, 233, 211, 3, -90, -90 + 360 * progress, accent, 0.85f * gain, true);
  float head = -90 + 360 * progress;
  ringArc(fb, 233, 233, 203, 2, head - 22, head, rgb565(0xF3FAFF), 0.8f * gain, true);
  for (int a = 0; a < 360; a += 15) {
    float r = a * 0.01745329252f;
    float inner = (a % 45 == 0) ? 191 : 196;
    stroke(fb, 233 + cosf(r) * inner, 233 + sinf(r) * inner, 233 + cosf(r) * 199, 233 + sinf(r) * 199, 1, rgb565(0x667583), 0.65f * gain, true);
  }
  // top lockup
  float topA = ease(((float)ms - 150.0f) / 650.0f) * fade;
  drawEmblem(fb, 196, 58, 13, 0.95f * topA);
  drawText(fb, "AIMA", 219, 48, 3, rgb565(0xE8EEF4), 0.92f * topA, 2);

  // scooter pixel sprite
  float bike = ease(((float)ms - 300.0f) / 850.0f) * fade;
  if (bike > 0.01f) {
    float theta = (ms / 1000.0f) * 1.05f * 6.2831853f;
    float thetaR = theta * 1.08f;
    for (int gy = 0; gy < AimaSprite::H; ++gy) {
      int sy = OY + gy; if (sy < 0 || sy >= Size) continue;
      for (int gx = 0; gx < AimaSprite::W; ++gx) {
        int idx = gy * AimaSprite::W + gx;
        uint16_t c;
        bool isFront = maskBit(AimaSprite::MaskFront, idx);
        bool isRear = !isFront && maskBit(AimaSprite::MaskRear, idx);
        if (isFront) c = wheelColor(gy, gx, Wheels[0], theta);
        else if (isRear) c = wheelColor(gy, gx, Wheels[1], thetaR);
        else {
          uint8_t v = AimaSprite::Rows[idx];
          if (v == 255) continue;
          c = AimaSprite::Palette[v];
        }
        setPx(fb, OX + gx, sy, dim565(c, bike));
      }
    }
    softSmoke(fb, ms, fade);
  }
  // bottom title
  float title = ease(((float)ms - 900.0f) / 850.0f) * fade;
  int ty = 270 + (int)((1 - title) * 9);
  drawTextCentered(fb, "AIMA", ty, 5, rgb565(0xF4F8FC), title, 2);
  stroke(fb, 195, 314, 271, 314, 2, accent, title, false);
  drawTextCentered(fb, "Q5 PRO - RIDE YOUR WAY", 332, 1, rgb565(0x9DB0BF), title, 2);
}
} // namespace AimaAnimation
