import { getJSON } from "./api";

/** What one day has. `none` was read and came back empty, `unchecked` was never read (ADR 0088). */
export type DayState = "recorded" | "partial" | "none" | "unchecked" | "before_start" | "today";
export type SourceName = "strava" | "whoop" | "apple_health";

export interface CoverageRun { from: string; to: string; days: number; state: DayState; missing: string[] }
export interface CoverageValue { value: string; kind: "measured" | "derived"; count: number }

export interface SourceCoverage {
  source: SourceName;
  connection: "connected" | "reconnect" | "not_connected" | "push";
  last_sync: string | null;
  failed_sync: string | null; // only when it is newer than last_sync
  first_day: string | null;
  counts: { recorded: number; partial: number; none: number; unchecked: number };
  runs: CoverageRun[];
  rows: number; // activities for Strava, days for the others
  values: CoverageValue[];
}
export interface CoverageResponse { from: string; to: string; sources: SourceCoverage[] }

/** The browser's zone decides which day is today, because the server can be in another one. */
export const fetchSourceCoverage = (days: number) => {
  const zone = encodeURIComponent(Intl.DateTimeFormat().resolvedOptions().timeZone);
  return getJSON<CoverageResponse>(`/api/metrics/source-coverage?days=${days}&zone=${zone}`);
};
