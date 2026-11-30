# Foldmark app icon: four concepts

**The choice:** concept 1, "Fold and highlight", chosen by the operator on 2026-11-29 ("I like icon number 1"). The rabbit nod of concept 4 was
liked but felt too playful for a documents app, so there is no rabbit anywhere.

**Where concept 1 is used** (made from its SVGs by one script, so they match):
- `app/src/main/res/drawable/ic_launcher_foreground.xml`: the foreground layer;
- `app/src/main/res/drawable/ic_launcher_monochrome.xml`: the themed-icon layer (Android 13+), with its gaps as `evenOdd`;
- `app/src/main/res/mipmap-anydpi/ic_launcher.xml`: the adaptive icon, with the background `@color/ic_launcher_background` (`#2457C5`);
- `docs/release/play/graphics/icon-512.svg`: Google Play's 512 × 512 icon (full bleed; Play rounds the corners);
- `docs/release/play/graphics/feature-graphic.svg`: Google Play's 1024 × 500 feature graphic.

Concepts 2 to 4 stay here for the record.

Open `preview.html` (self-contained, no network) to see each concept under the launcher masks, at 192, 96, 48 and 24 px, on light and dark wallpapers, and as a themed icon.

- [`concept-1-fold-and-highlight`](concept-1-fold-and-highlight/README.md): Fold and highlight
- [`concept-2-hinge`](concept-2-hinge/README.md): Hinge
- [`concept-3-paper-fold`](concept-3-paper-fold/README.md): Paper fold
- [`concept-4-dog-ears`](concept-4-dog-ears/README.md): Dog-ears (the rabbit hint)

Each folder holds `background.svg`, `foreground.svg` and `monochrome.svg` (viewBox 0 0 108 108, plain paths) and a README with the idea and why it reads at small sizes.
