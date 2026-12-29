import { useEffect, useState } from "react";
import {
  Bar, CartesianGrid, ComposedChart, ReferenceArea, ReferenceLine, ResponsiveContainer, Tooltip, XAxis, YAxis,
} from "recharts";
import { chart } from "../chartTheme";
import {
  countCell, coverageNote, hasSessions, splitBars, type IntensityDistribution, type SplitBar,
} from "../intensity";
import { fetchIntensityDistribution } from "../intensityApi";

// One hue from faint to full, because intensity is ordered and the sport colours are taken next door.
const shade = (pct: number) => `color-mix(in srgb, var(--violet) ${pct}%, var(--card))`;
const BAND = { easy: shade(46), moderate: shade(72), hard: "var(--violet)", none: "var(--dot-off)" };
const SEGMENT = { stackId: "split", stroke: "var(--card)", strokeWidth: 2, isAnimationActive: false };

function SplitTooltip({ active, payload }: { active?: boolean; payload?: readonly { payload?: SplitBar }[] }) {
  const w = active ? payload?.[0]?.payload : undefined;
  if (!w) return null;
  return (
    <div style={{ ...chart.tooltip, padding: "8px 10px" }}>
      <b>Week of {w.week_start}{w.in_progress ? " (in progress)" : ""}</b>
      <div>Easy: {countCell(w.easy, w.easy_pct)}</div>
      <div>Moderate: {countCell(w.moderate, w.moderate_pct)}</div>
      <div>Hard: {countCell(w.hard, w.hard_pct)}</div>
      {w.unclassified > 0 && <div>No usable data: {w.unclassified}</div>}
      {w.status === "insufficient_data" && <div>Not enough data for a split</div>}
    </div>
  );
}

/** Weekly split of sessions by intensity against the 80/20 target. `refresh` is any value that
 * changes when activities may have changed. */
export function IntensityDistributionCard({ refresh }: { refresh: unknown }) {
  const [data, setData] = useState<IntensityDistribution | null>(null);
  const [error, setError] = useState(false);
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    let live = true;
    setError(false);
    fetchIntensityDistribution()
      .then((d) => { if (live) setData(d); })
      .catch(() => { if (live) { setData(null); setError(true); } });
    return () => { live = false; };
  }, [refresh, attempt]);

  return (
    <div className="card">
      <h2 className="card-title">Intensity Distribution</h2>
      <div className="card-sub">Share of each week's swim, bike and run sessions that were easy, moderate or hard</div>
      {error ? (
        <div role="alert">
          <p className="error-text">The intensity split could not be loaded.</p>
          <button className="btn tiny" onClick={() => setAttempt((n) => n + 1)}>Load again</button>
        </div>
      ) : !data ? (
        <p className="muted small" role="status" style={{ minHeight: 300 }}>Loading intensity split…</p>
      ) : !hasSessions(data.weeks) ? (
        <p className="muted small">No swim, bike or run sessions in the last {data.weeks.length} weeks.</p>
      ) : (
        <SplitChart data={data} />
      )}
    </div>
  );
}

function SplitChart({ data }: { data: IntensityDistribution }) {
  const { target, weeks } = data;
  const unknownWeeks = weeks.some((w) => w.status === "insufficient_data");
  return (
    <>
      {data.middle_heavy_reason && <p className="intensity-note">{data.middle_heavy_reason}</p>}
      <ResponsiveContainer width="100%" height={280}>
        <ComposedChart data={splitBars(weeks)} margin={{ top: 14, right: 16, left: 0, bottom: 0 }}>
          <CartesianGrid stroke={chart.grid} vertical={false} />
          <XAxis dataKey="label" tick={chart.tick} stroke={chart.grid} minTickGap={12} />
          <YAxis width="auto" tick={chart.tick} stroke={chart.grid} domain={[0, 100]} ticks={[0, 25, 50, 75, 100]}
                 allowDataOverflow tickFormatter={(v: number) => `${v}%`} />
          <Tooltip content={SplitTooltip} cursor={{ fill: "rgba(128,128,128,0.12)" }} />
          <Bar dataKey="easy_pct" name="Easy" fill={BAND.easy} {...SEGMENT} />
          <Bar dataKey="moderate_pct" name="Moderate" fill={BAND.moderate} {...SEGMENT} />
          <Bar dataKey="hard_pct" name="Hard" fill={BAND.hard} {...SEGMENT} />
          <Bar dataKey="no_split" name="Not enough data" fill={BAND.none} fillOpacity={0.45} {...SEGMENT} />
          <ReferenceArea y1={target.easy_low_pct} y2={target.easy_high_pct}
                         fill="var(--text)" fillOpacity={0.14} zIndex={500} />
          <ReferenceLine y={target.easy_pct} stroke="var(--text)" strokeDasharray="5 4" zIndex={500} />
        </ComposedChart>
      </ResponsiveContainer>
      <div className="chart-legend">
        <span><span className="sw" style={{ background: BAND.easy }} />Easy</span>
        <span><span className="sw" style={{ background: BAND.moderate }} />Moderate</span>
        <span><span className="sw" style={{ background: BAND.hard }} />Hard</span>
        {unknownWeeks && <span><span className="sw" style={{ background: BAND.none }} />Not enough data</span>}
        <span><span className="intensity-target" />Target for easy: {target.easy_low_pct} to {target.easy_high_pct}%</span>
      </div>
      <p className="card-sub">
        {coverageNote(weeks)} The week marked * is still in progress. Each session counts once, by its average
        intensity, so an interval session with long recoveries can count as moderate.
      </p>
      <details className="intensity-table">
        <summary>Sessions per week</summary>
        <div className="table-scroll">
          <table className="data-table">
            <thead>
              <tr>
                <th scope="col">Week of</th><th scope="col">Easy</th><th scope="col">Moderate</th>
                <th scope="col">Hard</th><th scope="col">No usable data</th>
              </tr>
            </thead>
            <tbody>
              {weeks.map((w) => (
                <tr key={w.week_start}>
                  <th scope="row">{w.week_start}{w.in_progress ? "*" : ""}</th>
                  <td>{countCell(w.easy, w.easy_pct)}</td>
                  <td>{countCell(w.moderate, w.moderate_pct)}</td>
                  <td>{countCell(w.hard, w.hard_pct)}</td>
                  <td>{w.unclassified}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </details>
    </>
  );
}
