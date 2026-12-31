import { getJSON, type SportInsight } from "./api";

/** Why a section has no answer. Codes come from the backend (ADR 0087, ADR 0089). */
export type UnavailableReason =
  | "no_hr_zones" | "no_runs" | "no_hr_data" | "no_comparable_runs"
  | "no_plan" | "no_sessions" | "no_session_files" | "no_comparable_sessions";

interface Unavailable { available: false; reason: UnavailableReason }
type Section<T> = ({ available: true; reason: null } & T) | Unavailable;

export interface AerobicWeek {
  week_start: string;
  pace: number | null; // sec/km; null = no comparable run that week
  avg_hr: number | null;
  runs: number;
}
interface RunCounts { runs_total: number; runs_without_hr: number; runs_used: number }
export interface AerobicPace extends RunCounts {
  hr_low: number;
  hr_high: number;
  weeks: AerobicWeek[];
  change_pct: number | null;
  verdict: SportInsight["verdict"];
}

export interface SessionResult {
  date: string;
  sport: string;
  title: string | null;
  result: string;
  reason: string | null;
}
export interface EasySession extends SessionResult {
  avg_hr: number | null;
  pace: number | null; // sec/km, outdoor runs only
  faster_than_planned: boolean | null;
}
export interface EasyDays {
  hr_limit: number;
  easy: number;
  too_hard: number;
  too_hard_faster_pace: number;
  too_hard_planned_pace: number;
  unknown: number;
  recent: EasySession[];
}
export interface KeySessions {
  on_target: number;
  too_easy: number;
  too_hard: number;
  short: number;
  skipped: number;
  unknown: number;
  recent: SessionResult[];
}

/** `reason` is null for a compared session, and the numbers are null for any other. */
export interface DriftSession extends SessionResult {
  drift_pct: number | null;
  hr_first: number | null;
  hr_second: number | null;
}
export interface HrDrift {
  reason: UnavailableReason | null;
  long_sessions: number;
  steady: number;
  drifted: number;
  unknown: number;
  recent: DriftSession[];
}

export interface ExecutionQuality {
  window_days: number;
  hr_basis: "lthr" | "max_hr" | null;
  aerobic_pace: Section<AerobicPace>;
  easy_days: Section<EasyDays>;
  key_sessions: Section<KeySessions>;
  hr_drift: ({ available: true; reason: null } | Unavailable) & HrDrift;
}

export const fetchExecutionQuality = (days: number) =>
  getJSON<ExecutionQuality>(`/api/metrics/execution-quality?days=${days}`);
