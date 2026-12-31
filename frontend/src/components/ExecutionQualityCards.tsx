import { useEffect, useState, type ReactNode } from "react";
import {
  CartesianGrid, Line, LineChart, ResponsiveContainer, Tooltip, XAxis, YAxis,
} from "recharts";
import type { Trends } from "../api";
import { lineAnimation } from "../chartData";
import { COLORS, chart } from "../chartTheme";
import {
  aerobicNote, driftHeadline, driftNote, driftNumbers, easyDetail, easyHeadline, easyNumbers, keyDetail, keyHeadline, resultLabel,
  unavailableText,
} from "../executionQuality";
import "../executionQuality.css";
import {
  fetchExecutionQuality, type AerobicPace, type AerobicWeek, type ExecutionQuality, type SessionResult,
} from "../executionQualityApi";
import { SPORT } from "../sport";
import { paceInUnit, useUnits } from "../units";

/** Pace at a fixed heart rate, and how sessions compare with the plan. `trends` sets the
 * period and triggers the reload, so these cards follow its range picker and every sync. */
export function ExecutionQualityCards({ trends }: { trends: Trends }) {
  const [data, setData] = useState<ExecutionQuality | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    let current = true;
    fetchExecutionQuality(trends.window_days ?? 0)
      .then((d) => {
        if (!current) return;
        setData(d);
        setError(null);
      })
      .catch((e) => {
        if (!current) return;
        setData(null); // the old numbers may belong to another period
        setError(String(e));
      });
    return () => { current = false; };
  }, [trends, attempt]);

  if (error) {
    return (
      <div className="card error" role="alert">
        Could not load aerobic pace and session execution: {error}{" "}
        <button className="btn tiny" onClick={() => setAttempt((n) => n + 1)}>Try again</button>
      </div>
    );
  }
  if (!data) return <div className="card muted" role="status">Loading aerobic pace and session execution…</div>;
  return (
    <div className="grid-2">
      <AerobicPaceCard data={data} />
      <ExecutionCard data={data} />
    </div>
  );
}

const VERDICT = {
  improving: { cls: "good", arrow: "▲" },
  declining: { cls: "bad", arrow: "▼" },
  steady: { cls: "neutral", arrow: "▶" },
};

function AerobicVerdict({ pace }: { pace: AerobicPace }) {
  if (pace.verdict === "insufficient data") {
    return <span className="verdict">Trend needs 4 weeks with runs in the last 12</span>;
  }
  const v = VERDICT[pace.verdict];
  const change = Math.abs(pace.change_pct ?? 0);
  return (
    <span className={`verdict ${v.cls}`} title="Straight-line fit over the last 12 weeks">
      {v.arrow} {pace.verdict}, {change}% {(pace.change_pct ?? 0) > 0 ? "slower" : "faster"} over 12 weeks
    </span>
  );
}

function AerobicPaceCard({ data }: { data: ExecutionQuality }) {
  const { unit } = useUnits();
  const pace = data.aerobic_pace;
  return (
    <div className="card">
      <h2 className="card-title">Run Pace at a Fixed Heart Rate</h2>
      {pace.available ? (
        <>
          <div className="card-sub">
            Weekly pace /{unit} of steady runs averaging {pace.hr_low}–{pace.hr_high} bpm. Getting faster at the
            same heart rate means a stronger aerobic base
          </div>
          <div className="exec-verdict"><AerobicVerdict pace={pace} /></div>
          <ResponsiveContainer width="100%" height={220}>
            <LineChart data={pace.weeks} margin={{ top: 10, right: 16, left: 0, bottom: 0 }}>
              <CartesianGrid stroke={chart.grid} />
              <XAxis dataKey="week_start" tick={chart.tick} stroke={chart.grid} minTickGap={32}
                     tickFormatter={(d: string) => d.slice(5)} />
              <YAxis width="auto" tick={chart.tick} stroke={chart.grid} domain={["auto", "auto"]} reversed
                     tickFormatter={(v: number) => paceInUnit(v, unit)} />
              <Tooltip
                contentStyle={chart.tooltip}
                labelFormatter={(d) => `Week of ${d}`}
                formatter={(v, _name, item) => {
                  const w = item.payload as AerobicWeek;
                  return [
                    typeof v === "number" ? paceInUnit(v, unit) : "–",
                    `${w.runs} ${w.runs === 1 ? "run" : "runs"}, ${w.avg_hr} bpm`,
                  ];
                }}
              />
              {/* Gaps stay open: a week without a comparable run has no pace. */}
              <Line dataKey="pace" stroke={COLORS.run} strokeWidth={2.2} connectNulls={false}
                    dot={{ r: 3, fill: COLORS.run, strokeWidth: 0 }}
                    isAnimationActive={lineAnimation(pace.weeks.length)} />
            </LineChart>
          </ResponsiveContainer>
          <div className="hint">{aerobicNote(pace, data.hr_basis)}</div>
        </>
      ) : (
        <p className="muted small exec-empty">{unavailableText(pace.reason)}</p>
      )}
    </div>
  );
}

