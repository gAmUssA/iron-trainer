import type { RecoveryDay } from "../api";

/** Sleep, HRV, resting HR from the athlete's own phone (Health Auto Export):
 * latest value, 7-day sparkline, and a delta vs the personal baseline — so a
 * sliding HRV is visible BEFORE it's bad enough to flip the readiness call.
 * Rendered only when data exists; the pipeline is optional. */
export function RecoveryCard({ days }: {
  days: Pick<RecoveryDay, "date" | "sleep_h" | "deep_h" | "rem_h" | "hrv_ms" | "rhr_bpm">[];
}) {
  // API is newest-first; charts read left→right oldest-first.
  const series = [...days].reverse();
  const latest = days[0];
  if (!latest) return null;

  const tiles = [
    {
      label: "Sleep",
      field: "sleep_h" as const,
      value: latest.sleep_h,
      unit: "h",
      fmt: (v: number) => v.toFixed(1),
      sub: latest.deep_h != null || latest.rem_h != null
        ? `deep ${latest.deep_h?.toFixed(1) ?? "–"}h · REM ${latest.rem_h?.toFixed(1) ?? "–"}h`
        : null,
      goodWhenUp: true,
      color: "var(--swim)",
    },
    {
      label: "HRV",
      field: "hrv_ms" as const,
      value: latest.hrv_ms,
      unit: "ms",
      fmt: (v: number) => v.toFixed(0),
      sub: null,
      goodWhenUp: true,
      color: "var(--ok)",
    },
    {
      label: "Resting HR",
      field: "rhr_bpm" as const,
      value: latest.rhr_bpm,
      unit: "bpm",
      fmt: (v: number) => v.toFixed(0),
      sub: null,
      goodWhenUp: false,
      color: "var(--bike)",
    },
  ];

  return (
    <div className="card">
      <div className="chart-head">
        <div>
          <h2 className="card-title">Recovery</h2>
          <div className="card-sub">
            From your phone (Health Auto Export). Feeds the readiness call.
          </div>
        </div>
        <div className="card-sub">last push {latest.date}</div>
      </div>
      <div className="recovery-tiles">
        {tiles.map((t) => {
          const all = series
            .filter((d) => d[t.field] != null)
            .map((d) => ({ v: d[t.field] as number }));
          // Sparkline shows the last 7 samples; the baseline uses the full
          // fetch window (14d) so clamping the chart doesn't move the delta.
          const points = all.slice(-7);
          const prior = all.slice(0, -1).map((p) => p.v);
          const base = prior.length >= 3 ? prior.reduce((a, b) => a + b, 0) / prior.length : null;
          const delta = base != null && t.value != null ? t.value - base : null;
          const good = delta != null && (t.goodWhenUp ? delta >= 0 : delta <= 0);
          return (
            <div className="recovery-tile" key={t.label}>
              <div className="label">{t.label}</div>
              <div className="value">
                {t.value != null ? (
                  <>
                    {t.fmt(t.value)}
                    <span className="unit">{t.unit}</span>
                  </>
                ) : (
                  "–"
                )}
              </div>
              {t.sub && <div className="tile-sub">{t.sub}</div>}
              {delta != null && (
                <div className={`delta ${good ? "up" : "down"}`}>
                  {delta >= 0 ? "▲" : "▼"} {t.fmt(Math.abs(delta))} vs baseline
                </div>
              )}
              {points.length >= 3 && (
                <div className="spark">
                  <Sparkline values={points.map((p) => p.v)} color={t.color} />
                </div>
              )}
            </div>
          );
        })}
      </div>
    </div>
  );
}

const SPARK_H = 34, SPARK_TOP = 4, SPARK_BOTTOM = 2;

/** Min-to-max line across the full width. Plain SVG, so Today needs no chart
 * library; the stroke keeps its width while the viewBox stretches. */
function Sparkline({ values, color }: { values: number[]; color: string }) {
  const min = Math.min(...values), max = Math.max(...values);
  const plot = SPARK_H - SPARK_TOP - SPARK_BOTTOM;
  const pts = values.map((v, i) => {
    const x = (i / (values.length - 1)) * 100;
    const y = max === min ? SPARK_TOP + plot / 2 : SPARK_TOP + (1 - (v - min) / (max - min)) * plot;
    return `${x},${y}`;
  });
  return (
    <svg className="spark-line" viewBox={`0 0 100 ${SPARK_H}`} preserveAspectRatio="none" aria-hidden>
      <polyline points={pts.join(" ")} fill="none" stroke={color} strokeWidth={1.6}
        vectorEffect="non-scaling-stroke" />
    </svg>
  );
}
