import type { PmcDay, Trends, WeekVolume } from "../api";
import { PmcChart } from "./Dashboards";
import { ExecutionQualityCards } from "./ExecutionQualityCards";
import { TrendsView } from "./TrendsView";

/** The Fitness tab's charts, kept in one module so the tab is one lazy chunk. */
export function FitnessTab({
  pmc, pmcTotal, pmcRange, onPmcRange, trends, weekly, trendsRange, onTrendsRange, connected, onSynced,
}: {
  pmc: PmcDay[]; pmcTotal: number; pmcRange: number; onPmcRange: (days: number) => void;
  trends: Trends | null; weekly: WeekVolume[];
  trendsRange: number; onTrendsRange: (days: number) => void;
  connected: boolean; onSynced: () => void;
}) {
  return (
    <>
      {pmcTotal > 0 ? (
        <PmcChart days={pmc} range={pmcRange} onRange={onPmcRange} />
      ) : (
        <div className="card">
          <p className="muted">Connect Strava and sync to populate your fitness chart.</p>
        </div>
      )}
      {trends && (
        <TrendsView
          trends={trends}
          weekly={weekly}
          pmc={pmc}
          range={trendsRange}
          onRange={onTrendsRange}
          connected={connected}
          onSynced={onSynced}
        />
      )}
      {trends && <ExecutionQualityCards trends={trends} />}
    </>
  );
}
