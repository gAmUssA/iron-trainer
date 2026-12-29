/** Weekly easy / moderate / hard split by session (ADR 0084). */
export interface IntensitySplitWeek {
  week_start: string;
  in_progress: boolean;
  status: "ok" | "insufficient_data" | "no_sessions";
  easy: number;
  moderate: number;
  hard: number;
  unclassified: number;
  // Shares of the classified sessions. Null unless status is "ok".
  easy_pct: number | null;
  moderate_pct: number | null;
  hard_pct: number | null;
}

export interface IntensityDistribution {
  weeks: IntensitySplitWeek[];
  target: { easy_pct: number; easy_low_pct: number; easy_high_pct: number };
  middle_heavy_reason: string | null;
}

export interface SplitBar extends IntensitySplitWeek {
  label: string;
  /** Full-height placeholder for a week whose split is unknown. */
  no_split: number | null;
}

export function splitBars(weeks: IntensitySplitWeek[]): SplitBar[] {
  return weeks.map((w) => ({
    ...w,
    label: w.week_start.slice(5) + (w.in_progress ? "*" : ""),
    no_split: w.status === "insufficient_data" ? 100 : null,
  }));
}

export const hasSessions = (weeks: IntensitySplitWeek[]) => weeks.some((w) => w.status !== "no_sessions");

/** How much of the period the split could be worked out for. */
export function coverageNote(weeks: IntensitySplitWeek[]): string {
  const unclassified = weeks.reduce((n, w) => n + w.unclassified, 0);
  const all = weeks.reduce((n, w) => n + w.easy + w.moderate + w.hard + w.unclassified, 0);
  if (unclassified === 0) return `All ${all} swim, bike and run sessions had usable intensity data.`;
  return `${unclassified} of ${all} swim, bike and run sessions had no usable intensity data and are left out of the split.`;
}

/** Table cell: the count, with its share when the week has a split. */
export const countCell = (count: number, pct: number | null) =>
  pct == null ? String(count) : `${count} (${Math.round(pct)}%)`;
