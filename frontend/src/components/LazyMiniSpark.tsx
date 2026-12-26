import { lazyChunk } from "./LazyBoundary";

/** MiniSpark for views that are mostly not charts (Tests, admin), so they do
 * not pull recharts into the entry chunk. Render it inside a LazyBoundary. */
export const LazyMiniSpark = lazyChunk(() => import("./Dashboards").then((m) => m.MiniSpark));

/** Same box as a rendered MiniSpark, so the layout holds while the chunk loads. */
export function MiniSparkLoading() {
  return <div className="mini mini-loading" role="status" aria-label="Loading chart" />;
}
