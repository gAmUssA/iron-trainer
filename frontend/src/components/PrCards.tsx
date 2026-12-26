import { pace100, type Trends } from "../api";
import { useUnits, metersToUnit, paceInUnit } from "../units";

// ── Personal records ──────────────────────────────────────────────────────────
// Shown on Today; reads the same trends.insights.prs the App already has in hand.
export function PrCards({ prs }: { prs: Trends["insights"]["prs"] }) {
  const { unit } = useUnits();
  const entries: { label: string; pr: (typeof prs)[string]; fmt: (v: number) => string }[] = [
    { label: "Highest average power, ride over 40 min", pr: prs.bike_best_power_40min, fmt: (v) => `${v} W` },
    { label: "Fastest run pace (≥5 km)", pr: prs.run_fastest_pace_5k, fmt: (v) => paceInUnit(v, unit) },
    { label: "Fastest swim pace (≥1 km)", pr: prs.swim_fastest_pace_1k, fmt: pace100 },
    { label: "Longest ride", pr: prs.longest_ride_m, fmt: (v) => `${metersToUnit(v, unit).toFixed(1)} ${unit}` },
    { label: "Longest run", pr: prs.longest_run_m, fmt: (v) => `${metersToUnit(v, unit).toFixed(1)} ${unit}` },
  ];
  const have = entries.filter((e) => e.pr);
  if (!have.length) return null;
  return (
    <div className="card">
      <h2 className="card-title">Personal Records</h2>
      <div className="card-sub">Bests from your synced history</div>
      <div className="pr-grid">
        {have.map((e) => (
          <div className="pr-card" key={e.label}>
            <div className="pr-value">{e.fmt(e.pr!.value)}</div>
            <div className="pr-label">{e.label}</div>
            <div className="pr-meta">{e.pr!.date}{e.pr!.name ? ` · ${e.pr!.name}` : ""}</div>
          </div>
        ))}
      </div>
    </div>
  );
}
