import assert from "node:assert/strict";
import { test } from "node:test";
import { dotPaths, lineAnimation, sessionSeries } from "./chartData.ts";

/** The dots a set of paths draws, as "x y". */
const drawn = (paths: string[]) =>
  paths.flatMap((d) => [...d.matchAll(/M([\d.-]+) ([\d.-]+)h\.01/g)].map((m) => `${+m[1]} ${+m[2]}`));

test("every session gets an entry, with the trend of its date", () => {
  const points = [
    { date: "2025-12-31", value: 200 },
    { date: "2026-01-01", value: 210 },
    { date: "2026-01-01", value: 190 },
    { date: "2026-01-02", value: 205 },
  ];
  const rolling = [
    { date: "2025-12-30", value: 150 },
    { date: "2025-12-31", value: 199 },
    { date: "2026-01-01", value: 201 },
  ];
  assert.deepEqual(sessionSeries(points, rolling), [
    { x: "12-31", session: 200, trend: 199 },
    { x: "01-01", session: 210, trend: 201 },
    { x: "01-01", session: 190, trend: 201 },
    { x: "01-02", session: 205, trend: null },
  ]);
});

test("ten years of sessions all stay on the chart, the single best one included", () => {
  const points = Array.from({ length: 3000 }, (_, i) => ({ x: i / 5, y: i === 1234 ? 3 : 80 + (i % 40) }));
  const paths = dotPaths(points, 4.4);
  assert.deepEqual(drawn(paths).sort(), points.map((p) => `${p.x} ${p.y}`).sort());
  assert.ok(drawn(paths).includes("246.8 3"));
  assert.ok(paths.length <= 24, `${paths.length} paths`);
});

test("dots that overlap are in different paths, so a crowd looks darker", () => {
  const points = Array.from({ length: 400 }, (_, i) => ({ x: (i * 7.3) % 90, y: (i * 3.1) % 60 }));
  for (const path of dotPaths(points, 4)) {
    const dots = drawn([path]).map((d) => d.split(" ").map(Number));
    dots.forEach(([x, y], i) => {
      for (const [x2, y2] of dots.slice(i + 1)) assert.ok(Math.hypot(x - x2, y - y2) >= 4, `${x},${y} and ${x2},${y2}`);
    });
  }
  assert.equal(dotPaths([{ x: 5, y: 5 }, { x: 5, y: 5 }, { x: 5, y: 5 }], 4).length, 3);
});

test("a pile deeper than the paths still draws every dot", () => {
  const paths = dotPaths(Array.from({ length: 20 }, () => ({ x: 5, y: 5 })), 4);
  assert.equal(paths.length, 6);
  assert.equal(drawn(paths).length, 20);
});

test("a point without a position draws nothing, and zero is a position", () => {
  assert.deepEqual(drawn(dotPaths([{ x: 0, y: 0 }, { x: 10, y: null }, { x: null, y: 4 }], 4)), ["0 0"]);
  assert.deepEqual(dotPaths([], 4), []);
});

test("a year of days animates and longer lines do not", () => {
  assert.equal(lineAnimation(365), "auto");
  assert.equal(lineAnimation(3601), false);
});
