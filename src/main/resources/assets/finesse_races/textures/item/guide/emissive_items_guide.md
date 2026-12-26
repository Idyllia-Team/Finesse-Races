# Finesse Races — Emissive Item Textures (`_e.png`) Guide

Any item in `finesse_races` automatically supports an optional glowing overlay texture without editing JSON models.

## How to Use

1. Place `<texture_name>_e.png` next to `<texture_name>.png` in `assets/finesse_races/textures/item/` (for example: `race_orb.png` → `race_orb_e.png`).
2. Keep only the glowing pixels in `_e.png` and leave everything else transparent (`alpha = 0`). Semi-transparent pixels and `.mcmeta` animations are supported.
3. Press `F3 + T` in-game to reload.

## Notes

- Works in 1st/3rd person hand, dropped on the ground, in item frames, and in GUIs.
- Supports `ItemOverrides` (e.g., `umbrella_open_e.png` / `umbrella_closed_e.png`).
- If `_e.png` is missing, nothing extra is rendered (zero FPS overhead).