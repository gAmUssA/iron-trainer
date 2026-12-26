# 0078: The browser keeps the page shell and the coming sessions

- Status: Accepted
- Date: 2026-12-26

## Context

The production server sleeps when idle. The first request after that waits about 2.7 seconds,
even for `/`, so a returning athlete saw a blank page and then waited again for data.

Measured with the first request delayed by 2.7 seconds, time until today's session shows:

| Option | Fast network | Slow 4G |
|---|---|---|
| Before | 2.8 s | 4.0 s |
| Page shell, race and coming sessions | 0.36 s | 0.34 s |
| The same plus readiness, recovery and records | 0.36 s | 0.39 s |

An earlier build showed that saved data alone and a saved page alone each stay near 3 seconds. A
`stale-while-revalidate` header on `/` would have avoided a service worker, but Chromium ignored
it when opening a page.

## Decision

**Saved data.** The race name and date, and the next week of planned sessions (sport, title,
length, intensity), are kept in `localStorage`. Today's session is shown with the time of the
copy until fresh data replaces it.

- No health data is saved: no readiness call, recovery figures, heart rate, thresholds, records
  or completed activities. Session descriptions are left out because they name heart-rate zones.
  Saving more would not be faster, so it needs its own decision.
- `/api/status` returns `athlete_id`. A copy for another athlete, or any answer that nobody is
  signed in, deletes it. So do logout and disconnecting Strava.
- The session cookie is hidden from scripts, so the app records when a sign-in happened and
  shows nothing after the cookie's 14 days. A session that began before this change shows
  nothing until the next sign-in.
- A copy is shown for at most 7 days. Unreadable, older-version or undrawable copies are deleted.

**Page shell.** A small service worker, `sw.js`, handles only `/`, `/theme.js` and `/assets/`.

- It asks the server first and uses the saved page after 300 ms, or on an error. After a deploy,
  one visit can still run the previous build. The next visit runs the new one.
- A page is saved only after all the files it names are saved.
- When a chart chunk is missing, `LazyBoundary` (0076) asks for `/` and then reloads. The worker
  saves that answer first. Without this, a server slower than 300 ms led back to the old page.
- `/sw.js` is sent with `no-cache`. A missing file under `/assets/` is sent with `no-store`,
  because the old one-year rule also covered 404 answers.

## Turning it off

Copy `frontend/sw-off.js` over `frontend/public/sw.js` and deploy. Each browser removes the
worker and its saved page on its next visit. Do not delete `sw.js`: browsers keep the old worker
when the file is missing. A browser that does not come back keeps the worker.

## Consequences

- A fault in the worker cannot be undone by a rollback alone. It needs the off switch, and each
  browser has to visit once.
- The copy is not encrypted. A session title is free text, so it can say what the planner wrote.
- Raise the version in `savedToday.ts` when the saved shape changes.
- New public files that the first paint needs must be added to the worker.
- Frontend tests run with Node's own test runner as part of `npm run build`, so CI and the
  image build run them. They need Node 22.18 or later.
