// Shared Recharts theming. SVG paint attributes resolve CSS variables, so the
// tokens in styles.css drive every chart in both themes.
export const COLORS = {
  swim: "var(--swim)",
  bike: "var(--bike)",
  run: "var(--run)",
  ctl: "var(--run)",
  atl: "var(--bad)",
  tsb: "var(--swim)",
  proj: "var(--violet)",
};

export const chart = {
  grid: "var(--border)",
  tick: { fill: "var(--muted)", fontSize: 11, fontFamily: "'IBM Plex Mono', monospace" },
  tooltip: {
    background: "var(--card)", border: "1px solid var(--border-strong)", borderRadius: 8,
    color: "var(--text)", fontSize: 12,
  },
};
