# BestNode branding

The mascot is a computer holding up White and Black, the winner of a cock fight without the cruelty. Peter chose
it on 2026-12-14 from the proposals in the project thread ("A Champion").

| File | Use |
| --- | --- |
| `bestnode-mascot-light.svg`, `bestnode-mascot-dark.svg` | The mascot on light and dark backgrounds |
| `bestnode-app-icon.svg`, `png/bestnode-app-icon-*.png` | App icon for installers and shortcuts (64 to 1024 px; 180 px is the Apple touch icon) |
| `bestnode-favicon.svg`, `png/bestnode-favicon-*.png` | Icon at 16 to 48 px: only the face, the arms and pieces vanish at that size |
| `bestnode.ico` | Windows icon: the favicon at 16, 32 and 48 px and the app icon at 256 px |

These are copies of the server's `branding/` (bestnode-server); change them there first. The drawing in the web UI
is `src/main/frontend/src/components/Logo.tsx`, coloured by the `--logo-*`
tokens in `index.css`. These files hold the same drawing with those tokens' palette values, and `palette.test.ts`
fails on any colour in them that is not in the approved palette (ADR 0036). The PNGs and the ICO are renders of
the SVGs (Chromium for the PNGs, Pillow for the ICO); render them again after changing an SVG.
