# 0077: Fonts are served by the app

- Status: Accepted
- Date: 2026-12-26
- Supersedes: the Google Fonts allowance in 0074

## Context

`index.html` loaded its typefaces from a Google Fonts stylesheet. A stylesheet in the head
blocks the first paint, so a font host that accepts a connection and never answers kept the
page blank for about 30 seconds. Every visit also told Google the visitor's address.

Options considered:

- Load the Google stylesheet without blocking. This removes the wait, but keeps the third
  party, the policy exception and a later font change.
- Commit the font files. This has no update path and copies third-party files into the repo.
- Use the Fontsource packages, which carry the same families with the same character ranges.

## Decision

- Space Grotesk and IBM Plex Mono come from `@fontsource-variable/space-grotesk` and
  `@fontsource/ibm-plex-mono`, version 5. Vite puts the files under `/assets/` with a hash in
  the name, so the existing one-year cache rule covers them.
- `font-display: swap` stays, so text shows in a fallback font until the files arrive.
- The Content-Security-Policy no longer allows any Google host. The rest of 0074 stands.
- Vite never inlines fonts, because the policy blocks `data:` fonts.
- Both licence texts are served under `/licenses/`.

## Consequences

- The page needs no other company to draw its text, on hosted and self-hosted copies.
- Font files add to the image, and font traffic now comes from the app.
- Version 6 splits the characters differently and moves arrows into the web font. Compare
  screenshots before upgrading.
- A new typeface must be added as a package, not as a link to a font host.
