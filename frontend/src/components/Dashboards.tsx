import { memo } from "react";
import {
  Area,
  AreaChart,
  Bar,
  CartesianGrid,
  ComposedChart,
  Line,
  ReferenceLine,
  ResponsiveContainer,
  Tooltip,
  XAxis,
  YAxis,
} from "recharts";
import type { PmcDay, Trends, WeekVolume } from "../api";
import { pace100 } from "../api";
import { useUnits, paceInUnit } from "../units";
import { lineAnimation } from "../chartData";
import { COLORS, chart } from "../chartTheme";
import { RangePicker } from "./RangePicker";

// ── Performance Management Chart ──────────────────────────────────────────────
/** Apart from the card, so choosing a range redraws the lines only when the new days arrive. */
const PmcPlot = memo(function PmcPlot({ days }: { days: PmcDay[] }) {
  const animation = lineAnimation(days.length);
  return (
    <ResponsiveContainer width="100%" height={280}>
      <ComposedChart data={days} margin={{ top: 14, right: 16, left: 0, bottom: 0 }}>
        <defs>
          <linearGradient id="ctlFill" x1="0" y1="0" x2="0" y2="1">
            <stop offset="0%" stopColor={COLORS.ctl} stopOpacity={0.16} />
            <stop offset="100%" stopColor={COLORS.ctl} stopOpacity={0} />
          </linearGradient>
        </defs>
        <CartesianGrid stroke={chart.grid} />
        <XAxis dataKey="date" tick={chart.tick} minTickGap={48} stroke={chart.grid} />
        <YAxis width="auto" yAxisId="load" tick={chart.tick} stroke={chart.grid} />
        <YAxis width="auto" yAxisId="form" orientation="right" tick={chart.tick} stroke={chart.grid} />
        <Tooltip contentStyle={chart.tooltip} />
        <ReferenceLine yAxisId="form" y={0} stroke="var(--dim)" />
        <Area yAxisId="load" dataKey="ctl" name="Fitness" stroke={COLORS.ctl} strokeWidth={1.8} fill="url(#ctlFill)" dot={false} isAnimationActive={animation} />
        <Line yAxisId="load" dataKey="atl" name="Fatigue" stroke={COLORS.atl} strokeWidth={1.6} dot={false} isAnimationActive={animation} />
        <Line yAxisId="form" dataKey="tsb" name="Form" stroke={COLORS.tsb} strokeWidth={1.6} dot={false} isAnimationActive={animation} />
      </ComposedChart>
    </ResponsiveContainer>
  );
});

export function PmcChart({
  days, range, onRange,
}: {
  days: PmcDay[]; range?: number; onRange?: (days: number) => void;
}) {
  const picker = range !== undefined && onRange ? <RangePicker value={range} onChange={onRange} /> : null;
  if (!days.length) {
    // History exists outside the window (the caller only renders this card
    // when there's data at all) — keep the picker reachable so "All" works.
    return (
      <div className="card" id="tour-pmc">
        <div className="chart-head">
          <div>
            <h2 className="card-title">Fitness &amp; Form</h2>
            <div className="card-sub">No training in this window</div>
          </div>
          {picker}
        </div>
      </div>
    );
  }
  const last = days[days.length - 1];
  const tsb = Math.round(last.tsb);
  return (
    <div className="card" id="tour-pmc">
      <div className="chart-head">
        <div>
          <h2 className="card-title">Fitness &amp; Form</h2>
          <div className="card-sub">Fitness is CTL, fatigue is ATL, form is TSB</div>
        </div>
        {picker}
        <div className="kpi-legend">
          <span className="kpi"><span className="sw" style={{ background: COLORS.ctl }} />Fitness <span className="val">{Math.round(last.ctl)}</span></span>
          <span className="kpi"><span className="sw" style={{ background: COLORS.atl }} />Fatigue <span className="val">{Math.round(last.atl)}</span></span>
          <span className="kpi"><span className="sw" style={{ background: COLORS.tsb }} />Form <span className="val">{tsb > 0 ? `+${tsb}` : tsb}</span></span>
        </div>
      </div>
      <PmcPlot days={days} />
    </div>
  );
}

