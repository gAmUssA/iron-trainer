# 0074: Browser security headers

- Status: Accepted
- Date: 2026-12-24
- Superseded in part: 0077 removes the Google Fonts allowance

## Context

The backend serves the web app on a public address and sent no security headers. Sign-in
callbacks carry one-time codes in the address, and nothing stopped another site from
framing the app.

## Decision

Quarkus sends these with every response, including static files:

- `X-Content-Type-Options: nosniff` and `X-Frame-Options: DENY`.
- `Referrer-Policy: strict-origin-when-cross-origin`, so other sites never see a callback code.
- `Strict-Transport-Security` for one year. Subdomains and browser preload lists are left out,
  because both are hard to undo.
- `Content-Security-Policy` that allows only this app, Apple's sign-in and Google Fonts.
  Scripts have no inline exception, so the theme script is a file. Styles do have one,
  because the chart library and the privacy page need it.

## Consequences

- A new third-party script, font, image or API host must be added to the policy, or the
  browser blocks it.
- Development mode only blocks framing, because the Quarkus Dev UI uses inline scripts.
- The theme script is one extra small request before the first paint.
