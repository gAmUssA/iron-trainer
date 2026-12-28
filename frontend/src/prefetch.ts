type Load = () => Promise<unknown>;

// Safari has no requestIdleCallback.
const FALLBACK_DELAY_MS = 1000;

function whenIdle(run: () => void) {
  if (typeof window.requestIdleCallback === "function") window.requestIdleCallback(run);
  else window.setTimeout(run, FALLBACK_DELAY_MS);
}

/** Runs the imports one at a time while the browser is idle, so a later click finds
 * them loaded. Skipped when the visitor asked to save data. A failure is dropped and
 * ends the run: the click imports again, and LazyBoundary handles that failure. */
export function prefetchWhenIdle(loads: Load[]) {
  const { connection } = navigator as Navigator & { connection?: { saveData?: boolean } };
  if (connection?.saveData) return;
  const [load, ...rest] = loads;
  if (!load) return;
  whenIdle(() => {
    // Fonts are still arriving after the first data; sharing the line delays the text.
    document.fonts.ready.then(load).then(() => prefetchWhenIdle(rest), () => undefined);
  });
}
