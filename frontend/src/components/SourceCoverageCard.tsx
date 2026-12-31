import { useEffect, useMemo, useRef, useState } from "react";
import { timeAgo } from "../api";
import {
  dayCells, explanations, headline, openRuns, runDates, runLabel, SOURCE_LABEL, syncLine, valueLabel,
} from "../sourceCoverage";
import "../sourceCoverage.css";
import {
  fetchSourceCoverage, type CoverageResponse, type DayState, type SourceCoverage,
} from "../sourceCoverageApi";

const PERIODS = [{ days: 30, label: "30d" }, { days: 90, label: "90d" }, { days: 365, label: "1y" }];

const LEGEND: { state: DayState; text: string }[] = [
  { state: "recorded", text: "Recorded" },
  { state: "partial", text: "Partial" },
  { state: "none", text: "Checked, nothing there" },
  { state: "unchecked", text: "Not checked" },
  { state: "before_start", text: "Before the first data" },
  { state: "today", text: "Today" },
];

/** Which days each source has. `refresh` is any value that changes when a sync may have run. */
export function SourceCoverageCard({ refresh }: { refresh: unknown }) {
  const [period, setPeriod] = useState(90);
  const [data, setData] = useState<CoverageResponse | null>(null);
  const [error, setError] = useState(false);
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    let live = true;
    setError(false);
    fetchSourceCoverage(period)
      .then((d) => { if (live) setData(d); })
      .catch(() => { if (live) { setData(null); setError(true); } });
    return () => { live = false; };
  }, [period, refresh, attempt]);

  return (
    <div className="card">
      <div className="chart-head">
        <div>
          <h2 className="card-title">Data Coverage</h2>
          <div className="card-sub">Which days each source has, and which days your charts have to bridge</div>
        </div>
        <div className="range-picker" role="group" aria-label="Coverage period">
          {PERIODS.map((p) => (
            <button key={p.days} className={`range-btn${period === p.days ? " active" : ""}`}
                    aria-pressed={period === p.days} onClick={() => setPeriod(p.days)}>
              {p.label}
            </button>
          ))}
        </div>
      </div>
      {error ? (
        <div role="alert">
          <p className="error-text">Data coverage could not be loaded.</p>
          <button className="btn tiny" onClick={() => setAttempt((n) => n + 1)}>Load again</button>
        </div>
      ) : !data ? (
        <p className="muted small" role="status" style={{ minHeight: 300 }}>Loading data coverage…</p>
      ) : (
        <>
          <div className="chart-legend coverage-legend">
            {LEGEND.map((l) => (
              <span key={l.state}><i className={`coverage-cell ${l.state}`} aria-hidden />{l.text}</span>
            ))}
          </div>
          {data.sources.map((s) => <Source key={s.source} data={s} from={data.from} to={data.to} />)}
        </>
      )}
    </div>
  );
}

function Source({ data, from, to }: { data: SourceCoverage; from: string; to: string }) {
  const { offset, cells } = useMemo(() => dayCells(data.runs), [data.runs]);
  const open = openRuns(data.runs);
  const values = data.values.filter((v) => v.count > 0);
  const label = SOURCE_LABEL[data.source];
  const strip = useRef<HTMLDivElement>(null);
  // Start at the newest days when the period is wider than the card.
  useEffect(() => { strip.current?.scrollTo({ left: strip.current.scrollWidth }); }, [cells]);
  return (
    <section className="coverage-source" aria-label={label}>
      <h3>{label}</h3>
      <p className="coverage-sync">{syncLine(data, timeAgo)}</p>
      <p className="coverage-headline">{headline(data)}</p>
      {explanations(data).map((text) => <p className="coverage-detail" key={text}>{text}</p>)}

      {data.first_day && (
        <div className="coverage-scroll" ref={strip} tabIndex={0} role="region" aria-label={`${label} days`}>
          <div className="coverage-days">
            <div className="coverage-grid" role="img" aria-label={`${label}, ${from} to ${to}. ${headline(data)}`}>
              {cells.map((c, i) => (
                <span key={c.date} className={`coverage-cell ${c.run.state}`}
                      style={i === 0 ? { gridRowStart: offset + 1 } : undefined}
                      title={`${c.date}: ${runLabel(c.run, data.source)}`} />
              ))}
            </div>
            <div className="coverage-ends"><span>{from}</span><span>{to}</span></div>
          </div>
        </div>
      )}

      {open.length > 0 && (
        <details className="coverage-more">
          <summary>{data.source === "strava" ? "Days without an activity, and partial days" : "Gaps and partial days"}</summary>
          <div className="table-scroll" tabIndex={0} role="region" aria-label={`${label} gaps`}>
            <table>
              <thead><tr><th scope="col">Days</th><th scope="col">What is stored</th></tr></thead>
              <tbody>
                {open.map((r) => (
                  <tr key={r.from}><td className="mono">{runDates(r)}</td><td>{runLabel(r, data.source)}</td></tr>
                ))}
              </tbody>
            </table>
          </div>
        </details>
      )}
      {values.length > 0 && (
        <details className="coverage-more">
          <summary>Measured and derived values</summary>
          <p className="coverage-detail">
            Measured values come from a sensor. Derived values are a device's estimate or are calculated from others.
          </p>
          <div className="table-scroll" tabIndex={0} role="region" aria-label={`${label} values`}>
            <table>
              <thead>
                <tr>
                  <th scope="col">Value</th><th scope="col">Kind</th>
                  <th scope="col">{data.source === "strava" ? "Activities" : "Days"}</th>
                </tr>
              </thead>
              <tbody>
                {values.map((v) => (
                  <tr key={v.value}>
                    <td>{valueLabel(v.value)}</td>
                    <td>{v.kind === "measured" ? "Measured" : "Derived"}</td>
                    <td className="mono">{v.count} of {data.rows}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </details>
      )}
    </section>
  );
}
