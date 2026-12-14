# 1004: The web UI takes the server's palette

- **Status:** accepted
- **Date:** 2026-12-13
- **Decided by:** Peter ("Der BestNode Client hat noch das alte Theme. Bitte an den Server anpassen.")
- **Follows:** bestnode-server [0024](https://github.com/Big-Whoop/bestnode-server/blob/main/docs/decisions/0024-named-colour-palette.md)
- **Amended by:** bestnode-server [0036](https://github.com/Big-Whoop/bestnode-server/blob/main/docs/decisions/0036-palette-changes-only-with-peters-consent.md) (palette changes only with Peter's explicit consent)

## Context

The client's web UI (ADR 1003) kept the zinc greys, Tailwind blue and pure black and white that the server's web
UI dropped with its named palette (server ADR 0024). Peter wants both UIs to look alike.

## Decision

- The client's `index.css` holds the server's palette: the same names and values, only those this UI uses, and
  the server's theme tokens, light and dark. A colour changes in the server first and is copied here.
- The same rules as in the server: every colour is a palette name; running (the games badge, busy engines) is
  the server's running blue (`info-strong`), errors red, warnings amber, success green. A colour outside the
  palette needs a reason in its pull request and an entry in both palettes.
- `palette.test.ts` is the server's, unchanged, and fails on a colour literal outside the palette, on Tailwind's
  colour scales and on an unused name.
- Two tokens of the client's own, from palette names only: `link` (the accent, `indigo-68` in the dark theme so
  links read on the cards) and `scrim` (the dialog's backdrop, the dark page background at 60 %).

## Consequences

- The two palettes are copies; a change to the server's palette needs a follow-up here. The light theme is the
  server's, which Peter has still to review.
- Since server ADR 0036 the palette is Peter's: a colour is changed, added or removed only with his consent to
  that one change, asked as a single explicit question. `palette.test.ts` holds the approved list and fails on
  any difference; it is the server's test with this UI's subset of the list.
