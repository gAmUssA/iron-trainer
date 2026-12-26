# 0078: The browser keeps the Today tab and the page shell

- Status: Accepted
- Date: 2026-12-26

## Context

The production server sleeps when idle. The first request after that waits about 2.7 seconds,
even for `/`, so a returning athlete saw a blank page and then waited again for data.

Measured with the first request delayed by 2.7 seconds, time until the Today tab shows data:

| Option | Fast network | Slow 4G |
|---|---|---|
| Before | 2.9 to 3.0 s | 4.0 s |
| Saved data only | 2.8 s | 2.8 s |
| Saved page shell only | 3.1 s | 3.6 s |
| Both | 0.4 s | 0.4 s |

Neither half is worth its cost alone. A `stale-while-revalidate` header on `/` would have
avoided a service worker, but Chromium ignored it when opening a page.

## Decision

**Saved data.** The last Today tab is kept in `localStorage` and shown with its time until
fresh data replaces it.

- Only what that tab shows is saved. The profile, thresholds and weight are not.
- `/api/status` now returns `athlete_id`. A copy for another athlete, or any answer that nobody
  is signed in, deletes it. So do logout and disconnecting Strava.
- The session cookie is hidden from scripts, so the app records when a sign-in happened and
  shows nothing after the cookie's 14 days. A session that began before this change shows
  nothing until the next sign-in.
- A copy lasts at most 7 days, which is also Strava's caching limit (0007). The readiness call
  is shown only on the day it was saved.
- The copy has a version. Unreadable, older-version or undrawable copies are deleted.

**Page shell.** A small service worker, `sw.js`, handles only `/`, `/theme.js` and `/assets/`.

- It asks the server first and uses the saved page after 300 ms, or on an error. A new build
  therefore appears at once when the server is awake, and on the next visit when it is not.
- A page is saved only after all the files it names are saved.
- `/sw.js` is sent with `no-cache`. A missing file under `/assets/` is sent with `no-store`,
  because the old one-year rule also covered 404 answers.

## Privacy

This leaves health data unencrypted in the browser profile. Anyone who can use that profile, or
a script injected into the page, could read it. The page policy (0074) allows no inline or
third-party scripts except Apple's. A signed-in browser already gives the same person the full
data from the server. The new exposure is a copy that stays on disk while the app is not opened,
and a session ended on the server that the browser has not yet heard about.

## Turning it off

Copy `frontend/sw-off.js` over `frontend/public/sw.js` and deploy. Each browser removes the
worker and its saved page on its next visit. Do not delete `sw.js`: browsers keep the old worker
when the file is missing.

## Consequences

- Raise the version in `savedToday.ts` when the saved shape changes.
- After a deploy, one visit can still run the previous build, as an open tab already could.
- New public files that the first paint needs must be added to the worker.
- Frontend tests run with Node's own test runner as part of `npm run build`, so CI and the
  image build run them. They need Node 22.18 or later.
