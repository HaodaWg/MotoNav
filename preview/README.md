# Aima Q5 Pro animation pipeline (preview)

Tools and intermediate assets used to turn a reference photo of an Aima Q5 Pro
electric scooter into pixel art, then into the 466x466 boot / home animations
that are rendered by the firmware (`firmware/boards/175/MotoNav/AimaAnimation.h`,
`AimaSprite.h`, `AimaHomeSprite.h`).

## Pipeline

1. **Trace parts from the reference photo** (optional, results are committed)
   - `photo_tools.mjs` / `trace_photo.mjs` / `manual_parts.mjs` -> `traced_parts.json`
   - `export_manual_json.mjs` -> `manual_shapes.json`
   - Needs a 2200x1750 crop of the reference photo as raw BGR (`crop_bike.bgr`, or
     `crop_bike.png` for the Python step). Put it in `preview/_tmp/` or point
     `MOTONAV_TMP` / `MOTONAV_PHOTO` / `MOTONAV_PHOTO_RAW` at it.
2. **Cut the scooter out** (`cutout.py`, needs Pillow + OpenCV + NumPy)
   - produces `scooter_cutout.png` (transparent RGBA) + preview JPGs.
3. **Pixel art** (`pixelart_v2.py`, 240x192 grid; `pixelart_clean.py` / `pixelate.py` are earlier iterations)
   - produces `pixel_art_scooter_240.png/.json` (26-colour curated palette).
4. **GIF previews & firmware sprites** (`render_pixel_gif.mjs`, needs Node.js)
   - `node render_pixel_gif.mjs gif` -> `pixel_art_boot_preview.gif`,
     `pixel_art_home_preview.gif`, `pixel_art_preview.gif`
   - `gen/AimaSprite.h` is the generated C++ header copied into the firmware
     sketch (240x192 boot sprite, 26-colour palette, wheel masks).
   - The 60x48 home sprite (`AimaHomeSprite.h`) is a 4x4 majority downsample of
     that sprite, drawn 3x3 per cell on the round screen.
   - `render_aima.mjs` / `aima_*_preview.gif` are the earlier vector-art previews.
   - `rider_person.mjs` holds the original MotoNav pixel person frames (columns
     0..19 of the firmware RIDER sprite) used on the home screen.

## Firmware integration (this branch)

- `firmware/boards/175/MotoNav/BootAnimation.h`: the original APRILIA entry
  (id 10) now renders `AimaAnimation::render()`; the default MotoNav animation
  and all other brand animations are unchanged. `AimaId = 10` is also used by
  the boot-loop duration check in `MotoNav.ino`.
- `firmware/boards/175/MotoNav/AimaAnimation.h`: 4.5 s boot animation (bezel
  ring sweep, Aima AA emblem, pixel scooter with rotating wheels + soft smoke,
  AIMA title and tagline).
- `firmware/boards/175/MotoNav/MotoNav.ino`: home/waiting screen (`drawRider`
  / `animateCat`) now draws the original pixel person plus the low-res Aima
  scooter with rotating wheels and smoke; `ready` waves / normal brightness /
  faster wheels, `no link` sleeps with zzz beside the person / dimmed / slower.
- `firmware/build-aima.ps1`: builds board 1.75 into `.build/175` and writes
  `dist/175/panel0/MotoNav-Aima_1.75_v7.8.11-qweather_panel0_{app_0x10000,full_0x0}.bin`.
- Android app is not modified; choose the existing "Aprilia" boot animation
  option in the app to play the Aima boot animation.
