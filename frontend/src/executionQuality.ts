import type {
  AerobicPace, DriftSession, EasyDays, EasySession, ExecutionQuality, HrDrift, KeySessions, SessionResult, UnavailableReason,
} from "./executionQualityApi";

const UNAVAILABLE: Record<UnavailableReason, string> = {
  no_hr_zones: "Set your threshold or max heart rate in Settings to see this.",
  no_runs: "No runs in this period.",
  no_hr_data: "No heart rate was recorded for these sessions.",
  no_comparable_runs: "No steady outdoor run averaged a heart rate in this band.",
  no_plan: "This needs an active training plan to know what each session was for.",
  no_sessions: "No sessions of this kind in this period.",
  no_session_files: "Drift compares the first and second half of one session. A Strava sync has only averages, "
    + "so upload your Strava archive in Settings to see it.",
  no_comparable_sessions: "No long session in this period had two halves that could be compared.",
};

export const unavailableText = (reason: UnavailableReason) => UNAVAILABLE[reason];

const count = (n: number, one: string, many = `${one}s`) => `${n} ${n === 1 ? one : many}`;

export function aerobicNote(a: AerobicPace, basis: ExecutionQuality["hr_basis"]): string {
  const parts = [
    `Uses ${a.runs_used} of ${count(a.runs_total, "run")}. Leaves out other heart rates, planned hard sessions, `
      + "treadmill and hilly runs, and runs under 20 minutes.",
  ];
  if (a.runs_without_hr) parts.push(`${count(a.runs_without_hr, "run")} had no heart rate.`);
  if (basis === "max_hr") {
    parts.push("The band is estimated from your max heart rate. Set a threshold heart rate for a better one.");
  }
  return parts.join(" ");
}

export function easyHeadline(e: EasyDays): string {
  return `${e.easy} of ${count(e.easy + e.too_hard, "easy session")} averaged ${e.hr_limit} bpm or less.`;
}

export function easyDetail(e: EasyDays): string {
  const parts: string[] = [];
  if (e.too_hard_faster_pace) {
    parts.push(`${count(e.too_hard_faster_pace, "run")} went over the limit at a faster pace than planned.`);
  }
  if (e.too_hard_planned_pace) {
    parts.push(`${count(e.too_hard_planned_pace, "run")} went over the limit without going faster than planned. `
      + "Heat, hills or fatigue can do that.");
  }
  if (e.unknown) parts.push(`${e.unknown} could not be judged without heart rate.`);
  return parts.join(" ");
}

export function keyHeadline(k: KeySessions): string {
  const judged = k.on_target + k.too_easy + k.too_hard + k.short + k.skipped;
  if (judged === 0) return `${count(k.unknown, "key session")}, and session averages could not judge any.`;
  return `${k.on_target} of ${count(judged, "key session")} hit the planned effort.`;
}

export function keyDetail(k: KeySessions): string {
  const judged = k.on_target + k.too_easy + k.too_hard + k.short + k.skipped;
  const misses = [
    k.too_easy && `${k.too_easy} too easy`,
    k.too_hard && `${k.too_hard} too hard`,
    k.short && `${k.short} cut short`,
    k.skipped && `${k.skipped} skipped`,
  ].filter(Boolean);
  const parts: string[] = [];
  if (misses.length) parts.push(`Missed: ${misses.join(", ")}.`);
  if (judged && k.unknown) parts.push(`${k.unknown} more could not be judged.`);
  return parts.join(" ");
}

export function driftHeadline(d: HrDrift): string {
  return `Drift stayed within 5% in ${d.steady} of ${count(d.steady + d.drifted, "long session")}.`;
}

export function driftNote(d: HrDrift): string {
  const kinds = "Long means runs of 75 minutes or more and rides of 2 hours or more.";
  if (d.reason === "no_session_files") return `${count(d.long_sessions, "long session")} in this period. ${kinds}`;
  const parts = [kinds];
  if (d.steady + d.drifted && d.unknown) parts.unshift(`${d.unknown} more could not be compared.`);
  return parts.join(" ");
}

export function driftNumbers(s: DriftSession): string {
  return s.drift_pct == null ? "" : `${s.hr_first} → ${s.hr_second} bpm · ${s.drift_pct}%`;
}

const RESULT: Record<string, { text: string; tone: "good" | "bad" | "neutral" }> = {
  easy: { text: "Easy", tone: "good" },
  on_target: { text: "On target", tone: "good" },
  too_easy: { text: "Too easy", tone: "bad" },
  too_hard: { text: "Too hard", tone: "bad" },
  short: { text: "Cut short", tone: "bad" },
  skipped: { text: "Skipped", tone: "bad" },
  steady: { text: "Steady", tone: "good" },
  drifted: { text: "Drifted", tone: "bad" },
  unknown: { text: "Not judged", tone: "neutral" },
};

const REASON: Record<string, string> = {
  no_hr_data: "no heart rate",
  activity_missing: "activity not found",
  not_matched: "not matched yet",
  swim_rest: "swim averages can include rest",
  brick: "brick matched to one leg only",
  no_target: "no pace or power target",
  indoor_pace: "treadmill pace",
  no_pace_data: "no pace",
  no_power_data: "no measured power",
  longer_than_planned: "much longer than planned",
  close_to_easy: "average too close to an easy session",
  no_session_file: "no file imported",
  planned_hard: "planned as a hard session",
  hilly: "hilly run",
  file_mismatch: "file length differs from the session",
  recording_gaps: "gaps in the recording",
  long_pauses: "long pauses",
  uneven_effort: "halves at different effort",
};

export function resultLabel(s: SessionResult) {
  const { text, tone } = RESULT[s.result] ?? RESULT.unknown;
  return { text: s.reason ? `${text}: ${REASON[s.reason] ?? s.reason}` : text, tone };
}

export function easyNumbers(s: EasySession, pace: (secPerKm: number) => string): string {
  return [s.avg_hr != null && `${s.avg_hr} bpm`, s.pace != null && pace(s.pace)].filter(Boolean).join(" · ");
}