function ExecutionCard({ data }: { data: ExecutionQuality }) {
  const { unit } = useUnits();
  const { easy_days: easy, key_sessions: key, hr_drift: drift } = data;
  return (
    <div className="card">
      <h2 className="card-title">Session Execution</h2>
      <div className="card-sub">Finished sessions against what your current plan asked for</div>

      <Check title="Were easy days easy?">
        {easy.available ? (
          <>
            <p className="exec-headline">{easyHeadline(easy)}</p>
            <p className="exec-detail">{easyDetail(easy)}</p>
            <SessionList sessions={easy.recent} numbers={(s) => easyNumbers(s, (p) => paceInUnit(p, unit))} />
          </>
        ) : <p className="exec-detail">{unavailableText(easy.reason)}</p>}
      </Check>

      <Check title="Did key sessions hit their intent?">
        {key.available ? (
          <>
            <p className="exec-headline">{keyHeadline(key)}</p>
            <p className="exec-detail">{keyDetail(key)}</p>
            <SessionList sessions={key.recent} />
            <p className="exec-detail">
              Compares the session's average pace or power with the average its steps add up to. It cannot see
              single intervals.
            </p>
          </>
        ) : <p className="exec-detail">{unavailableText(key.reason)}</p>}
      </Check>

      <Check title="Did heart rate drift late in long sessions?">
        {drift.available
          ? <p className="exec-headline">{driftHeadline(drift)}</p>
          : <p className="exec-detail">{unavailableText(drift.reason)}</p>}
        <p className="exec-detail">{driftNote(drift)}</p>
        {drift.long_sessions > 0 && drift.reason !== "no_session_files" && (
          <>
            <SessionList sessions={drift.recent} numbers={driftNumbers} />
            <p className="exec-detail">
              Drift is how much less speed or power each heartbeat gave in the second half. The first 10 and last
              5 minutes are left out. Heat and wind also raise it.
            </p>
          </>
        )}
      </Check>
    </div>
  );
}

function Check({ title, children }: { title: string; children: ReactNode }) {
  return (
    <section className="exec-check">
      <h3>{title}</h3>
      {children}
    </section>
  );
}

function SessionList<T extends SessionResult>({ sessions, numbers }: {
  sessions: T[]; numbers?: (s: T) => string;
}) {
  return (
    <details className="exec-list">
      <summary>Latest {sessions.length}</summary>
      <ul>
        {sessions.map((s, i) => {
          const label = resultLabel(s);
          const sport = SPORT[s.sport];
          return (
            <li key={`${s.date}-${i}`}>
              <span className="exec-date">{s.date.slice(5)}</span>
              <span className="exec-session">
                <span style={{ color: sport?.color }}>{sport?.label ?? s.sport}</span> {s.title}
                {numbers && <span className="exec-numbers"> {numbers(s)}</span>}
              </span>
              <span className={`exec-result ${label.tone}`}>{label.text}</span>
            </li>
          );
        })}
      </ul>
    </details>
  );
}
