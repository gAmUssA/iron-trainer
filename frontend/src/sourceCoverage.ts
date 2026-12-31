import type { CoverageRun, DayState, SourceCoverage, SourceName } from "./sourceCoverageApi";

const DAY_MS = 86_400_000;

export const SOURCE_LABEL: Record<SourceName, string> = {
  strava: "Strava", whoop: "WHOOP", apple_health: "Apple Health",
};

const days = (n: number) => `${n} ${n === 1 ? "day" : "days"}`;
const have = (n: number) => (n === 1 ? "has" : "have");

export function stateLabel(state: DayState, source: SourceName): string {
  switch (state) {
    case "recorded": return source === "strava" ? "Activity recorded" : "All key values";
    case "partial": return "Partial";
    case "none": return source === "strava" ? "No activity recorded" : "No data";
    case "unchecked": return "Not checked";
    case "before_start": return "Before the first data";
    case "today": return "Today, still in progress";
  }
}

const MISSING: Record<string, string> = {
  load_input: "load known from duration only",
  recovery: "no recovery score",
  sleep: "no sleep",
  strain: "no final strain",
  hrv: "no HRV",
  resting_hr: "no resting heart rate",
};

export function runLabel(run: CoverageRun, source: SourceName): string {
  const parts = run.missing.map((m) => MISSING[m] ?? m).join(", ");
  return parts ? `${stateLabel(run.state, source)}: ${parts}` : stateLabel(run.state, source);
}

export function runDates(run: CoverageRun): string {
  return run.from === run.to ? run.from : `${run.from} to ${run.to} (${days(run.days)})`;
}

export function headline(s: SourceCoverage): string {
  if (!s.first_day) return `Nothing from ${SOURCE_LABEL[s.source]} is stored yet.`;
  const { recorded, partial, none, unchecked } = s.counts;
  const total = recorded + partial + none + unchecked;
  if (total === 0) return "No finished days to check in this period.";
  const filled = recorded + partial;
  return `${filled} of ${days(total)} ${have(filled)} ${s.source === "strava" ? "an activity" : "data"}.`;
}

const NONE_WHY: Record<SourceName, string> = {
  strava: "Strava looks the same after a rest day and after a workout that was never uploaded.",
  whoop: "WHOOP returned nothing. The strap may have been off, or the day was never scored.",
  apple_health: "Your phone has sent data since, but nothing for this. The cause is not known.",
};

const FILL_GAP: Record<SourceName, string> = {
  strava: "A Strava sync can fill the gap.",
  whoop: "A full re-sync on the WHOOP tab can fill the gap.",
  apple_health: "Your phone has to send data again.",
};

export function explanations(s: SourceCoverage): string[] {
  const { partial, none, unchecked } = s.counts;
  const out: string[] = [];
  if (none) out.push(`${days(none)} ${have(none)} ${s.source === "strava" ? "no activity" : "no data"}. ${NONE_WHY[s.source]}`);
  if (unchecked) {
    out.push(`${days(unchecked)} ${unchecked === 1 ? "was" : "were"} not covered by any recorded sync. ${FILL_GAP[s.source]}`);
  }
  if (partial) {
    out.push(s.source === "strava"
      ? `${days(partial)} ${have(partial)} a session whose training load comes from its duration alone.`
      : `${days(partial)} ${have(partial)} only some of the key values.`);
  }
  return out;
}

export function syncLine(s: SourceCoverage, ago: (iso: string) => string | null): string {
  const name = s.source === "apple_health" ? "Last received" : "Last successful sync";
  const parts = [s.last_sync ? `${name}: ${ago(s.last_sync) ?? s.last_sync.slice(0, 10)}.` : `${name}: none on record.`];
  if (s.failed_sync) parts.push(`A sync failed after that, ${ago(s.failed_sync) ?? s.failed_sync.slice(0, 10)}.`);
  if (s.connection === "reconnect") parts.push(`${SOURCE_LABEL[s.source]} needs to be reconnected.`);
  if (s.connection === "not_connected") parts.push("Not connected.");
  return parts.join(" ");
}

const VALUE: Record<string, string> = {
  heart_rate: "Heart rate",
  power: "Power from a power meter",
  power_estimated: "Power estimated by Strava",
  load_from_power: "Training load from power",
  load_from_pace: "Training load from pace",
  load_from_hr: "Training load from heart rate",
  load_from_estimated_power: "Training load from estimated power",
  load_from_duration: "Training load from duration only",
  hrv: "HRV",
  resting_hr: "Resting heart rate",
  sleep: "Sleep time",
  sleep_without_stages: "Sleep time without stages, which can be time in bed",
  recovery_score: "Recovery score",
  strain: "Day strain",
  active_energy: "Active energy",
  vo2max: "VO2 max",
  cycling_ftp: "Cycling FTP",
};

export const valueLabel = (value: string) => VALUE[value] ?? value;

export interface DayCell { date: string; run: CoverageRun }

/** One cell per day, plus how many weekday slots come before the first one (weeks start on Monday). */
export function dayCells(runs: CoverageRun[]): { offset: number; cells: DayCell[] } {
  const cells = runs.flatMap((run) => {
    const start = Date.parse(run.from); // a bare date is UTC, so no clock change can skip a day
    return Array.from({ length: run.days }, (_, i) => (
      { date: new Date(start + i * DAY_MS).toISOString().slice(0, 10), run }
    ));
  });
  const offset = cells.length ? (new Date(cells[0].date).getUTCDay() + 6) % 7 : 0;
  return { offset, cells };
}

/** Everything that is not a complete day, newest first. */
export const openRuns = (runs: CoverageRun[]) =>
  runs.filter((r) => r.state === "none" || r.state === "partial" || r.state === "unchecked").reverse();
