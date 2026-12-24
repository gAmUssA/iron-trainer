// Shared sport styling + duration formatting. Extracted from PlanView so the
// Today view's session card reuses the exact same badge colors/labels rather
// than adding a third copy (bean uywr flags SPORT/SPORT_COLOR/COLORS drift;
// PR3 unifies the rest).

export const SPORT: Record<string, { color: string; label: string }> = {
  Swim: { color: "var(--swim)", label: "SWIM" },
  Bike: { color: "var(--bike)", label: "BIKE" },
  Run: { color: "var(--run)", label: "RUN" },
  Brick: { color: "var(--muted)", label: "BRICK" },
  Strength: { color: "var(--muted)", label: "STR" },
};

export function fmtDur(s: number | null): string {
  if (!s) return "–";
  const h = Math.floor(s / 3600);
  const m = Math.round((s % 3600) / 60);
  return h ? `${h}h${m.toString().padStart(2, "0")}` : `${m}min`;
}
