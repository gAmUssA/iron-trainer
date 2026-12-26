# 0076: Chart code loads on demand

- Status: Accepted
- Date: 2026-12-26

## Context

The web app shipped as one JavaScript file of 870 kB (252 kB gzip). Recharts and its
dependencies were more than half of it, and the Today view needed them only for three small
sparklines and for two cards that happened to live in chart modules.

Splitting the file has a cost. Asset names carry a content hash and are cached as immutable,
and the server answers a missing asset with a real 404 (`SpaFallback`). A tab that was opened
before a deploy therefore asks for a chunk that no longer exists.

Options considered: keep one file; split by tab; split by tab and also fetch the chunks while
the browser is idle. Splitting by tab alone made the first chart click about 1.4 s slower on
Slow 4G. Idle fetching removes nearly all of that, but visitors who never open a chart tab
still download the chart code.

## Decision

- No module reachable from the entry point without a dynamic import may import recharts.
  Today's cards live in recharts-free modules and its sparkline is a plain SVG.
- The Fitness, Recovery and WHOOP tabs, and the small chart used by Tests and the admin
  console, load through `lazyChunk` inside a `LazyBoundary`.
- Once Today's data and the web fonts have arrived, `prefetchWhenIdle` imports the three tab
  chunks one at a time while the browser is idle. It does nothing when the browser reports data saving. A failed
  prefetch is dropped: the click imports again and is handled as below.
- When a chunk fails to load, `LazyBoundary` checks that the server answers, then reloads the
  page once, unless the visitor has already left that view. A session flag, cleared when a
  lazy view is next shown, stops a second automatic reload. A prefetch does not clear it.
  If the server does not answer, or the reload did not help, it shows a message with a reload
  button and leaves the rest of the app usable.

## Consequences

- First-time visitors download and run less code before Today appears. A click on a
  chart tab before the prefetch finishes, or with data saving on, waits for the chart code.
- A visit downloads about as much in total as it did with one file.
- A new view that draws charts must sit behind `lazyChunk` and `LazyBoundary`, or it puts
  recharts back into the first download.
- Missing assets must keep returning an error status. If they ever returned the HTML shell,
  the import would fail in a way this recovery was not tested against.
- The recovery reloads the page. On the chart tabs nothing has rendered yet, so no input is
  lost. The Tests tab shows its form while its small chart loads, so text typed in that short
  moment is lost if a deploy has just replaced the chunk.