// ── Weekly volume ─────────────────────────────────────────────────────────────
export const WeeklyVolumeChart = memo(function WeeklyVolumeChart({ weeks }: { weeks: WeekVolume[] }) {
  const data = weeks.map((w) => ({
    week: w.week_start.slice(5),
    Swim: w.by_sport.Swim?.hours ?? 0,
    Bike: w.by_sport.Bike?.hours ?? 0,
    Run: w.by_sport.Run?.hours ?? 0,
  }));
  return (
    <div className="card" id="tour-weekly">
      <h2 className="card-title">Weekly Volume</h2>
      <div className="card-sub">Actual hours per sport per week, from Strava</div>
      <ResponsiveContainer width="100%" height={300}>
        <ComposedChart data={data} margin={{ top: 14, right: 16, left: 0, bottom: 0 }}>
          <CartesianGrid stroke={chart.grid} vertical={false} />
          <XAxis dataKey="week" tick={chart.tick} stroke={chart.grid} minTickGap={20} />
          <YAxis width="auto" tick={chart.tick} stroke={chart.grid} />
          <Tooltip contentStyle={chart.tooltip} cursor={{ fill: "rgba(128,128,128,0.12)" }} />
          <Bar dataKey="Swim" stackId="a" fill={COLORS.swim} radius={[0, 0, 0, 0]} />
          <Bar dataKey="Bike" stackId="a" fill={COLORS.bike} />
          <Bar dataKey="Run" stackId="a" fill={COLORS.run} radius={[2, 2, 0, 0]} />
        </ComposedChart>
      </ResponsiveContainer>
      <div className="chart-legend">
        <span><span className="sw" style={{ background: COLORS.swim }} />Swim</span>
        <span><span className="sw" style={{ background: COLORS.bike }} />Bike</span>
        <span><span className="sw" style={{ background: COLORS.run }} />Run</span>
      </div>
    </div>
  );
});

// ── Per-sport trends ──────────────────────────────────────────────────────────
export function TrendsChart({ trends }: { trends: Trends }) {
  const { unit } = useUnits();
  return (
    <div className="trend-stack" id="tour-trends">
      <MiniSpark
        title="Bike power" unit="avg threshold W" color={COLORS.bike}
        data={trends.Bike.map((p) => ({ x: p.date.slice(5), v: p.power }))}
      />
      <MiniSpark
        title="Run pace" unit={`threshold /${unit}`} color={COLORS.run} invert
        fmt={(v) => paceInUnit(v, unit)}
        data={trends.Run.map((p) => ({ x: p.date.slice(5), v: p.pace }))}
      />
      <MiniSpark
        title="Swim pace" unit="CSS /100m" color={COLORS.swim} invert fmt={pace100}
        data={trends.Swim.map((p) => ({ x: p.date.slice(5), v: p.pace }))}
      />
    </div>
  );
}

export function MiniSpark({
  title, unit, color, data, invert, fmt,
}: {
  title: string; unit: string; color: string;
  data: { x: string; v: number }[]; invert?: boolean; fmt?: (v: number) => string;
}) {
  const id = `sp-${title.replace(/\s/g, "")}`;
  return (
    <div className="mini">
      <div className="mini-head">
        <h3 className="mini-title"><span className="dot" style={{ background: color }} />{title}</h3>
        <div className="mini-unit">{unit}</div>
      </div>
      {data.length ? (
        <ResponsiveContainer width="100%" height={88}>
          <AreaChart data={data} margin={{ top: 8, right: 4, left: 4, bottom: 0 }}>
            <defs>
              <linearGradient id={id} x1="0" y1="0" x2="0" y2="1">
                <stop offset="0%" stopColor={color} stopOpacity={0.2} />
                <stop offset="100%" stopColor={color} stopOpacity={0} />
              </linearGradient>
            </defs>
            <YAxis hide domain={["dataMin", "dataMax"]} reversed={invert} />
            <Tooltip contentStyle={chart.tooltip} formatter={(v) => (fmt && typeof v === "number" ? fmt(v) : v)} labelStyle={{ color: "var(--muted)" }} />
            <Area dataKey="v" stroke={color} strokeWidth={1.8} fill={`url(#${id})`} dot={{ r: 1.6, fill: color }} />
          </AreaChart>
        </ResponsiveContainer>
      ) : (
        <p className="muted small" style={{ marginTop: 8 }}>No data yet</p>
      )}
    </div>
  );
}
