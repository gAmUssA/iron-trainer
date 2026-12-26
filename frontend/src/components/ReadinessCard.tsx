import type { Readiness } from "../api";
import { COLORS } from "../chartTheme";

// ── Race readiness hero ───────────────────────────────────────────────────────
const SEG_COLOR: Record<string, string> = { swim: COLORS.swim, bike: COLORS.bike, run: COLORS.run };
const T1 = 300, T2 = 180;
const MISSING_LABEL: Record<string, string> = {
  css_swim: "Swim CSS",
  threshold_pace_run: "run threshold pace",
  bike_speed_history: "recent ride history",
};

export function ReadinessCard({ readiness, raceName }: { readiness: Readiness; raceName: string }) {
  const legs = readiness.legs;
  const incomplete = readiness.missing.length > 0;
  const missingLabels = readiness.missing.map((m) => MISSING_LABEL[m] ?? m).join(", ");
  const thresholdMissing = readiness.missing.filter((m) => m !== "bike_speed_history");
  const finishCut = readiness.cutoffs.find((c) => c.checkpoint === "Finish");
  const scale = finishCut?.limit_s ?? 30600;

  const pct = (s: number) => `${((s / scale) * 100).toFixed(2)}%`;
  const segs: { left: number; width: number; color: string }[] = [];
  if (legs.swim && legs.bike && legs.run) {
    const swim = legs.swim.seconds, bike = legs.bike.seconds, run = legs.run.seconds;
    const bikeStart = swim + T1;
    const runStart = bikeStart + bike + T2;
    segs.push({ left: 0, width: swim, color: SEG_COLOR.swim });
    segs.push({ left: bikeStart, width: bike, color: SEG_COLOR.bike });
    segs.push({ left: runStart, width: run, color: SEG_COLOR.run });
  }
  const marks = readiness.cutoffs
    .filter((c) => c.limit_s)
    .map((c) => ({ s: c.limit_s, label: c.checkpoint === "Finish" ? "Finish" : `${c.checkpoint} ${shortHM(c.limit_s)}` }));

  return (
    <div className="card readiness" id="tour-readiness">
      <h2 className="rd-label">Race readiness: {raceName}</h2>
      {readiness.total ? (
        <>
          <div className="rd-top">
            <div className="rd-finish">{readiness.total.display}</div>
            <div className="rd-cap">
              {incomplete ? (
                <>partial estimate<br />(missing a leg)</>
              ) : (
                <>projected finish<br />at current fitness</>
              )}
            </div>
            <div className="rd-splits">
              {(["swim", "bike", "run"] as const).map((leg) => (
                <div className="rd-split" key={leg}>
                  <div className="k" style={{ textTransform: "capitalize" }}>{leg}</div>
                  <div className="v" style={legs[leg] ? undefined : { color: "var(--dim)" }}>
                    {legs[leg]?.display ?? "–"}
                  </div>
                </div>
              ))}
              <div className="rd-split">
                <div className="k">T1+T2</div>
                <div className="v">{readiness.transitions.display}</div>
              </div>
            </div>
          </div>

          {/* Say what the bike split stands on. Unscaled means the projection is
              at TRAINING intensity and reads slow — that's worth knowing before
              you plan a race around it. */}
          {legs.bike && (
            <div className="rd-basis">
              {legs.bike.basis === "measured_speed_ftp_scaled"
                ? "Bike: your long-ride speed, scaled from ride power to race intensity."
                : "Bike: raw long-ride speed. Add FTP and ride with power to scale it to race intensity."}
            </div>
          )}

          {incomplete && (
            <div className="rd-missing">
              Missing <b>{missingLabels}</b>:{" "}
              {/* bike_speed_history is NOT a threshold: the bike split comes from
                  your own long-ride speed, so no Settings value can supply it. */}
              {thresholdMissing.length > 0 && (
                <>
                  set {thresholdMissing.length > 1 ? "them" : "it"} in{" "}
                  <b>Settings → Thresholds</b> (or run the test in <b>Tests</b>)
                  {readiness.missing.includes("bike_speed_history") ? "; " : " "}
                </>
              )}
              {readiness.missing.includes("bike_speed_history") && (
                <>the bike split needs a ride of 1 h+ in the last 12 weeks. Sync Strava{" "}
                </>
              )}
              to project the timeline and cut-offs.
            </div>
          )}

          {segs.length > 0 && (
            <div className="timeline">
              <div className="timeline-ends">
                <span>Start</span>
                <span>Finish cut-off {finishCut?.limit ?? "8:30:00"}</span>
              </div>
              <div className="timeline-track">
                {segs.map((s, i) => (
                  <div key={i} className="timeline-seg" style={{ left: pct(s.left), width: pct(s.width), background: s.color }} />
                ))}
                {marks.map((m, i) => (
                  <div key={i} className="timeline-mark" style={{ left: pct(m.s) }} />
                ))}
              </div>
              <div className="timeline-labels">
                {marks.map((m, i) => (
                  <span key={i} style={{ left: pct(m.s), transform: `translateX(-${pct(m.s)})` }}>{m.label}</span>
                ))}
              </div>
            </div>
          )}

          {readiness.cutoffs.length > 0 && (
            <div className="cutoffs">
              <div className="cutoff-grid cutoff-head">
                <span>Checkpoint</span><span className="mono">Projected</span><span className="mono">Limit</span><span className="mono">Margin</span>
              </div>
              {readiness.cutoffs.map((c) => (
                <div className="cutoff-grid cutoff-row" key={c.checkpoint}>
                  <span className="name"><span className="dot" style={{ background: dotFor(c.checkpoint) }} />{c.checkpoint}</span>
                  <span className="proj">{c.projected ?? "–"}</span>
                  <span className="lim">{c.limit}</span>
                  <span className={`margin ${c.ok ? "ok" : c.ok === false ? "bad" : ""}`}>
                    {c.ok == null ? "–" : `${c.ok ? "✓" : "✗"} ${c.margin}`}
                  </span>
                </div>
              ))}
            </div>
          )}
        </>
      ) : (
        <p className="muted small" style={{ marginTop: 10 }}>
          Need thresholds + ride history to project. Missing: {readiness.missing.join(", ")}
        </p>
      )}
    </div>
  );
}

function dotFor(checkpoint: string): string {
  return checkpoint === "Swim" ? COLORS.swim : checkpoint === "Bike" ? COLORS.bike : COLORS.run;
}
function shortHM(seconds: number): string {
  const h = Math.floor(seconds / 3600);
  const m = Math.round((seconds % 3600) / 60);
  return `${h}:${m.toString().padStart(2, "0")}`;
}
