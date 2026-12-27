export interface Dated { date: string; value: number }
export interface SessionPoint { x: string; session: number; trend: number | null }

/** One entry per session, each with the 28-day trend value of its date. */
export function sessionSeries(points: Dated[], rolling: Dated[]): SessionPoint[] {
  const rollByDate = new Map(rolling.map((r) => [r.date, r.value]));
  return points.map((p) => ({
    x: p.date.slice(5),
    session: p.value,
    trend: rollByDate.get(p.date) ?? null,
  }));
}

// At the opacity in use, a pile this deep is already 97% solid.
const MAX_PILE = 6;

// Not zero: WebKit paints the cap of a zero-length segment twice, which darkens the dot.
const DOT_SEGMENT = "h.01";

/** Paths that draw one dot per point when stroked with round caps `size` wide. Translucent
 * dots only darken each other across paths, so dots that overlap go to different paths. */
export function dotPaths(
  points: readonly { x: number | null; y: number | null }[], size: number,
): string[] {
  const paths: string[] = [];
  const piles = new Map<string, number>();
  for (const { x, y } of points) {
    if (x == null || y == null) continue;
    const col = Math.floor(x / size);
    const row = Math.floor(y / size);
    const cell = `${col},${row}`;
    const below = piles.get(cell) ?? 0;
    piles.set(cell, below + 1);
    // Cells of one checkerboard group are a full dot apart, so their dots cannot touch.
    const group = (col & 1) + 2 * (row & 1);
    const path = group + 4 * (below % MAX_PILE);
    paths[path] = `${paths[path] ?? ""}M${x.toFixed(2)} ${y.toFixed(2)}${DOT_SEGMENT}`;
  }
  return paths.filter(Boolean);
}

// A year of days still animates.
const MAX_ANIMATED_POINTS = 400;

/** Recharts recomputes every point on every animation frame, so long lines appear at once. */
export function lineAnimation(points: number): "auto" | false {
  return points > MAX_ANIMATED_POINTS ? false : "auto";
}
